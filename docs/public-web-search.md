# Public web search and reviewed evidence

Status: implemented source/API/UI behavior, 5 November 2026. Search is disabled by default. Focused component checks are described in [storage](public-web-storage.md); live end-to-end verification and a rebuilt release must be recorded separately in [VERIFICATION.md](../VERIFICATION.md). Existing ZIPs do not gain this feature when source files change.

## Modes and user behavior

| Mode | Evidence and network behavior |
|---|---|
| `OFFLINE` (default) | Local generation, saved eligible knowledge and compatible cached answers. No provider search or page download. Pending public pages are excluded from shared offline knowledge. |
| `ONLINE_ASSISTED` | Retrieve saved evidence first; search when no relevant approved saved evidence is available. An explicit URL in the current message can still request a fresh page. Scoped pending passages can supplement the same conversation. |
| `ONLINE` | Attempt fresh public search even when saved knowledge exists. The active local GGUF generates the answer from available evidence. |

Search outcomes distinguish `SUCCESS`, no-network `REUSED`/`NOT_NEEDED`, disabled access, and acquisition failures. If search fails but an explicitly requested page was fetched, `PAGES_ONLY_FAILURE` (or the corresponding reason) preserves the search warning and the page's review status. Assisted fallback to saved conversation evidence retains the failed search outcome. Neither case is labelled a successful live search.

The composer offers all three modes. **Online — search web** displays optional **Search terms** (maximum 512 characters) and a notice when search or guest search is disabled. Citations show the acquired public page, retrieval metadata and review state. A model answer is not proof that live search succeeded: inspect the evidence and search outcome.

Generation and embeddings keep using the selected EMBEDDED or SERVER runtime. This feature installs no external model, hosted AI service or additional background server. It does not train model weights.

## Query privacy and source safety

If nonblank, only `searchQuery` is used as provider search text. Otherwise search terms are derived from the **current message**, with URLs removed, whitespace normalized and a 512-character bound; URL-only input can fall back to its public hostnames. Previous conversation history and the separate caller `instructions` field are not appended to provider queries. The current message can still contain private information; use explicit public search terms when needed. Providers receive the query and the installation's network address. Requested websites receive normal HTTPS page requests.

Public page records store canonical URL, title, extracted text, hash, retrieval timestamp and review state. Separate origin rows hold owner/conversation identifiers. Source records do not contain raw prompts, search queries or conversation history. Local conversation history, opt-in learning captures and administrator API logs have their existing retention/privacy behavior; the request log can contain the prompt or explicit search terms. Administrator source review does not expose the guest's prompt or history.

Search uses DuckDuckGo HTML (`html.duckduckgo.com`) and Bing RSS (`www.bing.com`), in configurable order, without API keys. An empty, blocked, challenged or failed provider can fall back to the next configured provider. Provider availability, markup and throttling are outside the application's control. Result snippets are discovery hints; only fetched page text becomes answer evidence.

Public acquisition is independent of the administrator Knowledge Library's exact-host allowlist. It accepts passive public HTTPS pages, rejects credentials/custom ports and local/private destinations, checks DNS/public addresses through the pinned transport, and revalidates redirects. The public blocked-domain policy applies to exact domains and their subdomains, including provider hosts. No JavaScript execution, cookies/login, CAPTCHA solving, paywall bypass or form submission is used. HTML/XHTML and plain text are supported; PDFs, binary files and pages requiring JavaScript rendering are not extracted.

## Bounds and failure behavior

| Limit | Implemented behavior |
|---|---|
| Search candidates | At most 10 provider result entries considered |
| Page evidence | Up to three pages with host diversity, including supplied URLs |
| Acquisition deadline | At most 20 seconds, further bounded by the request deadline |
| Redirects/body | At most three redirects; 1 MiB response body |
| Extraction | At most 100,000 text characters per fetched page; stored revision text also has a 1 MiB byte limit |
| Prompt evidence | Bounded public context (6,500 characters), at most 1,800 passage characters per page; merged evidence is further bounded by orchestration |
| Admission | Default two active acquisitions; configurable 1–4. Page fetches within one acquisition also use bounded parallelism. |
| Guest rate | Default 10 acquisitions per 600 seconds, enforced for identity and remote address |
| Signed-in/integration rate | Default 20 acquisitions per 60 seconds per identity |

Admission windows and active counts are process-local and reset on restart. Integration calls share the reserved integration identity. Cancellation/deadline checks stop waiting promptly; acquisition capacity stays occupied until its network tasks exit. Rate/capacity rejection returns `WEB_RATE_LIMIT` (429).

Response metadata includes `mode`, `internetUsed`, `searchOutcome`, `evidenceStatus`, `sources`, `webRevisionIds` and current `webReferences`. Outcomes include `OFFLINE`, `NOT_NEEDED`, `DISABLED`, `GUEST_DISABLED`, `SUCCESS`, `EMPTY`, `CHALLENGE`, `BLOCKED`, `FAILURE` and `TIMEOUT`. `internetUsed:true` means network acquisition was attempted; it does not prove that usable evidence was obtained. Evidence status is `NONE`, `PENDING` or `APPROVED`; `PENDING` means at least one used public revision awaits review.

An online failure remains visible in metadata. The model is instructed to disclose unsuccessful live research and insufficient evidence for unsupported current facts. A plain text answer alone cannot guarantee that it followed that instruction. Read the outcome and citations when fresh facts are required. Model/context/output limits and request deadlines still apply after retrieval. A revision revoked during answer commit returns `WEB_SOURCE_UNAVAILABLE` (409); retry to prepare current evidence.

## Settings and administrator review

Sign in as administrator and open **Web Sources**. Settings persist in `app_settings` and apply to subsequent requests without model activation. Initial values are:

```json
{"enabled":false,"guestEnabled":true,"providerOrder":["DUCKDUCKGO","BING"],"blockedDomains":[],"maxConcurrent":2,"guestLimit":10,"guestWindowSeconds":600,"userLimit":20,"userWindowSeconds":60}
```

A guest can search only when both `enabled` and `guestEnabled` permit it. Disabling search prevents new acquisition; previously approved knowledge remains locally usable. Guest capabilities require a valid isolated guest session.

New pages become immutable `PENDING` revisions scoped to the acquisition owner and conversation. Administrators preview extracted content, select revisions and explicitly confirm bulk **Approve**, **Reject** or **Revoke**. Approval publishes that exact revision into shared knowledge and queues local BGE indexing. Lexical chunks are available while indexing is pending. Approval never follows confidence scores automatically. Existing administrator-managed knowledge keeps its previous eligibility.

Every bulk item includes its expected numeric review version. Stale versions or invalid transitions return an independent `CONFLICT`; refresh and inspect before another action. Successful review appends immutable audit history. Rejected, revoked and expired content cannot be silently approved again at the same URL/content identity. Changed public content creates another immutable revision.

Pending revisions expire after seven days. Access checks honor the expiry timestamp immediately; listing, review and scoped lookup materialize the `EXPIRED` state opportunistically. Content and audit records remain available for administrator inspection. There is no automatic deletion of guest accounts, source history or audit records.

Revocation removes shared retrieval chunks, cancels indexing leases, deletes dependent answer-cache entries and revokes datasets whose member provenance names the revision. Replay, reviewed examples and dataset publication/download recheck current approval. Pending source content cannot enter reusable reviewed examples or exported datasets. Original private histories and immutable exported member snapshots remain records; revoked datasets are no longer eligible downloads. Exact answer commits check dependency access transactionally, so a concurrent review change cannot commit a new reusable answer with withdrawn evidence.

Follow-up requests inherit web dependencies from every previous turn in their conversation, including offline follow-ups. A capture cannot discard pending-source restrictions simply by asking a second question. After a historical revision is rejected, revoked or expires, further generation in that conversation returns `WEB_SOURCE_UNAVAILABLE`; start a new chat using currently approved evidence. The history remains readable and its source review status is refreshed in the returned view without rewriting the original answer.

## APIs

Chat uses the existing authenticated and CSRF-protected `POST /api/v1/ask`:

```json
{"text":"Explain the latest public Java release information.","mode":"ONLINE","searchQuery":"OpenJDK latest release notes"}
```

`searchQuery` is optional and limited to 512 characters. `useKnowledge:false` is invalid in either online mode. Streaming keeps the existing SSE contract. The synchronous compatibility endpoints `/v1/responses` and `/api/v1/responses` accept `mode` and `search_query`; see [integration](local-provider-integration.md). Their default is Offline with saved knowledge enabled. Set `use_knowledge:false` for supplied-input-only offline decisions; selecting an online mode requires knowledge. Offline never initiates web retrieval when saved knowledge has no answer.

| Endpoint | Contract |
|---|---|
| `GET /api/v1/web/capabilities` | Authenticated user/guest; `{enabled,guestEnabled}` |
| `GET/PUT /api/v1/admin/web/config` | Administrator configuration with all fields explicit |
| `GET /api/v1/admin/web/sources` | Bare array of latest 200 revision records; text omitted as null |
| `GET /api/v1/admin/web/sources/{revisionId}` | Full immutable revision and current review state |
| `POST /api/v1/admin/web/sources/bulk` | `{action,items:[{revisionId,expectedVersion}]}`, up to 100 items; `{items:[{revisionId,outcome,status,version,message}]}` |

Review actions are `APPROVE`, `REJECT` and `REVOKE`; per-item outcomes are `APPLIED`, `CONFLICT` and `NOT_FOUND`. Administrator writes require CSRF. See [storage](public-web-storage.md) for exact revision fields, locking and schema details.

## Installation, upgrade and practical checks

Prerequisites remain Windows x64, the configured Java/native/GGUF runtime, and PostgreSQL 17+ with pgvector. Public search additionally needs outbound DNS/HTTPS connectivity to configured providers and target pages. No provider credential is required. Flyway V7 creates the additive revision/review/dependency tables and a nullable knowledge-source link; existing source records need no backfill.

Back up PostgreSQL before upgrading. Deploy a newly built application containing V7 and the corresponding UI; adding Markdown or scripts does not update the running JAR or an existing portable archive. New portable manifests include the public web guides. Enable search deliberately in Web Sources after installation. To operate without network access, keep it disabled or select Offline.

Before describing a deployment as validated, check guest/account isolation, all three modes, actual provider outcomes, pending review/approval, offline approved retrieval, revocation/cache/dataset invalidation, cancellation and package integrity on that installation. A disabled provider setting or an offline answer is not a successful live-search check. Keep prior release archives and their checksums; use the corresponding database backup when reverting schema-dependent application versions. Never rewrite an applied V7 migration or drop provenance to simulate rollback.
