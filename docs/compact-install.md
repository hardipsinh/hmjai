# Compact Windows installation

New distributions also support [direct-JAR operation](direct-jar-install.md), using the included `config/application.properties`. From the extracted root, run `java -jar backend/target/hmjai-0.1.0.jar --server.port=8091` with Java 25, or invoke the bundled compact Java executable. Node and PowerShell are not required for normal application startup. The pinned native distribution remains Windows x64 only.

Database configuration and automatic startup checks are documented in [database startup](database-startup.md). Docker is not required for an existing PostgreSQL server. New builds validate PostgreSQL 17+, enabled pgvector and Flyway migrations even when the launcher's optional address probe is skipped.

Application port defaults to 8080. Use `./scripts/start-portable.ps1 -VerifyIntegrity -Port 8091` to serve UI/API at `http://127.0.0.1:8091` and administration at `/admin`. Admin restart preserves the selected port. See [port selection and conflict handling](operations.md#select-the-application-port). This option is included in future rebuilt packages; old sealed archives are unchanged.

The installed application serves its UI and API at `http://127.0.0.1:8080`, with administration at `/admin`. Windows x64 is required for the pinned llama.cpp b11960 native backend. PostgreSQL 17 or newer with the pgvector extension files installed is a prerequisite; the package does not contain a PostgreSQL server. Vulkan GPU execution also requires a compatible GPU and installed Vulkan driver. CPU execution remains available.

An **app-only** package contains the application JAR (including the built UI), a compact Java 25 runtime, the pinned native backend, launch/setup/model scripts and licenses. A **full offline** package additionally contains only the default Qwen3 4B Instruct 2507 Q4_K_M and BGE small Q8 models. Neither package installs Node, npm dependencies, Maven, a compiler/full JDK, database contents, `.env`, logs or user histories. Optional candidate models require explicit packaging flags and a verified SHA-256.

## Build and package on the development machine

The build machine requires the pinned full JDK, Node and dependencies configured by `bootstrap.ps1`. Build frontend assets before Maven copies them into the application JAR. This command builds and tests without changing running services:

```powershell
.\scripts\build-compact.ps1
```

`build-java-runtime.ps1` verifies the full build JDK against the pinned archive, combines `jdeps` results with reflective/service-provider dependencies, and uses `jlink`. It retains JDBC, naming, HTTP, management, bean introspection, FFM and EC TLS support. Its smoke test loads the actual pinned native backend without loading a model, loads the PostgreSQL JDBC driver, and performs an HTTPS certificate-verified TLS handshake. It records modules, provenance and every runtime file hash in `runtime-manifest.json`. A failed smoke never produces a verified manifest. Existing runtime output is never overwritten; use `-OutputDirectory` for a fresh build, or `build-compact.ps1 -SkipRuntime` to retain a previously verified runtime.

Review plans, then create the desired package in a new directory:

```powershell
.\scripts\package-portable.ps1 -AppOnly -PlanOnly
.\scripts\package-portable.ps1 -AppOnly -Zip -OutputDirectory D:\Releases\hmjai-app
.\scripts\package-portable.ps1 -Zip -OutputDirectory D:\Releases\hmjai-offline
```

`-RuntimeDirectory` selects a verified compact runtime built to a nondefault directory. Packaging checks runtime provenance/inventory, the built UI in the JAR, the native archive and model digests. The portable manifest records every installed file size and SHA-256. Each ZIP also receives a `.zip.sha256` transport checksum. Packages are relocatable and reject absolute/escaping manifest paths and linked runtime directories.

## Prepare the target machine

Extract the package to a local directory. For an app-only package, copy existing pinned GGUF models or download them over normal verified HTTPS. The helper verifies the pinned SHA-256 before installing or selecting a model and removes incomplete downloads:

```powershell
.\scripts\acquire-model.ps1 -Model chat -SourcePath D:\ExistingModels\Qwen3-4B-Instruct-2507-Q4_K_M.gguf
.\scripts\acquire-model.ps1 -Model embedding -SourcePath D:\ExistingModels\bge-small-en-v1.5-Q8_0.gguf
# Omit -SourcePath to download from the pinned distribution URL.
.\scripts\acquire-model.ps1 -Model chat
.\scripts\acquire-model.ps1 -Model embedding
```

`-Model` also accepts an optional chat model identity pinned in `artifacts.lock.json`. The selected verified model paths are saved in `.local/model-selection.json`; models are copied inside the installation so their paths remain portable. Selecting a model here sets startup defaults; existing administration settings in a previously provisioned database can retain their earlier model choice. Choose the new model in administration when reusing such a database.

Explicitly provision a separate database and unprivileged application role. The helper prompts securely for the PostgreSQL administrator password and application password (or reads `HMJAI_SETUP_ADMIN_PASSWORD` and `HMJAI_DB_PASSWORD` from the current process). Administrator credentials are passed to the child process environment and restored afterward; they are never written to configuration. Do not place administrator credentials in `.env`.

```powershell
.\scripts\setup-database.ps1 -Database hmjai -ApplicationUser hmjai -PlanOnly
.\scripts\setup-database.ps1 -Database hmjai -ApplicationUser hmjai
```

Use `-AdminUrl jdbc:postgresql://127.0.0.1:5433/postgres` for another local port, or `-AdminUser` for a different PostgreSQL administrator. The helper refuses system databases, reuse of the administrator as the application role, existing privileged application roles, any existing application-role membership in another role, and a database owned by another role. Choose a dedicated login role without inherited memberships. It never resets an existing role password or existing database contents. Reuse requires the existing application's correct password. It creates pgvector in the selected database and checks connectivity; PostgreSQL must already have the pgvector extension files installed. Normal application startup applies Flyway schema migrations.

Create a target `.env` using application credentials only:

```dotenv
HMJAI_DB_URL=jdbc:postgresql://127.0.0.1:5432/hmjai
HMJAI_DB_USER=hmjai
HMJAI_DB_PASSWORD=choose-a-strong-application-password
HMJAI_ADMIN_USERNAME=admin
HMJAI_ADMIN_PASSWORD=choose-a-strong-first-admin-password
```

Start and verify the extracted package:

```powershell
.\scripts\start-portable.ps1 -VerifyIntegrity -PlanOnly
.\scripts\start-portable.ps1 -VerifyIntegrity
```

Open `http://127.0.0.1:8080`. The launcher checks file sizes on every start and SHA-256 when `-VerifyIntegrity` is supplied, resolves configuration relative to its own installation directory, and always leaves the external database server running. The backend owns model lifecycle. Stop using `scripts/stop.ps1`; administration restart reuses the verified owned launcher and checks JVM executable, PID, start time and application JAR identity. Logs remain in `.local/logs`. Java 25 uses `.local/sockets` for internal loopback pipes because Windows user-profile temporary directories can fail Unix-domain socket connections. Install in a reasonably short path; if a long installation path causes a loopback error, set `HMJAI_SOCKET_DIR` in the target `.env` to a short writable local directory.

After the first administrator is provisioned, remove its seed password from `.env` and set `HMJAI_SKIP_ADMIN_SEED=1` in the process environment when launching against the existing database. Keep the application database password available. Port 5173 is an optional developer preview (`scripts/start.ps1 -DeveloperPreview`) on the source checkout and requires Node; installed compact packages use port 8080.
