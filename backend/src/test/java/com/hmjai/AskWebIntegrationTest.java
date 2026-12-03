package com.hmjai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmjai.knowledge.*;
import com.hmjai.security.Actor;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AskWebIntegrationTest {
  Store store; LlamaClient llama; KnowledgeService knowledge; WebSearchService web;
  WebRepository repository; AskService service; final UUID owner=UUID.randomUUID();
  @BeforeEach void setup() {
    store=mock(Store.class);llama=mock(LlamaClient.class);knowledge=mock(KnowledgeService.class);
    web=mock(WebSearchService.class);repository=mock(WebRepository.class);
    var mapper=new ObjectMapper().findAndRegisterModules();
    when(store.json(any())).thenAnswer(call->mapper.writeValueAsString(call.getArgument(0)));
    when(store.history(any(),any())).thenReturn(List.of());
    when(knowledge.prepare(anyString(),eq(false),any())).thenReturn(new KnowledgeService.Context("",List.of(),"saved-v1",false));
    when(repository.validForReuse(anyList(),any(),any())).thenReturn(true);
    when(web.prepare(anyString(),any(),anyString(),any(Actor.class),any(),any(),any(),anyBoolean())).thenReturn(WebContext.empty("EMPTY"));
    when(llama.complete(anyList(),any(),any(),any())).thenReturn("Answer");
    var properties=new AppProperties();properties.setModelFingerprint("web-fixture");
    service=new AskService(store,llama,new SchemaGuard(mapper),properties,knowledge,null,web,repository);
  }
  AskService.Request request(String mode) {
    return new AskService.Request("Explain Java",null,mode,null,null,true,null,null,false,false,"Java documentation");
  }
  @Test void offlineNeverInvokesPublicSearchOrLegacyAcquisition() {
    var result=service.execute(service.create(request("OFFLINE"),owner),ignored->{});
    assertThat(result.metadata().get("internetUsed")).isEqualTo(false);
    verifyNoInteractions(web);verify(knowledge).prepare(anyString(),eq(false),any());
  }
  @Test void onlineSearchHappensBeforeCacheLookupAndRetainsFailure() {
    when(store.cached(anyString())).thenReturn(new ObjectMapper().valueToTree("cached"));
    var result=service.execute(service.create(request("ONLINE"),owner),ignored->{});
    var order=inOrder(web,store);
    order.verify(web).prepare(eq("Explain Java"),eq("Java documentation"),eq("ONLINE"),any(Actor.class),any(),any(),any(),eq(false));
    order.verify(store).cached(anyString());
    assertThat(result.metadata()).containsEntry("searchOutcome","EMPTY").containsEntry("evidenceStatus","NONE");
  }
  @Test void pendingSourcesBecomeAtomicDependenciesAndProvenance() {
    UUID revision=UUID.randomUUID();
    when(web.prepare(anyString(),any(),anyString(),any(Actor.class),any(),any(),any(),anyBoolean()))
      .thenReturn(new WebContext("untrusted material",List.of(Map.of("revisionId",revision,"status","PENDING")),"v1",true,"SUCCESS","PENDING",List.of(revision)));
    doAnswer(call->{((Runnable)call.getArgument(12)).run();return null;}).when(store)
      .save(any(),any(),anyString(),anyString(),any(),anyString(),any(),anyMap(),any(),anyString(),any(),any(),any(Runnable.class));
    var result=service.execute(service.create(request("ONLINE_ASSISTED"),owner),ignored->{});
    assertThat(result.metadata()).containsEntry("evidenceStatus","PENDING").containsEntry("webRevisionIds",List.of(revision));
    verify(repository).recordDependencies(eq(result.requestId()),anyString(),eq(List.of(revision)),eq(owner),eq(result.conversationId()));
    verify(llama,times(1)).complete(anyList(),any(),any(),any());
  }
  @Test void revokedEvidenceFailsBeforeGeneration() {
    when(repository.validForReuse(anyList(),any(),any())).thenReturn(false);
    assertThatThrownBy(()->service.execute(service.create(request("ONLINE"),owner),ignored->{}))
      .isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code).isEqualTo("WEB_SOURCE_UNAVAILABLE"));
    verifyNoInteractions(llama);
  }
  @Test void historicalEvidenceRemainsATransitiveDependencyOnOfflineFollowup() {
    UUID revision=UUID.randomUUID();
    when(store.historyWebRevisions(any(),eq(owner))).thenReturn(List.of(revision));
    var result=service.execute(service.create(request("OFFLINE"),owner),ignored->{});
    assertThat(result.metadata()).containsEntry("webRevisionIds",List.of(revision));
    verify(repository).validForReuse(eq(List.of(revision)),eq(owner),eq(result.conversationId()));
    verifyNoInteractions(web);
  }
  @Test void failedSearchWithFetchedPagesRetainsUnreviewedEvidenceStatus() {
    UUID revision=UUID.randomUUID();
    when(web.prepare(anyString(),any(),anyString(),any(Actor.class),any(),any(),any(),anyBoolean()))
      .thenReturn(new WebContext("Search failed; fetched page evidence is available",List.of(Map.of("revisionId",revision)),"v1",true,"PAGES_ONLY_FAILURE","PENDING",List.of(revision)));
    var result=service.execute(service.create(request("ONLINE"),owner),ignored->{});
    assertThat(result.metadata()).containsEntry("searchOutcome","PAGES_ONLY_FAILURE").containsEntry("evidenceStatus","PENDING");
  }
  @Test void onlineInputAndQueryLimitsAreEnforced() {
    assertThatThrownBy(()->service.create(new AskService.Request("text",null,"ONLINE",null,null,false,null,null),owner)).isInstanceOf(ApiException.class);
    assertThatThrownBy(()->service.create(new AskService.Request("text",null,"ONLINE",null,null,true,null,null,false,false,"x".repeat(513)),owner)).isInstanceOf(ApiException.class);
  }
}

