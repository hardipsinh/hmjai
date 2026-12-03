package com.hmjai.setup;

import java.sql.*;
import java.util.*;

/** Explicit installer utility. Never discovered or called during normal application startup. */
public final class DatabaseSetup {
  public record Settings(String adminUrl, String adminUser, String adminPassword,
                         String database, String username, String password) {
    public Settings {
      if (adminUrl == null || !adminUrl.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1|\\[::1\\]):[0-9]+/postgres"))
        throw new IllegalArgumentException("Use an explicit localhost PostgreSQL admin URL with port and /postgres.");
      for (String name : new String[]{database, username}) {
        if (name == null || !name.matches("[a-z][a-z0-9_]{0,62}") || Set.of("postgres", "template0", "template1").contains(name))
          throw new IllegalArgumentException("Use a separate application database and role with lowercase letters, digits and underscores.");
      }
      if (username.equals(adminUser)) throw new IllegalArgumentException("Application role must differ from the setup administrator.");
      if (adminUser == null || adminUser.isBlank() || adminPassword == null || adminPassword.isBlank() || password == null || password.isBlank())
        throw new IllegalArgumentException("Administrator and application credentials are required.");
    }
    public String applicationUrl() { return adminUrl.substring(0, adminUrl.length()-8) + database; }
    @Override public String toString() { return "DatabaseSetup[database="+database+", username="+username+"]"; }
  }

  static String passwordLiteral(String value) { return "E'" + value.replace("\\", "\\\\").replace("'", "''") + "'"; }

  static boolean checkApplicationRole(Connection admin, String username) throws SQLException {
    try (var query=admin.prepareStatement("SELECT r.rolsuper OR r.rolcreatedb OR r.rolcreaterole OR r.rolreplication OR r.rolbypassrls OR NOT r.rolcanlogin OR EXISTS (SELECT 1 FROM pg_auth_members m WHERE m.member=r.oid) FROM pg_roles r WHERE r.rolname=?")) {
      query.setString(1,username);
      try (var rows=query.executeQuery()) {
        boolean roleExists=rows.next();
        if (roleExists && rows.getBoolean(1)) throw new IllegalArgumentException("Existing application role has privileges or role memberships; choose a dedicated login role with no inherited memberships.");
        return roleExists;
      }
    }
  }

  public static void provision(Settings settings) throws SQLException {
    try (var admin=DriverManager.getConnection(settings.adminUrl(), settings.adminUser(), settings.adminPassword())) {
      try (var statement=admin.createStatement(); var rows=statement.executeQuery("SHOW server_version_num")) {
        rows.next();
        if (rows.getInt(1)<170000) throw new IllegalArgumentException("PostgreSQL 17 or newer is required.");
      }
      try (var statement=admin.createStatement(); var rows=statement.executeQuery("SELECT 1 FROM pg_available_extensions WHERE name='vector'")) {
        if (!rows.next()) throw new IllegalArgumentException("Install the pgvector extension files on the PostgreSQL server before running setup.");
      }
      boolean roleExists=checkApplicationRole(admin,settings.username());
      boolean databaseExists;
      try (var query=admin.prepareStatement("SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname=?")) {
        query.setString(1,settings.database());
        try (var rows=query.executeQuery()) {
          databaseExists=rows.next();
          if (databaseExists && !settings.username().equals(rows.getString(1)))
            throw new IllegalArgumentException("Existing database belongs to a different role; no ownership or contents were changed.");
        }
      }
      // Validate both identities before creating anything. Existing roles are never changed.
      if (!roleExists) try (var statement=admin.createStatement()) {
        statement.execute("CREATE ROLE \""+settings.username()+"\" LOGIN PASSWORD "+passwordLiteral(settings.password()));
      }
      if (!databaseExists) try (var statement=admin.createStatement()) {
        statement.execute("CREATE DATABASE \""+settings.database()+"\" OWNER \""+settings.username()+"\"");
      }
    }
    // The server must already have the pgvector extension installed; this creates it only in the selected DB.
    try (var admin=DriverManager.getConnection(settings.applicationUrl(),settings.adminUser(),settings.adminPassword());
         var statement=admin.createStatement()) {
      statement.execute("CREATE EXTENSION IF NOT EXISTS vector");
    }
    try (var app=DriverManager.getConnection(settings.applicationUrl(),settings.username(),settings.password());
         var statement=app.createStatement(); var rows=statement.executeQuery("SELECT '[1,2,3]'::vector(3)")) {
      if (!rows.next()) throw new SQLException("pgvector validation did not return a row");
    }
  }

  public static void main(String[] args) {
    try {
      if (args.length!=4) throw new IllegalArgumentException("Expected admin JDBC URL, admin username, application database and application username.");
      var settings=new Settings(args[0],args[1],System.getenv("HMJAI_SETUP_ADMIN_PASSWORD"),args[2],args[3],System.getenv("HMJAI_DB_PASSWORD"));
      provision(settings);
      System.out.println("Database role, database and pgvector are ready. Normal application startup applies Flyway migrations.");
    } catch (SQLException error) {
      System.err.println("Database setup failed (SQLState "+error.getSQLState()+"). Check PostgreSQL connectivity, credentials and pgvector installation.");
      System.exit(1);
    } catch (IllegalArgumentException error) {
      System.err.println(error.getMessage());
      System.exit(1);
    }
  }
}
