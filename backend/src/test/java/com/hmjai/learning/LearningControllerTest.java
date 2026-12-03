package com.hmjai.learning;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.hmjai.ApiErrors;
import com.hmjai.security.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

@SpringJUnitConfig(LearningControllerTest.Config.class) @WebAppConfiguration
class LearningControllerTest {
  @Configuration @EnableWebMvc @EnableWebSecurity
  @Import({SecurityConfig.class,LearningController.class,LearningAdminController.class,ApiErrors.class})
  static class Config {
    @Bean LearningService learning(){return mock(LearningService.class);}
    @Bean LearningDatasets datasets(){return mock(LearningDatasets.class);}
    @Bean LearningJobs jobs(){return mock(LearningJobs.class);}
  }
  @org.springframework.beans.factory.annotation.Autowired WebApplicationContext context;
  @org.springframework.beans.factory.annotation.Autowired LearningService service;
  MockMvc mvc;Actor owner=new Actor(UUID.randomUUID(),"owner","USER"),admin=new Actor(Actor.ADMIN_ID,"admin","ADMIN");
  @BeforeEach void setup(){reset(service);when(service.settings()).thenReturn(LearningService.Settings.defaults());mvc=MockMvcBuilders.webAppContextSetup(context).apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity()).build();}
  org.springframework.test.web.servlet.request.RequestPostProcessor actor(Actor actor){return authentication(UsernamePasswordAuthenticationToken.authenticated(actor,null,List.of(new SimpleGrantedAuthority("ROLE_"+actor.role()))));}
  @Test void learningDetailsRequireAdminAndEveryMutationRequiresCsrf() throws Exception {
    mvc.perform(get("/api/v1/learning/capabilities")).andExpect(status().isUnauthorized());
    for(String path:List.of("cases","reviews","datasets","jobs","config")) {
      mvc.perform(get("/api/v1/admin/learning/"+path).with(actor(owner))).andExpect(status().isForbidden());
      mvc.perform(get("/api/v1/admin/learning/"+path).with(actor(admin))).andExpect(status().isOk());
    }
    mvc.perform(post("/api/v1/learning/feedback").with(actor(owner)).contentType("application/json").content("{}")).andExpect(status().isForbidden());
    mvc.perform(put("/api/v1/admin/learning/config").with(actor(admin)).contentType("application/json").content("{}")).andExpect(status().isForbidden());
  }
  @Test void capabilitiesExposeSafeDefaultsAndMalformedFeedbackIsRejected() throws Exception {
    mvc.perform(get("/api/v1/learning/capabilities").with(actor(owner))).andExpect(status().isOk()).andExpect(jsonPath("$.captureEnabled").value(false)).andExpect(jsonPath("$.canCapture").value(false));
    mvc.perform(post("/api/v1/learning/feedback").with(actor(owner)).with(csrf()).contentType("application/json").content("{\"caseId\":\"bad\",\"kind\":\"ACCEPT\"}")).andExpect(status().isBadRequest());
    verify(service,never()).feedback(any(),any(),any(),any(),any());
    mvc.perform(put("/api/v1/admin/learning/config").with(actor(admin)).with(csrf()).contentType("application/json").content("{\"captureEnabled\":true}")).andExpect(status().isBadRequest());
  }
}
