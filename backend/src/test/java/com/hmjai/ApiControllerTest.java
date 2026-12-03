package com.hmjai;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ApiControllerTest {
  @org.junit.jupiter.api.BeforeEach void authenticate() {
    org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
        org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(com.hmjai.security.Actor.SYSTEM,null,List.of()));
  }
  @org.junit.jupiter.api.AfterEach void clear() { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
  @Test
  void streamingAdmissionFailureReturnsAnExplicitJsonError() throws Exception {
    var service = mock(AskService.class);
    when(service.create(any(),any()))
        .thenThrow(new ApiException("MODEL_SWITCHING", "Local model is loading", 503));
    var controller = new ApiController(service, mock(Store.class));
    try {
      MockMvcBuilders.standaloneSetup(controller).build()
          .perform(post("/api/v1/ask").accept("text/event-stream")
              .contentType("application/json").content("{\"text\":\"Hello\"}"))
          .andExpect(status().isServiceUnavailable())
          .andExpect(content().contentTypeCompatibleWith("application/json"))
          .andExpect(jsonPath("$.code").value("MODEL_SWITCHING"));
    } finally {
      controller.stop();
    }
  }

  @Test
  void absentAcceptHeaderDefaultsToTheJsonEnvelope() throws Exception {
    var service = mock(AskService.class);
    var input = new AskService.Request("Hello", null, null, null);
    var job = new AskService.Job(UUID.randomUUID(), UUID.randomUUID(), input, new Cancellation(),com.hmjai.security.Actor.SYSTEM.id());
    when(service.create(any(),any())).thenReturn(job);
    when(service.execute(any(), any()))
        .thenReturn(
            new AskService.Response(job.requestId(), job.conversationId(), "TEXT", "Hi", Map.of()));
    var controller = new ApiController(service, mock(Store.class));
    try {
      MockMvcBuilders.standaloneSetup(controller)
          .build()
          .perform(
              post("/api/v1/ask").contentType("application/json").content("{\"text\":\"Hello\"}"))
          .andExpect(status().isOk())
          .andExpect(content().contentTypeCompatibleWith("application/json"))
          .andExpect(jsonPath("$.output").value("Hi"));
    } finally {
      controller.stop();
    }
  }
}
