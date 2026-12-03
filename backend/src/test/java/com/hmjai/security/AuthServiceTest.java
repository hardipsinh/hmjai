package com.hmjai.security;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.util.*;
import com.hmjai.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class AuthServiceTest {
  @Test void guestCreationCannotRequestPrivilegesOrRecoverAnOldSessionByLogin() {
    var users=mock(UserRepository.class);
    var guest=new Actor(UUID.randomUUID(),"__guest_"+UUID.randomUUID(),"USER",true);
    when(users.createGuest()).thenReturn(guest);
    var service=new AuthService(users,new BCryptPasswordEncoder(4),new MockEnvironment());
    assertThat(service.guest()).isEqualTo(guest);
    assertThatThrownBy(()->service.login(guest.username(),"test-password")).isInstanceOf(ApiException.class);
    verify(users).createGuest();
    verify(users,never()).create(anyString(),anyString(),anyString());
  }

  @Test void hashesPasswordsNormalizesUsernamesAndDoesNotReturnSecrets() {
    var users=mock(UserRepository.class);
    var passwords=new BCryptPasswordEncoder(4);
    var service=new AuthService(users,passwords,new MockEnvironment());
    var actor=new Actor(UUID.randomUUID(),"newuser","USER");
    when(users.create(eq("newuser"),anyString(),eq("USER"))).thenReturn(actor);
    assertThat(service.create("NewUser","test-password","USER")).isEqualTo(actor);
    var hash=org.mockito.ArgumentCaptor.forClass(String.class);
    verify(users).create(eq("newuser"),hash.capture(),eq("USER"));
    assertThat(hash.getValue()).isNotEqualTo("test-password");
    assertThat(passwords.matches("test-password",hash.getValue())).isTrue();
    when(users.find("newuser")).thenReturn(Optional.of(new UserRepository.Account(actor,hash.getValue())));
    assertThat(service.login("NewUser","test-password")).isEqualTo(actor);
    assertThatThrownBy(()->service.login("newuser","wrong-password")).isInstanceOf(ApiException.class);
  }
  @Test void seedIsOneTimeAndRejectsMissingEnvironmentWithoutChangingDatabase() {
    var users=mock(UserRepository.class);
    var service=new AuthService(users,new BCryptPasswordEncoder(4),new MockEnvironment());
    when(users.adminNeedsSeed()).thenReturn(false);
    service.run(null);
    verify(users,never()).seed(anyString(),anyString());
    when(users.adminNeedsSeed()).thenReturn(true);
    assertThatThrownBy(()->service.run(null)).isInstanceOf(IllegalStateException.class);
    verify(users,never()).seed(anyString(),anyString());
  }
  @Test void throttleHasFiniteWindowAndBoundedAttempts() {
    var throttle=new AuthThrottle(java.time.Clock.fixed(java.time.Instant.EPOCH,java.time.ZoneOffset.UTC));
    for(int i=0;i<10;i++) throttle.attempt("127.0.0.1","login");
    assertThatThrownBy(()->throttle.attempt("127.0.0.1","login"))
        .isInstanceOfSatisfying(ApiException.class,error -> assertThat(error.status).isEqualTo(429));
  }
}
