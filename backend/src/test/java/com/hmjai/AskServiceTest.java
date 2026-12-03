package com.hmjai;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmjai.knowledge.KnowledgeService;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AskServiceTest {
  @Test void plainOfflineQuestionUsesEvidenceAndEditedKnowledgeChangesCacheIdentity() {
    UUID id=UUID.randomUUID();
    var source=new KnowledgeService.Source(id,"urn:hmjai:text:"+id,"Hardipsinh",java.time.Instant.now());
    when(knowledge.prepare(eq("who is hardipsinh?"),eq(false),any())).thenReturn(
        new KnowledgeService.Context("Saved facts: synthetic person maintains the demo.",List.of(source),"original-version",false),
        new KnowledgeService.Context("Saved facts: synthetic person maintains the updated demo.",List.of(source),"edited-version",false));
    when(llama.complete(anyList(),any(),any(),any())).thenReturn("According to saved knowledge, the person maintains the demo.");
    var first=service.execute(service.create(new AskService.Request("who is hardipsinh?",null,"OFFLINE",null)),ignored->{});
    service.execute(service.create(new AskService.Request("who is hardipsinh?",null,"OFFLINE",null)),ignored->{});
    assertThat(first.metadata().get("knowledgeEnabled")).isEqualTo(true);
    assertThat(first.metadata().get("internetUsed")).isEqualTo(false);
    assertThat(first.metadata().get("sources")).isEqualTo(List.of(source));
    var messages=org.mockito.ArgumentCaptor.forClass(List.class);
    verify(llama,times(2)).complete(messages.capture(),any(),any(),any());
    assertThat(messages.getAllValues().getFirst().getFirst().toString()).contains("synthetic person maintains the demo");
    var keys=org.mockito.ArgumentCaptor.forClass(String.class);
    verify(store,times(2)).cached(keys.capture());
    assertThat(keys.getAllValues().getFirst()).isNotEqualTo(keys.getAllValues().getLast());
  }

  @Test void conversationContinuationRejectsAnotherOwnerBeforeAdmission() {
    UUID conversation=UUID.randomUUID(), owner=UUID.randomUUID();
    when(store.exists(conversation,owner)).thenReturn(false);
    assertThatThrownBy(()->service.create(new AskService.Request("Continue",conversation,null,null),owner))
        .isInstanceOfSatisfying(ApiException.class,error->assertThat(error.status).isEqualTo(404));
    verifyNoInteractions(llama);
  }

  @Test void cancellationCannotTargetAnotherUsersJob() {
    UUID owner=UUID.randomUUID();
    var job=service.create(new AskService.Request("Hello",null,null,null),owner);
    assertThat(service.cancel(job.requestId(),UUID.randomUUID())).isFalse();
    assertThat(service.cancel(job.requestId(),owner)).isTrue();
    service.discard(job);
  }

  @Test void immutableJobOwnerScopesHistoryCacheAndSaveAcrossAsyncExecution() throws Exception {
    UUID first=UUID.randomUUID(), second=UUID.randomUUID();
    when(llama.complete(anyList(),any(),any(),any())).thenReturn("Answer");
    var firstJob=service.create(new AskService.Request("Hello",null,null,null),first);
    var secondJob=service.create(new AskService.Request("Hello",null,null,null),second);
    try(var worker=Executors.newVirtualThreadPerTaskExecutor()) {
      worker.submit(()->service.execute(firstJob,ignored->{})).get(3,TimeUnit.SECONDS);
      worker.submit(()->service.execute(secondJob,ignored->{})).get(3,TimeUnit.SECONDS);
    }
    verify(store).history(firstJob.conversationId(),first);
    verify(store).history(secondJob.conversationId(),second);
    var keys=org.mockito.ArgumentCaptor.forClass(String.class);
    verify(store,times(2)).cached(keys.capture());
    assertThat(keys.getAllValues().getFirst()).isNotEqualTo(keys.getAllValues().getLast());
    verify(store).save(eq(firstJob.requestId()),eq(firstJob.conversationId()),anyString(),anyString(),any(),anyString(),anyString(),anyMap(),any(),anyString(),any(),eq(first));
    verify(store).save(eq(secondJob.requestId()),eq(secondJob.conversationId()),anyString(),anyString(),any(),anyString(),anyString(),anyMap(),any(),anyString(),any(),eq(second));
  }

  @Test
  void queuedLargeRequestCanBeCancelledWhileAnotherGenerationOwnsNativeModel() throws Exception {
    var generating = new CountDownLatch(1);
    var releaseGeneration = new CountDownLatch(1);
    var tokenizing = new CountDownLatch(1);
    var nativeModel = new Object();
    when(llama.complete(anyList(), any(), any(), any()))
        .thenAnswer(call -> {
          synchronized (nativeModel) {
            generating.countDown();
            if (!releaseGeneration.await(5, TimeUnit.SECONDS))
              throw new AssertionError("Generation was not released");
            return "Completed";
          }
        });
    when(llama.promptTokens(anyList(), any()))
        .thenAnswer(call -> {
          tokenizing.countDown();
          synchronized (nativeModel) {
            return OptionalInt.of(1000);
          }
        });
    var first = service.create(new AskService.Request("Short request", null, null, null));
    AskService.Job second;
    do {
      second = service.create(new AskService.Request("x".repeat(4000), null, null, null));
      if (Math.floorMod(first.conversationId().hashCode(), 256)
          != Math.floorMod(second.conversationId().hashCode(), 256)) break;
      service.discard(second);
    } while (true);
    var queued = second;
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var activeResult = workers.submit(() -> service.execute(first, ignored -> {}));
      try {
        assertThat(generating.await(2, TimeUnit.SECONDS)).isTrue();
        var queuedResult = workers.submit(() -> service.execute(queued, ignored -> {}));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (tokenizing.getCount() != 0
            && ((Number) ((Map<?, ?>) service.status().get("runtime")).get("waiting")).intValue() == 0
            && System.nanoTime() < deadline) Thread.sleep(10);
        service.cancel(queued.requestId());
        assertThatThrownBy(() -> queuedResult.get(1, TimeUnit.SECONDS))
            .isInstanceOfSatisfying(ExecutionException.class,
                error -> assertThat(error.getCause()).isInstanceOfSatisfying(ApiException.class,
                    api -> assertThat(api.code).isEqualTo("CANCELLED")));
        assertThat(tokenizing.getCount()).isEqualTo(1);
      } finally {
        releaseGeneration.countDown();
        activeResult.get(2, TimeUnit.SECONDS);
        service.discard(queued);
      }
    }
  }

  @Test
  void callerInstructionsArePartOfExactCacheIdentity() {
    when(llama.complete(anyList(), any(), any(), any())).thenReturn("Answer");
    service.execute(service.create(new AskService.Request("Same input", null, null, null,
        "Return a short explanation.")), ignored -> {});
    service.execute(service.create(new AskService.Request("Same input", null, null, null,
        "Return grading JSON only.")), ignored -> {});
    var keys = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(store, times(2)).cached(keys.capture());
    assertThat(keys.getAllValues().getFirst()).isNotEqualTo(keys.getAllValues().getLast());
  }

  @Test
  void requestOutputBudgetsHaveIndependentCacheIdentities() {
    when(llama.complete(anyList(), any(), any(), any(), anyInt())).thenReturn("Answer");
    service.execute(service.create(new AskService.Request("Same input", null, "OFFLINE", null,
        null, false, null, 32)), ignored -> {});
    service.execute(service.create(new AskService.Request("Same input", null, "OFFLINE", null,
        null, false, null, 64)), ignored -> {});
    var keys = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(store, times(2)).cached(keys.capture());
    assertThat(keys.getAllValues().getFirst()).isNotEqualTo(keys.getAllValues().getLast());
  }

  @Test
  void cacheIdentityDoesNotDependOnMapIterationOrder() {
    UUID conversation = UUID.randomUUID();
    when(store.exists(conversation,com.hmjai.security.Actor.SYSTEM.id())).thenReturn(true);
    var ordered = new LinkedHashMap<String, String>();
    ordered.put("role", "user");
    ordered.put("content", "Prior message");
    var reversed = new LinkedHashMap<String, String>();
    reversed.put("content", "Prior message");
    reversed.put("role", "user");
    when(store.history(conversation,com.hmjai.security.Actor.SYSTEM.id())).thenReturn(List.of(ordered), List.of(reversed));
    when(llama.complete(anyList(), any(), any(), any())).thenReturn("Answer");
    var request = new AskService.Request("Continue", conversation, null, null);
    service.execute(service.create(request), ignored -> {});
    service.execute(service.create(request), ignored -> {});
    var keys = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(store, times(2)).cached(keys.capture());
    assertThat(keys.getAllValues().get(0)).isEqualTo(keys.getAllValues().get(1));
  }

  @Test
  void optionalNullSchemaKeepsTextMode() {
    assertThat(
            new AskService.Request(
                    "Hello", null, null, com.fasterxml.jackson.databind.node.NullNode.instance)
                .responseSchema())
        .isNull();
    assertThatThrownBy(() -> service.create(null))
        .isInstanceOfSatisfying(
            ApiException.class, error -> assertThat(error.status).isEqualTo(400));
  }

  final ObjectMapper mapper = new ObjectMapper();
  Store store;
  LlamaClient llama;
  KnowledgeService knowledge;
  AskService service;

  @BeforeEach
  void setup() {
    store = mock(Store.class);
    llama = mock(LlamaClient.class);
    knowledge = mock(KnowledgeService.class);
    when(llama.promptTokens(anyList(), any())).thenReturn(OptionalInt.empty());
    when(store.history(any(),any())).thenReturn(List.of());
    when(store.json(any())).thenAnswer(call -> mapper.writeValueAsString(call.getArgument(0)));
    when(knowledge.prepare(anyString(), anyBoolean(), any()))
        .thenReturn(new KnowledgeService.Context("", List.of(), "v1", false));
    var properties = new AppProperties();
    properties.setModelFingerprint("test-artifact-sha256");
    service = new AskService(store, llama, new SchemaGuard(mapper), properties, knowledge);
  }

  @Test
  void textAndStructuredIntentsUseOneInferencePath() {
    when(llama.complete(anyList(), any(), any(), any())).thenReturn("Hello locally");
    var result =
        service.execute(
            service.create(new AskService.Request("Hello", null, null, null)), ignored -> {});
    assertThat(result.output()).isEqualTo("Hello locally");
    assertThat(result.outputFormat()).isEqualTo("TEXT");
    assertThat(result.metadata())
        .containsEntry("internetUsed", false)
        .containsEntry("cacheHit", false);
    verify(knowledge).prepare(eq("Hello"), eq(false), any());
  }

  @Test
  void validStructuredResponseIsAnObjectAndUsesOneCorrectionOnly() throws Exception {
    var schema =
        mapper.readTree(
            "{\"type\":\"object\",\"required\":[\"name\"],\"properties\":{\"name\":{\"type\":\"string\"}}}");
    when(llama.complete(anyList(), any(), any(), any())).thenReturn("{}", "{\"name\":\"HMJ\"}");
    var result =
        service.execute(
            service.create(new AskService.Request("Extract name", null, "OFFLINE", schema)),
            ignored -> {});
    assertThat(result.output()).isEqualTo(mapper.readTree("{\"name\":\"HMJ\"}"));
    assertThat(result.outputFormat()).isEqualTo("JSON");
    verify(llama, times(2)).complete(anyList(), eq(schema), any(), any());
  }

  @Test
  void failedStructuredOutputDoesNotPersistAnyExchange() throws Exception {
    var schema = mapper.readTree("{\"type\":\"object\",\"required\":[\"name\"]}");
    when(llama.complete(anyList(), any(), any(), any())).thenReturn("{}");
    assertThatThrownBy(
            () ->
                service.execute(
                    service.create(new AskService.Request("Extract", null, null, schema)),
                    ignored -> {}))
        .isInstanceOfSatisfying(
            ApiException.class, e -> assertThat(e.code).isEqualTo("SCHEMA_VALIDATION_FAILED"));
    verify(store, never())
        .save(any(), any(), any(), any(), any(), any(), any(), anyMap(), any(), any(), any(), any());
    verify(llama, times(2)).complete(anyList(), any(), any(), any());
  }

  @Test
  void persistentCacheReturnsTheStoredAnswerWithoutInference() throws Exception {
    when(store.cached(anyString())).thenReturn(mapper.readTree("\"cached answer\""));
    var result =
        service.execute(
            service.create(new AskService.Request("Hello", null, null, null)), ignored -> {});
    assertThat(result.output()).isEqualTo("cached answer");
    assertThat(result.metadata()).containsEntry("cacheHit", true);
    verifyNoInteractions(llama);
  }

  @Test
  void requestAdmissionIsBoundedAndReleasedOnCancellation() {
    var requests = new ArrayList<AskService.Job>();
    for (int i = 0; i < 9; i++)
      requests.add(service.create(new AskService.Request("Hello", null, null, null)));
    assertThatThrownBy(() -> service.create(new AskService.Request("Excess", null, null, null)))
        .isInstanceOfSatisfying(
            ApiException.class, e -> assertThat(e.code).isEqualTo("QUEUE_FULL"));
    var cancelled = requests.removeFirst();
    service.cancel(cancelled.requestId());
    assertThatThrownBy(() -> service.execute(cancelled, ignored -> {}))
        .isInstanceOf(ApiException.class);
    assertThat(service.create(new AskService.Request("Slot released", null, null, null)))
        .isNotNull();
    requests.forEach(service::discard);
  }

  @Test
  void oversizedHistoryFailsExplicitlyWithoutDroppingMessages() {
    UUID conversation = UUID.randomUUID();
    when(store.exists(conversation,com.hmjai.security.Actor.SYSTEM.id())).thenReturn(true);
    when(store.history(conversation,com.hmjai.security.Actor.SYSTEM.id()))
        .thenReturn(List.of(Map.of("role", "user", "content", "a".repeat(4000))));
    assertThatThrownBy(
            () ->
                service.execute(
                    service.create(new AskService.Request("Continue", conversation, null, null)),
                    ignored -> {}))
        .isInstanceOfSatisfying(
            ApiException.class, e -> assertThat(e.code).isEqualTo("CONTEXT_LIMIT"));
    verify(llama, never()).complete(anyList(), any(), any(), any());
  }

  @Test
  void changingRuntimeCannotRaceWithRequestAdmission() {
    var job = service.create(new AskService.Request("Hello", null, null, null));
    assertThatThrownBy(service::pauseForRuntimeChange)
        .isInstanceOfSatisfying(
            ApiException.class, error -> assertThat(error.status).isEqualTo(409));
    service.discard(job);
    try (var lease = service.pauseForRuntimeChange()) {
      assertThatThrownBy(() -> service.create(new AskService.Request("Hello", null, null, null)))
          .isInstanceOfSatisfying(
              ApiException.class, error -> assertThat(error.code).isEqualTo("MODEL_SWITCHING"));
    }
    assertThat(service.create(new AskService.Request("Ready", null, null, null))).isNotNull();
  }
}
