# One Spring Boot process for end users

For the full step-by-step handoff, read [README-INSTALLATION.md](../README-INSTALLATION.md), including database provisioning, concrete target configuration, first admin login and troubleshooting.

The release contains the compiled React UI inside the Spring Boot JAR. Java serves chat, administration and APIs on the same port. Node, npm, Maven and Vite are build/development tools, not installed services. EMBEDDED loads the verified Windows llama.cpp libraries inside the JVM; it does not launch llama-server or Ollama.

## What "one bundle" contains

An extracted Windows x64 distribution contains:

```text
backend/target/hmjai-0.1.0.jar     Spring Boot, compiled UI, migrations
config/application.properties    Editable installation configuration
.local/tools/java-runtime25/     Compact Java 25 runtime
.local/tools/llama-b11960-vulkan/ Verified native DLLs
models/                         Chat and embedding GGUFs (offline bundle)
docs/                           Installation and operation instructions
portable-manifest.json          Inventory and SHA-256 checksums
```

The small package omits GGUF models; acquire/copy the pinned models separately. The offline bundle includes them. PostgreSQL 17+ with pgvector remains a separately running prerequisite. A JVM executable, operating-system-specific native libraries and memory-mapped GGUF files cannot be used directly from inside a JAR. Keeping these in one installation folder also allows replacing a model without rebuilding the application.

## Launch without PowerShell

Extract the bundle into a writable folder and open a terminal in its root. Java uses this working directory for Spring's standard `config/application.properties` discovery and the default model/library paths. Supply the application database password and first-install administrator credentials through environment variables, or edit the external properties file with restricted file permissions. Database role/database provisioning is a one-time prerequisite; table creation/upgrades remain automatic through Flyway.

With Java 25 available in this terminal:

```text
java -jar backend/target/hmjai-0.1.0.jar --server.port=8091
```

Without globally installed Java, in Windows Command Prompt use the bundled runtime:

```bat
.local\tools\java-runtime25\bin\java.exe -jar backend\target\hmjai-0.1.0.jar --server.port=8091
```

In PowerShell, prefix that command with `&` if the Java executable path is quoted. No start.ps1, frontend process, runtime.json or .env parser is required for direct launch. Java does not automatically load `.env`; use environment variables or `config/application.properties`. Omitting `--server.port` uses 8080 (or `PORT`). Open `http://127.0.0.1:8091/` and `/admin` on the selected port. Stop a foreground process with Ctrl+C.

Database properties can also be supplied with `--spring.datasource.url` and `--spring.datasource.username`; avoid passwords in command-line arguments. Set `HMJAI_ADMIN_USERNAME` and `HMJAI_ADMIN_PASSWORD` only for the first startup of a fresh database, then remove the seed password. See [database startup](database-startup.md) for setup and migration behavior. Do not copy a development `.env` into a release.

The executable JAR manifest grants native access to its unnamed modules on Java 25, so a direct `-jar` launch needs no separate native-access flag. Windows socket-directory setup now runs in the application before Spring Boot. An explicit JVM `-Djdk.net.unixdomain.tmpdir=...` takes precedence, followed by `HMJAI_SOCKET_DIR`; otherwise the application creates `.local/sockets` under the working directory. Use a short installation path if Windows socket path-length limits are encountered.

For another working directory, specify `--spring.config.additional-location=file:/absolute/installation/config/` and use absolute model/native paths in that configuration. Existing saved admin settings in PostgreSQL remain authoritative; after moving an existing database to another machine, update saved model paths through Administration. Configuration defaults do not silently overwrite saved settings.

## Restart and integrity

Direct-JAR processes are unmanaged by the older owned-process launcher. The admin restart action reports unavailable; restart from your terminal or a service manager. This avoids guessing ownership or stopping another Java application. The optional verified Windows PowerShell launcher still supports its existing managed restart workflow.

Direct launch checks the native DLLs against the pinned manifest and computes model identity, but does not perform the portable launcher's whole-folder inventory check. Verify `portable-manifest.json` and the release archive checksum before deploying, or use `start-portable.ps1 -VerifyIntegrity` for that check. Keep writable private application data and credentials outside redistributed archives.

## Linux status

The JAR/UI and PostgreSQL JDBC driver are portable Java components. The current inference binding and packaged runtime are **Windows x64 only**: DLL verification, ABI validation, server executable validation and Vulkan selection still enforce that platform. A Linux .sh wrapper cannot make this distribution run local inference. Linux support requires verified Linux Java/native artifacts, ABI/backend and launcher changes, and real inference/cancellation/embedding tests on Linux. No Linux bundle is claimed as supported by this release. The supported end-user route is one Windows Java process; no separate Node service is needed.
