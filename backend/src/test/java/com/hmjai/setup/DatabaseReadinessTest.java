package com.hmjai.setup;

import java.sql.*;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.Configuration;
import org.junit.jupiter.api.Test;
import javax.sql.DataSource;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatabaseReadinessTest {
  @Test void checksPrerequisitesBeforeMigrating() throws Exception {
    var source=mock(DataSource.class);
    var connection=mock(Connection.class);
    var statement=mock(Statement.class);
    var rows=mock(ResultSet.class);
    var flyway=mock(Flyway.class);
    var config=mock(Configuration.class);
    when(flyway.getConfiguration()).thenReturn(config);
    when(config.getDataSource()).thenReturn(source);
    when(source.getConnection()).thenReturn(connection);
    when(connection.createStatement()).thenReturn(statement);
    when(statement.executeQuery(anyString())).thenReturn(rows);
    when(rows.next()).thenReturn(true);
    when(rows.getInt(1)).thenReturn(170000);
    when(rows.getBoolean(2)).thenReturn(true);
    new DatabaseReadiness().databaseMigrationStrategy().migrate(flyway);
    var order=inOrder(connection,flyway);
    order.verify(connection).close();
    order.verify(flyway).migrate();
  }

  @Test void refusesOldServerOrMissingVectorWithoutMigrating() throws Exception {
    for (int version : new int[]{160000,170000}) {
      var connection=mock(Connection.class);
      var statement=mock(Statement.class);
      var rows=mock(ResultSet.class);
      when(connection.createStatement()).thenReturn(statement);
      when(statement.executeQuery(anyString())).thenReturn(rows);
      when(rows.next()).thenReturn(true);
      when(rows.getInt(1)).thenReturn(version);
      when(rows.getBoolean(2)).thenReturn(false);
      assertThatThrownBy(() -> DatabaseReadiness.validate(connection))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining(version<170000 ? "PostgreSQL 17" : "pgvector");
    }
  }

  @Test void connectionFailureGivesSafeActionableError() throws Exception {
    var flyway=mock(Flyway.class);
    var config=mock(Configuration.class);
    var source=mock(DataSource.class);
    when(flyway.getConfiguration()).thenReturn(config);
    when(config.getDataSource()).thenReturn(source);
    when(source.getConnection()).thenThrow(new SQLException("password=secret jdbc:private", "28P01"));
    assertThatThrownBy(() -> new DatabaseReadiness().databaseMigrationStrategy().migrate(flyway))
        .hasMessageContaining("28P01", "HMJAI_DB_URL", "setup-database.ps1")
        .hasMessageNotContaining("secret").hasMessageNotContaining("jdbc:private").hasNoCause();
    verify(flyway,never()).migrate();
  }
}
