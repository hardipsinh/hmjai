package com.hmjai;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmjai.knowledge.KnowledgeService;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ResponsesEndpointTest {
  final ObjectMapper mapper = new ObjectMapper();
  LlamaClient llama;
  Store store;
  ApiController controller;
  MockMvc mvc;
  KnowledgeService knowledge;

  @BeforeEach
  void setup() {
    store = mock(Store.class);
    llama = mock(LlamaClient.class);
    knowledge = mock(KnowledgeService.class);
    when(store.history(any(),any())).thenReturn(List.of());
    when(store.json(any())).thenAnswer(call -> mapper.writeValueAsString(call.getArgument(0)));
    when(knowledge.prepare(anyString(), eq(false), any()))
        .thenReturn(new KnowledgeService.Context("", List.of(), "v1", false));
    when(llama.complete(anyList(), any(), any(), any()))
        .thenReturn("{\"pass\":true,\"reasons\":[\"Meaning matches.\"]}");
    var properties = new AppProperties();
    properties.setModelVersion("fixture-model");
    properties.setModelFingerprint("fixture-sha");
    var service = new AskService(store, llama, new SchemaGuard(mapper), properties, knowledge);
    controller = new ApiController(service, store);
    mvc = MockMvcBuilders.standaloneSetup(controller, new ResponsesController(service)).build();
  }

  @AfterEach
  void cleanup() { controller.stop(); }

  @Test
  void responsesContractUsesSystemInstructionsAndReturnsGeneratedJsonAsAString() throws Exception {
    mvc.perform(post("/v1/responses").contentType("application/json")
            .header("Authorization", "Bearer local-development-key")
            .content("""
                {"model":"hmjai-local","input":"Compare A with B.",
                 "instructions":"Return grading JSON only.","temperature":0}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.output_text").value("{\"pass\":true,\"reasons\":[\"Meaning matches.\"]}"))
        .andExpect(jsonPath("$.model").value("fixture-model"))
        .andExpect(jsonPath("$.usage").doesNotExist())
        .andExpect(jsonPath("$.metadata.runtimeMode").value("SERVER"));
    var messages = org.mockito.ArgumentCaptor.forClass(List.class);
    verify(llama).complete(messages.capture(), any(), any(), any());
    assertThat(((Map<?, ?>) messages.getValue().getFirst()).get("content").toString())
        .contains("Return grading JSON only.");
    assertThat(messages.getValue().getLast()).isEqualTo(Map.of("role", "user", "content", "Compare A with B."));
  }

  @Test
  void integrationUsesSavedKnowledgeByDefaultAndSupportsExplicitOptOut() throws Exception {
    mvc.perform(post("/v1/responses").contentType("application/json")
            .content("{\"model\":\"hmjai-local\",\"input\":\"Grade the supplied text.\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.metadata.knowledgeEnabled").value(true))
        .andExpect(jsonPath("$.metadata.timings.queueMs").isNumber());
    verify(knowledge).prepare(eq("Grade the supplied text."), eq(false), any());
    clearInvocations(knowledge);
    mvc.perform(post("/v1/responses").contentType("application/json")
            .content("{\"model\":\"hmjai-local\",\"input\":\"Grade supplied data only.\",\"use_knowledge\":false}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.metadata.knowledgeEnabled").value(false));
    verifyNoInteractions(knowledge);
  }

  @Test
  void deadlineIncludesQueueAndIsBoundedBelowTheCallingClientsSixtySeconds() throws Exception {
    when(llama.complete(anyList(), any(), any(), any())).thenAnswer(call -> {
      Cancellation cancellation = call.getArgument(2);
      assertThat(cancellation.remainingMillis()).isBetween(1L, 2000L);
      return "Completed without reducing the configured output budget.";
    });
    mvc.perform(post("/v1/responses").contentType("application/json")
            .content("{\"model\":\"hmjai-local\",\"input\":\"Complete task.\",\"timeout_seconds\":2}"))
        .andExpect(status().isOk());
  }

  @Test
  void timeoutReturnsMeasuredDiagnosticsWithoutSavingAPartialAnswer() throws Exception {
    when(llama.complete(anyList(), any(), any(), any())).thenAnswer(call -> {
      Cancellation cancellation=call.getArgument(2);
      cancellation.metrics().add("promptTokens",700);
      throw new ApiException("TIMEOUT","Execution deadline reached",504);
    });
    mvc.perform(post("/v1/responses").contentType("application/json")
            .content("{\"model\":\"hmjai-local\",\"input\":\"Complete task.\"}"))
        .andExpect(status().isGatewayTimeout())
        .andExpect(jsonPath("$.metadata.timings.promptTokens").value(700))
        .andExpect(jsonPath("$.metadata.timings.queueMs").isNumber());
    verify(store,never()).save(any(),any(),any(),any(),any(),any(),any(),anyMap(),any(),any(),any());
  }

  @Test
  void explicitSchemaUsesTheExistingValidatorAndRejectsUnsuccessfulCorrection() throws Exception {
    when(llama.complete(anyList(), any(), any(), any())).thenReturn("{\"pass\":\"yes\"}");
    mvc.perform(post("/v1/responses").contentType("application/json")
            .content("""
                {"model":"hmjai-local","input":"Grade supplied evidence.",
                 "response_schema":{"type":"object","properties":{"pass":{"type":"boolean"}},
                   "required":["pass"],"additionalProperties":false}}
                """))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("SCHEMA_VALIDATION_FAILED"));
    verify(llama, times(2)).complete(anyList(), any(), any(), any());
  }

  @ParameterizedTest
  @ValueSource(strings={"\"timeout_seconds\":0", "\"timeout_seconds\":1.5", "\"timeout_seconds\":999",
      "\"use_knowledge\":\"false\"", "\"record_for_learning\":\"true\"", "\"use_examples\":1"})
  void rejectsInvalidExecutionOptions(String option) throws Exception {
    mvc.perform(post("/v1/responses").contentType("application/json")
        .content("{\"model\":\"hmjai-local\",\"input\":\"hello\"," + option + "}"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(llama);
  }

  @Test
  void instructionsAreOptionalAndOmittedTemperatureUsesGreedyGeneration() throws Exception {
    mvc.perform(post("/v1/responses").contentType("application/json")
            .content("{\"model\":\"hmjai-local\",\"input\":\"Return JSON.\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.output_text").isString());
  }
  @Test void browserCompatibilityAliasPreservesResponseContract() throws Exception {
    mvc.perform(post("/api/v1/responses").contentType("application/json")
        .content("{\"model\":\"hmjai-local\",\"input\":\"Return JSON.\",\"record_for_learning\":false,\"use_examples\":false}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.output_text").isString());
  }

  @Test
  void perRequestOutputBudgetReachesInferenceWithoutChangingTheGlobalLimit() throws Exception {
    when(llama.complete(anyList(), any(), any(), any(), eq(64))).thenReturn("{\"accepted\":false}");
    mvc.perform(post("/v1/responses").contentType("application/json")
        .content("{\"model\":\"hmjai-local\",\"input\":\"Return accepted false.\",\"max_output_tokens\":64}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.output_text").value("{\"accepted\":false}"));
    verify(llama).complete(anyList(), any(), any(), any(), eq(64));
    mvc.perform(post("/v1/responses").contentType("application/json")
        .content("{\"model\":\"hmjai-local\",\"input\":\"Use the default budget.\"}"))
        .andExpect(status().isOk());
    verify(llama).complete(anyList(), any(), any(), any());
  }

  @ParameterizedTest
  @ValueSource(strings={"0", "-1", "1.5", "true", "\"64\"", "999999"})
  void invalidOutputBudgetsFailBeforeInference(String value) throws Exception {
    mvc.perform(post("/v1/responses").contentType("application/json")
        .content("{\"model\":\"hmjai-local\",\"input\":\"hello\",\"max_output_tokens\":"+value+"}"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(llama);
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "{}", "{\"model\":\"hmjai-local\",\"input\":[]}",
      "{\"model\":\"hmjai-local\",\"input\":\" \"}",
      "{\"model\":\"hmjai-local\",\"input\":\"hello\",\"instructions\":123}",
      "{\"model\":\"hmjai-local\",\"input\":\"hello\",\"temperature\":1}",
      "{\"model\":\"hmjai-local\",\"input\":\"hello\",\"stream\":true}",
      "{\"model\":\"hmjai-local\",\"input\":\"hello\",\"tools\":[]}",
      "{\"model\":\"missing-model\",\"input\":\"hello\"}"
  })
  void unsupportedOrInvalidRequestsFailBeforeInference(String body) throws Exception {
    mvc.perform(post("/v1/responses").contentType("application/json").content(body))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").isNotEmpty());
    verifyNoInteractions(llama);
  }

  @Test
  void overloadAndEmptyOutputAreExplicitErrors() throws Exception {
    when(llama.complete(anyList(), any(), any(), any()))
        .thenThrow(new ApiException("QUEUE_FULL", "Queue is full", 429));
    mvc.perform(post("/v1/responses").contentType("application/json")
            .content("{\"model\":\"hmjai-local\",\"input\":\"Hello\"}"))
        .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("QUEUE_FULL"));
    doReturn(" ").when(llama).complete(anyList(), any(), any(), any());
    mvc.perform(post("/v1/responses").contentType("application/json")
            .content("{\"model\":\"hmjai-local\",\"input\":\"Hello\"}"))
        .andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("EMPTY_OUTPUT"));
  }
}
