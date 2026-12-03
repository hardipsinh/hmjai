package com.hmjai.security;

import jakarta.servlet.http.*;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
  public record Credentials(String username,String password) {}
  private final AuthService auth;
  private final AuthThrottle throttle;
  private final HttpSessionSecurityContextRepository contexts;
  private final HttpSessionCsrfTokenRepository csrf;
  public AuthController(AuthService auth,AuthThrottle throttle,HttpSessionSecurityContextRepository contexts,HttpSessionCsrfTokenRepository csrf) {
    this.auth=auth;this.throttle=throttle;this.contexts=contexts;this.csrf=csrf;
  }
  @GetMapping("/csrf") public Map<String,String> csrf(CsrfToken token) {
    return Map.of("token",token.getToken(),"headerName",token.getHeaderName());
  }
  @GetMapping("/me") public Actor me() { return Actor.current(); }
  @PostMapping("/login") public Actor login(@RequestBody Credentials input,HttpServletRequest request,HttpServletResponse response) {
    throttle.attempt(request.getRemoteAddr(),"login");
    return signIn(auth.login(input.username(),input.password()),request,response);
  }
  @PostMapping("/register") @ResponseStatus(HttpStatus.CREATED)
  public Actor register(@RequestBody Credentials input,HttpServletRequest request,HttpServletResponse response) {
    throttle.attempt(request.getRemoteAddr(),"register");
    return signIn(auth.create(input.username(),input.password(),"USER"),request,response);
  }
  @PostMapping("/guest") @ResponseStatus(HttpStatus.CREATED)
  public Actor guest(HttpServletRequest request,HttpServletResponse response) {
    throttle.attempt(request.getRemoteAddr(),"guest");
    synchronized(request.getSession()) {
      // Read the saved session, not the request's earlier security-context snapshot:
      // an explicit login may have completed while this guest request was pending.
      Object saved=request.getSession().getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
      if(saved instanceof org.springframework.security.core.context.SecurityContext context
          && context.getAuthentication()!=null && context.getAuthentication().getPrincipal() instanceof Actor actor) {
        SecurityContextHolder.setContext(context);
        return actor;
      }
      return signIn(auth.guest(),request,response);
    }
  }
  private Actor signIn(Actor actor,HttpServletRequest request,HttpServletResponse response) {
    synchronized(request.getSession()) {
    request.changeSessionId();
    var context=SecurityContextHolder.createEmptyContext();
    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor,null,
        java.util.List.of(new SimpleGrantedAuthority("ROLE_"+actor.role()))));
    SecurityContextHolder.setContext(context);
    contexts.saveContext(context,request,response);
    csrf.saveToken(null,request,response);
    return actor;
    }
  }
  @PostMapping("/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
  public void logout(HttpServletRequest request,HttpServletResponse response) {
    var session=request.getSession(false);
    if(session!=null) session.invalidate();
    SecurityContextHolder.clearContext();
    csrf.saveToken(null,request,response);
    var cookie=new Cookie("JSESSIONID","");cookie.setHttpOnly(true);cookie.setSecure(request.isSecure());
    cookie.setPath(request.getContextPath().isEmpty()?"/":request.getContextPath());cookie.setMaxAge(0);cookie.setAttribute("SameSite","Strict");
    response.addCookie(cookie);
  }
}
