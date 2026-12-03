package com.hmjai.security;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class UserRepositoryTest {
  @Test void guestsHaveUniqueIdsAndPasswordDisabledUserRows() {
    var jdbc=mock(JdbcTemplate.class);
    var repository=new UserRepository(jdbc);
    var first=repository.createGuest();
    var second=repository.createGuest();
    assertThat(first.guest()).isTrue();
    assertThat(second.guest()).isTrue();
    assertThat(first.role()).isEqualTo("USER");
    assertThat(first.id()).isNotEqualTo(second.id());
    assertThat(first.username()).isNotEqualTo(second.username());
    verify(jdbc).update("INSERT INTO app_users(id,username,password_hash,role) VALUES (?,?,NULL,'USER')",first.id(),first.username());
    verify(jdbc).update("INSERT INTO app_users(id,username,password_hash,role) VALUES (?,?,NULL,'USER')",second.id(),second.username());
  }
}
