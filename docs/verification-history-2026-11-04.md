# Workstation verification — 4 November 2026

## Integration performance corrections

`scripts/verify.ps1 -Database -Native` passed **117 backend tests** with zero
failures/errors/skips, **23 frontend tests**, TypeScript and the production build.
Raw output: `.local/integration-perf-reviewed-verification.log`. The verified JAR
was deployed and services restarted. The embedded runtime reached READY; the
saved prompt thread setting was then activated at 24, retaining 8 generation
threads and the existing long-output/model/context settings.

Exact synthetic runner fixtures now pass all four grading cases and Spanish
language detection. Uncached grading took 23.375–36.656 seconds, and language
detection took 7.203 seconds. Both 10.7k-character routing prompts still exceeded
the integration route's 55-second deadline. The target of 10–20 seconds is not
achieved for these long prompts. Full results, causes, limitations and caller
options: `docs/runner-performance.md`.

Live HTTP checks verify native timeout/slot release, recovery, exact caching,
validated structured output and two isolated parallel small requests. Evidence:
`.local/runner-operational-results.json`. The browser fallback check covers the
separate prompt-thread field; the desktop browser transport was unavailable,
so regular Playwright CLI was used. The only initial console error was the
pre-existing missing `/favicon.ico` (404).
Final independent review found and verified a fix for optional bearer-key path
matching. Four MVC regressions prove authorized routing and rejection without
credentials for equivalent encoded/matrix-parameter URL spellings.
After the final reviewed build was restarted, the deployed JAR hash matched,
the UI returned HTTP 200, and EMBEDDED reached READY with 8/24 thread settings.
A new uncached `FINAL_BUILD_READY_117` prompt returned correctly in 3.683 seconds.
Evidence: `.local/integration-perf-deployment.json`.

## Administration request-log build

`scripts/verify.ps1 -Database -Native` passed **102 backend tests** with zero
failures/errors/skips, **22 frontend tests**, TypeScript and the production build.
Raw output: `.local/call-log-verification.log`. These counts supersede the builds
below. Checks cover persistence, filters/pagination, retention, interrupted-call
recovery, body redaction/truncation, streaming outcomes and logging-store failure.

The deployed build recorded successful local generation, a repeated cache hit,
an HTTP 400 integration failure and an HTTP 200 SSE cancellation. Native smoke
checks also verified Unicode output and that a cancelled first turn leaves no
partial conversation history. Evidence: `.local/call-log-live.json`.

In the browser, Settings → Request log filtered `/v1/responses` by FAILED,
opened a recorded call and displayed its request, response, status, duration and
identifier. The console had no warnings/errors. A screenshot captures the
request/response detail view.

After those checks, both application services were restarted again. The local
UI returned HTTP 200 and the saved EMBEDDED runtime reached READY with no runtime
error. The deployed JAR hash matches the tested package. The pre-restart failed
call `d5db1bbf-eced-4552-8194-b073eef88f8f` remained readable with both bodies,
confirming audit persistence across process restart. Evidence:
`.local/call-log-restart.json`.

The viewer covers incoming backend `/api/` and `/v1/` HTTP requests, excluding
OPTIONS, routine status polling and its own log-reading endpoints. It does not
trace every internal Java method or outbound network request. Body previews are
bounded to 32 KiB per side, common JSON credential fields are redacted, and
freeform prompt text remains stored locally. Retention is seven days with a
periodic bounded trim toward the newest 10,000 records.

## Live website-host configuration build

`scripts/verify.ps1 -Database -Native` passed **96 backend tests** with zero
failures/errors/skips, **18 frontend tests**, TypeScript and production build.
Raw output: `.local/website-hosts-verification.log`. These counts supersede the
earlier builds below. Database integration verifies normalization, persistence
across policy construction and empty-list precedence over the environment seed.
Other checks verify immediate addition/removal, invalid-host rejection, keeping
the old active list on persistence failure, and saving through the UI without
model activation.

The deployed application initially rejected `docs.spring.io` with HTTP 400. In
the actual browser, Settings → Knowledge access saved that host alongside the
existing `google.com` and `openjdk.org`. Without restarting Java (PID 36448
throughout) or activating the model, Knowledge library imported
`https://docs.spring.io/spring-boot/reference/index.html`, displayed its title
and retrieval date, and reached **Ingestion: complete**. The browser console
had no warnings/errors. Evidence: `.local/website-hosts-live.json` and the saved
UI screenshot. The same shared policy governs online-assisted retrieval and
redirect checks; public-address/TLS/download limits remain enforced.

## Local-provider compatibility build

`scripts/verify.ps1 -Database -Native` passed **87 backend tests** with zero
failures/errors/skips, plus **17 frontend tests**, TypeScript and production
build. Raw output: `.local/responses-final-verification.log`. This supersedes
the earlier test counts below.

The running package hash matches the verified JAR. After restart the saved
EMBEDDED configuration returned Ready. `POST /v1/responses` was exercised through
testcase-automation's actual functional `_LocalLLMResponsesAPI`, with its default
60-second timeout. A new negation grading request returned valid JSON containing
`pass: false` and nonempty reasons in **9.948 seconds**, with `cacheHit: false`
and `internetUsed: false`. The external client parsed `output_text` successfully.
Evidence: `.local/responses-client-evidence.json`. No other project's config or
source files were changed. This short grading test does not establish accuracy
or latency for that application's longer feature-generation prompts.

Endpoint checks cover system-instruction placement, exact cache separation for
different caller instructions, optional instructions, nonempty output, overload,
and rejection of unsupported models/fields, nontext input, nonzero temperature
and streaming. No fabricated usage metrics are returned.

A live ONLINE_ASSISTED chat request acquired a previously unsaved allowlisted
URL, `https://openjdk.org/jeps/425`, and answered that virtual threads were first
previewed in JDK 19. The result recorded `internetUsed: true`, `cacheHit: false`,
the source/retrieval date and **55.160 seconds** duration. Evidence:
`.local/online-compat-evidence.json`. This verifies explicit URL retrieval,
not broad internet search. Shareable setup and limits:
`docs/local-provider-integration.md`, `docs/testcase-automation.env.example`.

## Current selectable-runtime build

The application now supports **EMBEDDED** (Java 25 FFM downcalls into pinned
llama.cpp b11960 DLLs) and **SERVER** (the original managed loopback processes).
The active installation is configured for EMBEDDED. In this mode both Qwen3
generation and BGE embeddings run inside Java, with no inference HTTP listeners
on 8081/8082 and no llama-server child processes.

`scripts/verify.ps1 -Database -Native` passed **75 backend tests**, zero failures,
errors or skips, plus **17 frontend tests**, TypeScript and production build.
This includes real GGUF load/generation, native cancellation and subsequent
recovery, 384-dimensional normalized embeddings, UTF-8 token boundaries, DLL
integrity validation, mode persistence and rollback across modes. Raw evidence:
`.local/selectable-final-verification.log`.

The native integration tests are opt-in with `-Native`; regular verification can
run without downloaded GGUF/DLL artifacts. They currently target this Windows
x64 workstation. Configuration tests confirm old saved settings default to
SERVER and EMBEDDED does not require a server executable.

Actual equivalent uncached OFFLINE requests with the same model, eight threads,
4096 context and 512 output budget gave:

| Request | SERVER | EMBEDDED |
|---|---:|---:|
| Rewrite preserving order reference, date and quantity | 7.500 s | 8.628 s |
| Schema-validated contradiction result | 8.684 s | 11.631 s |

Both modes preserved the required information and produced the expected
CONTRADICTORY JSON result. This is one sample per task/mode, not a statistically
controlled performance study. Embedded mode was slower on these samples.
In-process calls remove internal HTTP transport, but CPU inference still
dominates latency. SERVER additionally uses schema-constrained native decoding;
EMBEDDED uses prompting, final schema validation and the same bounded correction
contract. No speed improvement is claimed. Raw data:
`.local/runtime-comparison.json`; reproduce with `scripts/compare-runtimes.ps1`.

Administration was exercised in the real browser: Save retained the prior active
mode, activation switched EMBEDDED → SERVER → EMBEDDED, and activation during an
in-progress request was rejected without interruption. The latest packaged build
was restarted and automatically reloaded the saved embedded model. A real SSE
request was cancelled after the first token, returned CANCELLED, and left no
persisted first-turn history (404). A subsequent request returned `café 世界 😀`
without replacement characters; its repeat hit the persisted embedded cache.
Evidence: `.local/embedded-smoke.json`, reproduced with
`node scripts/embedded-smoke.mjs` using the project Node runtime.

A concurrency regression test first reproduced cancellation blocking when a large
queued request tried native tokenization during another generation. Token budgeting
now runs inside the cancellable inference gate; the queued request cancels before
the active generation releases the native model. The full suite includes this test.

Live EMBEDDED activation of a header-only invalid GGUF failed and restored the
previous working mode and fingerprint. Valid desired settings were then restored
and activated, leaving Ready with no runtime error. Evidence:
`.local/embedded-rollback-evidence.json`.

A new OFFLINE question about the already saved JEP 444 source returned that virtual
threads were finalized in JDK 21, with a source citation, `internetUsed: false`,
`cacheHit: false`, and `runtimeMode: EMBEDDED` (41.229 seconds). Evidence:
`.local/embedded-knowledge-evidence.json`.

The native ABI is pinned and all DLLs in its directory are verified against the
inventory shipped with the application. Mode switching frees model/context
memory; the shared libraries remain loaded until JVM exit. The native directory
cannot change after the first load without restarting Java. A fatal native fault
can terminate Java, unlike a failed managed server child. This build retains
SERVER for that isolation and for performance comparisons.

The following measurements describe the earlier SERVER-only demo and are kept
as historical evidence; the current test counts above supersede them.

Environment: Intel i9-14900, 64 GB RAM, CPU inference, Java 25.0.5,
Spring Boot 3.5.16, llama.cpp b11960, Qwen3 4B Instruct 2507 Q4_K_M,
BGE-small English v1.5 Q8_0, existing PostgreSQL 18.1 with pgvector 0.8.7.

## Automated checks

`scripts/verify.ps1 -Database` completed successfully: **65 backend tests**,
zero failures/errors/skips; **16 frontend tests**, TypeScript and production
build successful. PostgreSQL tests run only in the separate `hmjai_test` database.
Raw local output: `.local/final-verification.log`.

Coverage includes unified request handling, history/cache persistence, schema
validation/correction failures, admission and deadlines, cancellation, safe URL
retrieval, durable-job lease recovery, relevance filtering, model configuration,
runtime rollback and browser stream state. These checks combine fixtures and
database integration; they are not a claim that every operational scenario has
been exercised with the real model.

## Real model measurements

These are individual observations, not percentile results or service-level targets.
Warmup, prompt size, cache state and other workstation activity affect latency.

| Request | Observed time | Result |
|---|---:|---|
| Streamed may/must explanation, uncached | first token 3.55 s; complete 15.89 s | Correct distinction, no unrelated sources |
| Structured negation comparison, uncached | 9.13 s | Valid JSON, CONTRADICTORY |
| Exact cached question after backend restart | 0.092 s | Persisted cache hit |
| Browser rewrite preserving 12 monitors / 18 November 2026 | 3.2 s | Quantity/date preserved |
| New offline question using saved JEP 444 | 65.22 s | Correct answer, saved citation, internetUsed false |

At one post-request snapshot Java used about 234 MiB working set, the chat runtime
4793 MiB, and embedding runtime 56 MiB. This is not peak memory measurement.
Long retrieved contexts have substantial CPU prompt-processing cost. The current
results do not establish that local generation is faster than every cloud API.

## Live operational and UI checks

- Stop closed project listeners 8080, 8081, 8082 and 5173; restart restored Ready.
  Shared PostgreSQL remained running. History and cache survived restart.
- During model loading, an SSE request receives HTTP 503 JSON with MODEL_SWITCHING.
  A regression test reproduces the earlier content-negotiation failure and passes
  with explicit JSON error content types.
- Invalid paths return 400 without replacing saved valid settings. Activation of
  a deliberately invalid GGUF restored the prior working model and fingerprint.
- Native chat and embedding APIs reject unauthenticated requests with HTTP 401.
- Administration Save was exercised in the browser, restored to eight threads,
  and Activate was exercised separately. Current desired paths point to Instruct
  and BGE artifacts. Settings shows runtime readiness and the active fingerprint.
- Chat streaming, completed answer, persisted history and administration were
  inspected in the actual browser. No browser console warnings/errors appeared
  in the final chat inspection. Screenshots are saved outside the source tree.
- Online retrieval of allowlisted `https://openjdk.org/jeps/444` persisted content;
  a different subsequent question used it in OFFLINE mode with no acquisition.

## Practical limits

Physical network disconnection / process-level outbound firewall blocking has
not been exercised. Offline connector exclusion is covered by automated tests
and observed provenance, and all inference/embedding endpoints are loopback.
The browser viewport override did not change the actual 878×690 viewport, so
mobile visual verification remains outstanding despite responsive CSS.
Task accuracy needs a larger representative evaluation set; the examples above
are smoke tests. This local demo has no organizational user authentication or
role-based administration. Keep loopback bindings until those are implemented.

Raw evidence is under ignored `.local/`: `benchmark.json`,
`stream-benchmark.json`, `online-evidence.json`, `offline-knowledge-evidence.json`,
`rollback-smoke.json`, `startup-sse-evidence.json`, and `memory-evidence.json`.
