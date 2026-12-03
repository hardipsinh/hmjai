# Public web search execution ledger

User-approved scope: three modes; local GGUF generation; no-key DuckDuckGo HTML/Bing RSS; guest search; pending immutable page revisions; administrator bulk approval/rejection/revocation; versioned dependencies, cache/review/dataset invalidation; current Spring UI and portable packages. The full implementation plan in the conversation is authoritative.

## Allocation and interfaces

Persistence/review owns V7 and the new web repository/settings/admin APIs plus publication into existing knowledge storage. Search owns the public HTTPS fetcher/providers and bounded WebSearchService. UI owns online composer controls, evidence display and Web Sources administration. Root owns inference/compatibility integration, dependency enforcement, docs, full verification, deployment and new package snapshots.

The same feature checkout is retained, preserving all existing dirty work and prior release archives. No commits or consumer-repository edits. PostgreSQL and existing Java/native/model identities remain unchanged. Search settings default disabled; guests may search when enabled. No external AI/model training or additional installed service.

## Integration scan

| Producer / consumer | Contract | Resolution |
|---|---|---|
| Source repository / search | Save public pages as owner/conversation-scoped pending revisions; return immutable revision metadata | No prompts/history stored in source records |
| Source publication / legacy retrieval | Only APPROVED web revisions materialize into knowledge sources/chunks; revoke removes eligibility | Existing admin-managed knowledge remains approved |
| Search / AskService | Bounded context, sources, version, outcome/evidence status and revision dependencies | Local generation stays unified; offline never calls search |
| AskService / Store / revocation | Successful responses atomically link revision dependencies and check current access | Pending evidence scoped to origin; shared approval required for export |
| Source review / UI | Explicit revision/version bulk actions and per-item conflicts | Admin decisions only; no confidence-based approval |
| Release / runtime | Existing compact JVM and packaged React/native artifacts | Build only after serial Java/UI checks; preserve previous ZIPs |

## Verification

Implemented source storage/review, search/fetch policy and providers, UI, compatibility adapters, orchestration, historical dependencies and learning/dataset eligibility. PostgreSQL/security and transport/service tests passed; UI 66 tests and production build passed. Live guest search, bulk approval, offline new-question retrieval, revocation/history rejection, guest admin denial, restart and exact-cache checks passed. See the dated public-web verification guide.

Ruling: carry web dependencies transitively through conversation history; withdrawn historical evidence rejects further generation with 409 and leaves history readable. Otherwise an offline follow-up capture could bypass source publication/export restrictions.

Ruling: report REUSED, acquisition failure and PAGES_ONLY_* distinctly. Saved evidence and a fetched explicit page do not establish that the search provider succeeded. Added regressions before final release.

Complete: final clean package 260 Java tests, zero failures/errors, six optional skips. Both web-r2 archives sealed and complete inventories/archive sidecars reverified. Relocated compact package launched/generated offline against hmjai_test on temporary port 18080, then stopped after ownership checks. Main port 8080 runs the final matching JAR and reports READY. Detailed sizes, hashes, evidence and unexecuted checks are in docs/public-web-release-2026-11-05.md. Earlier r2 reviewed-learning archives remain unchanged; preliminary web snapshots are superseded.
