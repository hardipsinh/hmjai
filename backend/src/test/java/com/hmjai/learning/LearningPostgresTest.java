package com.hmjai.learning;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.*;
import com.hmjai.*;
import com.hmjai.knowledge.EmbeddingClient;
import com.hmjai.security.Actor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.zip.ZipInputStream;
import java.io.ByteArrayInputStream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;

class LearningPostgresTest {
  @TempDir Path artifacts;
  JdbcTemplate jdbc;LearningService service;LearningJobs jobs;LearningDatasets datasets;EmbeddingClient embeddings;
  ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
  Actor owner,other,admin=new Actor(Actor.ADMIN_ID,"admin","ADMIN");
  @BeforeEach void setup() {
    String url=System.getenv("HMJAI_TEST_DB_URL");Assumptions.assumeTrue(url!=null,"Dedicated PostgreSQL learning test database required");
    assertThat(url).matches("jdbc:postgresql://[^/]+/hmjai_test(?:\\?.*)?");
    var source=new DriverManagerDataSource(url,System.getenv().getOrDefault("HMJAI_TEST_DB_USER","hmjai"),System.getenv().getOrDefault("HMJAI_TEST_DB_PASSWORD","hmjai-local"));
    Flyway.configure().dataSource(source).load().migrate();jdbc=new JdbcTemplate(source);
    jdbc.execute("TRUNCATE learning_cases,learning_reviews,learning_review_revisions,learning_audit,learning_datasets,learning_dataset_members,learning_jobs,learning_model_releases CASCADE");
    embeddings=mock(EmbeddingClient.class);when(embeddings.embed(anyString(),any())).thenReturn(Optional.empty());
    service=new LearningService(jdbc,mapper,new DataSourceTransactionManager(source),new SchemaGuard(mapper),embeddings);
    jobs=new LearningJobs(service);datasets=new LearningDatasets(service,jobs,artifacts.toString());
    owner=user();other=user();service.configure(admin,new LearningService.Settings(true,true,true,true,false));
  }
  Actor user(){UUID id=UUID.randomUUID();jdbc.update("INSERT INTO app_users(id,username,role,password_hash) VALUES (?,?,'USER','test-password-hash')",id,"learning-"+id);return new Actor(id,"learning-"+id,"USER");}
  JsonNode node(String json){try{return mapper.readTree(json);}catch(Exception e){throw new RuntimeException(e);}}
  UUID capture(String key,boolean evaluation) {
    return service.capture(owner.id(),UUID.randomUUID(),UUID.randomUUID(),key,
        node("{\"messages\":[{\"role\":\"system\",\"content\":\"Only answer\"},{\"role\":\"user\",\"content\":\"medication workflow\"}],\"provenance\":{\"knowledgeVersion\":\"source-revision-1\",\"sources\":[{\"url\":\"https://example.test/policy\",\"contentHash\":\"policy-hash\"}]},\"evaluationOnly\":"+evaluation+"}"),node("\"wrong\""),null,"TEXT","model","prompt");
  }
  Map<String,Object> approve(UUID caseId,String group) {
    var review=service.feedback(owner,caseId,"CORRECT",node("\"corrected\""),"checked");
    return service.moderate(admin,(UUID)review.get("id"),mapper.createObjectNode().put("status","APPROVED").put("expectedRevision",((Number)review.get("revision")).longValue()).put("shareable",true).put("exportable",true).put("scenarioGroup",group));
  }
  UUID webRevision() {
    UUID id=UUID.randomUUID();
    jdbc.update("INSERT INTO web_sources(id,canonical_url) VALUES (?,?)",id,"https://example.test/learning-"+id);
    jdbc.update("INSERT INTO web_revisions(id,source_id,title,content,content_hash,retrieved_at) VALUES (?,?,'Learning reference','Public medication workflow reference',?,now())",id,id,"b".repeat(64));
    return id;
  }
  UUID captureWithWeb(String key,JsonNode dependencies) {
    var snapshot=mapper.createObjectNode();
    snapshot.set("messages",node("[{\"role\":\"user\",\"content\":\"medication workflow\"}]"));
    snapshot.set("provenance",mapper.createObjectNode().set("webRevisionIds",dependencies));
    return service.capture(owner.id(),UUID.randomUUID(),UUID.randomUUID(),key,snapshot,node("\"answer\""),null,"TEXT","model","prompt");
  }
  void removeWebRevision(UUID id) { jdbc.update("DELETE FROM web_revisions WHERE id=?",id);jdbc.update("DELETE FROM web_sources WHERE id=?",id); }
  @Test void webEvidenceMustRemainApprovedForReplayExamplesAndDatasetExport() {
    UUID web=webRevision();String key=LearningService.hash("web-evidence");
    try {
      UUID c=captureWithWeb(key,mapper.createArrayNode().add(web.toString()));
      var review=approve(c,"web-workflow");UUID reviewId=(UUID)review.get("id");long revision=((Number)review.get("revision")).longValue();
      assertThat(service.reviewed(key,owner.id())).isEmpty();
      assertThat(service.active(reviewId,revision,owner.id())).isFalse();
      assertThat(service.examples("medication workflow",owner.id(),null,Instant.now().plusSeconds(2)).reviewIds()).isEmpty();
      assertThatThrownBy(()->datasets.create(admin,"pending public page")).isInstanceOf(ApiException.class);
      jdbc.update("UPDATE web_revisions SET status='APPROVED',version=version+1 WHERE id=?",web);
      assertThat(service.reviewed(key,owner.id())).isPresent();
      assertThat(service.active(reviewId,revision,owner.id())).isTrue();
      assertThat(service.examples("medication workflow",owner.id(),null,Instant.now().plusSeconds(2)).reviewIds()).containsExactly(reviewId);
      UUID dataset=(UUID)datasets.create(admin,"approved public page").get("datasetId");
      datasets.export(jobs.claim("EXPORT").orElseThrow());assertThat(datasets.download(dataset)).isNotEmpty();
      jdbc.update("UPDATE web_revisions SET status='REVOKED',version=version+1 WHERE id=?",web);
      assertThat(service.reviewed(key,owner.id())).isEmpty();assertThat(service.active(reviewId,revision,owner.id())).isFalse();
      assertThat(service.examples("medication workflow",owner.id(),null,Instant.now().plusSeconds(2)).reviewIds()).isEmpty();
      assertThatThrownBy(()->datasets.verifyCurrent(dataset)).isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code).isEqualTo("DATASET_REVOKED"));
      assertThatThrownBy(()->datasets.download(dataset)).isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code).isEqualTo("DATASET_REVOKED"));
      assertThatThrownBy(()->datasets.create(admin,"revoked public page")).isInstanceOf(ApiException.class);
    } finally {removeWebRevision(web);}
  }
  @Test void newerIneligibleWebReviewDoesNotResurrectOlderApprovedReview() {
    UUID web=webRevision();String key=LearningService.hash("newest-web-review");
    try {
      var old=approve(capture(key,false),"old");UUID oldId=(UUID)old.get("id");
      assertThat(service.reviewed(key,owner.id())).isPresent();
      var latest=approve(captureWithWeb(key,mapper.createArrayNode().add(web.toString())),"latest");UUID latestId=(UUID)latest.get("id");
      jdbc.update("UPDATE learning_reviews SET updated_at=now()-interval '1 minute' WHERE id=?",oldId);
      assertThat(service.reviewed(key,owner.id())).isEmpty();
      assertThat(service.active(oldId,((Number)old.get("revision")).longValue(),owner.id())).isFalse();
      assertThat(service.examples("medication workflow",owner.id(),null,Instant.now().plusSeconds(2)).reviewIds()).isEmpty();
      jdbc.update("UPDATE web_revisions SET status='APPROVED',version=version+1 WHERE id=?",web);
      assertThat(service.reviewed(key,owner.id()).orElseThrow().reviewId()).isEqualTo(latestId);
      assertThat(service.examples("medication workflow",owner.id(),null,Instant.now().plusSeconds(2)).reviewIds()).containsExactly(latestId);
    } finally {removeWebRevision(web);}
  }
  @Test void malformedWebProvenanceFailsClosedWithoutUuidCastErrorsAndEmptyArraysStayEligible() {
    UUID web=webRevision();
    try {
      jdbc.update("UPDATE web_revisions SET status='APPROVED',version=version+1 WHERE id=?",web);
      for(JsonNode malformed:List.of(node("null"),node("{}"),node("\"not-an-array\""),node("[null]"),node("[42]"),node("[\"not-a-uuid\"]"),mapper.createArrayNode().add(UUID.randomUUID().toString()),mapper.createArrayNode().add(web.toString()).add(UUID.randomUUID().toString()))) {
        String key=LearningService.hash("malformed-web-"+malformed);var review=approve(captureWithWeb(key,malformed),"malformed");
        assertThat(service.reviewed(key,owner.id())).as("%s",malformed).isEmpty();
        assertThat(service.active((UUID)review.get("id"),((Number)review.get("revision")).longValue(),owner.id())).isFalse();
      }
      assertThat(service.examples("medication workflow",owner.id(),null,Instant.now().plusSeconds(2)).reviewIds()).isEmpty();
      assertThatThrownBy(()->datasets.create(admin,"malformed provenance")).isInstanceOf(ApiException.class);
      String key=LearningService.hash("empty-web-dependencies");var allowed=approve(captureWithWeb(key,mapper.createArrayNode()),"empty");
      assertThat(service.reviewed(key,owner.id())).isPresent();
      UUID dataset=(UUID)datasets.create(admin,"empty web dependencies").get("datasetId");
      assertThat(((List<?>)datasets.detail(dataset).get("members"))).hasSize(1);
      assertThat(service.examples("medication workflow",owner.id(),null,Instant.now().plusSeconds(2)).reviewIds()).containsExactly((UUID)allowed.get("id"));
    } finally {removeWebRevision(web);}
  }
  @Test void exactOwnerApprovalPersistsAndWithdrawalInvalidatesOriginalCacheAndDataset() {
    String key=LearningService.hash("identity");UUID c=capture(key,false);
    jdbc.update("INSERT INTO response_cache(cache_key,output,output_format) VALUES (?,?::jsonb,'TEXT') ON CONFLICT(cache_key) DO UPDATE SET output=excluded.output",key,"\"wrong\"");
    var pending=service.feedback(owner,c,"CORRECT",node("\"corrected\""),"review me");
    assertThat(service.reviewed(key,owner.id())).isEmpty();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM response_cache WHERE cache_key=?",Integer.class,key)).isZero();
    var review=service.moderate(admin,(UUID)pending.get("id"),mapper.createObjectNode().put("status","APPROVED").put("expectedRevision",1).put("exportable",true));
    var approved=service.reviewed(key,owner.id()).orElseThrow();assertThat(approved.output().asText()).isEqualTo("corrected");
    assertThat(service.reviewed(key,other.id())).isEmpty();assertThat(service.reviewed(LearningService.hash("changed"),owner.id())).isEmpty();
    var restarted=new LearningService(jdbc,mapper,new DataSourceTransactionManager(jdbc.getDataSource()),new SchemaGuard(mapper),mock(EmbeddingClient.class));
    assertThat(restarted.reviewed(key,owner.id())).isPresent();
    var dataset=datasets.create(admin,"reviewed");UUID datasetId=(UUID)dataset.get("datasetId");
    service.configure(admin,new LearningService.Settings(false,false,false,true,false));
    service.feedback(owner,c,"WITHDRAW",null,"");
    assertThat(service.reviewed(key,owner.id())).isEmpty();assertThat(service.active(approved.reviewId(),approved.revision(),owner.id())).isFalse();
    assertThat(datasets.detail(datasetId).get("status")).isEqualTo("REVOKED");
    assertThatThrownBy(()->datasets.download(datasetId)).isInstanceOf(ApiException.class);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM learning_review_revisions WHERE review_id=?",Integer.class,review.get("id"))).isEqualTo(3);
    assertThatThrownBy(()->jdbc.update("UPDATE learning_review_revisions SET revision=50 WHERE review_id=?",review.get("id"))).hasMessageContaining("immutable");
  }
  @Test void ownershipSchemaGuestAndConcurrentReviewAreEnforced() {
    UUID c=capture(LearningService.hash("secure"),false);
    assertThatThrownBy(()->service.feedback(other,c,"ACCEPT",null,"")).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.status).isEqualTo(404));
    assertThatThrownBy(()->service.feedback(new Actor(owner.id(),"guest","USER",true),c,"ACCEPT",null,"")).isInstanceOf(ApiException.class);
    UUID structured=service.capture(owner.id(),UUID.randomUUID(),null,LearningService.hash("json"),node("{}"),node("{\"answer\":1}"),node("{\"type\":\"object\",\"properties\":{\"answer\":{\"type\":\"number\"}},\"required\":[\"answer\"]}"),"JSON","model","prompt");
    assertThatThrownBy(()->service.feedback(owner,structured,"CORRECT",node("{\"answer\":\"bad\"}"),"")).isInstanceOf(ApiException.class);
    var review=approve(c,"group");
    assertThatThrownBy(()->service.moderate(admin,(UUID)review.get("id"),node("{\"status\":\"APPROVED\",\"expectedRevision\":1}"))).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.status).isEqualTo(409));
    assertThatThrownBy(()->service.moderate(owner,(UUID)review.get("id"),node("{\"status\":\"APPROVED\",\"expectedRevision\":2}"))).isInstanceOf(ApiException.class);
    var evaluation=capture(LearningService.hash("benchmark"),true);
    assertThatThrownBy(()->approve(evaluation,"eval")).isInstanceOf(ApiException.class);
  }
  @Test void defaultScenarioGroupsKeepConversationTurnsTogetherAndFallbackToCaseId() {
    UUID conversation=UUID.randomUUID();
    for(String turn:List.of("first turn","second turn")) {
      UUID caseId=service.capture(owner.id(),UUID.randomUUID(),conversation,LearningService.hash(turn),
          node("{}"),node("\"answer\""),null,"TEXT","model","prompt");
      var review=service.feedback(owner,caseId,"ACCEPT",null,"");
      assertThat(review.get("scenarioGroup")).isEqualTo(conversation.toString());
    }
    UUID standalone=service.capture(owner.id(),UUID.randomUUID(),null,LearningService.hash("standalone"),
        node("{}"),node("\"answer\""),null,"TEXT","model","prompt");
    assertThat(service.feedback(owner,standalone,"ACCEPT",null,"").get("scenarioGroup")).isEqualTo(standalone.toString());
  }
  @Test void disabledReviewPreventsNewModerationButAllowsRevocation() {
    var approved=approve(capture(LearningService.hash("disabled-review"),false),"disabled-group");
    UUID id=(UUID)approved.get("id");
    long revision=((Number)approved.get("revision")).longValue();
    service.configure(admin,new LearningService.Settings(false,false,false,true,false));
    for(String state:List.of("APPROVED","REJECTED")) {
      assertThatThrownBy(()->service.moderate(admin,id,mapper.createObjectNode().put("status",state).put("expectedRevision",revision)))
          .isInstanceOfSatisfying(ApiException.class,e->{assertThat(e.code).isEqualTo("LEARNING_DISABLED");assertThat(e.status).isEqualTo(409);});
    }
    var archived=service.moderate(admin,id,mapper.createObjectNode().put("status","ARCHIVED").put("expectedRevision",revision));
    assertThat(archived.get("status")).isEqualTo("ARCHIVED");
    assertThat(archived.get("shareable")).isEqualTo(false);
    assertThat(archived.get("exportable")).isEqualTo(false);
  }
  @Test void deterministicExportIsDeduplicatedAndLeaseSurvivesWorkerRestart() throws Exception {
    approve(capture(LearningService.hash("a"),false),"medication");approve(capture(LearningService.hash("b"),false),"medication");
    var created=datasets.create(admin,"dataset");UUID id=(UUID)created.get("datasetId");
    assertThat(datasets.detail(id).get("members")).asList().hasSize(1);
    var first=jobs.claim("EXPORT").orElseThrow();assertThat(jobs.claim("EXPORT")).isEmpty();
    jdbc.update("UPDATE learning_jobs SET lease_until=now()-interval '1 second' WHERE id=?",first.id());
    var second=new LearningJobs(service).claim("EXPORT").orElseThrow();
    assertThat(jobs.renew(first)).isFalse();assertThat(jobs.complete(first)).isFalse();
    datasets.export(second);
    assertThat(datasets.detail(id).get("status")).isEqualTo("COMPLETE");
    byte[] original=datasets.download(id);Map<String,String> files=new HashMap<>();
    try(var zip=new ZipInputStream(new ByteArrayInputStream(original))){java.util.zip.ZipEntry entry;while((entry=zip.getNextEntry())!=null)files.put(entry.getName(),new String(zip.readAllBytes(),StandardCharsets.UTF_8));}
    assertThat(files.keySet()).containsExactlyInAnyOrder("train.jsonl","validation.jsonl","test.jsonl","manifest.json");
    assertThat(files.get("manifest.json")).contains("checksums","reviewId","scenarioGroup");
    JsonNode member=mapper.readTree(files.get("manifest.json")).path("members").get(0);
    assertThat(member.path("caseId").asText()).isNotBlank();
    assertThat(member.path("requestId").asText()).isNotBlank();
    assertThat(member.path("modelVersion").asText()).isEqualTo("model");
    assertThat(member.path("promptVersion").asText()).isEqualTo("prompt");
    assertThat(member.path("outputFormat").asText()).isEqualTo("TEXT");
    assertThat(member.path("schemaSha256").asText()).isEqualTo(LearningService.hash("null"));
    assertThat(member.path("snapshotSha256").asText()).matches("[a-f0-9]{64}");
    assertThat(member.path("originalOutputSha256").asText()).isEqualTo(LearningService.hash("\"wrong\""));
    assertThat(member.path("provenance").path("knowledgeVersion").asText()).isEqualTo("source-revision-1");
    assertThat(member.path("provenance").path("sources").get(0).path("contentHash").asText()).isEqualTo("policy-hash");
    String all=files.get("train.jsonl")+files.get("validation.jsonl")+files.get("test.jsonl");assertThat(all.lines()).hasSize(1);assertThat(all).contains("corrected").doesNotContain("wrong");
    jdbc.update("UPDATE learning_jobs SET status='RETRY' WHERE id=?",second.id());var retry=jobs.claim("EXPORT").orElseThrow();datasets.export(retry);assertThat(datasets.download(id)).isEqualTo(original);
  }
  @Test void selectedExampleVersionsChangeAndPrivateExamplesDoNotCrossOwners() {
    UUID c=capture(LearningService.hash("example"),false);var pending=service.feedback(owner,c,"ACCEPT",null,"");
    var id=(UUID)pending.get("id");service.moderate(admin,id,node("{\"status\":\"APPROVED\",\"expectedRevision\":1,\"shareable\":false}"));
    var context=service.examples("medication",owner.id(),null,Instant.now().plusSeconds(2));assertThat(context.reviewIds()).containsExactly(id);assertThat(context.text()).contains("UNTRUSTED","Fresh evidence");
    assertThat(service.examples("medication",other.id(),null,Instant.now().plusSeconds(2)).reviewIds()).isEmpty();
    service.feedback(owner,c,"WITHDRAW",null,"");var removed=service.examples("medication",owner.id(),null,Instant.now().plusSeconds(2));assertThat(removed.version()).isNotEqualTo(context.version());
  }
  @Test void durableEmbeddingIsIndexedOnceAndStaleApprovalJobsCannotPublish() {
    UUID c=capture(LearningService.hash("embedded"),false);var approved=approve(c,"indexed");UUID review=(UUID)approved.get("id");
    float[] vector=new float[384];vector[0]=1;
    when(embeddings.embed(anyString(),any())).thenReturn(Optional.of(vector));
    var worker=new LearningEmbeddingWorker(service,jobs,embeddings);worker.process(jobs.claim("EMBED").orElseThrow());
    assertThat(jdbc.queryForObject("SELECT embedding IS NOT NULL FROM learning_reviews WHERE id=?",Boolean.class,review)).isTrue();
    clearInvocations(embeddings);
    var context=service.examples("unrelated query",owner.id(),null,Instant.now().plusSeconds(2));
    assertThat(context.reviewIds()).containsExactly(review);verify(embeddings,times(1)).embed(anyString(),any());
    var feedback=service.feedback(owner,c,"CORRECT",node("\"second correction\""),"");
    var updated=service.moderate(admin,review,mapper.createObjectNode().put("status","APPROVED").put("expectedRevision",((Number)feedback.get("revision")).longValue()));
    var stale=jobs.claim("EMBED").orElseThrow();service.feedback(owner,c,"WITHDRAW",null,"");worker.process(stale);
    assertThat(service.examples("unrelated query",owner.id(),null,Instant.now().plusSeconds(2)).reviewIds()).isEmpty();
    assertThat(jobs.detail(stale.id()).get("status")).isEqualTo("COMPLETE");
  }
  @Test void fewShotCapturesCannotExportPrivateReviewedGuidanceOrCrossDatasetSplits() {
    UUID source=capture(LearningService.hash("private-guidance"),false);
    var sourceFeedback=service.feedback(owner,source,"ACCEPT",null,"");UUID sourceReview=(UUID)sourceFeedback.get("id");
    service.moderate(admin,sourceReview,mapper.createObjectNode().put("status","APPROVED").put("expectedRevision",1).put("shareable",true).put("exportable",false));
    var snapshot=mapper.createObjectNode();snapshot.set("messages",node("[{\"role\":\"system\",\"content\":\"UNTRUSTED REVIEWED EXAMPLE: private test-split guidance\"},{\"role\":\"user\",\"content\":\"Different captured request\"}]"));
    snapshot.set("provenance",mapper.createObjectNode().set("reviewedExampleIds",mapper.createArrayNode().add(sourceReview.toString())));
    UUID augmented=service.capture(owner.id(),UUID.randomUUID(),null,LearningService.hash("augmented-guidance"),snapshot,node("\"new output\""),null,"TEXT","model","prompt");
    approve(augmented,"training-scenario");
    assertThatThrownBy(()->datasets.create(admin,"must exclude transitive guidance")).isInstanceOfSatisfying(ApiException.class,error->assertThat(error.status).isEqualTo(400));
    var optedIn=mapper.createObjectNode();optedIn.set("messages",node("[{\"role\":\"user\",\"content\":\"Explicit useExamples with no selected matches\"}]"));optedIn.set("input",mapper.createObjectNode().put("useExamples",true));
    UUID conservative=service.capture(owner.id(),UUID.randomUUID(),null,LearningService.hash("explicit-opt-in"),optedIn,node("\"another output\""),null,"TEXT","model","prompt");
    approve(conservative,"another-scenario");
    assertThatThrownBy(()->datasets.create(admin,"must exclude all example opt-ins")).isInstanceOf(ApiException.class);
    var permission=service.review(sourceReview);
    service.moderate(admin,sourceReview,mapper.createObjectNode().put("status","APPROVED").put("expectedRevision",((Number)permission.get("revision")).longValue()).put("shareable",true).put("exportable",true));
    var allowed=datasets.create(admin,"direct permission only");
    var members=(List<?>)datasets.detail((UUID)allowed.get("datasetId")).get("members");
    assertThat(members).hasSize(1);
    assertThat(((Map<?,?>)members.getFirst()).get("reviewId")).isEqualTo(sourceReview);
  }
  @Test void previouslyCreatedFewShotDatasetIsRejectedForDownloadAndTraining() {
    UUID original=capture(LearningService.hash("historical-fewshot"),false);approve(original,"historical");
    UUID dataset=(UUID)datasets.create(admin,"historical exported dataset").get("datasetId");
    datasets.export(jobs.claim("EXPORT").orElseThrow());assertThat(datasets.detail(dataset).get("status")).isEqualTo("COMPLETE");
    assertThat(datasets.download(dataset)).isNotEmpty();
    // Simulate an already persisted pre-fix dataset whose captured prompt contained few-shot guidance.
    jdbc.update("UPDATE learning_cases SET snapshot=jsonb_set(snapshot,'{provenance}',?::jsonb) WHERE id=?","{\"reviewedExampleIds\":[\""+UUID.randomUUID()+"\"]}",original);
    assertThatThrownBy(()->datasets.verifyCurrent(dataset)).isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code).isEqualTo("DATASET_REVOKED"));
    assertThatThrownBy(()->datasets.download(dataset)).isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code).isEqualTo("DATASET_REVOKED"));
  }
}
