package com.hmjai.knowledge;

import com.hmjai.ApiException;
import com.hmjai.security.Actor;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/** Immutable public content, isolated acquisition origins and explicit administrator publication. */
@Repository
public class WebRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    public record WebRevision(UUID revisionId,UUID sourceId,String url,String title,Instant retrievedAt,
                              String contentHash,String status,String text,long version) { }
    public record WebReference(UUID revisionId,String status,long version) { }
    public record ReviewItem(UUID revisionId,long expectedVersion) { }
    public record ReviewResult(UUID revisionId,String outcome,String status,long version,String message) { }
    private static final String SELECT="SELECT r.*,s.canonical_url FROM web_revisions r JOIN web_sources s ON s.id=r.source_id ";
    private static final RowMapper<WebRevision> ROW=(rs,row)->new WebRevision(rs.getObject("id",UUID.class),
            rs.getObject("source_id",UUID.class),rs.getString("canonical_url"),rs.getString("title"),
            rs.getTimestamp("retrieved_at").toInstant(),rs.getString("content_hash"),rs.getString("status"),
            rs.getString("content"),rs.getLong("version"));
    public WebRepository(JdbcTemplate jdbc,TransactionTemplate transaction) { this.jdbc=jdbc;this.transaction=transaction; }

    public WebRevision saveCandidate(UUID owner,UUID conversation,String url,String title,String text) {
        return saveCandidate(owner,conversation,url,title,text,Instant.now());
    }
    public WebRevision saveCandidate(UUID owner,UUID conversation,String url,String title,String text,Instant retrievedAt) {
        Objects.requireNonNull(owner,"owner");Objects.requireNonNull(conversation,"conversation");Objects.requireNonNull(retrievedAt,"retrievedAt");
        if(text==null || text.isBlank() || text.getBytes(StandardCharsets.UTF_8).length>1_048_576)
            throw new IllegalArgumentException("Public page text must contain 1 to 1048576 bytes");
        String canonical=canonicalUrl(url);
        String caption=title==null || title.isBlank()?canonical:title.strip();
        caption=caption.substring(0,Math.min(500,caption.length()));
        final String finalTitle=caption;
        return transaction.execute(tx->{
            UUID source=jdbc.queryForObject("INSERT INTO web_sources(id,canonical_url) VALUES(?,?) ON CONFLICT(canonical_url) DO UPDATE SET canonical_url=EXCLUDED.canonical_url RETURNING id",UUID.class,UUID.randomUUID(),canonical);
            UUID revision=jdbc.queryForObject("""
                    INSERT INTO web_revisions(id,source_id,title,content,content_hash,retrieved_at)
                    VALUES(?,?,?,?,?,?) ON CONFLICT(source_id,content_hash) DO UPDATE SET content_hash=EXCLUDED.content_hash RETURNING id
                    """,UUID.class,UUID.randomUUID(),source,finalTitle,text,KnowledgeRepository.hash(text),Timestamp.from(retrievedAt));
            jdbc.update("INSERT INTO web_revision_origins(revision_id,owner_id,conversation_id) VALUES(?,?,?) ON CONFLICT DO NOTHING",revision,owner,conversation);
            return detail(revision).orElseThrow();
        });
    }
    public static String canonicalUrl(String value) {
        if(value==null || value.length()>2048) throw new IllegalArgumentException("Invalid public page URL");
        try {
            URI uri=URI.create(value).normalize();
            if(!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getRawUserInfo()!=null
                    || (uri.getPort()!=-1 && uri.getPort()!=443)) throw new IllegalArgumentException();
            String host=uri.getHost().toLowerCase(Locale.ROOT);
            String path=uri.getRawPath()==null || uri.getRawPath().isEmpty()?"/":uri.getRawPath();
            return URI.create("https://"+host+path+(uri.getRawQuery()==null?"":"?"+uri.getRawQuery())).toASCIIString();
        } catch(Exception invalid) { throw new IllegalArgumentException("Public page URL must use HTTPS and have no credentials",invalid); }
    }
    public List<WebRevision> list() {
        expirePending();
        // Avoid transferring up to 200 MiB merely to populate the administrative queue.
        return jdbc.query("""
                SELECT r.id,r.source_id,r.title,NULL::text AS content,r.content_hash,r.retrieved_at,r.status,r.version,s.canonical_url
                FROM web_revisions r JOIN web_sources s ON s.id=r.source_id
                ORDER BY r.retrieved_at DESC,r.id LIMIT 200
                """,ROW);
    }
    public Optional<WebRevision> detail(UUID revision) { return jdbc.query(SELECT+"WHERE r.id=?",ROW,revision).stream().findFirst(); }
    public List<WebRevision> contextCandidates(UUID owner,UUID conversation,String text,int limit) {
        expirePending();
        return jdbc.query(SELECT+"""
                CROSS JOIN websearch_to_tsquery('english',?) q
                WHERE r.search_vector @@ q AND (r.status='APPROVED' OR (r.status='PENDING' AND r.expires_at>now()
                 AND EXISTS(SELECT 1 FROM web_revision_origins o WHERE o.revision_id=r.id AND o.owner_id=? AND o.conversation_id=?)))
                ORDER BY ts_rank_cd(r.search_vector,q) DESC,r.retrieved_at DESC LIMIT ?
                """,ROW,text,owner,conversation,Math.clamp(limit,0,20));
    }
    public long epoch() { return jdbc.queryForObject("SELECT version FROM web_dependency_epoch WHERE id=1",Long.class); }
    private void lockEpoch(boolean write) {
        jdbc.queryForObject("SELECT version FROM web_dependency_epoch WHERE id=1 FOR "+(write?"UPDATE":"SHARE"),Long.class);
    }
    public List<ReviewResult> review(Actor actor,String action,List<ReviewItem> items) {
        requireAdmin(actor);
        if(action==null || !Set.of("APPROVE","REJECT","REVOKE").contains(action) || items==null || items.isEmpty() || items.size()>100
                || items.stream().anyMatch(item->item==null || item.revisionId()==null || item.expectedVersion()<1))
            throw new IllegalArgumentException("Supply a review action and 1 to 100 revision/version items");
        expirePending();
        // Individual transactions give each bulk item its own durable outcome.
        return items.stream().map(item->transaction.execute(tx->reviewOne(actor,action,item))).toList();
    }
    private ReviewResult reviewOne(Actor actor,String action,ReviewItem item) {
        lockEpoch(true);
        var revisions=jdbc.query(SELECT+"WHERE r.id=? FOR UPDATE OF r",ROW,item.revisionId());
        if(revisions.isEmpty()) return new ReviewResult(item.revisionId(),"NOT_FOUND",null,0,"Revision not found");
        WebRevision current=revisions.getFirst();
        String expected="REVOKE".equals(action)?"APPROVED":"PENDING";
        if(current.version()!=item.expectedVersion() || !expected.equals(current.status()))
            return new ReviewResult(current.revisionId(),"CONFLICT",current.status(),current.version(),"Revision version or review state changed; refresh before reviewing");
        String next=switch(action) { case "APPROVE"->"APPROVED";case "REJECT"->"REJECTED";default->"REVOKED"; };
        jdbc.update("UPDATE web_revisions SET status=?,version=version+1 WHERE id=?",next,current.revisionId());
        jdbc.update("INSERT INTO web_review_audit(revision_id,actor_id,action,previous_status,status,version) VALUES(?,?,?,?,?,?)",
                current.revisionId(),actor.id(),action,current.status(),next,current.version()+1);
        if(next.equals("APPROVED")) publish(current);
        else invalidate(current.revisionId());
        jdbc.update("UPDATE web_dependency_epoch SET version=version+1 WHERE id=1");
        return new ReviewResult(current.revisionId(),"APPLIED",next,current.version()+1,"Review saved");
    }
    private void publish(WebRevision revision) {
        UUID id=revision.revisionId();String local="urn:hmjai:web:"+id;
        jdbc.update("""
                INSERT INTO knowledge_sources(id,url,final_url,title,content,content_hash,retrieved_at,web_revision_id)
                VALUES(?,?,?,?,?,?,?,?)
                """,id,local,revision.url(),revision.title(),revision.text(),revision.contentHash(),Timestamp.from(revision.retrievedAt()),id);
        List<String> chunks=KnowledgeRepository.chunk(revision.text());
        for(int ordinal=0;ordinal<chunks.size();ordinal++) jdbc.update("INSERT INTO knowledge_chunks(id,source_id,ordinal,passage) VALUES(?,?,?,?)",UUID.randomUUID(),id,ordinal,chunks.get(ordinal));
        jdbc.update("INSERT INTO knowledge_jobs(id,url,source_id) VALUES(?,?,?)",UUID.randomUUID(),local,id);
    }
    private void invalidate(UUID revision) {
        jdbc.update("DELETE FROM response_cache WHERE cache_key IN (SELECT cache_key FROM web_answer_sources WHERE revision_id=?)",revision);
        // Keep source metadata and provenance, but remove passages and cancel indexing leases.
        jdbc.update("UPDATE knowledge_jobs SET status='FAILED',error='Public source approval withdrawn',lease_token=NULL,lease_until=NULL,updated_at=now() WHERE source_id IN (SELECT id FROM knowledge_sources WHERE web_revision_id=?)",revision);
        jdbc.update("DELETE FROM knowledge_chunks WHERE source_id IN (SELECT id FROM knowledge_sources WHERE web_revision_id=?)",revision);
        jdbc.update("UPDATE knowledge_sources SET embedding_status='REVOKED' WHERE web_revision_id=?",revision);
        jdbc.update("""
                UPDATE learning_datasets SET status='REVOKED',error='A public source approval changed; rebuild dataset'
                WHERE id IN (
                 SELECT m.dataset_id FROM learning_dataset_members m
                 JOIN learning_reviews r ON r.id=m.review_id JOIN learning_cases c ON c.id=r.case_id
                 WHERE coalesce(c.snapshot #> '{provenance,webRevisionIds}','[]'::jsonb) @> jsonb_build_array(?::text)
                ) AND status<>'REVOKED'
                """,revision.toString());
    }
    public int expirePending() {
        return transaction.execute(tx->{
            lockEpoch(true);
            List<UUID> expired=jdbc.query("UPDATE web_revisions SET status='EXPIRED',version=version+1 WHERE status='PENDING' AND expires_at<=now() RETURNING id",(rs,row)->rs.getObject(1,UUID.class));
            for(UUID id:expired) {
                invalidate(id);
                jdbc.update("INSERT INTO web_review_audit(revision_id,actor_id,action,previous_status,status,version) SELECT id,?,'EXPIRE','PENDING','EXPIRED',version FROM web_revisions WHERE id=?",Actor.SYSTEM.id(),id);
            }
            if(!expired.isEmpty()) jdbc.update("UPDATE web_dependency_epoch SET version=version+1 WHERE id=1");
            return expired.size();
        });
    }
    public void recordDependencies(UUID requestId,String cacheKey,List<UUID> revisions,UUID owner,UUID conversation) {
        if(revisions==null || revisions.isEmpty()) return;
        transaction.executeWithoutResult(tx->{
            lockEpoch(false);
            for(UUID revision:new TreeSet<>(revisions)) {
                if(!readable(revision,owner,conversation,true)) throw new ApiException("WEB_SOURCE_UNAVAILABLE","A public source changed review state; retry the request",409);
                jdbc.update("INSERT INTO web_answer_sources(request_id,cache_key,revision_id,owner_id,conversation_id) VALUES(?,?,?,?,?) ON CONFLICT(request_id,revision_id) DO NOTHING",requestId,cacheKey,revision,owner,conversation);
            }
        });
    }
    private boolean readable(UUID revision,UUID owner,UUID conversation,boolean lock) {
        return !jdbc.query("""
                SELECT r.id FROM web_revisions r WHERE r.id=? AND (r.status='APPROVED' OR
                 (r.status='PENDING' AND r.expires_at>now() AND EXISTS(SELECT 1 FROM web_revision_origins o
                  WHERE o.revision_id=r.id AND o.owner_id=? AND o.conversation_id=?)))
                """+(lock?" FOR SHARE OF r":""),(rs,row)->rs.getObject(1,UUID.class),revision,owner,conversation).isEmpty();
    }
    public boolean validForReuse(List<UUID> revisions,UUID owner,UUID conversation) {
        return revisions!=null && revisions.stream().allMatch(id->readable(id,owner,conversation,false));
    }
    public boolean approvedForLearning(List<UUID> revisions) {
        return revisions!=null && revisions.stream().allMatch(id->Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM web_revisions WHERE id=? AND status='APPROVED')",Boolean.class,id)));
    }
    public List<UUID> revisionIdsForSources(List<UUID> sourceIds) {
        if(sourceIds==null || sourceIds.isEmpty()) return List.of();
        return sourceIds.stream().flatMap(id->jdbc.query("SELECT web_revision_id FROM knowledge_sources WHERE id=? AND web_revision_id IS NOT NULL",(rs,row)->rs.getObject(1,UUID.class),id).stream()).distinct().toList();
    }
    public List<WebReference> statusReferences(List<UUID> revisions) {
        if(revisions==null) return List.of();
        return revisions.stream().distinct().map(id->jdbc.query("SELECT id,status,version FROM web_revisions WHERE id=?",(rs,row)->new WebReference(rs.getObject(1,UUID.class),rs.getString(2),rs.getLong(3)),id).stream().findFirst().orElse(new WebReference(id,"UNAVAILABLE",0))).toList();
    }
    static void requireAdmin(Actor actor) {
        if(actor==null || !"ADMIN".equals(actor.role())) throw new ApiException("FORBIDDEN","Administrator access required",403);
    }
}
