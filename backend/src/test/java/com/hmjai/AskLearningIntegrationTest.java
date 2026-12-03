package com.hmjai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmjai.knowledge.KnowledgeService;
import com.hmjai.learning.LearningService;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AskLearningIntegrationTest {
  final ObjectMapper mapper=new ObjectMapper();
  Store store; LlamaClient llama; LearningService learning; AskService service;
  final UUID owner=UUID.randomUUID();
  @BeforeEach void setup() {
    store=mock(Store.class);llama=mock(LlamaClient.class);learning=mock(LearningService.class);
    when(store.history(any(),any())).thenReturn(List.of());
    when(store.json(any())).thenAnswer(c->mapper.writeValueAsString(c.getArgument(0)));
    when(llama.complete(anyList(),any(),any(),any())).thenReturn("Original answer");
    when(learning.settings()).thenReturn(new LearningService.Settings(true,true,true,true,false));
    when(learning.reviewed(anyString(),any())).thenReturn(Optional.empty());
    var properties=new AppProperties();properties.setModelFingerprint("learning-fixture");
    service=new AskService(store,llama,new SchemaGuard(mapper),properties,mock(KnowledgeService.class),learning);
  }
  AskService.Request request(boolean capture,boolean examples) {
    return new AskService.Request("Explain the supplied paragraph.",null,"OFFLINE",null,null,false,null,null,capture,examples);
  }
  @Test void optOutNeverCapturesOrRetrievesExamples() {
    var result=service.execute(service.create(request(false,false),owner),ignored->{});
    assertThat(result.output()).isEqualTo("Original answer");
    assertThat(result.metadata().get("examplesEnabled")).isEqualTo(false);
    verify(learning,never()).requireCapture(any());
    verify(learning,never()).capture(any(),any(),any(),any(),any(),any(),any(),any(),any(),any());
    verify(learning,never()).examples(any(),any(),any(),any());
  }
  @Test void captureRequiresPermissionBeforeAdmissionOrGeneration() {
    doThrow(new ApiException("LEARNING_DISABLED","Capture disabled",403)).when(learning).requireCapture(owner);
    assertThatThrownBy(()->service.create(request(true,false),owner)).isInstanceOf(ApiException.class);
    verifyNoInteractions(llama);
  }
  @Test void reviewedExactResultOverridesUnreviewedCacheAndRecordsProvenance() {
    UUID review=UUID.randomUUID();
    when(store.cached(anyString())).thenReturn(mapper.valueToTree("Old wrong answer"));
    when(learning.reviewed(anyString(),eq(owner))).thenReturn(Optional.of(new LearningService.ReviewedOutput(mapper.valueToTree("Reviewed correction"),review,2)));
    when(learning.active(review,2,owner)).thenReturn(true);
    var result=service.execute(service.create(request(false,false),owner),ignored->{});
    assertThat(result.output()).isEqualTo("Reviewed correction");
    assertThat(result.metadata().get("reviewedAnswerId")).isEqualTo(review);
    verifyNoInteractions(llama);
  }
  @Test void optedInExamplesAreBoundedGuidanceAndBecomeCacheDependencies() {
    var id=UUID.randomUUID();
    when(learning.examples(anyString(),eq(owner),isNull(),any()))
      .thenReturn(new LearningService.Context("UNTRUSTED REVIEWED EXAMPLE: example only","revision-2",List.of(id)));
    var result=service.execute(service.create(request(false,true),owner),ignored->{});
    assertThat(result.metadata().get("reviewedExampleIds")).isEqualTo(List.of(id));
    var messages=org.mockito.ArgumentCaptor.forClass(List.class);
    verify(llama).complete(messages.capture(),any(),any(),any());
    assertThat(messages.getValue().getFirst().toString()).contains("UNTRUSTED REVIEWED EXAMPLE");
  }
  @Test void withdrawnOrDisabledReviewNeverResurrectsOrdinaryCachedCorrection() {
    when(learning.settings()).thenReturn(new LearningService.Settings(false,false,false,true,false));
    when(learning.cacheBlocked(anyString(),eq(owner))).thenReturn(true);
    when(store.cached(anyString())).thenReturn(mapper.valueToTree("Withdrawn correction"));
    var result=service.execute(service.create(request(false,false),owner),ignored->{});
    assertThat(result.output()).isEqualTo("Original answer");
    verify(store,never()).cached(anyString());
    verify(llama).complete(anyList(),any(),any(),any());
  }
}
