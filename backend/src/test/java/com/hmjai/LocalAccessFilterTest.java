package com.hmjai;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;

class LocalAccessFilterTest {
  @Test
  void acceptsSameOriginAssetsAndRequestsOnSelectedPort() throws Exception {
    for (String path : new String[]{"/assets/app.js", "/api/v1/auth/guest"}) {
      var request = new MockHttpServletRequest("POST", path);
      request.setServerName("127.0.0.1");
      request.setServerPort(8091);
      request.addHeader("Origin", "http://127.0.0.1:8091");
      var response = new MockHttpServletResponse();
      var called = new java.util.concurrent.atomic.AtomicBoolean();
      new LocalAccessFilter().doFilter(request, response, (a, b) -> called.set(true));
      assertThat(response.getStatus()).isEqualTo(200);
      assertThat(called).isTrue();
    }
  }

  @Test
  void rejectsOtherLocalPortsAndMalformedOrigins() throws Exception {
    for (String origin : new String[]{"http://127.0.0.1:8092", "http://127.0.0.1:8080",
        "http://127.0.0.1:8091.evil.example", "http://127.0.0.1:8091/path",
        "http://user@127.0.0.1:8091", "null"}) {
      var request = new MockHttpServletRequest("POST", "/api/v1/ask");
      request.setServerName("127.0.0.1");
      request.setServerPort(8091);
      request.addHeader("Origin", origin);
      var response = new MockHttpServletResponse();
      new LocalAccessFilter().doFilter(request, response, (a, b) -> fail("Unexpected allowed origin: " + origin));
      assertThat(response.getStatus()).isEqualTo(403);
    }
  }

  @Test
  void supportsAdminPutPreflightFromLocalBrowser() throws Exception {
    var request = new MockHttpServletRequest("OPTIONS", "/api/v1/admin/config");
    request.setServerName("127.0.0.1");
    request.addHeader("Origin", "http://127.0.0.1:5173");
    request.addHeader("Access-Control-Request-Method", "PUT");
    var response = new MockHttpServletResponse();
    new LocalAccessFilter().doFilter(request, response, (a, b) -> {});
    assertThat(response.getStatus()).isEqualTo(204);
    assertThat(response.getHeader("Access-Control-Allow-Methods")).contains("PUT");
  }

  @Test
  void rejectsForeignOriginBeforeMutatingApiRequest() throws Exception {
    var request = new MockHttpServletRequest("POST", "/api/v1/ask");
    request.setServerName("localhost");
    request.addHeader("Origin", "https://untrusted.example");
    var response = new MockHttpServletResponse();
    var called = new java.util.concurrent.atomic.AtomicBoolean();
    new LocalAccessFilter().doFilter(request, response, (a, b) -> called.set(true));
    assertThat(response.getStatus()).isEqualTo(403);
    assertThat(called).isFalse();
  }

  @Test
  void supportsLocalBrowserPreflight() throws Exception {
    var request = new MockHttpServletRequest("OPTIONS", "/api/v1/ask");
    request.setServerName("localhost");
    request.addHeader("Origin", "http://localhost:5173");
    var response = new MockHttpServletResponse();
    new LocalAccessFilter().doFilter(request, response, (a, b) -> {});
    assertThat(response.getStatus()).isEqualTo(204);
    assertThat(response.getHeader("Access-Control-Allow-Origin"))
        .isEqualTo("http://localhost:5173");
  }
}
