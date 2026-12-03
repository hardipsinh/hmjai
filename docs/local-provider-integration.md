# Connect testcase-automation to HMJ AI

Use [testcase-automation.env.example](testcase-automation.env.example) in the
configuration loaded by both your backend and functional runner, then restart
their processes (the clients can be cached). Select `local` explicitly; `auto`
can prefer AI Hub or Azure. No other application's configuration is changed by
this implementation.

```dotenv
TEST_GRADER_PROVIDER=local
LOCAL_LLM_BASE_URL=http://127.0.0.1:8080/v1
LOCAL_LLM_API_KEY=local-development-key
LOCAL_LLM_MODEL=hmjai-local
LOCAL_LLM_MAX_RETRIES=0
```

The base URL stops at `/v1`. The client appends `/responses`, producing
`POST http://127.0.0.1:8080/v1/responses`. This is the existing Spring Boot
application, not another inference server. Both EMBEDDED and SERVER modes work
through the same adapter. The stable `hmjai-local` alias selects the currently
active Administration model. The response reports its actual model name and
fingerprint; this endpoint does not load a model based on an arbitrary request.

## Contract and a smoke request

```powershell
$payload = @{
    model = 'hmjai-local'
    input = 'EXPECTED: Delivery is approved. ACTUAL: Delivery is not approved.'
    instructions = 'Compare the meaning. Return only JSON with pass (boolean) and reasons (array of strings).'
    temperature = 0
} | ConvertTo-Json
$result = Invoke-RestMethod http://127.0.0.1:8080/v1/responses `
    -Method Post -ContentType application/json `
    -Headers @{Authorization='Bearer local-development-key'} `
    -Body $payload -TimeoutSec 130
$result.output_text
$result.output_text | ConvertFrom-Json
```

Request fields:

| Field | Supported behavior |
|---|---|
| `model` | Required string, `hmjai-local` |
| `input` | Required nonblank text, maximum 16,000 characters |
| `instructions` | Optional system instructions, maximum 8,000 characters |
| `temperature` | Omitted or numeric zero (deterministic greedy decoding) |
| `stream` | Omitted or false; this adapter is synchronous |
| `use_knowledge` | Optional boolean; defaults `true`, including Offline. Set `false` for supplied-input-only decisions; online modes require `true` |
| `timeout_seconds` | Optional positive integer, at most the active Administration deadline; includes queue/retrieval/generation |
| `max_output_tokens` | Optional positive integer, at most the active Administration output limit; applies only to this request, its context reservation and cache identity |
| `response_schema` | Optional local JSON schema for the generated JSON value; validates and permits one correction attempt |
| `mode` | Optional `OFFLINE` (default), `ONLINE_ASSISTED` or `ONLINE`; online modes require knowledge, and public acquisition runs only when enabled |
| `search_query` | Optional explicit public search terms, at most 512 characters; otherwise derived only from current `input` |

The completed response has this shape:

```json
{
  "id": "resp_<request UUID>",
  "object": "response",
  "model": "Qwen3-4B-Instruct-2507-Q4_K_M",
  "output_text": "{\"pass\":false,\"reasons\":[\"The statements contradict.\"]}",
  "metadata": {
    "runtimeMode": "EMBEDDED",
    "cacheHit": false,
    "internetUsed": false
  }
}
```

`output_text` is a nonempty string. JSON requested only through instructions is
not automatically schema-validated. Supply `response_schema` for validation:
the same validator as `/api/v1/ask` rejects unsuccessful correction with HTTP 422.
Schemas cannot fetch remote references. This is a compatibility subset for the supplied local client,
not a full implementation of every Responses API feature. Arrays of input
messages, tools, nonzero sampling temperatures, streaming and unknown fields
return HTTP 400 rather than being silently ignored. Embedded uncached inference
reports actual tokenizer/sample counts in `usage` (`input_tokens`, `output_tokens`,
`total_tokens`), including correction attempts. Cached answers and runtime paths
without measured counts omit usage; character-based estimates are never returned.
Output counts exclude the terminal end-of-generation token.

The adapter reuses the existing request queue, deadlines, exact cache,
persistence, error handling and selected runtime. Caller instructions
are included in the exact cache identity. Requests default to OFFLINE here.
Saved knowledge is enabled by default on this route, matching chat as of
12 November 2026. Use `use_knowledge:false` when grading only supplied evidence;
callers that previously omitted it must set false explicitly to retain that behavior.
Retrieval can add latency. `/api/v1/ask` also accepts optional
`useKnowledge`, `timeoutSeconds`, `mode` and `searchQuery`. Explicitly disabling
knowledge with either online mode is invalid. On this compatibility route,
omitting `use_knowledge` enables local retrieval in Offline and knowledge/search in
an explicitly selected online mode. Omitting mode still selects Offline and never
triggers internet retrieval. No change was made to the external automation adapter.

Public search is disabled by default; administrators enable it under **Web Sources**.
`ONLINE_ASSISTED` uses saved approved evidence first and searches when it is
insufficient. `ONLINE` attempts fresh search. Both use the active local GGUF.
The separate `instructions` and previous chat history are not appended to provider
queries. If `search_query` is omitted, current `input` can be sent as normalized
search terms, so specify public search terms when the input contains private data.
The integration route uses the reserved integration identity and shares its rate
window across clients. Each adapter call creates a new conversation, so pending
public evidence from one call is not shared with another call until approved.

For example, the additional fields `"mode":"ONLINE", "search_query":"OpenJDK
latest release notes"` request public acquisition. Provider/page failures remain
visible in `metadata.searchOutcome`, `metadata.evidenceStatus` and citations;
`internetUsed:true` records an attempt, not successful fresh evidence. Observe
these fields when current facts matter. Pending revisions expire after seven days;
approval makes evidence shared, and revocation invalidates dependent reuse/export.
See [public web search](public-web-search.md) for precise bounds, supported content,
privacy, administrator review and failure behavior.

## Limits affecting the calling application

The inspected local client waits 60 seconds per attempt. This route now defaults
to a **55-second total deadline**, capped by the active Administration deadline.
Configure `HMJAI_RESPONSES_TIMEOUT_SECONDS` at startup or explicitly send
`timeout_seconds` per request. A 20-second interactive budget can use 18 seconds
to allow HTTP overhead; exceeding it returns an error, not a fabricated/partial
answer. The native abort callback releases inference on deadline. This prevents
abandoned work running for the previous 320-second workstation configuration.
Early TCP disconnects on synchronous requests are not reliably detectable before
writing the response; keep the server deadline below the caller timeout.

One model generation remains active at a time. Background grading can still
delay interactive work; the calling application must schedule it outside the
reply-critical path. This change does not promise preemption or a 20-second SLA.
Long tasks can explicitly request a longer deadline with a coordinated longer
client timeout; no output-length limit is lowered by the integration adapter.

For a short structured decision, callers can explicitly use `max_output_tokens:128`
while leaving long chat answers at the Administration default. This is a ceiling,
not a speed setting: generation normally ends before reaching it. An unfinished
text response returns `OUTPUT_TRUNCATED` (422); schema output must still pass
validation. Lowering the ceiling never turns incomplete JSON into a successful
decision. Omit the field to preserve the configured default.

Context and output budgets use the active Administration settings (the shipped
defaults are 4,096 and 512, but workstation overrides may differ). Context
overflow returns `CONTEXT_LIMIT` (HTTP 413), not silent truncation. Queue full
returns 429; model loading/unavailability returns 503; empty model output returns
502. Accuracy and complex JSON output need representative task evaluation.

The development key above satisfies the client's nonempty-key check. With
`HMJAI_RESPONSES_API_KEY` empty, the policy is explicitly **loopback-only with no
key authentication**, so arbitrary bearer values are accepted. To enable key
validation, configure a secret in HMJ AI's `.env` and the same value in the
calling client's `LOCAL_LLM_API_KEY`, then restart. Missing/invalid keys return
401 throughout the `/v1` integration namespace, including encoded/matrix-parameter
spellings matched by Spring MVC; this does not expose the listener or authenticate the
Administration UI. Do not publish this listener to the LAN.

`metadata.timings` exposes measured `knowledgeMs`, `queueMs` and, for embedded
generation, `tokenizeMs`, `promptMs`, `decodeMs`, `firstTokenMs`, `promptTokens`,
`reusedPromptTokens` and `outputTokens`. `firstTokenMs` starts at native prompt
formatting/tokenization, excluding queue and knowledge time. Counters accumulate
across correction attempts. Inspect them in Administration → API Logs → response.
Native prompt batches now use 512 tokens. The runtime retains only a valid input
prefix, removes generated/divergent suffixes and re-evaluates the final input
token; cancellation/error invalidates reuse. Exact answer caching is separate.
Administration exposes **CPU threads** for answer generation and **Prompt
processing threads** separately. The latter is `promptThreads` in saved settings;
older settings without this field inherit `threads`. Both native modes honor it.
Thread settings participate in exact cache identity. Save and activate a changed
runtime setting; knowledge-host changes still apply immediately without activation.
Integration errors after admission include measured `metadata.timings` and
`metadata.durationMs`, including elapsed prompt processing on native timeout.

## A different computer later

`127.0.0.1` always refers to the caller's own machine. This service currently
binds to loopback and rejects nonlocal hosts; substituting this workstation's LAN
IP will not work. For a remote test, use an authorized authenticated tunnel that
forwards the remote machine's local port to this workstation's loopback port,
then point the client at that forwarded localhost port. Alternatively deploy
the application behind authenticated TLS ingress with inference-only routes,
client authorization and firewall rules. Administration and conversation access
must stay protected. No listener/firewall/SSH configuration is changed here.

## What the internet dropdown actually does

ONLINE_ASSISTED retrieves explicit HTTPS URLs approved in Administration → Configuration → Knowledge access. It does
not perform general web search or call an external AI. Currently `openjdk.org`
is allowlisted. For example use the chat UI in Online-assisted mode with:

> According to https://openjdk.org/jeps/425, which JDK release first previewed
> virtual threads? Answer in one short sentence.

A live request on 4 November 2026 fetched this new source and answered JDK 19
in 55.160 seconds with `internetUsed: true`, `cacheHit: false` and a persisted
source/retrieval date. Evidence: `.local/online-compat-evidence.json`.

Without a URL, no internet acquisition occurs. Unapproved hosts are rejected by
the network policy. A fresh saved URL can be reused without another download,
so `internetUsed: false` can also be expected in online-assisted mode. Saved
sources remain usable offline. To permit another public host, add its exact
hostname in Administration → Configuration → Knowledge access → Approved website hosts and select
Save website hosts. It applies immediately and persists across restarts.
`HMJAI_ALLOWED_HOSTS` in `.env` only seeds the list before the first UI save;
saved settings take precedence, including an intentionally empty list.

## Optional reviewed learning

`record_for_learning` and `use_examples` are strict booleans, both false by default. They mirror the browser API's `recordForLearning` and `useExamples` fields. Existing automation adapters remain unchanged.

The stateless `/v1/responses` identity cannot consent on behalf of a human, so persistent capture is rejected there. Signed-in users may use `/api/v1/responses` with cookie/CSRF authentication when explicit capture is needed. Guests cannot submit learning feedback. Administrators must enable capture, review and any desired example use independently. See [reviewed learning](reviewed-learning.md) for scope, replay identity, review permissions and export provenance.
