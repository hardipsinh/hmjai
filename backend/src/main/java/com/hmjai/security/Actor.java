package com.hmjai.security;

import com.hmjai.ApiException;
import java.io.Serializable;
import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;

/** Immutable identity captured before dispatching inference to a virtual thread. */
public record Actor(UUID id, String username, String role, boolean guest) implements Serializable {
  public Actor(UUID id, String username, String role) { this(id,username,role,false); }
  public static final UUID ADMIN_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
  public static final Actor SYSTEM = new Actor(UUID.fromString("00000000-0000-0000-0000-000000000002"), "__integration__", "SYSTEM");

  public static Actor current() {
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication != null && authentication.getPrincipal() instanceof Actor actor) return actor;
    throw new ApiException("UNAUTHORIZED", "Sign in to continue", 401);
  }

  /** Used only by the stateless /v1 integration service entry point. */
  public static Actor currentOrSystem() {
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    return authentication != null && authentication.getPrincipal() instanceof Actor actor ? actor : SYSTEM;
  }
}
