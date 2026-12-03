# Portable Windows installation

**Current format 2:** use [compact installation](compact-install.md). UI/API share port 8080; installed users need no Node, Maven or full JDK. Choose app-only or complete offline models. The material below documents legacy format 1 snapshots and is retained for operating existing bundles; it is not the current build recipe.

Current source launchers accept `-Port 8091` on `start.ps1` and `start-portable.ps1`; omission defaults to 8080. UI/API share the chosen port and administration restart preserves it. Occupied ports are rejected without stopping unrelated applications. See [startup commands](operations.md#select-the-application-port). Previously sealed bundles need rebuilding to include this option.

The current source also implements optional [public web search](public-web-search.md) and [revision storage/review](public-web-storage.md). A newly built package must include the matching JAR, UI, V7 migration and guides before describing that package as supporting it. Previously created archives are unchanged. The package allowlist includes the public web guides and associated administration/operations references; packaging produces a new inventory/checksum rather than changing an old checksum claim.

Search defaults disabled on a fresh database. It adds no provider keys, Node runtime or additional installed service. To enable it, the target needs outbound DNS/HTTPS to the configured public providers/pages, then an administrator enables **Web Sources**. Guest access is separately configurable. The local chat GGUF and BGE requirements are unchanged. Offline mode never acquires pages and can use already approved knowledge without internet. Flyway V7 applies automatically from a new JAR against the dedicated application database; back it up before upgrading. Pending pages stay private to their acquisition conversation until review and expire after seven days. Revocation withdraws dependent cache/retrieval/dataset eligibility. Portable archives contain no database data or pending public page records.

No new archive or live target verification is established by this documentation update. See [VERIFICATION.md](../VERIFICATION.md) and the release manifest for checks actually performed on a specific delivery.

The bundle contains the built application, Vite preview dependencies, full pinned Temurin Java 25.0.5+8 and Node 24.22.2 runtimes, verified llama.cpp b11960 Windows x64 Vulkan/CPU libraries, Qwen3 4B Instruct 2507 Q4_K_M, and BGE small English embeddings. A working GPU driver with Vulkan support is needed to select Vulkan; CPU remains selectable in Administration. Java and Node need no global installation. Review upstream runtime/model redistribution licenses before sharing outside your organization.

PostgreSQL **17 or newer with pgvector** must already be installed and running on the target machine. The bundle does not install PostgreSQL, run Docker, copy a source database, or migrate user data. It contains no project `.env`, passwords, histories, logs, process records, or `.git` directory. Keep the extracted folder private: target configuration and future application logs are local to it.

## Create a bundle on the development machine

Build the backend JAR and frontend distribution first using the normal project workflow. Packaging never builds or downloads anything. Existing pinned runtime ZIPs under `.local/downloads` must be present; they are SHA-256 verified and extracted into the bundle, which prevents modified source installations from being included.

```powershell
# Metadata-only preview: no hashing of large weights, copying, writes, or processes.
.\scripts\package-portable.ps1 -PlanOnly

# Run after model benchmarking has finished. Choose a new path each time.
.\scripts\package-portable.ps1 -OutputDirectory C:\Transfers\hmjai-portable

# Optional Windows tar/libarchive ZIP64-capable ZIP archive; requires tar.exe.
.\scripts\package-portable.ps1 -OutputDirectory C:\Transfers\hmjai-portable-zip -Zip
```

The default destination is `.local/bundles/hmjai-<timestamp>`. Existing output folders or ZIPs are refused. Packaging copies only an explicit file/tree allowlist, rejects linked input paths, and hashes every packaged file into `portable-manifest.json`. The manifest records pinned source archive checksums. Copy the whole output folder, or transfer and extract the optional ZIP. Preserve long paths when extracting. Allow sufficient free disk space for the folder and, when requested, its ZIP.

The default model is always the selected pinned 4B Instruct model plus BGE. The 8B candidate is excluded unless explicitly requested:

```powershell
.\scripts\package-portable.ps1 -IncludeCandidate -CandidatePath C:\Models\candidate.gguf -CandidateSha256 '<independently verified 64-character SHA-256>'
```

Candidates land under `models/candidates` and are never automatically activated.

## Prepare the target database

Use PostgreSQL administration tools to create a dedicated login and database, grant the login ownership of an `hmjai` schema, and install `vector` in `public`. Set the database search path to `hmjai, public`. PostgreSQL must accept the supplied login on localhost. A provisioning reference for the default `hmjai` role/database is included at `scripts/initialize-database.sql`; it also provisions an optional test database. Review it and run it deliberately through `psql` as a PostgreSQL administrator with `HMJAI_DB_PASSWORD` supplied in that process. It reads the password from the environment and never embeds one. Adapt role/database identifiers if using your own names.

Flyway applies the application schema migrations automatically on backend startup. Readable SQL copies are in `backend/src/main/resources/db/migration`; the application executes the migrations embedded in its JAR. The reference SQL is not an application data export. Back up an existing database with your own approved PostgreSQL procedure before upgrading the application.

## Configure and start on the target

Create a new `.env` beside `portable-manifest.json` on the **target** machine, using your own database and initial administrator credentials:

```dotenv
HMJAI_DB_URL=jdbc:postgresql://127.0.0.1:5432/hmjai
HMJAI_DB_USER=<your database login>
HMJAI_DB_PASSWORD=<your database password>
HMJAI_ADMIN_USERNAME=<initial administrator username>
HMJAI_ADMIN_PASSWORD=<initial administrator password>
```

Alternatively, set these in the launching PowerShell process. Process values take precedence. For an already provisioned administrator account, omit seed credentials and set `$env:HMJAI_SKIP_ADMIN_SEED = '1'` in that process. This flag is a process setting, not a `.env` key. Never use example placeholders as real credentials.

```powershell
# Read-only relocation/layout preview. Add -VerifyIntegrity for full SHA-256 verification.
.\scripts\start-portable.ps1 -PlanOnly

# Verify all packaged files and launch. Hashing several GB takes time.
.\scripts\start-portable.ps1 -VerifyIntegrity

# Subsequent launches still check file paths and lengths.
.\scripts\start-portable.ps1
```

Open http://127.0.0.1:5173. The backend binds to localhost:8080. The launcher always passes `-SkipDatabase` and never starts or stops PostgreSQL. It forces the embedded runtime and points native libraries and model roots at this extracted folder. It regenerates `.local/runtime.json` from relative manifest paths at every start, so moving the folder does not preserve source-machine drive paths. Always launch through `start-portable.ps1` after moving it. Stop owned application processes with `scripts/stop.ps1`; Administration's backend restart reuses the packaged scripts and runtimes.

A fresh database uses the packaged embedded runtime defaults. Existing database runtime settings remain authoritative: after relocating an existing installation, update saved native library/model paths through Administration, save, and activate the model as required. The launcher never overwrites saved database configuration. Restart Java after changing a native library directory that has already been loaded. CPU/Vulkan selection, GPU layers and devices remain available through Administration.

The checksum manifest detects corruption when verified; transport it through a trusted channel because it is not a signed publisher identity. No backend or database process is started by either `-PlanOnly` command.

