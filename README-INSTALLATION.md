# HMJ AI — install on another machine

Start here if you received an installation ZIP. This guide is for the packaged application, not a source-code checkout. Read [project concepts](docs/project-concepts.md) for the architecture and [direct-JAR details](docs/direct-jar-install.md) for configuration precedence and platform limits.

## 1. What the target machine needs

| Requirement | What to arrange |
|---|---|
| Operating system | Windows x64. Linux native inference is not supported by this release. |
| CPU and RAM | A modern x64 CPU; 16 GB RAM is a suggested starting point for the 4B demo, not a verified minimum. The reference workstation has 64 GB. Longer contexts and parallel applications need more memory. |
| Free disk | Allow at least 10 GB for ZIP extraction, the offline installation, database growth and logs. Model/training collections need additional space. |
| Database | A running PostgreSQL 17+ server, with pgvector installed on the server and enabled in the application database. Local or appropriately configured remote PostgreSQL can be used by direct-JAR launch. |
| Browser | A current Edge, Chrome or Firefox browser. |
| Java | Included in the ZIP. A separate global Java installation is optional; use Java 25 if supplying your own. |
| GPU | Optional. The default is CPU. Vulkan acceleration requires a supported GPU/driver and explicit administration configuration; no speedup is guaranteed. |

No Node.js, npm, Maven, full JDK, Docker, Ollama or separate frontend server is needed for ordinary installed operation. PostgreSQL is not bundled or automatically installed.

## 2. Copy and extract the correct package

Choose the **complete offline ZIP** for the easiest installation: it includes the pinned 4B chat and BGE embedding models. The **small application ZIP** contains the same application and runtimes but requires the model files separately. Verify the ZIP against its accompanying `.sha256` file before extracting. Extract into a short writable path such as `C:\HMJAI`. A folder containing spaces also works; run commands from the extracted root, not from inside the ZIP.

Expected files:

```text
README-INSTALLATION.md
backend/target/hmjai-0.1.0.jar
config/application.properties
.local/tools/java-runtime25/bin/java.exe
.local/tools/llama-b11960-vulkan/llama.dll
models/Qwen3-4B-Instruct-2507-Q4_K_M.gguf
models/bge-small-en-v1.5-Q8_0.gguf
portable-manifest.json
docs/
```

For the small package, copy both pinned models into `models/` with those names. Their hashes are in `artifacts.lock.json`. The optional `scripts/acquire-model.ps1` helper can copy/verify or download them; it is an installation convenience, not a running service. Do not substitute arbitrary native DLLs or another embedding model.

## 3. Prepare PostgreSQL once

Ask the database administrator to provide a dedicated application database and login role that owns it, and enable pgvector there. Do not use the PostgreSQL administrator account as the application's normal login.

For a local PostgreSQL server, the optional setup command prompts for credentials and provisions only the application role/database and extension:

```powershell
.\scripts\setup-database.ps1 -Database hmjai -ApplicationUser hmjai
```

If you do not want to use PowerShell, a DBA can perform the same setup through pgAdmin or psql. For a fresh installation, run these **separately with autocommit enabled** as a database administrator; replace the placeholder password:

```sql
CREATE ROLE hmjai LOGIN PASSWORD 'REPLACE_WITH_APPLICATION_PASSWORD';
```

```sql
CREATE DATABASE hmjai OWNER hmjai;
```

Then connect to the new **hmjai** database as the administrator and run:

```sql
CREATE EXTENSION IF NOT EXISTS vector;
```

These creation statements are for new identities; do not rerun them over existing databases/roles or reset existing passwords. If `vector` is unavailable, install the matching pgvector server extension files first. Creating the extension does not install those files. See [database startup](docs/database-startup.md) for details.

On every application startup, Spring Boot authenticates to the database, checks PostgreSQL/pgvector and runs Flyway. First startup creates application tables; later startups apply only new versioned migrations and validate old ones. A missing database, invalid credentials, missing pgvector or invalid migrations stops startup. No scripts or table-creation commands are needed on routine restarts.

## 4. Configure this installation

Edit **config/application.properties**. Replace the existing datasource entries with the target values. On a fresh database, add your own administrator seed credentials:

```properties
spring.datasource.url=jdbc:postgresql://127.0.0.1:5432/hmjai
spring.datasource.username=hmjai
spring.datasource.password=REPLACE_WITH_APPLICATION_PASSWORD

HMJAI_ADMIN_USERNAME=localadmin
HMJAI_ADMIN_PASSWORD=REPLACE_WITH_A_NEW_ADMIN_PASSWORD
```

Choose a new admin password of at least eight characters. These are placeholders, not working/default credentials. Restrict access to this file. Environment variables are an alternative, particularly for passwords that need Java-properties escaping. **Direct java -jar startup does not load .env.** Keep database passwords out of command-line arguments.

Leave the supplied embedded/native/model path defaults unchanged when using the standard folder layout. They resolve against the installation's working directory. For other model locations, set absolute paths using forward slashes:

```properties
HMJAI_CHAT_MODEL_PATH=C:/MyModels/Qwen3-4B-Instruct-2507-Q4_K_M.gguf
HMJAI_EMBEDDING_MODEL_PATH=C:/MyModels/bge-small-en-v1.5-Q8_0.gguf
HMJAI_MODEL_ROOTS=C:/MyModels
```

Existing saved admin settings in a reused/restored database take precedence over initial model defaults. Update those saved paths in Administration after moving a database to another machine. Native libraries and model files stay outside the JAR but inside the same installation bundle.

## 5. Start with one Java command

Open Command Prompt or PowerShell **in the extracted installation root**, where `config/`, `models/` and `backend/` are visible. Use the bundled Java; a global Java/Node installation is not required:

```powershell
.\.local\tools\java-runtime25\bin\java.exe -jar backend/target/hmjai-0.1.0.jar --server.port=8091
```

If Java 25 is already on PATH, the equivalent command is:

```text
java -jar backend/target/hmjai-0.1.0.jar --server.port=8091
```

Choose another free port if needed. Omitting `--server.port` uses 8080, unless `PORT` or external configuration changes it. The application binds to loopback by default. One JVM serves the React UI, Spring API and embedded inference; do not start Node, Vite, Ollama or llama-server.

Keep the terminal open while using a foreground launch. Stop with Ctrl+C, then rerun the same command to restart. Direct-JAR startup is not owned by the optional PowerShell process manager, so the admin restart action is unavailable; use the terminal or a configured service manager. Managed startup remains an optional alternative documented in [operations](docs/operations.md).

## 6. Check the installation

1. Open `http://127.0.0.1:8091/` (use your selected port). Guest chat should appear.
2. Sign in with the administrator credentials configured above and open `/admin`.
3. In Configuration, confirm **EMBEDDED**, the intended models and runtime **Ready**. Model loading is asynchronous; a visible chat page alone does not prove the model is ready.
4. Select **Offline** and ask a simple new question. Confirm that an answer arrives and response details show the intended model and offline mode.
5. After the first successful admin login, remove `HMJAI_ADMIN_PASSWORD` from the file/environment. Its password hash is already stored in PostgreSQL. Keep the application database password configured for every startup.
6. Stop/restart Java with the same command and sign in again. Registered-account history should persist. Guest session history is temporary and is not a persistence test.

The UI, administration and APIs all use the same port. Integrations can use `/api/v1/ask` with session/CSRF authentication, or the documented `/v1/responses` adapter with its configured integration policy. See [integration instructions](docs/local-provider-integration.md) before connecting another application. Schema-constrained JSON responses appear only after validation, rather than streaming invalid partial JSON.

## 7. Moving data, updates and offline use

A fresh ZIP contains software/models, not your existing users, passwords, conversations, approved knowledge or reviewed datasets. Those records live in PostgreSQL. To preserve them on another machine, have the DBA back up/restore the application database or connect the new installation to the intended existing database. Coordinate which application instance is active. Separately copy any authorized external training/dataset artifacts and configure their paths; never include private data in a software distribution.

Back up PostgreSQL and the installation configuration before upgrades. Stop the application, extract a new release into a separate directory, apply the target configuration and start it. Flyway validates/applies new migrations. Do not overwrite an applied migration or enable automatic repair/clean to bypass errors. Preserve the old release and a compatible database backup for rollback.

Offline chat requires no search connectivity after the models and database are available. Web search is optional and administrator-controlled; it needs internet connectivity when enabled. Saved approved knowledge can be used offline. Knowledge additions and reviewed corrections do not automatically retrain model weights.

## Troubleshooting

| Symptom | What to check |
|---|---|
| Port already in use | Choose a free `--server.port`; do not stop an unrelated application. |
| Cannot resolve HMJAI_DB_PASSWORD / login failed | Configure `spring.datasource.password` or the process environment. Confirm the application role password, database name, host and port. `.env` is not loaded by direct Java. |
| Connection refused / readiness failed | Start the configured PostgreSQL server; check connectivity and database access rules. No Docker startup is required. |
| pgvector unavailable | Install server extension files and enable `vector` in the application database, not just the default `postgres` database. |
| UI opens but model unavailable | Check admin runtime state, model files, absolute saved paths and the pinned native-library directory. Wait for Ready. |
| Native DLL load/checksum error | Extract all verified DLLs; do not mix llama.cpp releases. If a Windows runtime DLL is missing, obtain the required Microsoft Visual C++ x64 runtime from Microsoft. |
| Windows socket-path error | Use a shorter installation path or set `HMJAI_SOCKET_DIR` to a short writable path in the process environment. |
| Settings/model paths refer to the old machine | Reconfigure persisted Administration settings after a database restore. |
| Migration checksum mismatch | Restore the original migration files and investigate version compatibility; do not auto-repair or delete migration history. |
| Answer is slow | CPU/model size, prompt length and output length determine generation speed. UI streaming does not guarantee a ten-second long answer. |
| Linux machine | The current Windows native/runtime bundle will not provide inference there. Linux support needs a separately implemented and verified release. |

For a direct foreground launch, inspect terminal output. UI/API errors and timing are available to administrators in API Logs; runtime configuration and health are in Administration. The optional managed launcher writes process logs under `.local/logs`. See [documentation index](docs/README.md), [concepts](docs/project-concepts.md) and [release verification](docs/direct-jar-release-2026-11-13.md) for further details.
