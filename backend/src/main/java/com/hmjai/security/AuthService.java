package com.hmjai.security;

import com.hmjai.ApiException;
import java.util.Locale;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService implements ApplicationRunner {
  private final UserRepository users;
  private final PasswordEncoder passwords;
  private final Environment environment;
  private final String dummyHash;
  public AuthService(UserRepository users, PasswordEncoder passwords, Environment environment) {
    this.users=users;this.passwords=passwords;this.environment=environment;
    dummyHash=passwords.encode(java.util.UUID.randomUUID().toString());
  }
  @Override public void run(ApplicationArguments args) {
    if (!users.adminNeedsSeed()) return;
    String username=environment.getProperty("HMJAI_ADMIN_USERNAME"), password=environment.getProperty("HMJAI_ADMIN_PASSWORD");
    if (username == null || password == null)
      throw new IllegalStateException("Initial administrator setup requires HMJAI_ADMIN_USERNAME and HMJAI_ADMIN_PASSWORD environment variables");
    users.seed(username(username),passwords.encode(password(password)));
  }
  public Actor login(String username,String password) {
    var account=users.find(username(username));
    boolean valid=password != null && password.length() <= 72
        && passwords.matches(password,account.map(UserRepository.Account::passwordHash).filter(java.util.Objects::nonNull).orElse(dummyHash));
    if (!valid || account.isEmpty() || account.get().passwordHash() == null || "SYSTEM".equals(account.get().actor().role()))
      throw new ApiException("UNAUTHORIZED","Invalid username or password",401);
    return account.get().actor();
  }
  public Actor create(String username,String password,String role) {
    if (!java.util.Set.of("ADMIN","USER").contains(role))
      throw new ApiException("INVALID_INPUT","Role must be ADMIN or USER",400);
    try { return users.create(username(username),passwords.encode(password(password)),role); }
    catch(DuplicateKeyException exists) { throw new ApiException("USERNAME_UNAVAILABLE","Username is unavailable",409); }
  }
  public Actor guest() { return users.createGuest(); }
  private static String username(String value) {
    if(value==null || !value.matches("[A-Za-z0-9][A-Za-z0-9_.-]{2,63}"))
      throw new ApiException("INVALID_INPUT","Username must have 3 to 64 letters, digits, dots, underscores or hyphens",400);
    return value.toLowerCase(Locale.ROOT);
  }
  private static String password(String value) {
    if(value==null || value.length()<8 || value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72)
      throw new ApiException("INVALID_INPUT","Password must have at least 8 characters and at most 72 UTF-8 bytes",400);
    return value;
  }
}
