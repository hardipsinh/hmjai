package com.hmjai.setup;

import java.sql.Connection;
import java.sql.SQLException;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Application-side prerequisite checks also apply when launched directly with java -jar. */
@Configuration(proxyBeanMethods = false)
public class DatabaseReadiness {
  @Bean
  FlywayMigrationStrategy databaseMigrationStrategy() {
    return flyway -> {
      try (var connection=flyway.getConfiguration().getDataSource().getConnection()) {
        validate(connection);
      } catch (SQLException error) {
        // Driver messages may include connection properties. Keep credentials out of diagnostics.
        throw new IllegalStateException("Database readiness failed (SQLState " + error.getSQLState()
            + "). Check HMJAI_DB_URL, HMJAI_DB_USER and HMJAI_DB_PASSWORD (or spring.datasource settings). "
            + "Start PostgreSQL; for a new database run scripts/setup-database.ps1 with setup credentials. "
            + "Docker is not required.");
      }
      // Flyway validates migration checksums and upgrades the schema before dependent beans start.
      flyway.migrate();
    };
  }

  static void validate(Connection connection) throws SQLException {
    try (var statement=connection.createStatement()) {
      statement.setQueryTimeout(5);
      try (var rows=statement.executeQuery("SELECT current_setting('server_version_num')::int, "
          + "EXISTS (SELECT 1 FROM pg_extension WHERE extname='vector')")) {
        if (!rows.next()) throw new IllegalStateException("Database prerequisite query returned no result.");
        if (rows.getInt(1)<170000) throw new IllegalStateException("PostgreSQL 17 or newer is required.");
        if (!rows.getBoolean(2)) throw new IllegalStateException("pgvector must be enabled in the configured application database. "
            + "Run scripts/setup-database.ps1 or ask your database administrator to install pgvector and run CREATE EXTENSION vector in that database.");
      }
    }
  }
}
