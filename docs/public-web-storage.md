# Public web revision storage

Status: implemented persistence and review contract; whole-feature verification is recorded separately. Public search is disabled by default. This storage path uses PostgreSQL and the existing local embedding worker.

`web_sources` identifies canonical HTTPS URLs. `web_revisions` stores each URL/content SHA-256 pair once, with immutable title, text, retrieval timestamp and hash. Content is limited to 1 MiB. `web_revision_origins` records acquisition owner and conversation independently, so identical public content can be deduplicated without granting another conversation access. Source records contain no prompts, conversation history or search queries.

New revisions are `PENDING` and expire after seven days. Pending evidence can be used only by its acquisition owner in the acquisition conversation. Approval makes a revision globally eligible. Rejected, revoked and expired revisions cannot be approved again through a repeated review request; a changed page produces a different immutable revision.

## Browser administration contract

The existing session security protects `/api/v1/admin/web/**` with the administrator role. Writes also require CSRF. Authenticated guest sessions can read `/api/v1/web/capabilities`, which returns `enabled` and `guestEnabled`.

`GET` and `PUT /api/v1/admin/web/config` read and replace the `public-web` setting in `app_settings`. All fields must be explicit:

```json
{"enabled":false,"guestEnabled":true,"providerOrder":["DUCKDUCKGO","BING"],"blockedDomains":[],"maxConcurrent":2,"guestLimit":10,"guestWindowSeconds":600,"userLimit":20,"userWindowSeconds":60}
```

Concurrency accepts 1–4; limits accept 1–1000 requests and windows accept 1–86400 seconds. Provider order must contain DuckDuckGo and/or Bing once each. Blocked domains are plain hostnames, stored in lowercase.

`GET /api/v1/admin/web/sources` returns a bare array of the most recent 200 revision records with `text` null to keep the review queue bounded. `GET /api/v1/admin/web/sources/{revisionId}` returns one record including full text, or 404. Records contain `revisionId`, logical `sourceId`, `url`, `title`, `retrievedAt`, `contentHash`, `status`, `text` and `version`.

`POST /api/v1/admin/web/sources/bulk` accepts up to 100 independent optimistic review items:

```json
{"action":"APPROVE","items":[{"revisionId":"00000000-0000-0000-0000-000000000003","expectedVersion":1}]}
```

The response is `{ "items": [...] }`; each outcome has `revisionId`, `outcome`, `status`, `version` and `message`. Outcomes are `APPLIED`, `CONFLICT` or `NOT_FOUND`. Actions are `APPROVE` or `REJECT` for pending revisions, and `REVOKE` for approved revisions. Every change increments the review version and appends immutable `web_review_audit` history.

## Publication, dependencies and operation

Approval atomically creates a legacy knowledge source with its immutable revision UUID as the legacy ID, a private `urn:hmjai:web:` indexing reference, the public final URL and a `web_revision_id` foreign key. It writes lexical chunks and the existing durable `knowledge_jobs` indexing job. Pending revisions never enter shared knowledge tables. Administrator-created knowledge predating this feature retains its existing eligibility.

Answer commits record `web_answer_sources` dependencies only after checking current approval or pending owner/conversation access under database locks. The caller must record dependencies inside the answer transaction **before** changing `response_cache`; review takes the same epoch lock before invalidating caches. Revocation removes dependent cache entries and knowledge chunks, cancels indexing leases, marks datasets whose member case provenance lists the revision `REVOKED`, and retains immutable content and provenance. Unrelated datasets keep their existing status. The answer/learning integration additionally enforces eligibility before replay, capture or export.

Flyway V7 is forward-only and needs no backfill. A global database dependency epoch changes on approval, rejection, revocation and pending expiry. Expiry runs opportunistically during source listing, review and scoped context lookup; timestamp checks independently reject expired pending evidence even before its status is materialized. No external scheduler is required.

Rollback means disabling public search and using the preceding application release with its compatible database backup. Do not drop provenance tables or rewrite V7 in a migrated installation. Source text and audit history persist after revocation for administrator review.

Dedicated `WebPostgresTest` cases require an explicitly supplied `HMJAI_TEST_DB_URL` targeting `hmjai_test`. They never default to the application database. `WebPermissionsTest` exercises actual session, role and CSRF filters without starting inference.

Focused verification executed 5 November 2026 with the configured Java 25 runtime and PostgreSQL 18.1: `backend/mvnw.cmd -q -Dtest=WebPostgresTest,WebPermissionsTest test`, with the dedicated test database and credentials explicitly selected in the process environment. All seven PostgreSQL cases and three security cases passed, with no skipped tests. The checks include simultaneous answer commit and revocation, dataset invalidation without affecting unrelated datasets, immutable content, pending isolation/expiry, bulk version conflicts, durable indexing publication, role permissions and CSRF. This is focused component evidence; it does not establish live provider availability or the full browser/inference integration.
