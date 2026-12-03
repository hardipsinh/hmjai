# Database configuration and startup

PostgreSQL is an external prerequisite. HMJ AI connects directly to an existing server; Docker is not required. The application never starts, stops or replaces a shared PostgreSQL server.

## Configuration

Spring Boot defaults are in `backend/src/main/resources/application.yml`. Keep machine-specific values outside the JAR. The project launchers load the ignored root `.env` (existing process environment values take precedence):

```dotenv
HMJAI_DB_URL=jdbc:postgresql://127.0.0.1:5432/hmjai
HMJAI_DB_USER=hmjai
HMJAI_DB_PASSWORD=replace-with-your-application-role-password
```

Use an application database name after the port; `jdbc:postgresql://localhost:5432/` alone does not select the intended HMJ AI database. A remote database URL also works when that server permits the connection; configure TLS according to your database administrator's requirements.

```powershell
.\scripts\start.ps1 -Port 8091
```

For a direct Java launch, Spring Boot does not automatically load `.env`. Set the environment first, or use an external Spring configuration file:

```powershell
$env:HMJAI_DB_URL='jdbc:postgresql://127.0.0.1:5432/hmjai'
$env:HMJAI_DB_USER='hmjai'
# Supply HMJAI_DB_PASSWORD securely in this process environment.
& 'C:\path\to\java\bin\java.exe' --enable-native-access=ALL-UNNAMED -jar backend/target/hmjai-0.1.0.jar --server.port=8091 --spring.config.additional-location=optional:file:./config/
```

An external `config/application.yml` can define `spring.datasource.url`, `username` and `password` instead. Restrict access to files containing credentials. All other model/runtime settings must also be configured for a direct launch; the standard launcher prepares them automatically. Spring command-line datasource overrides are supported but avoid passwords in command lines or shell history.

## Checks on every application startup

1. The launcher optionally probes the host/port in `HMJAI_DB_URL`, without Node. Driver-specific/multiple-host URL forms are deferred to JDBC. This is a reachability check, not authentication.
2. Spring Boot creates its JDBC pool using the effective datasource settings and authenticates as the application account.
3. Before migrations, the application checks PostgreSQL 17+ and that pgvector is enabled in the selected database. Missing prerequisites stop startup with an actionable error.
4. Flyway validates applied migration checksums and applies pending versioned migrations. Existing data is preserved; edited applied migrations or migration failures stop startup.
5. Dependent application components initialize, then the launcher waits for HTTP readiness. Model loading has a separate runtime health status.

`-SkipDatabase` skips step 1 only. Direct Java launch and portable launch still perform steps 2–5. Normal startup does not create databases/roles, install PostgreSQL, repair migrations or use administrator credentials. At runtime, protected Management/health provides datasource diagnostics; database outages are not automatically repaired.

## First installation

Install PostgreSQL 17+ and the pgvector extension files on the database server first. For a local server, run the explicit setup command using administrator credentials when prompted:

```powershell
.\scripts\setup-database.ps1 -Database hmjai -ApplicationUser hmjai
```

Setup creates only the dedicated application role/database if absent, enables pgvector and verifies the application credentials. Setup credentials are not saved. Put the application account credentials in the target environment or `.env`, then start normally. For a remote database, ask its administrator to provision the dedicated database/role and enable `CREATE EXTENSION vector` there; the setup helper intentionally targets localhost only.

Repeated startup upgrades the schema through Flyway without provisioning again. Back up the database before deployment upgrades. Roll back using a compatible application version and an approved database restore plan; never edit applied migrations or enable automatic clean/repair to bypass validation.
