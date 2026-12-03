# Current public-web and compact deployment

End-user handoff update (13 November 2026): [installation README](README-INSTALLATION.md) is included at the root of new **r2** small/offline ZIPs. README/documentation links and packaging helper tests passed. Both ZIP transport hashes and every manifest-listed file were independently checked; both contain the same JAR used in the preceding 275-test/direct-inference verification. No Java/UI behavior changed and model benchmarks were not rerun for this documentation update. Archive inspection confirmed the README/configuration/guides and absence of private state, Node dependencies and frontend build trees (license notices remain included). Evidence: `.local/handoff-package-verification.json` and `.local/handoff-package-verify.log`.

| Handoff artifact in `.local/bundles/` | ZIP bytes | SHA-256 |
|---|---:|---|
| `hmjai-direct-jar-app-2026-11-13-r2.zip` | 107,375,669 | `ea13f2b59c1fb764914b47f4e5775cd5994e08511ff27f741a665a5b8579e2a3` |
| `hmjai-direct-jar-offline-2026-11-13-r2.zip` | 2,596,933,823 | `c483cfa8b3cb657cc29ac28949a16b2f0f9326317397f12097b8a154e9c448e1` |

This verification entry was written after archive sealing. Prior ZIPs remain unchanged; distribute the r2 ZIP and matching `.sha256` together for the updated installation handoff.

Direct-JAR update (13 November 2026): [release evidence and artifact checksums](docs/direct-jar-release-2026-11-13.md). Maven verification ran 275 tests with zero failures/errors and six optional skips. Both ZIPs were built and checksum verified. A relocated offline installation with spaces served UI/assets and returned a fresh embedded offline answer through bundled Java, without Node, start.ps1 or runtime.json. Temporary port 8095 was used and the process stopped afterward. Windows x64 remains the supported inference platform; direct-JAR restart uses the terminal/service manager.

Database startup update (12 November 2026): [configuration and startup checks](docs/database-startup.md). Backend verification passed 271 tests with zero failures/errors and six optional skips against the dedicated test database. The launcher precheck tests passed for a non-default configured port, an unavailable port, redacted diagnostics, driver-specific URL deferral and leaving the shared server running. Packaging helper checks passed. A real direct-JAR launch against an unavailable database exited unsuccessfully with SQLState 08001 and setup guidance before readiness. Logs: `.local/database-startup-verify.log`, `.local/database-startup-package.log`, `.local/database-startup-unavailable.log`. Normal startup now validates PostgreSQL 17 and enabled pgvector before Flyway migrations; neither Docker nor Node is needed for database checks.

UI rendering update (12 November 2026): [stream rendering verification](docs/runner-performance.md#ui-stream-rendering--12-november-2026). All 75 frontend tests, TypeScript checking, production UI build and Maven packaging passed. Live browser checks on 8091 confirmed progressive text, a completed response and Stop retaining received text; no warnings/errors were captured. The unrelated application on 8080 remained running. This reduces render/Markdown work and does not establish a model-generation speedup. The backend test suite was not rerun for this UI-only update.

Text-library update (12 November 2026): [editing/default retrieval verification](docs/text-knowledge.md#verification--12-november-2026). Full suite: 268 backend tests with zero failures/errors and six optional skips; 68 UI tests passed. Live same-source editing, revised offline answer, conflict rejection, default compatibility retrieval and restart on 8091 verified.

Latest startup check (12 November 2026): [configurable port verification](docs/startup-port-verification-2026-11-12.md). HMJ AI now runs on 8091; the unrelated application on 8080 was left running. Historical port and benchmark observations below refer to their recorded dates.

Latest: [public web verification](docs/public-web-verification-2026-11-05.md), including 260 Java tests (six optional skips), 66 UI tests and live search/approval/offline/revocation checks. Final post-restart offline generation took 22,309 ms and compatible exact replay took 57 ms. The app/UI are running together at port 8080. [Final web-r2 packages](docs/public-web-release-2026-11-05.md) were inventory/hash verified and the relocated compact JVM installation answered offline. Details below preserve prior dated checks.

## Reviewed-learning and compact deployment

The latest implementation and live evidence are recorded in [reviewed-learning verification](docs/reviewed-learning-verification-2026-11-05.md). Current format 2 distributions use a compact Java runtime and Spring-served UI/API at port 8080; installed users do not need Node, Maven or a full JDK. The older package measurements below refer to legacy snapshots.
# Workstation verification — 5 November 2026

The current demo uses Java 25, Spring Boot 3.5.16, PostgreSQL/pgvector, Qwen3 4B Instruct 2507 and local BGE embeddings. EMBEDDED loads pinned llama.cpp b11960 inside Java through FFM; SERVER remains selectable. No Ollama service or external AI provider is required.

## Current automated verification

`scripts/verify.ps1 -Database` with `HMJAI_TEMPLATE_NATIVE_DIRECTORY` set completed successfully: **174 backend tests, zero failures/errors, five skips**, **45 frontend tests**, TypeScript and production build. Raw output: `.local/resume-final-verification.log`.

The five skips are two opt-in native artifact settings checks, two opt-in real model/GPU tests, and a Windows symbolic-link privilege test. The actual Windows junction escape test passed. Seven Qwen3 prompt-formatting checks passed, including direct b11960 template calls using the real model templates without loading tensors. Real CPU/Vulkan generation, embedding and cancellation were exercised in the prior verified build; see the historical record below.

Review subsequently found a failed-login recovery edge case while guest setup is pending. Two regressions first failed, then passed after the fix; all **17 AuthPortal tests** and TypeScript checking passed. The final frontend suite passed **47 tests**, TypeScript and production build; raw output: `.local/resume-final-frontend.log`. The shared Node session tooling passed **10 tests**; raw output: `.local/api-session-test-results.log`.

## Guest, administrator and model configuration

The root route opens chat immediately as an isolated guest; Sign in opens the login/register dialog. Accounts have private histories and cache identity, BCrypt passwords, cookie sessions and CSRF-protected mutations. An administrator can create accounts too. Guest entry is idempotent against an existing authenticated server session; pending guest creation is serialized before explicit login.

`/admin` has separate full-page API Logs, Configuration, Knowledge Library, Users and Management menus. Knowledge administration and Actuator diagnostics require ADMIN; normal chat may use approved saved knowledge internally. Environment/configuration values are masked, and heap dump/generic shutdown are disabled. Request-log capture omits authentication bodies and uses bounded redacted previews elsewhere.

Configuration scans approved local model roots and separates chat/embedding choices. Traversal and canonical/junction escapes are rejected. Browser checks verified draft-only model selection, folder browsing and refresh without model activation. Evidence: `.local/admin-model-picker-qa.png`. Initial unauthenticated `/auth/me` returns 401 as designed; the browser also reports a missing favicon (404).

The backend's owned-process management restart deployed the verified Java build, preserved the frontend process and reloaded saved runtime settings. A restart ends browser sessions, which can sign in again. No shared PostgreSQL restart was performed. After the final frontend build, live embedded smoke verified SSE cancellation, no partial first-turn history (404), correct `café 世界 😀` output and exact-cache replay. Evidence: `.local/resume-embedded-smoke.log`, `.local/embedded-smoke.json`.

## Model comparison and integration boundary

The initial 4B/8B comparison is preserved at `D:/tmp/ta-logs/hmjai-stronger-model-comparison-before-template-fix.json`. It exposed an 8B prompt-formatting defect: b11960 returned a bare assistant prefix despite the Qwen3 template's no-thinking switch. The fix now supplies the template's empty thinking prefix before tokenization. It does not strip generated text. An inference revision change invalidates old exact cache entries.

The corrected comparison uses unchanged synthetic fixtures and the actual unchanged testcase-automation Python router/HTTP adapter. Results are recorded at `D:/tmp/ta-logs/hmjai-stronger-model-comparison.json`. The corrected run completed and restored the original 4B model and every saved setting. Both models passed five of seven API fixtures at the 55-second production deadline; both actual consumer routing checks timed out for both models. With an extended diagnostic deadline, 8B answered both routing fixtures correctly in 93.782 s and 33.110 s (the second reused the successful prompt prefix). See [the detailed comparison](docs/stronger-model-evaluation-2026-11-05.md). No testcase files, audio flows or telephone calls are changed or exercised. API fixture correctness alone does not establish end-to-end call readiness.

Observed times are single workstation samples. Exact-cache, native prefix reuse and cold native context are labeled separately; cold does not mean the OS file cache is empty. The long routing prompts already exceeded the baseline production deadline. No 10-second guarantee for long answers is supported.

## Portable package

`scripts/package-portable.ps1` produces a folder or ZIP containing the app, Java, Node, pinned native libraries and 4B/BGE GGUFs, with per-file SHA-256 manifest and third-party notices. Source credentials, histories, logs and database contents are excluded. The target needs an existing localhost PostgreSQL 17+ server with pgvector and its own credentials. Fresh defaults honor the packaged embedded runtime; saved database settings remain authoritative.

The launcher regenerates absolute runtime paths from relative manifest entries after relocation. A short system-temp socket directory replaces the source-machine drive dependency; `HMJAI_SOCKET_DIR` can override it. The actual ZIP is complete: **2,762,547,010 bytes**, containing **11,411 files** plus its manifest (3,206,784,440 payload bytes). It was extracted to a different folder containing spaces and passed `start-portable.ps1 -PlanOnly -VerifyIntegrity` under Windows PowerShell 5, verifying every packaged SHA-256 and relocated runtime path without starting another server/database. Bundled Java 25.0.5 and Node 24.22.2 executables also ran successfully.

ZIP: `.local/bundles/hmjai-demo-2026-11-05.zip`
SHA-256: `218970af9ea16ed1d61ea6459fb7a8a3a7e8ce496bb5a6b72a51fba7af8e68cc`
Evidence: `.local/portable-delivery-evidence.json`, `.local/portable-relocation-verification.json`, `.local/portable-tool-versions.txt`.

Portable helper regressions pass under both PowerShell 7 and Windows PowerShell 5, covering dependency data preservation, excluded secrets/state, traversal, absolute paths and actual junction rejection. This verifies archive/layout/integrity on this workstation, not a fresh target-machine database installation.

## Practical limits

This is a local workstation demo. Organizational exposure still requires deployment-specific authentication review, TLS/network configuration, retention policy and operational sizing. Physical outbound firewall blocking has not been exercised; automated policy tests and observed offline provenance cover connector exclusion. Broader task accuracy, load percentiles and audio/call readiness need their own evaluations.

Earlier native, GPU, URL acquisition, cache/restart and benchmark evidence remains in [the historical verification record](docs/verification-history-2026-11-04.md). Historical UI routes/test counts and the old lack-of-authentication limitation are superseded by this document.
# Text knowledge and smaller-model evaluation — 5 November 2026

- Added administrator direct text ingestion using existing durable source/chunk/job storage. Focused backend run: 24 tests, zero failures/errors/skips, including PostgreSQL persistence, worker no-fetch behavior and admin/CSRF restrictions.
- Full package run: 171 tests, zero failures/errors, 17 skips (opt-in database/native checks not enabled in that run); database knowledge checks ran separately in the focused suite against `hmjai_test`.
- Frontend: 49 tests passed; TypeScript and production build passed. Browser plugin was not available, so regular Playwright CLI checked `/admin` → Knowledge Library → text entry → save → complete. Desktop/mobile screenshots are in `.local`; no horizontal overflow at 390px. The observed 401 was the expected unauthenticated session check; no framework overlay or form/runtime error was observed.
- Live browser save produced a local text source. A new OFFLINE API question returned the synthetic 18-day policy and HR portal instructions, cited its local source, reported `internetUsed:false`, `cacheHit:false`, and completed in 9,047 ms. Evidence: `.local/text-knowledge-live.json`. This verifies the offline code path, not a new OS-level outbound-firewall test.
- Qwen3-1.7B Q4_K_M raw GGUF downloaded and SHA-256 verified; tested in EMBEDDED mode. See [the comparison](docs/smaller-model-evaluation-2026-11-05.md): 2/7 correct versus 4B's 5/7. Long answers completed in 30.934 s versus 57.935 s, with different emitted lengths. Original 4B and all saved settings restored.
- Restart exposed Java HTTP-client selector failure under the workstation's long temp directory. A standalone probe reproduced failure and succeeded under `D:\tmp\hmjai`. Set the existing project-local `HMJAI_SOCKET_DIR` option in `.env`; restarted backend/UI successfully. Global Java settings were not changed.
- Existing portable ZIP was not rebuilt; it remains its previous release snapshot.


## Final reviewed-learning release evidence

Post-review release build: **211 Java tests, zero failures/errors, six optional native/GPU skips**. React: 60 tests passed and production build passed; optional Python: 12 tests passed; all four packaging PowerShell suites passed. Real PostgreSQL learning: 9 tests passed (included in total), fresh/repeated setup and V5→V6 upgrade verified. Final r2 compact package launched/generated/restarted with persistent history on port 8080 from a directory containing spaces. Source service restored to READY with original 4B and final JAR. See [release package report](docs/package-report-2026-11-05.md) and [detailed verification](docs/reviewed-learning-verification-2026-11-05.md). Visual browser QA remains blocked; actual model training and firewall-blocked offline validation were not run.

# Public web search — 5 November 2026

Implemented OFFLINE / ONLINE_ASSISTED / ONLINE with local inference, free public search, revision-scoped evidence and administrator publication. Full final Java package: 260 tests, zero failures/errors, six optional skips; frontend: 66 tests and production build passed. PostgreSQL suites used the dedicated test database. Live guest search, bulk approval, new-question offline retrieval, revocation, historical-reference marking and guest admin denial passed. See [the dated evidence and limitations](docs/public-web-verification-2026-11-05.md). The workstation's web search is enabled; fresh databases default disabled. No ten-second response guarantee or new GPU/training validation is claimed.
