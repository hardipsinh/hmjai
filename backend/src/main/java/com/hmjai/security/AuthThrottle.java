package com.hmjai.security;

import com.hmjai.ApiException;
import java.time.Clock;
import java.util.*;
import org.springframework.stereotype.Component;

/** Bounded per-IP attempt windows; no unbounded attacker-controlled key storage. */
@Component
public class AuthThrottle {
  private record Window(long start, int attempts) {}
  private final Map<String,Window> windows = new HashMap<>();
  private final Clock clock;
  public AuthThrottle() { this(Clock.systemUTC()); }
  AuthThrottle(Clock clock) { this.clock = clock; }
  public synchronized void attempt(String address, String operation) {
    long now = clock.millis();
    windows.entrySet().removeIf(entry -> now-entry.getValue().start() >= 60_000);
    String key = operation+":"+address;
    Window previous = windows.get(key);
    if ((previous == null && windows.size() >= 4096) || (previous != null && previous.attempts() >= 10))
      throw new ApiException("RATE_LIMITED", "Too many attempts. Retry in a minute.", 429);
    windows.put(key,new Window(previous == null ? now : previous.start(),previous == null ? 1 : previous.attempts()+1));
  }
}
