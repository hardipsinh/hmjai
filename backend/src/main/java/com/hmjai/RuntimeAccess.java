package com.hmjai;

import java.security.SecureRandom;
import java.util.HexFormat;

/** Process-local access secret for native servers. Never expose it through browser APIs or logs. */
public final class RuntimeAccess {
  private static final String KEY = createKey();

  private RuntimeAccess() {}

  private static String createKey() {
    byte[] bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    return HexFormat.of().formatHex(bytes);
  }

  public static String apiKey() {
    return KEY;
  }
}
