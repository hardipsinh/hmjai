package com.hmjai;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

class PostgresStoreTest {
  @Test void historicalWebDependenciesAreOwnerScopedAndRevocationOnlyAmendsReturnedView() {
    var users=new com.hmjai.security.UserRepository(jdbc);
    var first=users.createGuest();var second=users.createGuest();
    UUID conversation=UUID.randomUUID(),revision=UUID.randomUUID();
    var metadata=Map.<String,Object>of("cacheHit",false,"internetUsed",true,"durationMs",1L,
        "evidenceStatus","APPROVED","webRevisionIds",java.util.List.of(revision),
        "sources",java.util.List.of(Map.of("id",revision,"revisionId",revision,"status","APPROVED","url","https://example.com/")));
    store.save(UUID.randomUUID(),conversation,"question","original answer","original answer","TEXT",null,
        metadata,new AppProperties(),"prompt",new Cancellation(),first.id());
    var repository=org.mockito.Mockito.mock(com.hmjai.knowledge.WebRepository.class);
    org.mockito.Mockito.when(repository.statusReferences(java.util.List.of(revision)))
      .thenReturn(java.util.List.of(new com.hmjai.knowledge.WebRepository.WebReference(revision,"REVOKED",3)));
    var current=new Store(jdbc,new ObjectMapper(),new DataSourceTransactionManager(jdbc.getDataSource()),repository);
    assertThat(current.historyWebRevisions(conversation,first.id())).containsExactly(revision);
    assertThat(current.historyWebRevisions(conversation,second.id())).isEmpty();
    var answer=current.messages(conversation,first.id()).getLast();
    assertThat(answer.get("content")).isEqualTo("original answer");
    var view=(com.fasterxml.jackson.databind.JsonNode)answer.get("metadata");
    assertThat(view.path("evidenceStatus").asText()).isEqualTo("REVOKED");
    assertThat(view.path("sources").get(0).path("status").asText()).isEqualTo("REVOKED");
    assertThat(jdbc.queryForObject("SELECT metadata->>'evidenceStatus' FROM messages WHERE conversation_id=? AND role='assistant'",String.class,conversation)).isEqualTo("APPROVED");
  }
  @Test void apiCallsPersistWithPagingFilteringAndInterruptedRequestRecovery() {
    jdbc.execute("TRUNCATE api_calls");
    var logs=new com.hmjai.audit.CallLogRepository(jdbc);
    var failure=UUID.randomUUID();
    logs.begin(failure,"POST","/v1/responses");
    logs.complete(failure,400,"FAILED",12,"{\"input\":1}","{\"code\":\"INVALID_INPUT\"}",false,false,"application/json");
    for(int i=0;i<51;i++) logs.begin(UUID.randomUUID(),"GET","/api/v1/conversations");
    var restarted=new com.hmjai.audit.CallLogRepository(jdbc);
    assertThat(restarted.detail(failure).orElseThrow().responseBody()).contains("INVALID_INPUT");
    var page=restarted.list("","",null);
    assertThat(page.items()).hasSize(50);
    assertThat(page.nextCursor()).isNotNull();
    var next=restarted.list("","",page.nextCursor());
    assertThat(next.items()).hasSize(2);
    assertThat(next.items()).doesNotContainAnyElementsOf(page.items());
    assertThat(restarted.list("responses","FAILED",null).items()).extracting(com.hmjai.audit.CallLogRepository.Call::id).containsExactly(failure);
    restarted.recoverInterrupted();
    assertThat(restarted.list("","RUNNING",null).items()).isEmpty();
    assertThat(restarted.list("","INTERRUPTED",null).items()).hasSize(50);
    jdbc.update("UPDATE api_calls SET started_at=now()-interval '8 days' WHERE id=?",failure);
    restarted.prune();
    assertThat(restarted.detail(failure)).isEmpty();
  }
  @Test
  void realHttpInferenceCachesAcrossServiceRestartAndInvalidatesChangedHistoryAndKnowledge()
      throws Exception {
    var server =
        com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
    var calls = new java.util.concurrent.atomic.AtomicInteger();
    server.createContext(
        "/v1/chat/completions",
        exchange -> {
          exchange.getRequestBody().readAllBytes();
          calls.incrementAndGet();
          String body =
              "data: {\"choices\":[{\"delta\":{\"content\":\"fixture answer\"}}]}\n\n"
                  + "data: [DONE]\n\n";
          exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
          exchange.sendResponseHeaders(200, 0);
          exchange.getResponseBody().write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
          exchange.close();
        });
    server.start();
    try {
      var mapper = new ObjectMapper().findAndRegisterModules();
      var properties = new AppProperties();
      properties.setModelFingerprint("fixture-artifact");
      properties.setLlamaUrl("http://127.0.0.1:" + server.getAddress().getPort());
      var knowledge = org.mockito.Mockito.mock(com.hmjai.knowledge.KnowledgeService.class);
      org.mockito.Mockito.when(
              knowledge.prepare(
                  org.mockito.ArgumentMatchers.anyString(),
                  org.mockito.ArgumentMatchers.anyBoolean(),
                  org.mockito.ArgumentMatchers.any()))
          .thenReturn(
              new com.hmjai.knowledge.KnowledgeService.Context(
                  "", java.util.List.of(), "v1", false));
      var client = new LlamaClient(mapper, properties);
      var guard = new SchemaGuard(mapper);
      var first = new AskService(store, client, guard, properties, knowledge);
      var request = new AskService.Request("Hello", null, "OFFLINE", null);
      var original = first.execute(first.create(request), ignored -> {});
      assertThat(original.output()).isEqualTo("fixture answer");
      assertThat(original.metadata()).containsEntry("cacheHit", false);
      var restarted = new AskService(store, client, guard, properties, knowledge);
      var cached = restarted.execute(restarted.create(request), ignored -> {});
      assertThat(cached.metadata()).containsEntry("cacheHit", true);
      assertThat(calls).hasValue(1);
      restarted.execute(
          restarted.create(new AskService.Request("Hello", original.conversationId(), null, null)),
          ignored -> {});
      assertThat(calls).hasValue(2);
      assertThat(store.history(original.conversationId())).hasSize(4);
      org.mockito.Mockito.when(
              knowledge.prepare(
                  org.mockito.ArgumentMatchers.anyString(),
                  org.mockito.ArgumentMatchers.anyBoolean(),
                  org.mockito.ArgumentMatchers.any()))
          .thenReturn(
              new com.hmjai.knowledge.KnowledgeService.Context(
                  "", java.util.List.of(), "v2", false));
      restarted.execute(restarted.create(request), ignored -> {});
      assertThat(calls).hasValue(3);
      properties.setModelFingerprint("new-artifact");
      restarted.execute(restarted.create(request), ignored -> {});
      assertThat(calls).hasValue(4);
      var cancelled = restarted.create(new AskService.Request("Cancel me", null, null, null));
      assertThatThrownBy(
              () -> restarted.execute(cancelled, token -> cancelled.cancellation().cancel()))
          .isInstanceOfSatisfying(
              ApiException.class, error -> assertThat(error.code).isEqualTo("CANCELLED"));
      assertThat(store.exists(cancelled.conversationId())).isFalse();
      assertThat(store.history(cancelled.conversationId())).isEmpty();
    } finally {
      server.stop(0);
    }
  }

  static PostgreSQLContainer<?> database;
  static String url, user, password;
  private Store store;
  private JdbcTemplate jdbc;

  @BeforeAll
  static void database() {
    url = System.getenv("HMJAI_TEST_DB_URL");
    user = System.getenv().getOrDefault("HMJAI_TEST_DB_USER", "hmjai");
    password = System.getenv().getOrDefault("HMJAI_TEST_DB_PASSWORD", "hmjai-local");
    if ("true".equals(System.getenv("HMJAI_TESTCONTAINERS"))) {
      database = new PostgreSQLContainer<>("postgres:17.6-alpine");
      database.start();
      url = database.getJdbcUrl();
      user = database.getUsername();
      password = database.getPassword();
    }
    Assumptions.assumeTrue(
        url != null,
        "Set HMJAI_TEST_DB_URL to a dedicated test database, or opt into"
            + " HMJAI_TESTCONTAINERS=true");
  }

  @AfterAll
  static void stop() {
    if (database != null) database.stop();
  }

  @BeforeEach
  void setup() {
    var source = new DriverManagerDataSource(url, user, password);
    Flyway.configure().dataSource(source).load().migrate();
    jdbc = new JdbcTemplate(source);
    store = new Store(jdbc, new ObjectMapper(), new DataSourceTransactionManager(source));
    jdbc.execute("TRUNCATE conversations,model_versions,prompt_versions,response_cache CASCADE");
  }

  @Test
  void guestHistoriesCannotBeReadByAnotherGuestOrListedAsLoginAccounts() {
    var users=new com.hmjai.security.UserRepository(jdbc);
    var first=users.createGuest();
    var second=users.createGuest();
    UUID conversation=UUID.randomUUID();
    try {
      store.save(UUID.randomUUID(),conversation,"guest question","guest answer","guest answer","TEXT",null,
          Map.<String,Object>of("cacheHit",false,"internetUsed",false,"durationMs",1L),
          new AppProperties(),"prompt",new Cancellation(),first.id());
      assertThat(store.conversations(first.id())).hasSize(1);
      assertThat(store.conversations(second.id())).isEmpty();
      assertThatThrownBy(()->store.messages(conversation,second.id())).isInstanceOf(ApiException.class);
      assertThat(users.find(first.username()).orElseThrow().passwordHash()).isNull();
      assertThat(users.users()).extracting(com.hmjai.security.Actor::id).doesNotContain(first.id(),second.id());
    } finally {
      store.delete(conversation,first.id());
      jdbc.update("DELETE FROM app_users WHERE id IN (?,?)",first.id(),second.id());
    }
  }

  @Test
  void conversationOwnershipIsEnforcedByPersistedQueriesAndWrites() {
    var users=new com.hmjai.security.UserRepository(jdbc);
    var first=users.create("owner-"+UUID.randomUUID(),"disabled-test-hash","USER");
    var second=users.create("other-"+UUID.randomUUID(),"disabled-test-hash","USER");
    UUID conversation=UUID.randomUUID();
    var metadata=Map.<String,Object>of("cacheHit",false,"internetUsed",false,"durationMs",1L);
    try {
      store.save(UUID.randomUUID(),conversation,"private question","private answer","private answer","TEXT",null,
          metadata,new AppProperties(),"prompt",new Cancellation(),first.id());
      assertThat(store.conversations(first.id())).extracting(row->row.get("id")).containsExactly(conversation);
      assertThat(store.conversations(second.id())).isEmpty();
      assertThat(store.exists(conversation,second.id())).isFalse();
      assertThat(store.history(conversation,second.id())).isEmpty();
      assertThatThrownBy(()->store.messages(conversation,second.id()))
          .isInstanceOfSatisfying(ApiException.class,error->assertThat(error.status).isEqualTo(404));
      store.delete(conversation,second.id());
      assertThat(store.messages(conversation,first.id())).hasSize(2);
      assertThatThrownBy(()->store.save(UUID.randomUUID(),conversation,"injected turn","injected answer","injected answer","TEXT",null,
          metadata,new AppProperties(),"prompt",new Cancellation(),second.id())).isInstanceOf(ApiException.class);
      assertThat(store.history(conversation,first.id())).hasSize(2);
      store.delete(conversation,first.id());
      assertThat(store.exists(conversation,first.id())).isFalse();
    } finally {
      store.delete(conversation,first.id());
      jdbc.update("DELETE FROM app_users WHERE id IN (?,?)",first.id(),second.id());
    }
  }

  @Test
  void completedExchangeAndCachePersistAcrossStoreInstances() {
    UUID conversation = UUID.randomUUID();
    var properties = new AppProperties();
    var metadata =
        Map.<String, Object>of("cacheHit", false, "internetUsed", false, "durationMs", 12L);
    store.save(
        UUID.randomUUID(),
        conversation,
        "hello",
        "world",
        "world",
        "TEXT",
        CacheKey.of("hello"),
        metadata,
        properties,
        "prompt",
        new Cancellation());
    assertThat(store.history(conversation)).hasSize(2);
    assertThat(store.cached(CacheKey.of("hello")).asText()).isEqualTo("world");
    assertThat(jdbc.queryForObject("SELECT count(*) FROM inference_runs", Integer.class))
        .isEqualTo(1);
    store.delete(conversation);
    assertThatThrownBy(() -> store.messages(conversation)).isInstanceOf(ApiException.class);
  }

  @Test
  void failedFinalTransactionLeavesNoPartialMessages() {
    UUID conversation = UUID.randomUUID();
    var invalidMetadata =
        Map.<String, Object>of(
            "cacheHit", false, "internetUsed", false, "durationMs", "not-a-number");
    assertThatThrownBy(
            () ->
                store.save(
                    UUID.randomUUID(),
                    conversation,
                    "user",
                    "assistant",
                    "assistant",
                    "TEXT",
                    CacheKey.of("bad"),
                    invalidMetadata,
                    new AppProperties(),
                    "prompt",
                    new Cancellation()))
        .isInstanceOf(Exception.class);
    assertThat(store.history(conversation)).isEmpty();
    assertThat(store.exists(conversation)).isFalse();
  }
}
