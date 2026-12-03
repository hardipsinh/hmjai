# Startup and operations

End users can use [direct-JAR startup](direct-jar-install.md): the new distributions include `config/application.properties` for launching UI/API/embedded inference through `java -jar` without Node or PowerShell. The managed scripts below remain optional and retain their owned-process restart capability. Direct-JAR processes are restarted through the terminal or service manager.

Current compact installations use the [format 2 setup guide](compact-install.md): UI/API at http://127.0.0.1:8080, compact Java, external PostgreSQL, no installed Node. Source checkout normal startup also serves UI from the JAR; use `start.ps1 -DeveloperPreview` explicitly for port 5173. Reviewed-learning operation is documented [here](reviewed-learning.md). The older portable snapshot examples below apply only to format 1.

## Chat response display

Chat text streams as the model generates it; there is no per-character typing animation or speed limiter. The first token updates immediately, subsequent token bursts share browser animation-frame updates, and a 100 ms timer allows progress when a background tab suspends frames. Completed messages are memoized so incoming tokens or composer typing do not reparse their Markdown. Stop/error flushes already received text; completed results replace pending token updates. These are display optimizations, not faster model inference or shorter answers. Structured JSON still appears only after full validation. See [rendering verification](runner-performance.md#ui-stream-rendering--12-november-2026).

## Select the application port

From the project directory in PowerShell, with PostgreSQL already running:

```powershell
.\scripts\start.ps1 -SkipDatabase -Port 8091
# Build first when needed (requires build tools):
.\scripts\start.ps1 -Build -SkipDatabase -Port 8091
# Current portable installation:
.\scripts\start-portable.ps1 -VerifyIntegrity -Port 8091
```

Chat uses `http://127.0.0.1:8091/`, administration uses `/admin`, and integrations use `/api/v1/ask` or `/v1/responses` on that same port with existing authentication requirements. Omitting `-Port` selects 8080; valid ports are 1–65535. The launcher sets JVM property `server.port` before `-jar`, overriding application/environment port defaults without global Java changes. The interface remains bound to loopback. The saved backend process record includes the port; administration restart reuses it (legacy records default to 8080).

An occupied port is rejected without stopping its application. Repeated startup reuses the owned backend on the same port. To change this project's running port, stop its owned processes with `./scripts/stop.ps1` first. That script checks executable and start time; PostgreSQL is left running unless `-Database` is explicitly supplied. For optional Vite preview, the launcher sets `HMJAI_BACKEND_PORT`; set it manually before starting Vite outside the launcher. Preview itself remains on 5173. These script changes apply to newly built packages; existing sealed archives remain unchanged.

The local browser filter accepts the application's actual same-origin scheme, loopback host and selected port, plus the existing loopback developer preview on 5173. Other local application ports are not automatically trusted. Custom-port installations require the rebuilt backend containing this filter update; serving the HTML alone does not prove that browser assets and guest sign-in work.

Status: current implementation. Updated 5 November 2026. Read [project concepts](project-concepts.md) first if taking over this codebase.

## Supported starting point

The shipped native bindings, launchers and portable runtimes target Windows x64. The validated workstation is an Intel i9-14900 with 64 GB RAM and Intel UHD graphics. CPU is the selected default after actual API comparisons. Vulkan is selectable when a compatible driver is available. This is a validated configuration, not a claim that 64 GB is the minimum requirement.

The current software/model payload occupies about 3.21 GB uncompressed; its ZIP is about 2.76 GB. Allow additional space for extraction, downloads, PostgreSQL, logs and future model files. RAM requirements also depend on model, context and concurrent processes; measure the target machine before promising latency or concurrency.

Required database: existing local PostgreSQL 17 or newer with pgvector. The current workstation uses PostgreSQL 18.1. The portable launcher does not install a database or start Docker. Setup downloads/build dependency resolution can require internet; already installed inference and saved knowledge can operate offline.

## Preferred installation on another machine

1. Obtain the portable application ZIP and its `.sha256` file from the maintainer. Compare `Get-FileHash -Algorithm SHA256` with the supplied digest before extraction.
2. Extract the entire folder into a location that the operator can write. Keep the relative directory structure.
3. Have a PostgreSQL administrator create the dedicated application role/database/schema and install pgvector. The reference `scripts/initialize-database.sql` reads its password from the PostgreSQL administrator process environment, creates both `hmjai` and `hmjai_test` and configures `hmjai, public` as the search path. The test database is only needed for development; adapt the reference if provisioning a runtime-only installation. Review it before using it on an existing server. It does not reset an existing role password.
4. Create `.env` at the extracted root using the [portable installation guide](portable-install.md), with target database credentials and initial administrator seed credentials. These are installation secrets, not repository files.
5. From the extracted root, validate and start:

```powershell
.\scripts\start-portable.ps1 -PlanOnly -VerifyIntegrity
.\scripts\start-portable.ps1
```

The first command reads/verifies files without starting services. The second regenerates absolute runtime paths for this extraction directory, selects embedded mode for fresh settings and starts the app against the existing database. Flyway applies application migrations on startup. Existing database model configuration remains authoritative and may need its paths updated after relocation.

Open `http://127.0.0.1:5173/` for guest chat and `/admin` for administration. The backend uses `http://127.0.0.1:8080`. Initial model loading is asynchronous; wait for **Ready** in Configuration before testing generation. For an existing administrator account, the portable launcher supports `HMJAI_SKIP_ADMIN_SEED=1` in the launching process; see the installation guide for its exact behavior.

The existing ZIP is a release snapshot. It contains default models and runtimes, not PostgreSQL history, saved knowledge or trained learning data. A database backup/restore is a separate operation; the proposed brain data pack is not implemented.

## Working from a source checkout

On the original development workstation, `.\scripts\bootstrap.ps1` installs pinned artifacts into the recorded `D:` locations. That bootstrap currently contains workstation-specific paths. Do not assume it installs into arbitrary drives on another computer.

A developer on another Windows x64 machine can reuse the verified portable runtimes and weights while building a source checkout. Obtain and extract a current bundle first, then run the following from the source checkout. Replace the example bundle location with the actual extracted root:

```powershell
$hmjBundleRoot = 'C:\Applications\hmjai-demo-2026-11-05'
$hmjPortablePlan = & "$hmjBundleRoot\scripts\start-portable.ps1" -PlanOnly
$hmjPortablePlan = ($hmjPortablePlan | Out-String) | ConvertFrom-Json
New-Item -ItemType Directory -Path .local -Force | Out-Null
$hmjPortablePlan.runtime | ConvertTo-Json | Set-Content .local/runtime.json -Encoding UTF8
if (-not (Test-Path -LiteralPath .env)) { Copy-Item .env.example .env }
```

Copy `.env.example` only for a fresh checkout without `.env`; preserve existing installation configuration. Edit the ignored `.env` with the dedicated local database credentials and first-start administrator seed. These process settings select the portable native assets for this shell:

```powershell
$env:HMJAI_RUNTIME_MODE = 'EMBEDDED'
$env:HMJAI_NATIVE_LIBRARY_DIRECTORY = $hmjPortablePlan.nativeDirectory
$env:HMJAI_MODEL_ROOTS = Split-Path -Parent $hmjPortablePlan.runtime.modelPath
.\scripts\start.ps1 -Build -SkipDatabase
```

For subsequent shells, save those three settings into the source checkout's `.env` using the actual values. `environment.ps1` imports these supported keys. `start.ps1` selects Java/Node from `.local/runtime.json` for its own process, uses the Maven wrapper and builds frontend assets; no global Java replacement is required. The first build resolves Maven/npm dependencies. Source files and `backend/mvnw.cmd` must be present; the portable release is not itself a complete development checkout.

Normal startup checks the configured PostgreSQL address without Node or Docker. `-SkipDatabase` skips only that optional TCP check; Spring Boot still checks the real JDBC connection, PostgreSQL 17+, enabled pgvector and Flyway migrations. `initialize-database.ps1` is a legacy workstation-specific WSL helper; use the explicit `setup-database.ps1` for new installations. See [database configuration and startup](database-startup.md).

## Verify operation and external integration

For a source checkout, use the authenticated helper:

```powershell
. .\scripts\api-session.ps1
$hmjSession = New-HmjApiSession
Invoke-HmjApi -Session $hmjSession -Path '/api/v1/status'
Invoke-HmjApi -Session $hmjSession -Path '/api/v1/ask' -Method POST -Body @{
    text = 'Explain what this sentence means: Approval is required before delivery.'
    mode = 'OFFLINE'
}
```

The helper creates a guest cookie session and handles CSRF. It is a development/operator script and is not part of the current portable packaging allowlist. Portable operators can use the UI or the integration endpoint below. Source scripts target loopback HTTP.

Other applications use `POST /v1/responses` on the selected application port (8080 by default, 8091 on the current workstation) with `model: "hmjai-local"`. Follow the [integration guide](local-provider-integration.md) for the exact supported fields and optional bearer-key policy. This route defaults to offline with saved knowledge enabled. Set `use_knowledge: false` for supplied-input-only generation, including automation decisions that must depend solely on their scenario. It is not a general implementation of every upstream provider API.

Configuration shows the active model fingerprint and runtime separately from draft/saved settings. API Logs shows captured incoming request/response previews and timing. Management provides protected Spring diagnostics and project-owned backend restart. Actuator access requires an administrator session; public actuator URLs should not be used as an unauthenticated readiness check.

## Public web acquisition and review

[Public web search](public-web-search.md) is an optional capability in the existing process. It requires outbound DNS/HTTPS to DuckDuckGo HTML/Bing RSS and public target pages, with no provider keys or additional installed service. Search defaults disabled and is configured under administrator **Web Sources**. The saved settings apply to new acquisition immediately; model activation and Java restart are unnecessary. The Knowledge Library's exact-host allowlist remains separate from public blocked domains.

Use Offline for no network acquisition. Online-assisted uses saved approved evidence first; Online attempts fresh public search even when saved evidence exists. Guest acquisition requires both global and guest enablement. Default admission is two acquisitions, 10 guest requests per 600 seconds (identity and remote address), and 20 signed-in/integration requests per 60 seconds. Limits are process-local. Acquisition has a 20-second ceiling bounded by the request deadline, three host-diverse pages, passive text-only fetching, three redirects and 1 MiB response bodies. See the feature guide for all bounds.

Flyway V7 adds immutable public revision/origin/review/dependency records and the nullable `knowledge_sources.web_revision_id` link. Back up PostgreSQL before deploying the newly built JAR/UI. Existing administrator knowledge remains eligible without backfill. New public pages are pending, private to the acquisition owner/conversation, and expire after seven days. Approval publishes shared chunks and durable local indexing work; revocation cancels indexing, removes shared chunks, clears dependent caches and marks dependent datasets revoked. Original source/audit/history records remain. Eligibility checks protect reuse/export even when an expiry status has not yet been materialized.

For troubleshooting, inspect response `searchOutcome`, `evidenceStatus`, citations and `internetUsed`. A challenge, blocked target, provider throttle, timeout or empty extraction is not successful live research. The model can still generate from available local evidence while reporting acquisition failure. Retry a `WEB_SOURCE_UNAVAILABLE` conflict to refresh dependencies; refresh the review queue for version conflicts. A 429 `WEB_RATE_LIMIT` requires waiting for the admission window or capacity. No browser login, CAPTCHA or paywall workaround is provided.

Disabling search stops new acquisition and preserves approved offline knowledge. Preserve the prior release archive and matching database backup for rollback; do not edit an applied migration or delete provenance. A source build or guide update does not change an existing release snapshot. Public feature deployment/live verification is recorded separately in [VERIFICATION.md](../VERIFICATION.md).

## Tests and changes

Run checks from a source checkout with the configured tools:

```powershell
. .\scripts\environment.ps1
$null = Get-HmjEnvironment
.\scripts\verify.ps1
```

Database integration tests need the separate `hmjai_test` database and `HMJAI_TEST_DB_URL`, `HMJAI_TEST_DB_USER`, `HMJAI_TEST_DB_PASSWORD` in the process. Never set the test URL to the application database: tests reset tables. On a native PostgreSQL installation, provision the test database directly and set those test variables before running `verify.ps1`; the `-Database` convenience flag invokes the workstation-specific WSL database helper.

Real model/GPU checks are opt-in with `-Native` / `-Gpu`. Some current native fixtures use the original workstation's artifact paths; adjust and validate those test prerequisites before running them elsewhere. Record skipped checks. Do not run native benchmarks alongside other generations or training if comparing latency. See [VERIFICATION.md](../VERIFICATION.md) for executed evidence and limits rather than assuming all checks passed on a new machine.

After changing Java code, build and deploy while inference is idle, then restart the backend and verify its active model. A source build alone does not replace the running `.local/app` JAR. Refresh the browser after a frontend build. Follow [CONTRIBUTING.md](../CONTRIBUTING.md) for documentation updates and migration rules.

## Stop, restart and preserve data

Use `.\scripts\stop.ps1` to stop recorded project-owned application processes. Keep the existing PostgreSQL service running. The admin Management restart relaunches the built backend after checking process ownership and an idle runtime; it leaves the frontend/database running. Backend restart ends in-memory browser sessions. Guest database records are not automatically deleted when session access ends.

Back up PostgreSQL with the installation's approved database procedure and preserve the corresponding model/artifact manifests, source documents and configuration separately. Keep credentials outside Git and release archives. Restoring application binaries alone does not restore knowledge/history. Restore to a separate database first when validating a backup.

## Troubleshooting

| Symptom | Check and action |
|---|---|
| Runtime Loading / Unavailable | Inspect Configuration and `.local/logs/backend.out.log` / `.err.log`; verify GGUF/native paths and checksums |
| “URL host is not an explicitly allowed DNS name” | Admin → Configuration → Knowledge access: save the exact DNS hostname, without scheme/path; changes apply immediately |
| Online-assisted answer has no internet acquisition | Saved approved evidence can satisfy this mode without search. Check Web Sources enablement/guest policy and response `searchOutcome`; Online requests a fresh search attempt |
| Java startup fails with `Unable to establish loopback connection` / `UnixDomainSockets.connect` | On this workstation the JDK selector socket fails under the long user temp directory. Set the existing project option `HMJAI_SOCKET_DIR=D:\tmp\hmjai` in `.env` (or a suitable short writable directory on the target machine), then restart. A standalone Java HTTP-client probe reproduced the failure and passed with the short directory. |
| New model selection does not change answers | Save the draft, then Activate and wait for Ready; selection alone does not activate |
| Native-directory change is rejected | Perform a full Java restart after saving the intended directory |
| 401 / 403 from browser API | Re-establish the guest/user session and fetch a fresh CSRF token; admin routes need ADMIN |
| Cached answers are quick but new questions are slow | Inspect prompt/decode timings and the [actual model comparison](stronger-model-evaluation-2026-11-05.md); exact caching does not accelerate unrelated new inference |
| New machine has path errors | Use `start-portable.ps1` after moving the bundle; update any old paths saved in its database |
| Port conflict or another installation already running | Select a free `-Port`, for example 8091. Leave unrelated applications running; stop only this project's owned instance before changing its port. |

Different-machine network access and other operating systems require deployment changes and testing. The current localhost addresses are local to the computer running HMJ AI.

