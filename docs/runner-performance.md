# Local runner performance verification — 4 November 2026

## UI stream rendering — 12 November 2026

The chat already consumed SSE tokens immediately and had no artificial typing animation. Each token previously updated the parent message list, rerendering completed message components and reparsing their Markdown. The UI now memoizes message components and batches subsequent token bursts into one animation-frame update; the first token is displayed without waiting for a batch. A 100 ms fallback prevents paused background frames from holding received text indefinitely. No output limit, model setting, retrieval policy or API contract changed.

Pending text is flushed when Stop is pressed or a request fails. Pending callbacks are disposed on navigation, unmount and final result so delayed text cannot overwrite a completed answer or another conversation. UTF-8/Unicode characters and Markdown remain intact, and completed JSON still requires server validation.

Deterministic regressions: a 29,000-character completed Markdown answer rendered once rather than 26 times across 25 extra parent renders; 1,001 synthetic token events emitted two text-update callbacks, preserving all content. These measure render/parse work, not milliseconds saved on actual inference. The local GGUF's prompt processing and token generation remain the limit for many workstation answers; this change does not establish a response-time improvement or GPU speedup.

Verification: all 75 frontend tests passed, followed by TypeScript checking, the production UI build and Maven packaging (`-DskipTests`; no Java implementation changed in this update). Logs: `.local/stream-ui-all-tests.log` and `.local/stream-ui-package.log`. The owned application restarted successfully on 8091; the unrelated application on 8080 remained running. Live browser checks observed an offline answer completing in 21.4 seconds, a separate long answer displaying several sections while Stop remained available, and Stop retaining the received answer with the incomplete-response notice. No browser warnings or errors were captured. The 21.4-second sample is a functional observation, not a before/after speed comparison.

Current behavior update (12 November 2026): the measurements below are historical. Compatibility requests now enable saved knowledge by default to match chat. Evidence-only automation must explicitly send `use_knowledge:false` to retain the supplied-input-only behavior described below; see [integration](local-provider-integration.md). This may change latency for callers that omit the field.

Later evaluation: [4B/8B and unchanged consumer results, 5 November](stronger-model-evaluation-2026-11-05.md). The 32,000-token configuration below is historical; the later comparison preserves the then-active 8,000-token context.

The CPU-only workstation is faster after the integration corrections, but the
complete long routing requests still do not meet a 10–20-second response target.
Do not enable live-call use on the strength of short or cached prompts alone.

## Confirmed causes and implemented changes

The original grading requests retrieved unrelated saved JDK documentation.
The synchronous caller abandoned requests at 60 seconds while the server's
active deadline was 320 seconds. Later requests waited behind abandoned work;
recorded completed calls took approximately 93, 125 and 155 seconds.

`POST /v1/responses` now defaults to supplied-input-only processing and a
55-second total deadline. Native cancellation releases the generation slot on
deadline. This bounds wasted work but does not detect an early synchronous TCP
disconnect immediately. Chat knowledge retrieval and long output limits remain
available. No model change, answer truncation, external AI, or validation bypass
was introduced.

Native prompt batches increased from 128 to 512 tokens. Valid exact input
prefixes can be reused after successful generation; generated/divergent tails
are removed and the final input token is evaluated again. Cancellation/error
invalidates reuse. Administration now separates generation threads from prompt
threads. Existing saved settings inherit their old thread count. The current
installation uses 8 generation threads and 24 prompt threads, with the original
32,000-token context, 4,096-token output limit and embedded Qwen3 4B Q4_K_M model.
Thread configuration is part of exact cache identity.

Measured token usage and stage timings are returned for embedded inference.
Errors after admission include timings too. Cache hits and runtime paths without
measured usage omit token usage rather than estimating it. A configurable
integration bearer key is supported; the existing loopback-only installation
retains its explicit unauthenticated policy unless a key is configured.

## Exact synthetic runner fixtures

Unchanged request payloads came from
`D:/tmp/ta-logs/local-model-runtime-request-fixtures.json`. Requests were sent
sequentially, without external AI or live calls. All entries below are cache
misses, with knowledge disabled. These are individual measurements, not P95/P99
or accuracy claims for arbitrary prompts.

| Fixture | Corrected build, 8/8 threads | Tuned build, 8/24 threads | Final result |
|---|---:|---:|---|
| Complete requirements grading | 44.609 s | 36.656 s | Correct `pass:true` |
| Missing requirement grading | 29.922 s | 25.422 s | Correct `pass:false` |
| Explicit refusal grading | 32.875 s | 30.016 s | Correct `pass:true` |
| Decomposed required-item grading | 27.516 s | 23.375 s | Passed, verbatim grounded checks |
| Saved-fact reply routing | 55.109 s | 55.094 s | HTTP 504 TIMEOUT |
| Refusal reply routing | 55.172 s | 55.094 s | HTTP 504 TIMEOUT |
| Spanish language and Unicode quote | 8.531 s | 7.203 s | Spanish, confidence 1.0, exact quote |

The first tuned grading fixture processed 782 prompt tokens in 12.254 seconds
and generated 219 output tokens in 23.625 seconds. The larger saved-fact router
spent 41.285 seconds processing its prompt and 13.681 seconds generating a
partial result before cancellation; no partial successful answer was returned.
The server returned to zero active/waiting generations after the suite.

Raw evidence: `.local/runner-perf-eight-thread-results.json`,
`.local/runner-perf-results.json`, `.local/runner-perf-tuned-benchmark.log`.
The diagnostic benchmark initially tested a wrong language-result key; the
stored first-run result was revalidated against the actual `turns` schema and
raw Unicode code points. The final tuned run uses the corrected assertion.

## Operational and automated checks

`scripts/verify.ps1 -Database -Native` passed 117 backend tests (no failures,
errors or skips), 23 frontend tests, TypeScript and the production build.
Evidence: `.local/integration-perf-reviewed-verification.log`.
An independent review identified an optional-auth path-matching bypass; the fix
uses Spring's parsed path and `/v1/**` pattern. Four MVC regression cases verify
both authorized routing and unauthorized rejection for equivalent encoded and
matrix-parameter paths. Review found no other important concrete issue.

Actual HTTP checks verified a native generation stopping at its two-second
deadline (2.047 seconds end to end), then a correct recovery request in 3.141
seconds. An exact cache hit took 47 ms with usage omitted. Schema-validated JSON
returned as an `output_text` string in 2.140 seconds. Two small simultaneous
requests remained isolated and completed in 1.313 and 2.406 seconds.
Evidence: `.local/runner-operational-results.json`.

The native tests exercise GGUF generation, repeated prefix reuse, changed input
without answer leakage, Unicode, cancellation recovery and embeddings. API tests
verify optional knowledge, deadlines, unsuccessful schema correction, supplied
instructions, authentication policy and no successful persistence on failure.

## Caller integration

Continue using `model: "hmjai-local"` and a string `input`. Optional fields are:

```json
{
  "model": "hmjai-local",
  "input": "The complete supplied task and evidence",
  "instructions": "The task-specific instructions",
  "use_knowledge": false,
  "timeout_seconds": 55,
  "temperature": 0
}
```

`response_schema` optionally validates the JSON contents of `output_text` with
one bounded correction attempt; it does not infer task-specific checks or replace
the caller's evidence validation. The server does not support message-array
input or streaming on this compatibility route. These are explicit HTTP 400
responses, not missing behavior required by the inspected string-input runner.
See [the integration guide](local-provider-integration.md) for authentication,
usage, error and network policy details.

One active model generation remains shared. Post-call grading must be kept out
of the live reply-critical path in the calling application; this server does not
preempt an active generation. Deadline configuration cannot make a long answer
finish faster. For the same full prompts/model and a strict 10–20-second target,
GPU acceleration or a separately evaluated faster model is still required.
No testcase-automation source/configuration was changed by this work.
