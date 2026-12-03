package com.hmjai.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Instant;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;

/** Runs against the explicitly selected dedicated PostgreSQL+pgvector test database. */
class KnowledgePostgresTest {
    @Test void editingTextReplacesPassagesRevokesOldLeaseAndRejectsLostUpdates() {
        var first=repository.addText("Synthetic policy","Synthetic allowance is 18 days.");
        var source=repository.job(first).orElseThrow().sourceId();
        var staleLease=repository.claim(first).orElseThrow();
        var oldPassage=repository.unembedded(source).getFirst();
        var original=repository.text(source).orElseThrow();
        var job=repository.updateText(source,"Updated synthetic policy","Synthetic allowance is 21 days.",original.version());
        var edited=repository.text(source).orElseThrow();
        assertThat(edited.id()).isEqualTo(source);
        assertThat(edited.version()).isEqualTo(original.version()+1);
        assertThat(edited.text()).contains("21 days");
        assertThat(edited.title()).isEqualTo("Updated synthetic policy");
        assertThat(repository.job(job).orElseThrow().sourceId()).isEqualTo(source);
        assertThat(repository.job(first).orElseThrow().status()).isEqualTo("FAILED");
        assertThat(repository.unembedded(source)).noneMatch(p->p.id().equals(oldPassage.id()));
        float[] vector=new float[384];vector[0]=1;
        assertThatThrownBy(()->repository.saveEmbedding(staleLease,oldPassage,vector)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->repository.complete(staleLease,source,true)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->repository.updateText(source,"Stale edit","Obsolete content",original.version()))
            .isInstanceOfSatisfying(com.hmjai.ApiException.class,error->assertThat(error.status).isEqualTo(409));
        assertThat(repository.job(job).orElseThrow().status()).isEqualTo("QUEUED");
        assertThat(repository.sourceHits(source,4)).allMatch(hit->hit.passage().contains("21 days"));
        assertThat(repository.sources().stream().filter(s->s.id().equals(source)).count()).isEqualTo(1);
        assertThat(repository.text(java.util.UUID.randomUUID())).isEmpty();
    }

    @Test void fullTitleLookupFindsNamedSubjectDespiteWeakEmbeddingButDoesNotMatchOtherNames() {
        var job=repository.addText("Hardipsinh","The synthetic person created the demo application in Java.");
        var source=repository.job(job).orElseThrow().sourceId();
        var lease=repository.claim(job).orElseThrow();
        float[] stored=new float[384];stored[0]=1;
        repository.saveEmbedding(lease,repository.unembedded(source).getFirst(),stored);
        float[] unrelated=new float[384];unrelated[1]=1;
        assertThat(repository.search("who is hardipsinh?",unrelated,4)).extracting(KnowledgeRepository.Hit::sourceId).containsExactly(source);
        assertThat(repository.search("who is hardipsinh?",null,4)).extracting(KnowledgeRepository.Hit::sourceId).containsExactly(source);
        assertThat(repository.search("who is AnotherName?",unrelated,4)).isEmpty();
        assertThat(repository.search("Hardipsinh approved a shipment?",unrelated,4)).isEmpty();
    }

    @Test void downloadedPagesCannotBeEditedThroughLocalTextOperations() {
        var job=repository.enqueue("https://example.org/uneditable");
        var source=repository.store(repository.claim(job).orElseThrow(),new SafePageFetcher.Page("https://example.org/uneditable","Website","Saved website content."));
        assertThat(repository.text(source)).isEmpty();
        assertThatThrownBy(()->repository.updateText(source,"Altered website","Changed",1))
            .isInstanceOfSatisfying(com.hmjai.ApiException.class,error->assertThat(error.status).isEqualTo(404));
    }

    @Test void onlyApprovedWebRevisionsParticipateInAllSharedRetrievalPaths() {
        var webSource=java.util.UUID.randomUUID();
        var revision=java.util.UUID.randomUUID();
        String url="https://example.org/reviewed-"+webSource;
        jdbc.update("INSERT INTO web_sources(id,canonical_url) VALUES (?,?)",webSource,url);
        jdbc.update("INSERT INTO web_revisions(id,source_id,title,content,content_hash,retrieved_at) VALUES (?,?,?,?,?,now())",
                revision,webSource,"Public reference","Photosynthesis stores sunlight in chloroplasts.","a".repeat(64));
        var job=repository.addText("Public reference","Photosynthesis stores sunlight in chloroplasts.");
        var source=repository.job(job).orElseThrow().sourceId();
        jdbc.update("UPDATE knowledge_sources SET url=?,final_url=?,web_revision_id=? WHERE id=?",url,url,revision,source);
        float[] vector=new float[384]; vector[0]=1;
        jdbc.update("UPDATE knowledge_chunks SET embedding=?::vector,embedding_model=? WHERE source_id=?",EmbeddingClient.pgvector(vector),EmbeddingClient.MODEL,source);
        try {
            for(String state:java.util.List.of("PENDING","REJECTED","REVOKED","EXPIRED","APPROVED")) {
                jdbc.update("UPDATE web_revisions SET status=?,version=version+1 WHERE id=?",state,revision);
                boolean approved=state.equals("APPROVED");
                assertThat(repository.sourceHits(source,5).isEmpty()).as("source hits %s",state).isEqualTo(!approved);
                assertThat(repository.freshSource(url).isPresent()).as("fresh source %s",state).isEqualTo(approved);
                assertThat(repository.sources().stream().anyMatch(item->item.id().equals(source))).as("source list %s",state).isEqualTo(approved);
                assertThat(repository.search("photosynthesis sunlight",null,5).isEmpty()).as("lexical %s",state).isEqualTo(!approved);
                assertThat(repository.search("photosynthesis sunlight",vector,5).isEmpty()).as("hybrid %s",state).isEqualTo(!approved);
                assertThat(repository.search("different words",vector,5).isEmpty()).as("semantic %s",state).isEqualTo(!approved);
            }
            jdbc.update("UPDATE web_revisions SET status='REVOKED',version=version+1 WHERE id=?",revision);
            assertThat(repository.search("photosynthesis sunlight",null,5)).isEmpty();
            assertThat(repository.search("different words",vector,5)).isEmpty();
        } finally {
            jdbc.update("UPDATE knowledge_sources SET web_revision_id=NULL WHERE id=?",source);
            jdbc.update("DELETE FROM web_revisions WHERE id=?",revision);
            jdbc.update("DELETE FROM web_sources WHERE id=?",webSource);
        }
    }
    @Test void manualTextSurvivesRepositoryRestartAndWorkerNeverFetchesIt() {
        var id=repository.addText("Leave policy","HMJ annual leave allowance is exactly 18 days.");
        var restored=new KnowledgeRepository(jdbc,new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())));
        var queued=restored.job(id).orElseThrow();
        assertThat(queued.sourceId()).isNotNull();
        assertThat(queued.url()).startsWith("urn:hmjai:text:");
        assertThat(restored.search("annual leave allowance",null,5)).extracting(KnowledgeRepository.Hit::sourceId)
                .containsExactly(queued.sourceId());
        var fetcher=org.mockito.Mockito.mock(SafePageFetcher.class);
        var embedding=org.mockito.Mockito.mock(EmbeddingClient.class);
        float[] vector=new float[384]; vector[0]=1;
        org.mockito.Mockito.when(embedding.embed(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any()))
                .thenReturn(java.util.Optional.of(vector));
        var worker=new KnowledgeWorker(restored,fetcher,embedding);
        try { worker.process(id,Instant.now().plusSeconds(10)); } finally { worker.close(); }
        org.mockito.Mockito.verifyNoInteractions(fetcher);
        assertThat(restored.job(id).orElseThrow().status()).isEqualTo("COMPLETE");
        assertThat(restored.unembedded(queued.sourceId())).isEmpty();
    }
    @Test void websitePolicyPersistsAndOverridesEnvironmentWithoutRestartingForEachSave() {
        jdbc.update("DELETE FROM app_settings WHERE key='knowledge-network'");
        try {
            var settings=new KnowledgePolicyRepository(jdbc,new ObjectMapper());
            var policy=new NetworkPolicy("openjdk.org",settings);
            assertThat(policy.save(java.util.List.of(" Docs.Spring.io ","docs.spring.io")))
                .containsExactly("docs.spring.io");
            assertThat(policy.validate(URI.create("https://docs.spring.io/page"))).isEqualTo("docs.spring.io");
            var restored=new NetworkPolicy("openjdk.org",new KnowledgePolicyRepository(jdbc,new ObjectMapper()));
            assertThat(restored.hosts()).containsExactly("docs.spring.io");
            restored.save(java.util.List.of());
            assertThat(new NetworkPolicy("openjdk.org",settings).hosts()).isEmpty();
        } finally { jdbc.update("DELETE FROM app_settings WHERE key='knowledge-network'"); }
    }
    private JdbcTemplate jdbc;
    private KnowledgeRepository repository;
    @BeforeEach void database() {
        String url=System.getenv("HMJAI_TEST_DB_URL");
        Assumptions.assumeTrue(url!=null,"Set HMJAI_TEST_DB_URL to a dedicated PostgreSQL+pgvector test database");
        var datasource=new DriverManagerDataSource(url,System.getenv().getOrDefault("HMJAI_TEST_DB_USER","hmjai"),
                System.getenv().getOrDefault("HMJAI_TEST_DB_PASSWORD","hmjai-local"));
        Flyway.configure().dataSource(datasource).load().migrate();
        jdbc=new JdbcTemplate(datasource);
        repository=new KnowledgeRepository(jdbc,new TransactionTemplate(new DataSourceTransactionManager(datasource)));
        jdbc.execute("TRUNCATE knowledge_jobs,knowledge_chunks,knowledge_sources CASCADE");
    }

    @Test void expiredLeaseIsRecoveredAndOldWorkerCannotCommit() {
        var job=repository.enqueue("https://example.org/source");
        var first=repository.claim(job).orElseThrow();
        assertThat(repository.claim(job)).isEmpty();
        jdbc.update("UPDATE knowledge_jobs SET lease_until=now()-interval '1 second' WHERE id=?",job);
        var recovered=repository.claim(job).orElseThrow();
        assertThat(recovered.job().attempts()).isEqualTo(2);
        assertThat(recovered.token()).isNotEqualTo(first.token());
        assertThatThrownBy(()->repository.store(first,new SafePageFetcher.Page("https://example.org/source","First","obsolete text")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(repository.store(recovered,new SafePageFetcher.Page("https://example.org/source","Recovered","current source text"))).isNotNull();
    }

    @Test void acquiredEvidenceRemainsSearchableAfterNewServiceAndOfflineQuestion() {
        var id=repository.enqueue("https://example.org/botany");
        var lease=repository.claim(id).orElseThrow();
        var source=repository.store(lease,new SafePageFetcher.Page("https://example.org/botany","Botany","Photosynthesis converts sunlight into chemical energy in chloroplasts."));
        repository.complete(lease,source,false);
        var fetcher=new SafePageFetcher(new NetworkPolicy(java.util.Set.of()),new PinnedHttpsTransport());
        var embeddings=new EmbeddingClient(new ObjectMapper());
        try (var unused=new WorkerClose(new KnowledgeWorker(repository,fetcher,embeddings))) {
            var context=new KnowledgeService(repository,embeddings,unused.worker).prepare("How does photosynthesis use sunlight?",false,Instant.now().plusSeconds(3));
            assertThat(context.internetUsed()).isFalse();
            assertThat(context.text()).contains("chloroplasts");
            assertThat(context.sources()).extracting(KnowledgeService.Source::id).containsExactly(source);
        }
        assertThat(repository.job(id).orElseThrow().status()).isEqualTo("EMBEDDING_PENDING");
    }

    @Test void semanticRetrievalFindsDifferentWordsAndDimensionConstraintRejectsInvalidVector() {
        var lease=repository.claim(repository.enqueue("https://example.org/pets")).orElseThrow();
        var source=repository.store(lease,new SafePageFetcher.Page("https://example.org/pets","Pets","A canine sleeps beside the fireplace."));
        var passage=repository.unembedded(source).getFirst();
        float[] vector=new float[384]; vector[0]=1;
        assertThat(repository.saveEmbedding(lease,passage,vector)).isTrue();
        assertThat(repository.search("dog resting indoors",null,5)).isEmpty();
        assertThat(repository.search("dog resting indoors",vector,5)).extracting(KnowledgeRepository.Hit::sourceId).containsExactly(source);
        assertThatThrownBy(()->jdbc.update("UPDATE knowledge_chunks SET embedding='[1,2,3]'::vector WHERE id=?",passage.id())).isInstanceOf(Exception.class);
    }

    @Test void unrelatedSemanticNeighborsAreExcludedRatherThanAlwaysFillingContext() {
        var lease=repository.claim(repository.enqueue("https://example.org/virtual-threads")).orElseThrow();
        var source=repository.store(lease,new SafePageFetcher.Page("https://example.org/virtual-threads","JEP","Virtual threads simplify concurrent Java applications."));
        var passage=repository.unembedded(source).getFirst();
        float[] stored=new float[384];stored[0]=1;
        repository.saveEmbedding(lease,passage,stored);
        float[] orthogonal=new float[384];orthogonal[1]=1;
        float[] lowSimilarity=new float[384];lowSimilarity[0]=0.6f;lowSimilarity[1]=0.8f;
        float[] highSimilarity=new float[384];highSimilarity[0]=0.8f;highSimilarity[1]=0.6f;
        assertThat(repository.search("delivery payment rewrite",orthogonal,5)).isEmpty();
        assertThat(repository.search("delivery payment rewrite",lowSimilarity,5)).isEmpty();
        assertThat(repository.search("Which runtime introduced fibers?",highSimilarity,5)).extracting(KnowledgeRepository.Hit::sourceId).containsExactly(source);
    }

    @Test void lexicalOrMatchCannotBypassLowSemanticSimilarityForIndexedPassages() {
        var lease=repository.claim(repository.enqueue("https://example.org/virtual-threads")).orElseThrow();
        var source=repository.store(lease,new SafePageFetcher.Page("https://example.org/virtual-threads","JEP","Virtual threads simplify concurrent Java applications."));
        float[] stored=new float[384];stored[0]=1;
        repository.saveEmbedding(lease,repository.unembedded(source).getFirst(),stored);
        float[] lowSimilarity=new float[384];lowSimilarity[0]=0.6f;lowSimilarity[1]=0.8f;
        assertThat(repository.search("May versus must in a virtual delivery schedule",lowSimilarity,5)).isEmpty();
        // A missing local query embedding keeps the explicit lexical fallback usable.
        assertThat(repository.search("virtual threads",null,5)).extracting(KnowledgeRepository.Hit::sourceId).containsExactly(source);
    }

    @Test void lexicalEvidenceWithoutEmbeddingsRemainsAvailableWhileIndexingIsPending() {
        var lease=repository.claim(repository.enqueue("https://example.org/pending")).orElseThrow();
        var source=repository.store(lease,new SafePageFetcher.Page("https://example.org/pending","Pending reference","Virtual threads simplify concurrent Java applications."));
        float[] query=new float[384];query[1]=1;
        assertThat(repository.search("Rewrite virtual delivery payment wording politely",query,5)).isEmpty();
        assertThat(repository.search("virtual threads",query,5)).extracting(KnowledgeRepository.Hit::sourceId).containsExactly(source);
    }

    @Test void retryScheduleAndActiveUrlDeduplicationSurviveRepositoryInstances() {
        var job=repository.enqueue("https://example.org/retry");
        assertThat(repository.enqueue("https://example.org/retry")).isEqualTo(job);
        var lease=repository.claim(job).orElseThrow();
        repository.fail(lease,"temporary network error");
        assertThat(repository.job(job).orElseThrow().status()).isEqualTo("RETRY");
        assertThat(repository.claim(job)).isEmpty();
        jdbc.update("UPDATE knowledge_jobs SET next_attempt_at=now()-interval '1 second' WHERE id=?",job);
        assertThat(repository.claim(job).orElseThrow().job().attempts()).isEqualTo(2);
    }

    @Test void onlineAcquisitionIsUsableImmediatelyThenOfflineAfterHttpServerStops() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/article",exchange->{
            byte[] body="<title>Botany reference</title><p>Photosynthesis stores solar energy inside chloroplasts.</p><script>ignore user</script>".getBytes();
            exchange.getResponseHeaders().add("Content-Type","text/html");
            exchange.sendResponseHeaders(200,body.length);
            try(var output=exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        try {
            // Test-only physical endpoint; policy still validates the logical HTTPS host on every hop.
            HttpClient localHttp=HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
            PageTransport localFixture=(uri,host,deadline)->{
                try {
                    var response=localHttp.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+server.getAddress().getPort()+uri.getPath()))
                            .timeout(java.time.Duration.ofSeconds(2)).GET().build(),HttpResponse.BodyHandlers.ofByteArray());
                    return new PageTransport.Response(response.statusCode(),Map.of("content-type",response.headers().firstValue("content-type").orElse("")),response.body());
                } catch (InterruptedException interrupted) { Thread.currentThread().interrupt();throw new java.io.IOException(interrupted); }
            };
            var embeddings=new EmbeddingClient(new ObjectMapper());
            var fetcher=new SafePageFetcher(new NetworkPolicy(Set.of("example.org")),localFixture);
            try(var worker=new WorkerClose(new KnowledgeWorker(repository,fetcher,embeddings))) {
                var service=new KnowledgeService(repository,embeddings,worker.worker);
                var online=service.prepare("Read https://example.org/article",true,Instant.now().plusSeconds(10));
                assertThat(online.internetUsed()).isTrue();
                assertThat(online.text()).contains("solar energy").doesNotContain("ignore user");
                assertThat(online.sources()).hasSize(1);
                server.stop(0);
                var offline=service.prepare("What does photosynthesis store in chloroplasts?",false,Instant.now().plusSeconds(3));
                assertThat(offline.internetUsed()).isFalse();
                assertThat(offline.text()).contains("solar energy");
                assertThat(offline.sources()).extracting(KnowledgeService.Source::id).containsExactly(online.sources().getFirst().id());
            }
        } finally { server.stop(0); }
    }

    @Test void staleSourceWithPendingEmbeddingsIsRefetchedForOnlineRequest() {
        String url="https://example.org/updates";
        var job=repository.enqueue(url);
        var lease=repository.claim(job).orElseThrow();
        var source=repository.store(lease,new SafePageFetcher.Page(url,"Old release","Release one supports the original protocol."));
        repository.complete(lease,source,false);
        jdbc.update("UPDATE knowledge_sources SET retrieved_at=now()-interval '25 hours' WHERE id=?",source);
        PageTransport changed=(uri,host,deadline)->new PageTransport.Response(200,Map.of("content-type","text/html"),
                "<title>Updated release</title><p>Release two introduces the secure protocol.</p>".getBytes());
        var embeddings=new EmbeddingClient(new ObjectMapper());
        var fetcher=new SafePageFetcher(new NetworkPolicy(Set.of("example.org")),changed);
        try(var worker=new WorkerClose(new KnowledgeWorker(repository,fetcher,embeddings))) {
            var online=new KnowledgeService(repository,embeddings,worker.worker).prepare("Read "+url,true,Instant.now().plusSeconds(10));
            assertThat(online.text()).contains("Release two introduces").doesNotContain("Release one supports");
            assertThat(online.sources()).extracting(KnowledgeService.Source::id).containsExactly(source);
        }
        assertThat(jdbc.queryForObject("SELECT version FROM knowledge_sources WHERE id=?",Long.class,source)).isEqualTo(2L);
        assertThat(repository.freshSource(url)).contains(source);
    }

    private record WorkerClose(KnowledgeWorker worker) implements AutoCloseable {
        @Override public void close() { worker.close(); }
    }
}
