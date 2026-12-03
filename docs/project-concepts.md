# Project concepts and architecture

Status: current implementation, reviewed against the source on 5 November 2026. Proposed learning features are documented separately in [the HMJ Brain design](knowledge-learning-design.md).

## What this project owns

HMJ AI owns the Java API, orchestration, prompts, knowledge storage, history, caching, accounts, administration and deployment tooling. It runs downloaded pretrained model weights. It does not currently train those weights or automatically learn from chats.

The user sends one general instruction, such as “Explain these notes, rewrite them professionally, and identify any contradictions.” The same generation API handles the requested work without separate explain, compare or rewrite routes.

## The different kinds of memory

| Component | Meaning | What changes it today |
|---|---|---|
| Language-model weights | Billions of numerical parameters that generate language and capture patterns from prior training | Activating a different GGUF file |
| Conversation context | Earlier messages supplied to the model for a particular conversation | Successful completed chat turns |
| Knowledge base | Saved source text, chunks and metadata that can be retrieved for a new question | Admin URL/text ingestion and explicitly approved public web revisions |
| Embedding vectors | 384-number representations used to find related knowledge passages | Local BGE indexing of saved passages |
| Exact answer cache | A reusable answer for matching input, context, model, settings and evidence | Successful eligible requests; expiry and identity changes affect reuse |

An embedding vector is an index for finding text; it is not a new language-model weight matrix. Saving a document does not modify the GGUF. Cached answers do not teach the model how to answer new questions.

## Components and process boundaries

```mermaid
flowchart LR
    UI[React chat and admin UI] --> API[Spring Boot API]
    Consumer[Other local application] --> API
    API --> Ask[AskService orchestration]
    Ask --> PG[(PostgreSQL and pgvector)]
    Ask --> Native[Java 25 FFM / llama.cpp DLLs]
    Native --> GGUF[Chat and embedding GGUF files]
    Worker[Durable knowledge worker] --> PG
    Worker --> Native
    Worker --> Fetch[Allowlisted HTTPS acquisition]
    Ask --> Web[Bounded public HTTPS search/acquisition]
    Web --> PG
```

In **EMBEDDED** mode, generation and embeddings execute through native libraries loaded inside the Java process. The code uses the stable Foreign Function and Memory API; Java itself does not provide built-in GGUF inference or neural-network training. No internal inference HTTP server is needed in this mode.

**SERVER** mode is an optional alternative that starts project-managed llama.cpp processes on loopback ports 8081/8082. It offers process isolation and remains useful for comparisons. Both modes use the same public Spring API. Model artifacts stay outside PostgreSQL.

## Request flow

1. `ApiController` accepts `POST /api/v1/ask`, with JSON or SSE response negotiation. Browser callers have a guest or signed-in session; mutations require CSRF.
2. `AskService` validates the request, fixes its owner identity, enforces admission/deadline rules and serializes turns for the conversation.
3. It loads owner-authorized conversation history and retrieves relevant saved evidence when knowledge is enabled. Offline never searches or downloads. Online-assisted searches when approved evidence is insufficient; Online attempts fresh public search. Only current-message search terms or explicit search terms go to providers; private history is not appended.
4. It builds instructions, history, input text and bounded evidence. It computes the exact cache identity after determining the evidence version.
5. A compatible cache hit reuses the answer. Otherwise the request enters the bounded inference gate, checks the token budget and calls the active runtime.
6. Optional JSON-schema output is validated. At most one correction attempt is allowed within the request deadline.
7. A successful complete exchange is saved atomically with metadata and an eligible cache result. Failed/cancelled partial answers are not successful conversation turns.
8. The response includes model identity, timing, cache status and source provenance. SSE sends incremental text; structured output is emitted after complete validation.

`POST /v1/responses` is a synchronous compatibility adapter for other applications. It calls the same orchestration and defaults to offline with saved-knowledge retrieval enabled, matching browser chat. Set `use_knowledge:false` explicitly for supplied-input-only processing. An explicit online `mode` enables configured knowledge/search, with optional `search_query`. The browser session policy and optional integration bearer-key policy are different; see the [integration guide](local-provider-integration.md). Administrator text editing replaces the same source's passages, invalidates old indexing leases and queues local re-indexing; see [text knowledge](text-knowledge.md).

## Knowledge flow today

An administrator submits a URL through the Knowledge Library. The network policy validates the exact allowed DNS host, HTTPS connection and public destination address, including redirects. A PostgreSQL job records the work. A worker fetches and normalizes the text, stores it, splits it into passages and attempts local embeddings. Lexical retrieval can use stored passages while embedding work retries.

Administrator library ingestion keeps current source content, hash, retrieval time and numeric version in `knowledge_sources`; refreshing changed content replaces its chunks. Public search uses a separate immutable `web_revisions` archive and review state. Only approved revisions materialize into shared `knowledge_sources`/chunks, with `web_revision_id` provenance and a local indexing URN. Revocation removes their chunks and invalidates dependent answers/datasets.

Administrators can also [save text directly](text-knowledge.md). The source, passages and embedding job are written atomically. Its local URN and persisted source ID let the worker index it without a network fetch.

Approved knowledge belongs to the shared local workspace. Its administration API is ADMIN-only; chat uses it internally. Conversation ownership is private. Public pages awaiting review remain isolated by acquisition owner/conversation; they expire after seven days. Reviewed corrections, immutable learning datasets and public revisions are implemented. Per-user collection/file-upload/data-pack extensions remain proposed; optional training has separate installation and evaluation requirements.

Downloaded content is supplied as untrusted evidence. It never becomes a system instruction merely because it was saved. Public search runs only for an online request when enabled; no autonomous broad crawling or weight training runs in the background. See [public web search](public-web-search.md) for network privacy and provider limitations.

## Database and code map

| Area | Existing tables | Main source location |
|---|---|---|
| Chats and generation records | `conversations`, `messages`, `inference_runs` | `backend/src/main/java/com/hmjai/AskService.java`, `Store.java` |
| Model/prompt identity and cache | `model_versions`, `prompt_versions`, `response_cache` | `AppProperties.java`, `AskService.java`, `admin/ModelIdentity.java` |
| Knowledge and durable jobs | `knowledge_sources`, `knowledge_chunks`, `knowledge_jobs` | `knowledge/KnowledgeService.java`, `KnowledgeRepository.java`, `KnowledgeWorker.java` |
| Public web lifecycle | `web_sources`, `web_revisions`, `web_revision_origins`, `web_review_audit`, `web_answer_sources`, `web_dependency_epoch` | `knowledge/WebSearchService.java`, `WebFetcher.java`, `WebRepository.java`, `WebSettings.java` |
| Accounts | `app_users`, conversation `owner_id` | `security/` |
| Configuration | `app_settings` | `admin/`, `knowledge/KnowledgePolicyRepository.java` |
| Request/response diagnostics | `api_calls` | `audit/` |
| Embedded inference and embeddings | GGUF/DLL files, not database blobs | `embedded/EmbeddedModel.java`, `LlamaNative.java`, `EmbeddedRuntime.java` |
| UI | Persistent data comes from the API | `frontend/src/App.tsx`, `AdminConsole.tsx`, `Administration.tsx`, `ModelPicker.tsx` |
| Startup and delivery | `.local/runtime.json`, portable manifest | `scripts/start.ps1`, `start-portable.ps1`, `package-portable.ps1` |

Flyway migrations V1–V7 live under `backend/src/main/resources/db/migration`. V6 adds reviewed learning; V7 adds public web lifecycle/dependencies and a nullable legacy knowledge link. Existing applied migrations must remain unchanged; new schema changes require new migrations.

## Configuration and operating limits

The repository `.env` and process environment provide startup configuration. Saved administrator settings in PostgreSQL override fresh runtime defaults. Saving desired model configuration and activating it are separate actions. Changing a native-library directory after its first load requires a Java restart; changing a GGUF can use model activation.

The validated model/runtime artifacts and hashes are pinned in `artifacts.lock.json` and the native SHA-256 inventory. BGE-small English v1.5 with 384 dimensions is the supported embedding configuration. Changing embedding families requires an indexing migration.

The current demo binds to loopback. Installed UI/API share port 8080; developer preview explicitly uses 5173. The launchers and browser-origin policy assume these ports; changing one Spring setting alone does not reconfigure the whole installation. Long CPU inference requests remain slow. More threads, asynchronous calls, caching and additional RAM do not guarantee that a new long answer completes in ten seconds.

## Current reviewed-learning and distribution code map

- `com.hmjai.learning`: settings, authorized capture/review, durable jobs, stored BGE examples, datasets and optional training coordination.
- `AskService`: explicit request flags, complete prompt snapshots, exact correction replay and provenance; `Store` commits captures with completed exchanges.
- Flyway V6: additive learning/review/dataset/job/release records; existing migrations remain unchanged.
- `frontend/src/Learning.tsx`: administrator configuration, review queue, dataset/export/job controls; message controls submit owner feedback.
- `UiController` and Maven static resources: installed React and API share Spring Boot port 8080. Unknown API/Actuator requests never become HTML.
- `scripts/build-compact.ps1`, `build-java-runtime.ps1`, `package-portable.ps1`: build-time frontend/jlink and two checksummed distributions.
- `scripts/setup-database.ps1`: explicit role/database/pgvector setup; no bootstrap administrator credentials retained.
- `tools/training`: separate optional locked environment, real training/conversion/evaluation contracts; never installed for normal chat.

Follow [reviewed learning](reviewed-learning.md), [compact installation](compact-install.md) and [training](training.md) for the current contracts. Proposed collection/data-pack extensions in the design document remain future work.
