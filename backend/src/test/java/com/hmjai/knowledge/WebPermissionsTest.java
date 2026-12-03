package com.hmjai.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmjai.ApiErrors;
import com.hmjai.security.Actor;
import com.hmjai.security.SecurityConfig;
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
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(WebPermissionsTest.Config.class)
@WebAppConfiguration
class WebPermissionsTest {
    @Configuration @EnableWebMvc @EnableWebSecurity
    @Import({SecurityConfig.class,WebAdminController.class,WebCapabilitiesController.class,ApiErrors.class})
    static class Config {
        @Bean WebRepository webRepository() { return mock(WebRepository.class); }
        @Bean WebSettings webSettings() { return mock(WebSettings.class); }
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }
    }
    @org.springframework.beans.factory.annotation.Autowired WebApplicationContext context;
    @org.springframework.beans.factory.annotation.Autowired WebSettings settings;
    @org.springframework.beans.factory.annotation.Autowired WebRepository repository;
    private MockMvc mvc;
    private final Actor admin=new Actor(Actor.ADMIN_ID,"admin","ADMIN");
    private final Actor guest=new Actor(UUID.randomUUID(),"guest","USER",true);
    private org.springframework.test.web.servlet.request.RequestPostProcessor actor(Actor actor) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(actor,null,List.of(new SimpleGrantedAuthority("ROLE_"+actor.role()))));
    }
    @BeforeEach void setup() {
        reset(settings,repository);when(settings.get()).thenReturn(WebSettings.defaults());
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity()).build();
    }
    @Test void capabilityRequiresIdentityAndAllowsGuestsWithoutAdministrativeAccess() throws Exception {
        mvc.perform(get("/api/v1/web/capabilities")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/web/capabilities").with(actor(guest))).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false)).andExpect(jsonPath("$.guestEnabled").value(true));
        mvc.perform(get("/api/v1/admin/web/sources").with(actor(guest))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/web/config").with(actor(admin))).andExpect(status().isOk());
        verifyNoInteractions(repository);
    }
    @Test void reviewRequiresAdministratorAndCsrf() throws Exception {
        String body="{\"action\":\"APPROVE\",\"items\":[{\"revisionId\":\""+UUID.randomUUID()+"\",\"expectedVersion\":1}]}";
        mvc.perform(post("/api/v1/admin/web/sources/bulk").with(actor(guest)).with(csrf()).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/web/sources/bulk").with(actor(admin)).contentType("application/json").content(body)).andExpect(status().isForbidden());
        verifyNoInteractions(repository);
        when(repository.review(eq(admin),eq("APPROVE"),anyList())).thenReturn(List.of());
        mvc.perform(post("/api/v1/admin/web/sources/bulk").with(actor(admin)).with(csrf()).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isArray());
    }
    @Test void malformedConfigurationCannotPersistImplicitFlagsOrStringLimits() throws Exception {
        mvc.perform(put("/api/v1/admin/web/config").with(actor(admin)).with(csrf()).contentType("application/json")
                .content("{\"enabled\":true}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_WEB_SETTINGS"));
        verify(settings,never()).save(any());
    }
}
