package com.hmjai.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmjai.ApiException;
import com.hmjai.security.Actor;
import java.util.*;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

/** Dedicated real PostgreSQL tests. Never falls back to the application database. */
class WebPostgresTest {
    private JdbcTemplate jdbc;
    private WebRepository repository;
    private final Actor admin=new Actor(Actor.ADMIN_ID,"admin","ADMIN");
    private final UUID owner=Actor.ADMIN_ID;
    private final UUID other=Actor.SYSTEM.id();
    private UUID conversation;
    @BeforeEach void database() {
        String url=System.getenv("HMJAI_TEST_DB_URL");
        Assumptions.assumeTrue(url!=null,"Set HMJAI_TEST_DB_URL to the dedicated hmjai_test database");
        if(!url.matches(".*[/]hmjai_test(?:[?].*)?")) throw new IllegalStateException("Web tests require hmjai_test");
        var datasource=new DriverManagerDataSource(url,System.getenv().getOrDefault("HMJAI_TEST_DB_USER","hmjai"),System.getenv().getOrDefault("HMJAI_TEST_DB_PASSWORD","hmjai-local"));
        Flyway.configure().dataSource(datasource).load().migrate();
        jdbc=new JdbcTemplate(datasource);
        jdbc.execute("TRUNCATE web_sources,response_cache CASCADE");
        repository=new WebRepository(jdbc,new TransactionTemplate(new DataSourceTransactionManager(datasource)));
        conversation=UUID.randomUUID();
    }
    private WebRepository.WebRevision candidate() {
        return repository.saveCandidate(owner,conversation,"https://example.org/annual","Annual report","Annual revenue increased by exactly twelve percent.");
    }
    private WebRepository.ReviewResult review(String action,WebRepository.WebRevision revision,long version) {
        return repository.review(admin,action,List.of(new WebRepository.ReviewItem(revision.revisionId(),version))).getFirst();
    }
    @Test void pendingIsIsolatedAndSamePublicContentDeduplicatesWithoutSharingOrigins() {
        var pending=candidate();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM knowledge_sources",Integer.class)).isZero();
        assertThat(repository.validForReuse(List.of(pending.revisionId()),owner,conversation)).isTrue();
        assertThat(repository.validForReuse(List.of(pending.revisionId()),other,conversation)).isFalse();
        assertThat(repository.validForReuse(List.of(pending.revisionId()),owner,UUID.randomUUID())).isFalse();
        assertThat(repository.approvedForLearning(List.of(pending.revisionId()))).isFalse();
        assertThat(repository.contextCandidates(other,conversation,"Annual revenue",5)).isEmpty();
        UUID otherConversation=UUID.randomUUID();
        var same=repository.saveCandidate(other,otherConversation,pending.url(),"Another title",pending.text());
        assertThat(same.revisionId()).isEqualTo(pending.revisionId());
        assertThat(same.title()).isEqualTo(pending.title());
        assertThat(repository.validForReuse(List.of(pending.revisionId()),other,otherConversation)).isTrue();
        assertThatThrownBy(()->repository.recordDependencies(UUID.randomUUID(),null,List.of(pending.revisionId()),other,conversation)).isInstanceOf(ApiException.class);
    }
    @Test void administratorApprovalPublishesDurableChunksAndConflictsDoNotReapproveRevokedEvidence() {
        var revision=candidate();long epoch=repository.epoch();
        assertThatThrownBy(()->repository.review(new Actor(other,"user","USER"),"APPROVE",List.of(new WebRepository.ReviewItem(revision.revisionId(),1)))).isInstanceOf(ApiException.class);
        assertThat(review("APPROVE",revision,9).outcome()).isEqualTo("CONFLICT");
        assertThat(review("APPROVE",revision,1).outcome()).isEqualTo("APPLIED");
        assertThat(repository.epoch()).isGreaterThan(epoch);
        assertThat(repository.approvedForLearning(List.of(revision.revisionId()))).isTrue();
        assertThat(repository.validForReuse(List.of(revision.revisionId()),other,UUID.randomUUID())).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM knowledge_chunks WHERE source_id=?",Integer.class,revision.revisionId())).isPositive();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM knowledge_jobs WHERE source_id=?",Integer.class,revision.revisionId())).isEqualTo(1);
        assertThat(repository.revisionIdsForSources(List.of(revision.revisionId()))).containsExactly(revision.revisionId());
        assertThat(review("REVOKE",revision,2).status()).isEqualTo("REVOKED");
        assertThat(review("APPROVE",revision,3).outcome()).isEqualTo("CONFLICT");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM knowledge_chunks WHERE source_id=?",Integer.class,revision.revisionId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM web_review_audit WHERE revision_id=?",Integer.class,revision.revisionId())).isEqualTo(2);
    }
    @Test void revocationInvalidatesDependentCacheAndBlocksFutureDependencyCommits() {
        var revision=candidate();review("APPROVE",revision,1);
        UUID dependent=datasetFixture(revision.revisionId());
        UUID unrelated=datasetFixture(UUID.randomUUID());
        String key="a".repeat(64);
        repository.recordDependencies(UUID.randomUUID(),key,List.of(revision.revisionId()),owner,conversation);
        jdbc.update("INSERT INTO response_cache(cache_key,output,output_format) VALUES(?, '{}'::jsonb,'TEXT')",key);
        review("REVOKE",revision,2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM response_cache WHERE cache_key=?",Integer.class,key)).isZero();
        assertThat(repository.validForReuse(List.of(revision.revisionId()),owner,conversation)).isFalse();
        assertThat(repository.approvedForLearning(List.of(revision.revisionId()))).isFalse();
        assertThat(jdbc.queryForObject("SELECT status FROM learning_datasets WHERE id=?",String.class,dependent)).isEqualTo("REVOKED");
        assertThat(jdbc.queryForObject("SELECT status FROM learning_datasets WHERE id=?",String.class,unrelated)).isEqualTo("COMPLETE");
        assertThatThrownBy(()->repository.recordDependencies(UUID.randomUUID(),key,List.of(revision.revisionId()),owner,conversation)).isInstanceOf(ApiException.class);
    }
    private UUID datasetFixture(UUID revision) {
        UUID capture=UUID.randomUUID(), review=UUID.randomUUID(), dataset=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO learning_cases(id,owner_id,request_id,conversation_id,cache_key,snapshot,output,output_format,model_version,prompt_version)
                VALUES(?,?,?,?,?,jsonb_build_object('provenance',jsonb_build_object('webRevisionIds',jsonb_build_array(?::text))),'{}','TEXT','test-model','test-prompt')
                """,capture,owner,UUID.randomUUID(),conversation,"d".repeat(64),revision.toString());
        jdbc.update("INSERT INTO learning_reviews(id,case_id,owner_id,kind,status,output,scenario_group,exportable) VALUES(?,?,?,'ACCEPT','APPROVED','{}','test',true)",review,capture,owner);
        jdbc.update("INSERT INTO learning_review_revisions(review_id,revision,actor_id,payload) VALUES(?,1,?,'{}')",review,owner);
        jdbc.update("INSERT INTO learning_datasets(id,name,status,created_by) VALUES(?,'web revocation fixture','COMPLETE',?)",dataset,owner);
        jdbc.update("INSERT INTO learning_dataset_members(dataset_id,review_id,revision,scenario_group,split,content_hash,example) VALUES(?,?,1,'test','train',?,'{}')",dataset,review,"e".repeat(64));
        return dataset;
    }
    @Test void pendingExpiryDoesNotAlterImmutableContentAndRetiresCachedAnswers() {
        var revision=candidate();String key="b".repeat(64);
        repository.recordDependencies(UUID.randomUUID(),key,List.of(revision.revisionId()),owner,conversation);
        jdbc.update("INSERT INTO response_cache(cache_key,output,output_format) VALUES(?, '{}'::jsonb,'TEXT')",key);
        jdbc.update("UPDATE web_revisions SET expires_at=now()-interval '1 second' WHERE id=?",revision.revisionId());
        assertThat(repository.validForReuse(List.of(revision.revisionId()),owner,conversation)).isFalse();
        assertThat(repository.expirePending()).isEqualTo(1);
        assertThat(repository.detail(revision.revisionId()).orElseThrow().status()).isEqualTo("EXPIRED");
        assertThat(repository.detail(revision.revisionId()).orElseThrow().text()).isEqualTo(revision.text());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM response_cache WHERE cache_key=?",Integer.class,key)).isZero();
        assertThatThrownBy(()->jdbc.update("UPDATE web_revisions SET content='tamper' WHERE id=?",revision.revisionId())).isInstanceOf(Exception.class);
        assertThat(review("APPROVE",revision,2).outcome()).isEqualTo("CONFLICT");
    }
    @Test void concurrentRevocationWaitsForAnswerTransactionThenDeletesItsCommittedCache() throws Exception {
        var revision=candidate();review("APPROVE",revision,1);
        String key="f".repeat(64);
        var recorded=new CountDownLatch(1);var release=new CountDownLatch(1);
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var answer=executor.submit(()->new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).execute(tx->{
                repository.recordDependencies(UUID.randomUUID(),key,List.of(revision.revisionId()),owner,conversation);
                jdbc.update("INSERT INTO response_cache(cache_key,output,output_format) VALUES(?, '{}'::jsonb,'TEXT')",key);
                recorded.countDown();
                try { if(!release.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("Test release timed out"); }
                catch(InterruptedException interrupted) { Thread.currentThread().interrupt();throw new IllegalStateException(interrupted); }
                return true;
            }));
            try {
                assertThat(recorded.await(5,TimeUnit.SECONDS)).isTrue();
                var revoke=executor.submit(()->review("REVOKE",revision,2));
                assertThatThrownBy(()->revoke.get(200,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                release.countDown();
                assertThat(answer.get(5,TimeUnit.SECONDS)).isTrue();
                assertThat(revoke.get(5,TimeUnit.SECONDS).status()).isEqualTo("REVOKED");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM response_cache WHERE cache_key=?",Integer.class,key)).isZero();
            } finally { release.countDown(); }
        }
    }
    @Test void bulkReturnsIndependentVersionConflictsAndSettingsSurviveRestart() {
        var first=candidate();var second=repository.saveCandidate(owner,conversation,"https://example.org/second","Second","A separate reference page.");
        var outcomes=repository.review(admin,"REJECT",List.of(new WebRepository.ReviewItem(first.revisionId(),1),new WebRepository.ReviewItem(second.revisionId(),8),new WebRepository.ReviewItem(UUID.randomUUID(),1)));
        assertThat(outcomes).extracting(WebRepository.ReviewResult::outcome).containsExactly("APPLIED","CONFLICT","NOT_FOUND");
        jdbc.update("DELETE FROM app_settings WHERE key='public-web'");
        try {
            var settings=new WebSettings(jdbc,new ObjectMapper());
            assertThat(settings.get().enabled()).isFalse();
            var saved=settings.save(new WebSettings.Config(true,true,List.of("BING","DUCKDUCKGO"),List.of("EXAMPLE.ORG"),2,10,600,20,60));
            assertThat(new WebSettings(jdbc,new ObjectMapper()).get()).isEqualTo(saved);
            assertThat(saved.blockedDomains()).containsExactly("example.org");
        } finally { jdbc.update("DELETE FROM app_settings WHERE key='public-web'"); }
    }
    @Test void canonicalIdentityPreservesEscapedPathAndRejectsNonHttpsCredentials() {
        assertThat(WebRepository.canonicalUrl("https://EXAMPLE.org:443/a%2Fb?q=x%26y#fragment")).isEqualTo("https://example.org/a%2Fb?q=x%26y");
        assertThatThrownBy(()->WebRepository.canonicalUrl("http://example.org/")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->WebRepository.canonicalUrl("https://user@example.org/")).isInstanceOf(IllegalArgumentException.class);
    }
}
