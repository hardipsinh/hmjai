package com.hmjai.knowledge;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;

@Repository
public class KnowledgeRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final double minSimilarity;
    public record Job(UUID id, String url, String status, int attempts, String error, UUID sourceId,
                      Instant createdAt, Instant updatedAt, Instant leaseUntil) { }
    public record Lease(Job job, UUID token) { }
    public record Passage(UUID id, String text) { }
    public record Hit(UUID sourceId, String url, String title, Instant retrievedAt, String hash, String passage, String embeddingStatus) { }
    private static final RowMapper<Job> JOB = (rs, row) -> new Job(rs.getObject("id", UUID.class), rs.getString("url"),
            rs.getString("status"), rs.getInt("attempts"), rs.getString("error"), rs.getObject("source_id", UUID.class),
            rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(), instant(rs, "lease_until"));
    private static final RowMapper<Hit> HIT = (rs, row) -> new Hit(rs.getObject("source_id", UUID.class), rs.getString("final_url"),
            rs.getString("title"), rs.getTimestamp("retrieved_at").toInstant(), rs.getString("content_hash"), rs.getString("passage"), rs.getString("embedding_status"));

    public KnowledgeRepository(JdbcTemplate jdbc, TransactionTemplate transaction) {
        this(jdbc,transaction,0.65);
    }

    /** 0.65 is an initial BGE calibration from a small local sample, not a universal relevance boundary. */
    @Autowired
    public KnowledgeRepository(JdbcTemplate jdbc,TransactionTemplate transaction,
                               @Value("${HMJAI_MIN_SIMILARITY:0.65}") double minSimilarity) {
        if(!Double.isFinite(minSimilarity) || minSimilarity<0 || minSimilarity>1)
            throw new IllegalArgumentException("HMJAI_MIN_SIMILARITY must be between 0 and 1");
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.minSimilarity=minSimilarity;
    }

    /** Persist local evidence and its durable embedding work atomically; workers never fetch this URI. */
    public UUID addText(String title, String text) {
        return transaction.execute(status -> {
            UUID source=UUID.randomUUID();
            UUID job=UUID.randomUUID();
            String reference="urn:hmjai:text:"+source;
            jdbc.update("""
                    INSERT INTO knowledge_sources(id,url,final_url,title,content,content_hash,retrieved_at)
                    VALUES (?,?,?,?,?,?,now())
                    """,source,reference,reference,title,text,hash(text));
            List<String> passages=chunk(text);
            for(int i=0;i<passages.size();i++) {
                jdbc.update("INSERT INTO knowledge_chunks(id,source_id,ordinal,passage) VALUES (?,?,?,?)",
                        UUID.randomUUID(),source,i,passages.get(i));
            }
            jdbc.update("INSERT INTO knowledge_jobs(id,url,source_id) VALUES (?,?,?)",job,reference,source);
            return job;
        });
    }

    public UUID enqueue(String url) {
        UUID proposed = UUID.randomUUID();
        // A partial unique index closes races across processes and concurrent requests.
        return jdbc.queryForObject("""
                INSERT INTO knowledge_jobs(id,url) VALUES (?,?)
                ON CONFLICT (url) WHERE status NOT IN ('COMPLETE','FAILED')
                DO UPDATE SET
                  status=CASE WHEN knowledge_jobs.source_id IS NOT NULL THEN 'QUEUED' ELSE knowledge_jobs.status END,
                  attempts=CASE WHEN knowledge_jobs.source_id IS NOT NULL THEN 0 ELSE knowledge_jobs.attempts END,
                  error=CASE WHEN knowledge_jobs.source_id IS NOT NULL THEN NULL ELSE knowledge_jobs.error END,
                  lease_token=CASE WHEN knowledge_jobs.source_id IS NOT NULL THEN NULL ELSE knowledge_jobs.lease_token END,
                  lease_until=CASE WHEN knowledge_jobs.source_id IS NOT NULL THEN NULL ELSE knowledge_jobs.lease_until END,
                  source_id=NULL,next_attempt_at=now(),updated_at=now()
                RETURNING id
                """, UUID.class, proposed, url);
    }

    public Optional<KnowledgeService.TextSource> text(UUID id) {
        return jdbc.query("""
                SELECT id,title,content,version,retrieved_at FROM knowledge_sources
                WHERE id=? AND url=? AND web_revision_id IS NULL
                """,(rs,row)->new KnowledgeService.TextSource(rs.getObject("id",UUID.class),rs.getString("title"),
                rs.getString("content"),rs.getLong("version"),rs.getTimestamp("retrieved_at").toInstant()),
                id,"urn:hmjai:text:"+id).stream().findFirst();
    }

    /** Revoke old indexing leases before replacing passages, then enqueue the new version atomically. */
    public UUID updateText(UUID id,String title,String text,long version) {
        return transaction.execute(status -> {
            var current=text(id).orElseThrow(()->new com.hmjai.ApiException("NOT_FOUND","Local text entry not found",404));
            if(current.version()!=version) throw textConflict();
            // Workers lock job then source; follow the same order to avoid lock inversion.
            jdbc.update("""
                    UPDATE knowledge_jobs SET status='FAILED',error='Superseded by edited text',
                    lease_token=NULL,lease_until=NULL,updated_at=now()
                    WHERE source_id=? AND status NOT IN ('COMPLETE','FAILED')
                    """,id);
            int changed=jdbc.update("""
                    UPDATE knowledge_sources SET title=?,content=?,content_hash=?,version=version+1,
                    retrieved_at=now(),embedding_status='PENDING',embedding_model=NULL,embedding_dimensions=NULL
                    WHERE id=? AND version=? AND url=? AND web_revision_id IS NULL
                    """,title,text,hash(text),id,version,"urn:hmjai:text:"+id);
            if(changed!=1) throw textConflict();
            jdbc.update("DELETE FROM knowledge_chunks WHERE source_id=?",id);
            var passages=chunk(text);
            for(int i=0;i<passages.size();i++) {
                jdbc.update("INSERT INTO knowledge_chunks(id,source_id,ordinal,passage) VALUES (?,?,?,?)",
                        UUID.randomUUID(),id,i,passages.get(i));
            }
            UUID job=UUID.randomUUID();
            jdbc.update("INSERT INTO knowledge_jobs(id,url,source_id) VALUES (?,?,?)",job,"urn:hmjai:text:"+id,id);
            return job;
        });
    }

    private static com.hmjai.ApiException textConflict() {
        return new com.hmjai.ApiException("SOURCE_CONFLICT","This text changed. Reload the entry before saving; your edits have not been applied.",409);
    }

    public Optional<Job> job(UUID id) {
        return jdbc.query("SELECT * FROM knowledge_jobs WHERE id=?", JOB, id).stream().findFirst();
    }

    public Optional<Lease> claim(UUID id) {
        return transaction.execute(status -> {
            String specific = id == null ? "" : " AND id=?";
            Object[] arguments = id == null ? new Object[]{} : new Object[]{id};
            List<Job> jobs = jdbc.query("""
                    SELECT * FROM knowledge_jobs
                    WHERE ((status IN ('QUEUED','RETRY','EMBEDDING_PENDING') AND next_attempt_at<=now())
                        OR (status='RUNNING' AND lease_until<now()))
                    """ + specific + " ORDER BY created_at FOR UPDATE SKIP LOCKED LIMIT 1", JOB, arguments);
            if (jobs.isEmpty()) return Optional.empty();
            Job job = jobs.getFirst();
            UUID token = UUID.randomUUID();
            jdbc.update("""
                    UPDATE knowledge_jobs SET status='RUNNING',attempts=attempts+1,lease_token=?,
                    lease_until=now()+interval '150 seconds',updated_at=now() WHERE id=?
                    """, token, job.id());
            return Optional.of(new Lease(new Job(job.id(),job.url(),"RUNNING",job.attempts()+1,job.error(),job.sourceId(),
                    job.createdAt(),Instant.now(),Instant.now().plusSeconds(150)), token));
        });
    }

    public UUID store(Lease lease, SafePageFetcher.Page page) {
        return transaction.execute(status -> {
            requireLease(lease);
            String hash = hash(page.text());
            List<Map<String, Object>> existing = jdbc.queryForList("SELECT id,content_hash FROM knowledge_sources WHERE url=? FOR UPDATE", lease.job().url());
            UUID id = existing.isEmpty() ? UUID.randomUUID() : (UUID) existing.getFirst().get("id");
            boolean changed = existing.isEmpty() || !hash.equals(existing.getFirst().get("content_hash"));
            if (existing.isEmpty()) {
                jdbc.update("""
                        INSERT INTO knowledge_sources(id,url,final_url,title,content,content_hash,retrieved_at)
                        VALUES (?,?,?,?,?,?,now())
                        """, id, lease.job().url(), page.url(), page.title(), page.text(), hash);
            } else {
                jdbc.update("""
                        UPDATE knowledge_sources SET final_url=?,title=?,content=?,content_hash=?,retrieved_at=now(),
                        version=version+?,embedding_status=CASE WHEN ? THEN 'PENDING' ELSE embedding_status END WHERE id=?
                        """, page.url(),page.title(),page.text(),hash,changed?1:0,changed,id);
            }
            if (changed) {
                jdbc.update("DELETE FROM knowledge_chunks WHERE source_id=?", id);
                List<String> chunks = chunk(page.text());
                for (int i = 0; i < chunks.size(); i++) {
                    jdbc.update("INSERT INTO knowledge_chunks(id,source_id,ordinal,passage) VALUES (?,?,?,?)", UUID.randomUUID(), id, i, chunks.get(i));
                }
            }
            jdbc.update("UPDATE knowledge_jobs SET source_id=?,updated_at=now() WHERE id=? AND lease_token=?", id,lease.job().id(),lease.token());
            return id;
        });
    }

    public List<Passage> unembedded(UUID source) {
        return jdbc.query("SELECT id,passage FROM knowledge_chunks WHERE source_id=? AND embedding IS NULL ORDER BY ordinal",
                (rs,row) -> new Passage(rs.getObject("id",UUID.class),rs.getString("passage")),source);
    }

    public boolean saveEmbedding(Lease lease, Passage passage, float[] embedding) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            requireLease(lease);
            return jdbc.update("""
                    UPDATE knowledge_chunks SET embedding=?::vector,embedding_model=?,embedding_dimensions=384
                    WHERE id=? AND source_id=(SELECT source_id FROM knowledge_jobs WHERE id=?)
                    """,EmbeddingClient.pgvector(embedding),EmbeddingClient.MODEL,passage.id(),lease.job().id()) == 1;
        }));
    }

    public void complete(Lease lease, UUID source, boolean embedded) {
        transaction.executeWithoutResult(status -> {
            requireLease(lease);
            jdbc.update("""
                    UPDATE knowledge_sources SET embedding_status=?,embedding_model=?,embedding_dimensions=? WHERE id=?
                    """,embedded?"READY":"PENDING",EmbeddingClient.MODEL,EmbeddingClient.DIMENSIONS,source);
            jdbc.update("""
                    UPDATE knowledge_jobs SET status=?,error=?,lease_token=NULL,lease_until=NULL,
                    next_attempt_at=now()+interval '60 seconds',updated_at=now() WHERE id=? AND lease_token=?
                    """,embedded?"COMPLETE":"EMBEDDING_PENDING",embedded?null:"Embedding indexing pending (runtime unavailable or time budget exhausted); lexical retrieval is available",lease.job().id(),lease.token());
        });
    }

    public void fail(Lease lease, String error) {
        String message = error == null ? "Source acquisition failed" : error.substring(0,Math.min(1_000,error.length()));
        // Failed fetches terminate after three attempts; saved sources remain searchable and embedding jobs retry.
        jdbc.update("""
                UPDATE knowledge_jobs SET status=CASE WHEN source_id IS NOT NULL THEN 'EMBEDDING_PENDING'
                WHEN attempts>=3 THEN 'FAILED' ELSE 'RETRY' END,error=?,lease_token=NULL,lease_until=NULL,
                next_attempt_at=now()+interval '60 seconds',updated_at=now()
                WHERE id=? AND lease_token=? AND lease_until>now()
                """,message,lease.job().id(),lease.token());
    }

    private void requireLease(Lease lease) {
        List<UUID> owned = jdbc.query("SELECT id FROM knowledge_jobs WHERE id=? AND lease_token=? AND status='RUNNING' AND lease_until>now() FOR UPDATE",
                (rs,row)->rs.getObject(1,UUID.class),lease.job().id(),lease.token());
        if (owned.isEmpty()) throw new IllegalStateException("Knowledge job lease expired or replaced");
    }

    public List<Hit> sourceHits(UUID source, int limit) {
        return jdbc.query("""
                SELECT s.id AS source_id,s.final_url,s.title,s.retrieved_at,s.content_hash,s.embedding_status,c.passage
                FROM knowledge_sources s JOIN knowledge_chunks c ON c.source_id=s.id WHERE s.id=?
                AND (s.web_revision_id IS NULL OR EXISTS (SELECT 1 FROM web_revisions w WHERE w.id=s.web_revision_id AND w.status='APPROVED'))
                ORDER BY c.ordinal LIMIT ?
                """,HIT,source,limit);
    }

    public Optional<UUID> freshSource(String url) {
        return jdbc.query("""
                SELECT s.id FROM knowledge_sources s WHERE s.url=? AND s.retrieved_at>now()-interval '24 hours'
                AND (s.web_revision_id IS NULL OR EXISTS (SELECT 1 FROM web_revisions w WHERE w.id=s.web_revision_id AND w.status='APPROVED'))
                """,
                (rs,row)->rs.getObject(1,UUID.class),url).stream().findFirst();
    }

    public List<KnowledgeService.Source> sources() {
        return jdbc.query("""
                SELECT s.id,s.final_url,s.title,s.retrieved_at FROM knowledge_sources s
                WHERE (s.web_revision_id IS NULL OR EXISTS (SELECT 1 FROM web_revisions w WHERE w.id=s.web_revision_id AND w.status='APPROVED'))
                ORDER BY s.retrieved_at DESC LIMIT 200
                """,
                (rs,row)->new KnowledgeService.Source(rs.getObject("id",UUID.class),rs.getString("final_url"),rs.getString("title"),rs.getTimestamp("retrieved_at").toInstant()));
    }

    public List<Hit> search(String text, float[] embedding, int limit) {
        if (embedding == null) return jdbc.query("""
                WITH query AS (
                  SELECT to_tsquery('english',string_agg(quote_literal(term),' | ')) AS q,
                    plainto_tsquery('english',?) AS title_query
                  FROM unnest(tsvector_to_array(to_tsvector('english',?))) AS terms(term)
                )
                SELECT s.id AS source_id,s.final_url,s.title,s.retrieved_at,s.content_hash,s.embedding_status,c.passage
                FROM knowledge_chunks c JOIN knowledge_sources s ON s.id=c.source_id CROSS JOIN query
                WHERE (c.search_vector @@ q OR to_tsvector('english',s.title) @@ title_query)
                AND (s.web_revision_id IS NULL OR EXISTS (SELECT 1 FROM web_revisions w WHERE w.id=s.web_revision_id AND w.status='APPROVED'))
                ORDER BY ts_rank_cd(c.search_vector,q) DESC,s.id,c.ordinal LIMIT ?
                """,HIT,text,text,limit);
        // Fuse relevant candidates only. A full title match supports named-entity questions
        // even when short-question embeddings are weak; partial overlap keeps its semantic gate.
        // Pending, unembedded passages require meaningful lexical coverage while indexing catches up.
        return jdbc.query("""
                WITH terms AS (
                  SELECT unnest(tsvector_to_array(to_tsvector('english',?))) AS term
                ), query AS (
                  SELECT to_tsquery('english',string_agg(quote_literal(term),' | ')) AS tsquery,
                    count(*) AS term_count,?::vector AS query_vector,?::double precision AS minimum_similarity
                  FROM terms
                ), lexical AS (
                  SELECT c.id,row_number() OVER (ORDER BY ts_rank_cd(c.search_vector,q.tsquery) DESC,c.id) AS rank
                  FROM knowledge_chunks c JOIN knowledge_sources s ON s.id=c.source_id CROSS JOIN query q WHERE c.search_vector @@ q.tsquery
                    AND (s.web_revision_id IS NULL OR EXISTS (SELECT 1 FROM web_revisions w WHERE w.id=s.web_revision_id AND w.status='APPROVED'))
                    AND ((c.embedding IS NOT NULL AND c.embedding_model=?
                      AND 1-(c.embedding <=> q.query_vector)>=q.minimum_similarity)
                    OR (c.embedding IS NULL AND (
                      SELECT count(*) FROM terms WHERE c.search_vector @@ to_tsquery('english',quote_literal(term))
                    )>=greatest(1,ceil(q.term_count*0.4))))
                  ORDER BY rank LIMIT 40
                ), semantic AS (
                  SELECT c.id,row_number() OVER (ORDER BY c.embedding <=> q.query_vector,c.id) AS rank
                  FROM knowledge_chunks c JOIN knowledge_sources s ON s.id=c.source_id CROSS JOIN query q
                  WHERE c.embedding IS NOT NULL AND c.embedding_model=?
                    AND (s.web_revision_id IS NULL OR EXISTS (SELECT 1 FROM web_revisions w WHERE w.id=s.web_revision_id AND w.status='APPROVED'))
                    AND 1-(c.embedding <=> q.query_vector)>=q.minimum_similarity
                  ORDER BY c.embedding <=> q.query_vector,c.id LIMIT 40
                ), titled AS (
                  SELECT c.id,row_number() OVER (ORDER BY s.retrieved_at DESC,s.id,c.ordinal) AS rank
                  FROM knowledge_chunks c JOIN knowledge_sources s ON s.id=c.source_id
                  WHERE to_tsvector('english',s.title) @@ plainto_tsquery('english',?)
                    AND (s.web_revision_id IS NULL OR EXISTS (SELECT 1 FROM web_revisions w WHERE w.id=s.web_revision_id AND w.status='APPROVED'))
                  ORDER BY rank LIMIT 40
                ), scores AS (
                  SELECT id,SUM(score) score FROM (
                    SELECT id,1.0/(60+rank) score FROM lexical UNION ALL SELECT id,1.0/(60+rank) score FROM semantic
                    UNION ALL SELECT id,2.0/(60+rank) score FROM titled
                  ) ranked GROUP BY id
                )
                SELECT s.id AS source_id,s.final_url,s.title,s.retrieved_at,s.content_hash,s.embedding_status,c.passage
                FROM scores r JOIN knowledge_chunks c ON c.id=r.id JOIN knowledge_sources s ON s.id=c.source_id
                WHERE (s.web_revision_id IS NULL OR EXISTS (SELECT 1 FROM web_revisions w WHERE w.id=s.web_revision_id AND w.status='APPROVED'))
                ORDER BY r.score DESC,c.id LIMIT ?
                """,HIT,text,EmbeddingClient.pgvector(embedding),minSimilarity,EmbeddingClient.MODEL,EmbeddingClient.MODEL,text,limit);
    }

    static List<String> chunk(String text) {
        List<String> chunks = new ArrayList<>();
        for (int start = 0; start < text.length();) {
            int end = Math.min(start+1_200,text.length());
            if (end < text.length()) {
                int boundary = text.lastIndexOf(' ',end);
                if (boundary > start+600) end=boundary;
            }
            String passage = text.substring(start,end).strip();
            if (!passage.isEmpty()) chunks.add(passage);
            if (end == text.length()) break;
            start = Math.max(start+1,end-160);
        }
        return chunks;
    }

    static String hash(String input) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static Instant instant(ResultSet rs,String column) throws SQLException {
        var timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
