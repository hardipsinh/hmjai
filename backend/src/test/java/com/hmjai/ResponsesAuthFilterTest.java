package com.hmjai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.assertj.core.api.Assertions.*;

class ResponsesAuthFilterTest {
  @ParameterizedTest
  @ValueSource(strings={"/v1/responses;ignored=1","/v1/response%73","/%761/responses","/v1;ignored=1/responses"})
  void equivalentMvcPathsCannotBypassConfiguredAuthentication(String path) throws Exception {
    var properties=new AppProperties();properties.setResponsesApiKey("test-fixture-key");
    var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new FixtureRoute())
        .addFilters(new ResponsesAuthFilter(properties)).build();
    mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(java.net.URI.create(path))
            .header("Authorization","Bearer test-fixture-key"))
        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(java.net.URI.create(path)))
        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
  }
  @org.springframework.web.bind.annotation.RestController
  static class FixtureRoute {
    @org.springframework.web.bind.annotation.PostMapping("/v1/responses")
    public String response() { return "fixture"; }
  }
  @Test void disabledLocalPolicyDoesNotPretendToValidateAKey() throws Exception {
    var properties=new AppProperties();
    assertThat(invoke(properties,"/v1/responses","Bearer anything")).isEqualTo(200);
  }
  @Test void configuredKeyRejectsMissingAndInvalidCredentials() throws Exception {
    var properties=new AppProperties();properties.setResponsesApiKey("test-fixture-key");
    assertThat(invoke(properties,"/v1/responses",null)).isEqualTo(401);
    assertThat(invoke(properties,"/v1/responses","Bearer invalid")).isEqualTo(401);
    assertThat(invoke(properties,"/v1/responses","Bearer test-fixture-key")).isEqualTo(200);
    assertThat(invoke(properties,"/api/v1/status",null)).isEqualTo(200);
  }
  private int invoke(AppProperties properties,String path,String header) throws Exception {
    var request=new MockHttpServletRequest("POST",path);
    if(header!=null) request.addHeader("Authorization",header);
    var response=new MockHttpServletResponse();var called=new AtomicBoolean();
    new ResponsesAuthFilter(properties).doFilter(request,response,(a,b)->called.set(true));
    assertThat(called.get()).isEqualTo(response.getStatus()==200);
    return response.getStatus();
  }
}
