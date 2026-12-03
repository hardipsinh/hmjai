package com.hmjai.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import java.nio.charset.StandardCharsets;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CallLogFilterTest {
  @Test void credentialOperationsKeepAuditMetadataButOmitBothBodies() throws Exception {
    for(String path:java.util.List.of("/api/v1/auth/login","/api/v1/auth/register","/api/v1/auth/csrf","/api/v1/admin/users",
        "/api/v1/%61uth/login","/api/v1/admin/%75sers","/api/v1/auth;route=x/login")) {
      var repository=mock(CallLogRepository.class);
      var request=new MockHttpServletRequest("POST",path);
      request.setContentType("application/json");
      request.setContent("{\"password\":\"test-password\",\"token\":\"test-token\"}".getBytes(StandardCharsets.UTF_8));
      new CallLogFilter(repository,new ObjectMapper()).doFilter(request,new MockHttpServletResponse(),(req,res)-> {
        req.getInputStream().readAllBytes();
        res.setContentType("application/json");
        res.getWriter().write("{\"token\":\"another-token\"}");
      });
      verify(repository).begin(any(),eq("POST"),eq(path));
      verify(repository).complete(any(),eq(200),eq("SUCCEEDED"),anyLong(),eq("[Credential operation body omitted]"),eq("[Credential operation body omitted]"),eq(false),eq(false),eq("application/json"));
    }
  }

  @Test void capturesJsonAndRedactsSecretsOnlyInLogs() throws Exception {
    var repository=mock(CallLogRepository.class);
    var request=new MockHttpServletRequest("POST","/v1/responses");
    request.setContentType("application/json");
    request.setContent("{\"input\":\"Hello\",\"password\":\"never-store-this\"}".getBytes(StandardCharsets.UTF_8));
    request.addHeader("Authorization","Bearer do-not-store-header");
    var response=new MockHttpServletResponse();
    new CallLogFilter(repository,new ObjectMapper()).doFilter(request,response,(req,res)-> {
      req.getInputStream().readAllBytes();
      res.setContentType("application/json");
      res.getOutputStream().write("{\"output_text\":\"Hello\",\"api_key\":\"client-secret\"}".getBytes(StandardCharsets.UTF_8));
    });
    assertThat(response.getContentAsString()).contains("client-secret");
    assertThat(response.getHeader("X-HMJ-Call-ID")).isNotBlank();
    var input=org.mockito.ArgumentCaptor.forClass(String.class);
    var output=org.mockito.ArgumentCaptor.forClass(String.class);
    verify(repository).complete(any(),eq(200),eq("SUCCEEDED"),anyLong(),input.capture(),output.capture(),eq(false),eq(false),eq("application/json"));
    assertThat(input.getValue()).contains("Hello","[REDACTED]").doesNotContain("never-store-this","do-not-store-header");
    assertThat(output.getValue()).contains("Hello","[REDACTED]").doesNotContain("client-secret");
  }

  @Test void forwardsAsyncTokensImmediatelyAndRecordsCancellationAfterTruncatedStream() throws Exception {
    var repository=mock(CallLogRepository.class);
    var request=new MockHttpServletRequest("POST","/api/v1/ask");
    request.setAsyncSupported(true);
    var response=new MockHttpServletResponse();
    new CallLogFilter(repository,new ObjectMapper()).doFilter(request,response,(req,res)-> {
      req.startAsync(req,res);
      res.setContentType("text/event-stream");
      res.getOutputStream().write(("event:token\ndata:{\"text\":\""+"x".repeat(40000)+"\"}\n\n").getBytes(StandardCharsets.UTF_8));
      res.flushBuffer();
      assertThat(response.getContentAsByteArray().length).isGreaterThan(40000);
      res.getOutputStream().write("event:error\ndata:{\"code\":\"CANCELLED\"}\n\n".getBytes(StandardCharsets.UTF_8));
    });
    verify(repository,never()).complete(any(),anyInt(),anyString(),anyLong(),anyString(),anyString(),anyBoolean(),anyBoolean(),anyString());
    request.getAsyncContext().complete();
    verify(repository).complete(any(),eq(200),eq("CANCELLED"),anyLong(),eq(""),anyString(),eq(false),eq(true),eq("text/event-stream"));
  }

  @Test void recordsHttpFailuresButSkipsHealthAndItsOwnReads() throws Exception {
    var repository=mock(CallLogRepository.class);
    var filter=new CallLogFilter(repository,new ObjectMapper());
    for(String path:java.util.List.of("/api/v1/status","/api/v1/admin/calls","/api/v1/admin/calls/123"))
      filter.doFilter(new MockHttpServletRequest("GET",path),new MockHttpServletResponse(),(req,res)->{});
    verifyNoInteractions(repository);
    filter.doFilter(new MockHttpServletRequest("POST","/api/v1/ask"),new MockHttpServletResponse(),(req,res)-> {
      ((jakarta.servlet.http.HttpServletResponse)res).setStatus(503);
      res.setContentType("application/json");
      res.getOutputStream().write("{\"code\":\"MODEL_UNAVAILABLE\"}".getBytes(StandardCharsets.UTF_8));
    });
    verify(repository).complete(any(),eq(503),eq("FAILED"),anyLong(),eq(""),contains("MODEL_UNAVAILABLE"),eq(false),eq(false),anyString());
  }

  @Test void databaseFailureDoesNotChangeClientResponse() throws Exception {
    var repository=mock(CallLogRepository.class);
    doThrow(new IllegalStateException("unavailable")).when(repository).begin(any(),anyString(),anyString());
    var response=new MockHttpServletResponse();
    new CallLogFilter(repository,new ObjectMapper()).doFilter(new MockHttpServletRequest("GET","/api/v1/admin/config"),response,
        (req,res)->res.getWriter().write("still available"));
    assertThat(response.getContentAsString()).isEqualTo("still available");
  }
}
