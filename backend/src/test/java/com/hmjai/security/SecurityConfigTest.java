package com.hmjai.security;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.hmjai.ApiErrors;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

@SpringJUnitConfig(SecurityConfigTest.Config.class)
@WebAppConfiguration
class SecurityConfigTest {
  @Configuration @EnableWebMvc @EnableWebSecurity
  @Import({SecurityConfig.class,AuthController.class,UserController.class,ApiErrors.class,Routes.class})
  static class Config {
    @Bean AuthService authService() { return mock(AuthService.class); }
    @Bean UserRepository users() { return mock(UserRepository.class); }
    @Bean AuthThrottle throttle() { return new AuthThrottle(); }
  }
  @RestController static class Routes {
    @GetMapping({"/api/v1/conversations","/api/v1/admin/calls","/api/v1/knowledge/sources","/actuator/env"})
    public Map<String,String> route() { return Map.of("ok","yes"); }
    @PostMapping({"/v1/responses","/api/v1/responses"}) public Map<String,String> integration() { return Map.of("ok","yes"); }
    @PostMapping({"/api/v1/knowledge/sources","/api/v1/knowledge/text"}) public Map<String,String> source() { return Map.of("ok","yes"); }
    @GetMapping("/api/v1/knowledge/text/{id}") public Map<String,String> text() { return Map.of("ok","yes"); }
    @PutMapping("/api/v1/knowledge/text/{id}") public Map<String,String> editText() { return Map.of("ok","yes"); }
  }
  @org.springframework.beans.factory.annotation.Autowired WebApplicationContext context;
  @org.springframework.beans.factory.annotation.Autowired AuthService auth;
  @org.springframework.beans.factory.annotation.Autowired UserRepository users;
  MockMvc mvc;
  final Actor normal=new Actor(UUID.randomUUID(),"normal","USER");
  final Actor admin=new Actor(Actor.ADMIN_ID,"administrator","ADMIN");
  @BeforeEach void setup() {
    reset(auth,users);
    mvc=MockMvcBuilders.webAppContextSetup(context).apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity()).build();
  }
  private org.springframework.test.web.servlet.request.RequestPostProcessor actor(Actor actor) {
    return authentication(UsernamePasswordAuthenticationToken.authenticated(actor,null,List.of(new SimpleGrantedAuthority("ROLE_"+actor.role()))));
  }
  @Test void anonymousHistoryAndMeRequireLoginWhileCsrfBootstrapIsPublic() throws Exception {
    mvc.perform(get("/api/v1/conversations")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andExpect(jsonPath("$.token").isString()).andExpect(jsonPath("$.headerName").value("X-CSRF-TOKEN"));
  }
  @Test void adminSurfacesAndSharedKnowledgeWritesDenyOrdinaryUsers() throws Exception {
    for(String path:List.of("/api/v1/admin/calls","/api/v1/admin/users","/api/v1/knowledge/sources","/actuator/env")) {
      mvc.perform(get(path).with(actor(normal))).andExpect(status().isForbidden());
      mvc.perform(get(path).with(actor(admin))).andExpect(status().isOk());
    }
    mvc.perform(post("/api/v1/knowledge/sources").with(actor(normal)).with(csrf())).andExpect(status().isForbidden());
    mvc.perform(post("/api/v1/knowledge/sources").with(actor(admin)).with(csrf())).andExpect(status().isOk());
    mvc.perform(post("/api/v1/knowledge/text").with(actor(normal)).with(csrf())).andExpect(status().isForbidden());
    mvc.perform(post("/api/v1/knowledge/text").with(actor(admin)).with(csrf())).andExpect(status().isOk());
    mvc.perform(post("/api/v1/knowledge/text").with(actor(admin))).andExpect(status().isForbidden());
  }
  @Test void loginRegistrationAndAdminWritesRequireCsrf() throws Exception {
    for(String path:List.of("/api/v1/auth/login","/api/v1/auth/register","/api/v1/auth/guest","/api/v1/auth/logout","/api/v1/admin/users"))
      mvc.perform(post(path).with(actor(admin)).contentType("application/json").content("{\"username\":\"test\",\"password\":\"test-password\"}")).andExpect(status().isForbidden());
    verifyNoInteractions(auth);
  }
  @Test void readingAndEditingFullTextRequiresAdminAndEditingRequiresCsrf() throws Exception {
    String path="/api/v1/knowledge/text/"+UUID.randomUUID();
    var guest=new Actor(UUID.randomUUID(),"guest","USER",true);
    mvc.perform(get(path)).andExpect(status().isUnauthorized());
    for(var actor:List.of(normal,guest)) {
      mvc.perform(get(path).with(actor(actor))).andExpect(status().isForbidden());
      mvc.perform(put(path).with(actor(actor)).with(csrf())).andExpect(status().isForbidden());
    }
    mvc.perform(get(path).with(actor(admin))).andExpect(status().isOk());
    mvc.perform(put(path).with(actor(admin))).andExpect(status().isForbidden());
    mvc.perform(put(path).with(actor(admin)).with(csrf())).andExpect(status().isOk());
  }
  @Test void registrationForcesUserAndNeverReturnsPassword() throws Exception {
    when(auth.create("normal","test-password","USER")).thenReturn(normal);
    mvc.perform(post("/api/v1/auth/register").with(csrf()).contentType("application/json")
        .content("{\"username\":\"normal\",\"password\":\"test-password\",\"role\":\"ADMIN\"}"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("USER"))
        .andExpect(jsonPath("$.password").doesNotExist()).andExpect(jsonPath("$.passwordHash").doesNotExist());
    verify(auth).create("normal","test-password","USER");
  }
  @Test void integrationIsStatelessAndCsrfExemptEvenWithBrowserSession() throws Exception {
    mvc.perform(post("/v1/responses").with(actor(admin))).andExpect(status().isOk());
    mvc.perform(post("/v1/responses")).andExpect(status().isOk());
  }
  @Test void browserCompatibilityRequiresIdentityAndCsrf() throws Exception {
    mvc.perform(post("/api/v1/responses").with(csrf())).andExpect(status().isUnauthorized());
    mvc.perform(post("/api/v1/responses").with(actor(normal))).andExpect(status().isForbidden());
    mvc.perform(post("/api/v1/responses").with(actor(normal)).with(csrf())).andExpect(status().isOk());
  }
  @Test void meReturnsOnlyPublicIdentity() throws Exception {
    mvc.perform(get("/api/v1/auth/me").with(actor(normal))).andExpect(status().isOk())
        .andExpect(jsonPath("$.username").value("normal")).andExpect(jsonPath("$.role").value("USER"))
        .andExpect(jsonPath("$.password").doesNotExist()).andExpect(jsonPath("$.passwordHash").doesNotExist());
  }
  @Test void lateGuestEntryNeverReplacesAnAuthenticatedSession() throws Exception {
    when(auth.login("normal","test-password")).thenReturn(normal);
    var login=mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType("application/json")
        .content("{\"username\":\"normal\",\"password\":\"test-password\"}"))
        .andExpect(status().isOk()).andReturn();
    var session=(org.springframework.mock.web.MockHttpSession)login.getRequest().getSession(false);
    mvc.perform(post("/api/v1/auth/guest").session(session).with(csrf()))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(normal.id().toString()))
        .andExpect(jsonPath("$.guest").value(false));
    mvc.perform(get("/api/v1/auth/me").session(session))
        .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(normal.id().toString()));
    verify(auth,never()).guest();
  }
  @Test void guestEntryCreatesAnIsolatedUserSessionWithoutAdministrativePermissions() throws Exception {
    var first=new Actor(UUID.randomUUID(),"__guest_first","USER",true);
    var second=new Actor(UUID.randomUUID(),"__guest_second","USER",true);
    when(auth.guest()).thenReturn(first,second);
    var firstResult=mvc.perform(post("/api/v1/auth/guest").with(csrf()))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.guest").value(true))
        .andExpect(jsonPath("$.role").value("USER")).andExpect(jsonPath("$.password").doesNotExist()).andReturn();
    var secondResult=mvc.perform(post("/api/v1/auth/guest").with(csrf()))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(second.id().toString())).andReturn();
    var firstSession=(org.springframework.mock.web.MockHttpSession)firstResult.getRequest().getSession(false);
    var secondSession=(org.springframework.mock.web.MockHttpSession)secondResult.getRequest().getSession(false);
    mvc.perform(get("/api/v1/auth/me").session(firstSession))
        .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(first.id().toString())).andExpect(jsonPath("$.guest").value(true));
    mvc.perform(get("/api/v1/auth/me").session(secondSession))
        .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(second.id().toString()));
    mvc.perform(get("/api/v1/conversations").session(firstSession)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/admin/users").session(firstSession)).andExpect(status().isForbidden());
    mvc.perform(get("/actuator/env").session(firstSession)).andExpect(status().isForbidden());
    mvc.perform(post("/api/v1/auth/logout").session(firstSession).with(csrf())).andExpect(status().isNoContent());
    org.assertj.core.api.Assertions.assertThat(firstSession.isInvalid()).isTrue();
    mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
  }
}
