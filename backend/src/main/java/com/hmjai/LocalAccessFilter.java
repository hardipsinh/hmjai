package com.hmjai;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE+10)
public class LocalAccessFilter extends OncePerRequestFilter {
  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String host = request.getServerName(), origin = request.getHeader("Origin");
    boolean local = Set.of("127.0.0.1", "localhost", "::1", "[::1]").contains(host);
    boolean allowed =
        origin == null
            || sameOrigin(request, origin)
            || Set.of(
                    "http://localhost:5173",
                    "http://127.0.0.1:5173")
                .contains(origin);
    if (!local || !allowed) {
      response.setStatus(403);
      response.setContentType("application/json");
      response
          .getWriter()
          .write(
              "{\"code\":\"LOCAL_ONLY\",\"message\":\"Only local browser origins are permitted\"}");
      return;
    }
    if (origin != null) {
      response.setHeader("Access-Control-Allow-Origin", origin);
      response.setHeader("Access-Control-Allow-Credentials", "true");
      response.setHeader("Vary", "Origin");
      response.setHeader("Access-Control-Allow-Methods", "GET,POST,PUT,DELETE,OPTIONS");
      response.setHeader("Access-Control-Allow-Headers", "Content-Type,Accept,X-CSRF-TOKEN");
    }
    response.setHeader("X-Content-Type-Options", "nosniff");
    response.setHeader("Cache-Control", "no-store");
    if (request.getMethod().equals("OPTIONS")) {
      response.setStatus(204);
      return;
    }
    chain.doFilter(request, response);
  }

  private static boolean sameOrigin(HttpServletRequest request, String value) {
    try {
      var origin = new java.net.URI(value);
      int port = origin.getPort();
      if (port == -1) { port = "https".equals(origin.getScheme()) ? 443 : 80; }
      return request.getScheme().equals(origin.getScheme())
          && request.getServerName().equalsIgnoreCase(origin.getHost())
          && request.getServerPort() == port
          && origin.getRawUserInfo() == null
          && (origin.getRawPath() == null || origin.getRawPath().isEmpty())
          && origin.getRawQuery() == null
          && origin.getRawFragment() == null;
    } catch (java.net.URISyntaxException invalid) {
      return false;
    }
  }
}
