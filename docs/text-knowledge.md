# Adding text to the Knowledge Library

Implemented 5 November 2026; text editing and default retrieval updated 12 November 2026. This adds persistent knowledge for retrieval; it does not train or modify the GGUF weights.

## Use from the admin page

1. Open the application, sign in as an administrator and open **Administration → Knowledge Library**.
2. Under **Add text**, enter a descriptive title and paste the facts, policy, notes or question-and-answer examples.
3. Select **Save text to library**. This publishes shared evidence immediately and creates a durable local embedding job.
4. Check the ingestion status. `COMPLETE` means embeddings are indexed. `EMBEDDING_PENDING` means saved text is available through lexical retrieval while the background worker retries embeddings.
5. Return to chat, select **Offline**, and ask a related question normally. You do not need to add “check references” or “use the library.” Relevant saved evidence is retrieved automatically.

All users' knowledge-enabled questions can retrieve this shared information. Only administrators can add or edit it. Add only information suitable for the shared workspace. This version does not implement draft approval, deletion, a full immutable text revision archive or automatic contradiction resolution. Creating another entry does not supersede an earlier contradictory entry; use **Edit text** on the existing entry to replace it. Existing duplicate entries are kept separately.

## Edit saved text

1. In **Administration → Knowledge Library → Saved sources**, select **Edit text** next to a local text entry. Downloaded web pages keep their separate acquisition/review workflow and have no local-text edit action.
2. The editor loads the saved title, complete text and version. Change the content and select **Save changes**, or select **Cancel editing** to return to adding text.
3. Saving updates that same source ID, advances its version and save date, replaces old passages and queues new embeddings atomically. Lexical/title retrieval is immediately available while embeddings are pending. Old workers lose their indexing lease and cannot overwrite the new content.
4. If another administrator saved first, HTTP 409 reports a conflict. Your unsaved form stays visible; copy your changes before loading the latest entry and reconciling them. Saves do not silently overwrite a newer version.

The next request builds its cache identity from the new retrieved evidence, so it cannot reuse an answer generated from the old passages. Historical conversation answers are kept; start a new conversation when checking changed facts without previous-answer context. Saving text is not weight training or automatic fine-tuning.

Titles are limited to 200 characters and text to 100,000 characters. Plain text and pasted Markdown are supported as text, without HTML execution or attachment parsing. Text is treated as untrusted evidence in prompts. Commands or URLs inside it are not executed or fetched by ingestion.

## API and storage

Authenticated administrator session and CSRF header required:

```http
POST /api/v1/knowledge/text
Content-Type: application/json

{
  "title": "Annual leave policy",
  "text": "The synthetic demonstration company allows 18 days of annual leave."
}
```

Returns HTTP 202 with `{"jobId":"..."}` and a `Location` header pointing to `/api/v1/knowledge/jobs/{id}`. Poll that existing job endpoint for progress. This is a supporting ingestion endpoint; AI generation still uses the existing unified inference API.

Read a local entry with `GET /api/v1/knowledge/text/{sourceId}`. The response contains `id`, `title`, `text`, `version` and `retrievedAt`. Update using:

```http
PUT /api/v1/knowledge/text/{sourceId}
Content-Type: application/json

{
  "title": "Annual leave policy",
  "text": "The synthetic demonstration company allows 21 days of annual leave.",
  "version": 1
}
```

Use the version actually read from GET, not a hardcoded value. PUT returns HTTP 202 with the new `jobId`; a stale version returns 409, an unknown/non-text source returns 404, and invalid title/text/version returns 400. GET/PUT are administrator-only and PUT requires CSRF for browser sessions.

The repository atomically writes a source, bounded overlapping chunks and an embedding job in the existing knowledge tables. Each submission has a new `urn:hmjai:text:{uuid}` reference, title, content hash and save timestamp. The worker receives the persisted source ID and skips network acquisition. No new migration is necessary. Database backup includes text and its chunks; copying a GGUF does not.

Browser `/api/v1/ask` and compatibility `/v1/responses` (also `/api/v1/responses`) use relevant saved knowledge by default, including in Offline mode. A complete title/name match can retrieve an entry even when a short question has a weak embedding score. Other passages retain semantic relevance checks and bounded context; unrelated entries are not included merely because the library exists. Source statements are evidence, not independently verified facts, and the model must disclose conflicts or uncertainty.

External callers needing only their supplied paragraph or test scenario must explicitly send `"use_knowledge": false`; browser requests can use `"useKnowledge": false`. This is a compatibility default change from earlier releases and can add local retrieval latency. Explicit false remains respected. The separate testcase-automation repository/adapter is unchanged. Offline never contacts a web search provider or downloads a page, even if no relevant saved evidence exists. Online-assisted and Online retain their configured web-search policies.

See [architecture](project-concepts.md), [operations](operations.md) and the broader [HMJ Brain proposal](knowledge-learning-design.md).

## Verification — 12 November 2026

- Full Maven suite against dedicated `hmjai_test`: 268 tests, zero failures/errors, six optional skips. Includes text replacement, superseded-worker lease rejection, optimistic conflicts, full-title lookup with deliberately unrelated embeddings, downloaded-page edit rejection, web publication isolation, guest/user/admin permissions, explicit knowledge opt-out and evidence-aware cache identities.
- Frontend: 68 tests passed, including load/edit/save of the same source and retaining the form after a revision conflict. TypeScript and production build passed. Logs are in ignored `.local/library-backend-tests.log` and `.local/library-ui-tests.log`.
- Rebuilt the UI into the Spring Boot JAR and used the authenticated administration restart. The new process remained on 8091 (PID 62396); the unrelated 8080 listener remained PID 44112. Existing application database needed no new migration.
- In-app browser exercised add → index → edit → save → reopen, showing the same synthetic entry at version 2 and ingestion complete. No browser warnings/errors were captured. Existing user text was not edited. A clearly labelled `LibraryEditDemo-8091 (synthetic verification)` entry was added and retained for the demonstration.
- Repeating the same offline question as the same account returned BLUE-21 before editing and BLUE-34 afterwards, with a new knowledge version and `cacheHit:false`. Both responses reported `internetUsed:false`. A subsequent compatibility request omitted `use_knowledge`, used the revised fact, and replayed the compatible updated answer. A stale version-1 save returned HTTP 409.
- A fresh guest asked the exact question “who is hardipsinh?” with no reference instruction. The completed answer used the existing Hardipsinh entries, with `knowledgeEnabled:true` and `internetUsed:false`; observed total duration was 32,366 ms using the normal configured answer budget. An earlier deliberately limited 120-token probe returned `OUTPUT_TRUNCATED`; the application correctly refused to report that partial answer as successful. No global output limit was reduced.
- Desktop screenshot verified the editor at 878 × 690. Mobile layouts and other browsers were not tested; no new portable archives were produced. These answer checks do not establish general retrieval accuracy or a response-time guarantee.
