package com.hmjai;

import com.fasterxml.jackson.databind.*;
import com.hmjai.security.Actor;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class Store {
  private final JdbcTemplate jdbc;
  private final ObjectMapper mapper;
  private final TransactionTemplate tx;
  private final com.hmjai.knowledge.WebRepository web;

  public Store(
      JdbcTemplate jdbc,
      ObjectMapper mapper,
      org.springframework.transaction.PlatformTransactionManager manager) {
    this(jdbc,mapper,manager,null);
  }

  @org.springframework.beans.factory.annotation.Autowired
  public Store(JdbcTemplate jdbc,ObjectMapper mapper,
      org.springframework.transaction.PlatformTransactionManager manager,com.hmjai.knowledge.WebRepository web) {
    this.jdbc = jdbc;
    this.mapper = mapper;
    tx = new TransactionTemplate(manager);
    this.web=web;
  }

  public boolean available() {
    try {
      return Integer.valueOf(1).equals(jdbc.queryForObject("SELECT 1", Integer.class));
    } catch (Exception e) {
      return false;
    }
  }

  public List<Map<String, Object>> conversations() { return conversations(Actor.SYSTEM.id()); }

  public List<Map<String, Object>> conversations(UUID owner) {
    return jdbc.query(
        "SELECT id,title,updated_at FROM conversations WHERE owner_id=? ORDER BY updated_at DESC LIMIT 200",
        (r, n) ->
            Map.of(
                "id",
                r.getObject(1),
                "title",
                r.getString(2),
                "updatedAt",
                r.getTimestamp(3).toInstant()), owner);
  }

  public boolean exists(UUID id) { return exists(id,Actor.SYSTEM.id()); }

  public boolean exists(UUID id,UUID owner) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM conversations WHERE id=? AND owner_id=?)", Boolean.class, id, owner));
  }

  public List<Map<String, Object>> messages(UUID id) { return messages(id,Actor.SYSTEM.id()); }

  public List<Map<String, Object>> messages(UUID id,UUID owner) {
    requireOwner(id,owner);
    var rows=jdbc.query(
        "SELECT m.id,m.role,m.content,m.metadata,m.created_at FROM messages m"
            + " JOIN conversations c ON c.id=m.conversation_id WHERE m.conversation_id=?"
            + " AND c.owner_id=? ORDER BY m.ordinal",
        (r, n) ->
            Map.of(
                "id",
                r.getObject(1),
                "role",
                r.getString(2),
                "content",
                r.getString(3),
                "metadata",
                parse(r.getString(4)),
                "createdAt",
                r.getTimestamp(5).toInstant()),
        id,owner);
    if(web!=null) {
      var ids=new LinkedHashSet<UUID>();
      for(var row:rows) for(var value:((JsonNode)row.get("metadata")).path("webRevisionIds")) {
        try { ids.add(UUID.fromString(value.asText())); } catch(IllegalArgumentException ignored) { }
      }
      var statuses=new HashMap<String,com.hmjai.knowledge.WebRepository.WebReference>();
      for(var reference:web.statusReferences(List.copyOf(ids))) statuses.put(reference.revisionId().toString(),reference);
      for(var row:rows) {
        JsonNode metadata=(JsonNode)row.get("metadata");
        if(metadata instanceof com.fasterxml.jackson.databind.node.ObjectNode object) {
          var current=new ArrayList<Object>();
          for(var value:metadata.path("webRevisionIds")) if(statuses.containsKey(value.asText())) current.add(statuses.get(value.asText()));
          object.set("webReferences",mapper.valueToTree(current));
          boolean withdrawn=current.stream().map(com.hmjai.knowledge.WebRepository.WebReference.class::cast)
              .anyMatch(reference->!Set.of("APPROVED","PENDING").contains(reference.status()));
          if(withdrawn) {
            object.set("originalEvidenceStatus",object.path("evidenceStatus").deepCopy());
            object.put("evidenceStatus","REVOKED");
          }
          // Amend only the returned view; original content and stored provenance remain immutable.
          for(var source:object.path("sources")) if(source instanceof com.fasterxml.jackson.databind.node.ObjectNode entry) {
            String revision=entry.path("revisionId").asText(entry.path("id").asText());
            if(statuses.containsKey(revision)) entry.put("status",statuses.get(revision).status());
          }
        }
      }
    }
    return rows;
  }

  public List<Map<String, String>> history(UUID id) { return history(id,Actor.SYSTEM.id()); }

  public List<Map<String, String>> history(UUID id,UUID owner) {
    return jdbc.query(
        "SELECT m.role,m.content FROM messages m JOIN conversations c ON c.id=m.conversation_id WHERE m.conversation_id=? AND c.owner_id=? ORDER BY m.ordinal",
        (r, n) -> Map.of("role", r.getString(1), "content", r.getString(2)),
        id,owner);
  }

  /** Dependencies of all prior turns are transitive input dependencies of a follow-up. */
  public List<UUID> historyWebRevisions(UUID id,UUID owner) {
    var revisions=new LinkedHashSet<UUID>();
    jdbc.query("SELECT m.metadata::text FROM messages m JOIN conversations c ON c.id=m.conversation_id WHERE c.id=? AND c.owner_id=? ORDER BY m.ordinal",
        (org.springframework.jdbc.core.RowCallbackHandler) rs->{
          var metadata=parse(rs.getString(1));
          for(var value:metadata.path("webRevisionIds")) {
            try { revisions.add(UUID.fromString(value.asText())); }
            catch(IllegalArgumentException invalid) { throw new ApiException("WEB_SOURCE_UNAVAILABLE","Conversation source provenance is invalid; start a new chat",409); }
          }
        },id,owner);
    return List.copyOf(revisions);
  }

  public void requireOwner(UUID id,UUID owner) {
    if(!exists(id,owner)) throw new ApiException("NOT_FOUND","Conversation not found",404);
  }

  public void delete(UUID id) { delete(id,Actor.SYSTEM.id()); }

  public void delete(UUID id,UUID owner) {
    jdbc.update("DELETE FROM conversations WHERE id=? AND owner_id=?", id,owner);
  }

  public JsonNode cached(String key) {
    var rows =
        jdbc.query(
            "SELECT output FROM response_cache WHERE cache_key=? AND expires_at>now()",
            (r, n) -> parse(r.getString(1)),
            key);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  public void save(
      UUID request,
      UUID conversation,
      String user,
      String assistant,
      Object output,
      String format,
      String cacheKey,
      Map<String, Object> metadata,
      AppProperties p,
      String prompt,
      Cancellation cancellation) {
    save(request,conversation,user,assistant,output,format,cacheKey,metadata,p,prompt,cancellation,Actor.SYSTEM.id());
  }

  public void save(UUID request,UUID conversation,String user,String assistant,Object output,String format,
      String cacheKey,Map<String,Object> metadata,AppProperties p,String prompt,Cancellation cancellation,UUID owner) {
    save(request,conversation,user,assistant,output,format,cacheKey,metadata,p,prompt,cancellation,owner,()->{});
  }

  public void save(UUID request,UUID conversation,String user,String assistant,Object output,String format,
      String cacheKey,Map<String,Object> metadata,AppProperties p,String prompt,Cancellation cancellation,UUID owner,Runnable afterSave) {
    tx.executeWithoutResult(
        status -> {
          jdbc.execute("SET LOCAL statement_timeout = " + cancellation.remainingMillis());
          jdbc.update(
              "INSERT INTO model_versions(id,settings) VALUES (?,?::jsonb) ON CONFLICT DO NOTHING",
              p.identity(),
              json(
                  Map.of(
                      "contextSize",
                      p.getContextSize(),
                      "maxTokens",
                      p.getMaxTokens(),
                      "temperature",
                      0,
                      "seed",
                      42)));
          jdbc.update(
              "INSERT INTO prompt_versions(id,content) VALUES (?,?) ON CONFLICT DO NOTHING",
              p.getPromptVersion() + ":" + CacheKey.of(prompt),
              prompt);
          jdbc.update(
              "INSERT INTO conversations(id,title,owner_id) VALUES (?,?,?) ON CONFLICT (id) DO UPDATE SET"
                  + " updated_at=now() WHERE conversations.owner_id=excluded.owner_id",
              conversation,
              user.substring(0, Math.min(user.length(), 100)), owner);
          requireOwner(conversation,owner);
          // Use the same transaction for explicitly consented learning and the completed exchange.
          // Capture before serializing metadata so history retains the learning case identifier.
          afterSave.run();
          jdbc.update(
              "INSERT INTO messages(id,conversation_id,role,content) VALUES (?,?,'user',?)",
              UUID.randomUUID(),
              conversation,
              user);
          jdbc.update(
              "INSERT INTO messages(id,conversation_id,role,content,metadata) VALUES"
                  + " (?,?,'assistant',?,?::jsonb)",
              UUID.randomUUID(),
              conversation,
              assistant,
              json(metadata));
          cancellation.check();
          if (cacheKey != null)
            jdbc.update(
                "INSERT INTO response_cache(cache_key,output,output_format) VALUES (?,?::jsonb,?)"
                    + " ON CONFLICT(cache_key) DO UPDATE SET"
                    + " output=excluded.output,expires_at=now()+interval '24 hours'",
                cacheKey,
                json(output),
                format);
          jdbc.update(
              "INSERT INTO"
                  + " inference_runs(id,conversation_id,model_version,prompt_version,cache_hit,internet_used,duration_ms,metadata)"
                  + " VALUES (?,?,?,?,?,?,?,?::jsonb)",
              request,
              conversation,
              p.identity(),
              p.getPromptVersion() + ":" + CacheKey.of(prompt),
              metadata.get("cacheHit"),
              metadata.get("internetUsed"),
              metadata.get("durationMs"),
              json(metadata));
          cancellation.check();
        });
  }

  public String json(Object value) {
    try {
      return mapper.writeValueAsString(value);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private JsonNode parse(String value) {
    try {
      return mapper.readTree(value);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
