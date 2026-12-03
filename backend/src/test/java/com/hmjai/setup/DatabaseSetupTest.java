package com.hmjai.setup;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatabaseSetupTest {
  @Test void acceptsExplicitLocalSeparateApplicationDatabase() {
    var config = new DatabaseSetup.Settings("jdbc:postgresql://127.0.0.1:5432/postgres", "postgres", "admin-secret", "hmjai_test", "hmjai_test", "app-secret");
    assertThat(config.applicationUrl()).isEqualTo("jdbc:postgresql://127.0.0.1:5432/hmjai_test");
    assertThat(config.toString()).doesNotContain("admin-secret", "app-secret");
  }
  @Test void refusesAmbiguousRemoteOrSystemDatabaseAndSuperuserReuse() {
    for (String url : new String[]{"jdbc:postgresql:postgres", "jdbc:postgresql://remote:5432/postgres", "jdbc:postgresql://localhost/postgres"}) {
      assertThatThrownBy(() -> new DatabaseSetup.Settings(url,"postgres","secret","hmjai","hmjai","secret")).isInstanceOf(IllegalArgumentException.class);
    }
    for (String name : new String[]{"postgres", "template0", "template1", "hmjai;DROP DATABASE postgres"}) {
      assertThatThrownBy(() -> new DatabaseSetup.Settings("jdbc:postgresql://localhost:5432/postgres","postgres","secret",name,"hmjai","secret")).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new DatabaseSetup.Settings("jdbc:postgresql://localhost:5432/postgres","postgres","secret","hmjai","postgres","secret")).isInstanceOf(IllegalArgumentException.class);
  }
  @Test void quotesPasswordWithoutSqlInjectionOrBackslashAmbiguity() {
    assertThat(DatabaseSetup.passwordLiteral("p'ass\\word")).isEqualTo("E'p''ass\\\\word'");
  }
  @Test void rejectsExistingRoleWithAnyInheritedMembershipBeforeCreatingAnything() throws Exception {
    var connection=mock(java.sql.Connection.class);
    var statement=mock(java.sql.PreparedStatement.class);
    var rows=mock(java.sql.ResultSet.class);
    when(connection.prepareStatement(anyString())).thenAnswer(invocation -> {
      String sql=invocation.getArgument(0);
      // The database computes the predicate; fail if role membership is absent from that query.
      assertThat(sql).contains("pg_auth_members", "member", "r.oid");
      return statement;
    });
    when(statement.executeQuery()).thenReturn(rows);
    when(rows.next()).thenReturn(true);
    when(rows.getBoolean(1)).thenReturn(true);
    assertThatThrownBy(() -> DatabaseSetup.checkApplicationRole(connection,"hmjai_test"))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no inherited memberships");
    verify(statement).setString(1,"hmjai_test");
    verify(connection,never()).createStatement();
  }
}
