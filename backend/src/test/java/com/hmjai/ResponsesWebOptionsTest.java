package com.hmjai;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Compatibility mapping stays explicit; execution policy belongs to AskService. */
class ResponsesWebOptionsTest {
  AskService service;
  MockMvc mvc;
  @BeforeEach void setup() {
    service = mock(AskService.class);
    when(service.integrationTimeoutSeconds()).thenReturn(55);
    when(service.execute(any(), any())).thenReturn(new AskService.Response(UUID.randomUUID(), UUID.randomUUID(), "TEXT", "Answer", Map.of("modelName", "fixture")));
    mvc = MockMvcBuilders.standaloneSetup(new ResponsesController(service)).build();
  }
  @ParameterizedTest @ValueSource(strings={"ONLINE", "ONLINE_ASSISTED"})
  void explicitOnlineModeDefaultsToKnowledgeAndPreservesEditedQuery(String mode) throws Exception {
    mvc.perform(post("/v1/responses").contentType("application/json")
        .content("{\"model\":\"hmjai-local\",\"input\":\"Question\",\"mode\":\""+mode+"\",\"search_query\":\"public reference\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.output_text").value("Answer"));
    var request=ArgumentCaptor.forClass(AskService.Request.class);
    verify(service).create(request.capture());
    assertThat(request.getValue().mode()).isEqualTo(mode);
    assertThat(request.getValue().useKnowledge()).isTrue();
    assertThat(request.getValue().searchQuery()).isEqualTo("public reference");
  }
  @Test void omittedModeKeepsOfflineAndEnablesSavedKnowledge() throws Exception {
    mvc.perform(post("/api/v1/responses").contentType("application/json").content("{\"model\":\"hmjai-local\",\"input\":\"Question\"}"))
        .andExpect(status().isOk());
    var request=ArgumentCaptor.forClass(AskService.Request.class); verify(service).create(request.capture());
    assertThat(request.getValue().mode()).isEqualTo("OFFLINE");
    assertThat(request.getValue().useKnowledge()).isTrue(); assertThat(request.getValue().searchQuery()).isNull();
  }
  @Test void explicitKnowledgeFalseReachesServiceRatherThanBeingOverridden() throws Exception {
    when(service.create(any())).thenThrow(new ApiException("INVALID_INPUT", "Online mode requires knowledge", 400));
    mvc.perform(post("/v1/responses").contentType("application/json")
        .content("{\"model\":\"hmjai-local\",\"input\":\"Question\",\"mode\":\"ONLINE\",\"use_knowledge\":false}"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Online mode requires knowledge"));
    var request=ArgumentCaptor.forClass(AskService.Request.class); verify(service).create(request.capture());
    assertThat(request.getValue().useKnowledge()).isFalse(); verify(service,never()).execute(any(),any());
  }
  @ParameterizedTest @ValueSource(strings={"\"mode\":null", "\"mode\":1", "\"mode\":\"online\"", "\"search_query\":null", "\"search_query\":[]"})
  void malformedWebOptionsFailBeforeExecution(String option) throws Exception {
    mvc.perform(post("/v1/responses").contentType("application/json").content("{\"model\":\"hmjai-local\",\"input\":\"Question\","+option+"}"))
        .andExpect(status().isBadRequest());
    verify(service,never()).create(any());
  }
  @Test void queryLengthValidationIsDelegatedToTheSharedServiceWithoutTruncation() throws Exception {
    when(service.create(any())).thenThrow(new ApiException("INVALID_INPUT", "Search query exceeds 512 characters", 400));
    String query="q".repeat(513);
    mvc.perform(post("/v1/responses").contentType("application/json")
        .content("{\"model\":\"hmjai-local\",\"input\":\"Question\",\"mode\":\"ONLINE\",\"search_query\":\""+query+"\"}"))
        .andExpect(status().isBadRequest());
    var request=ArgumentCaptor.forClass(AskService.Request.class); verify(service).create(request.capture());
    assertThat(request.getValue().searchQuery()).hasSize(513); verify(service,never()).execute(any(),any());
  }
}
