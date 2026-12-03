package com.hmjai;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Optional credentials for the loopback integration route; this never expands network access. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE+15)
public class ResponsesAuthFilter extends OncePerRequestFilter {
  private static final org.springframework.web.util.pattern.PathPattern INTEGRATION_ROUTES =
      org.springframework.web.util.pattern.PathPatternParser.defaultInstance.parse("/v1/**");
  private final AppProperties properties;
  public ResponsesAuthFilter(AppProperties properties) { this.properties=properties; }
  @Override protected boolean shouldNotFilter(HttpServletRequest request) {
    if(request.getMethod().equals("OPTIONS") || properties.getResponsesApiKey().isEmpty()) return true;
    // Use the same parsed/decoded segments and matrix-parameter rules as Spring MVC.
    return !INTEGRATION_ROUTES.matches(
        org.springframework.web.util.ServletRequestPathUtils.parseAndCache(request).pathWithinApplication());
  }
  @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,
      FilterChain chain) throws ServletException,IOException {
    String expected=properties.getResponsesApiKey();
    if(!expected.isEmpty()) {
      String supplied=request.getHeader("Authorization");
      if(supplied==null || !MessageDigest.isEqual(("Bearer "+expected).getBytes(StandardCharsets.UTF_8),
          supplied.getBytes(StandardCharsets.UTF_8))) {
        response.setStatus(401);response.setContentType("application/json");
        response.setHeader("WWW-Authenticate","Bearer");
        response.getWriter().write("{\"code\":\"UNAUTHORIZED\",\"message\":\"A valid integration API key is required\"}");
        return;
      }
    }
    chain.doFilter(request,response);
  }
}
