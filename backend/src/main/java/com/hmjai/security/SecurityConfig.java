package com.hmjai.security;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.web.servlet.server.CookieSameSiteSupplier;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

@Configuration
public class SecurityConfig {
  @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }
  // JSON login uses AuthService; suppress Boot's unused generated-password login account.
  @Bean org.springframework.security.core.userdetails.UserDetailsService userDetailsService() {
    return username -> { throw new org.springframework.security.core.userdetails.UsernameNotFoundException("Use the account login API"); };
  }
  @Bean CookieSameSiteSupplier sessionSameSite() { return CookieSameSiteSupplier.ofStrict(); }
  @Bean HttpSessionSecurityContextRepository contextRepository() { return new HttpSessionSecurityContextRepository(); }
  @Bean HttpSessionCsrfTokenRepository csrfRepository() { return new HttpSessionCsrfTokenRepository(); }

  /** Existing optional bearer filter handles this loopback API; never consume browser sessions. */
  @Bean @Order(1) SecurityFilterChain integration(HttpSecurity http) throws Exception {
    return http.securityMatcher("/v1/**")
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .csrf(csrf -> csrf.disable())
        .requestCache(cache -> cache.disable())
        .authorizeHttpRequests(request -> request.anyRequest().permitAll()).build();
  }
  @Bean @Order(2) SecurityFilterChain browser(HttpSecurity http, HttpSessionCsrfTokenRepository csrf,
      HttpSessionSecurityContextRepository contexts) throws Exception {
    return http
        .securityContext(context -> context.securityContextRepository(contexts))
        .csrf(config -> config.csrfTokenRepository(csrf))
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
            .sessionFixation(fixation -> fixation.changeSessionId()))
        .requestCache(cache -> cache.disable())
        .logout(logout -> logout.disable())
        .authorizeHttpRequests(request -> request
            .dispatcherTypeMatchers(DispatcherType.ASYNC,DispatcherType.ERROR).permitAll()
            .requestMatchers("/api/v1/auth/csrf", "/api/v1/auth/login", "/api/v1/auth/register", "/api/v1/auth/guest").permitAll()
            .requestMatchers("/api/v1/admin/**", "/actuator/**").hasRole("ADMIN")
            .requestMatchers("/api/v1/knowledge/**").hasRole("ADMIN")
            .requestMatchers("/api/**").authenticated()
            .anyRequest().permitAll())
        .exceptionHandling(errors -> errors
            .authenticationEntryPoint((request,response,error) -> json(response,401,"UNAUTHORIZED","Sign in to continue"))
            .accessDeniedHandler((request,response,error) -> json(response,403,"FORBIDDEN","Permission denied or CSRF token missing or expired")))
        .build();
  }
  private static void json(jakarta.servlet.http.HttpServletResponse response,int status,String code,String message) throws java.io.IOException {
    response.setStatus(status);response.setContentType("application/json");
    response.getWriter().write("{\"code\":\""+code+"\",\"message\":\""+message+"\"}");
  }
}
