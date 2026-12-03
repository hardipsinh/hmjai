# Reviewed learning and compact distributions: execution record

Approved implementation: configurable capture/review/examples/dataset export and optional training integration; Spring-served UI; compact Java runtime; small and offline Windows x64 packages; explicit database setup followed by Flyway. User's complete plan in the conversation is authoritative.

## Work allocation

- Packaging: single-process UI, runtime/build/launch/package/database-setup helpers and packaging regression checks.
- Learning backend: V6 migration, ownership/review, deterministic datasets, durable jobs and tests.
- Learning UI: opt-in capture/examples, accept/correct controls and full-page admin workflow/tests.
- Integration: inference/caching/atomic snapshots, optional training tools/readiness, deployment, end-to-end verification and documentation.

## Decisions and compatibility

- Ruling: retain the existing `feat/local-ai-platform` feature checkout and preserve its dirty state — the running installation and all previous uncommitted work are here. No reset, clean, commit or cross-project edit is authorized or needed.
- Ruling: default global settings are review/export enabled and capture/examples/training disabled. Per-request capture and example use always default false. Guest capture is forbidden.
- Ruling: training dependencies remain in a separately installed toolkit. Missing/unverified tooling cannot prevent normal inference startup or label an untested release usable.
- Ruling: normal application APIs remain loopback. Training/import/export cannot execute user-supplied shell commands or fetch remote schema references.
- Ruling: PostgreSQL server is an installation prerequisite; explicit setup may provision role/database, normal Flyway handles application tables.
- Dataset scenario groups default to the captured conversation ID, or the case ID when no conversation is present, so turns from a conversation share a split. Administrators must assign the same explicit scenario group to related variants across different conversations or sources before dataset creation; automatic near-duplicate grouping is not provided.

## Verification ledger

Pending: packaging regression/runtime smoke; database upgrade and review/correction ownership; opt-in/invalidation integration; deterministic datasets/group separation; optional toolkit readiness; UI interactions; both package integrity/relocation/startup and actual size reports.

Previous changes were recorded in `.local/before-reviewed-learning.patch`; previous verification remains in VERIFICATION.md. This record is updated as implementation proceeds. Existing ZIP snapshots are not silently modified.

## Implementation and review evidence

Compact deployment, reviewed-learning APIs/UI, grouped datasets/examples, and optional locked training integration are implemented. Final review found and fixed transitive example export permission leakage (augmented captures excluded in creation and historical eligibility) and inherited PostgreSQL role privileges (installer rejects memberships). Both privacy regression tests failed before fixes and passed afterward. Known evaluation fixtures remain excluded and the testcase-automation repository is unchanged.

Verification: React60 passed/build; Python12 passed; PostgreSQL focused9 passed; earlier final Java208/zero failures/six optional skips, final post-review build in progress. Live capture/correction/approval/exact replay/export/withdraw/contextmiss passed; 32-token fresh5311ms/reviewed107ms. Source owned restart applied V6; separate fresh installation DB setup and repeatedsetup passed. Compact runtime55,817,655bytes,19modules passed native/TLS/JDBC checks and relocated application boot. No real training/quality guarantee or visual browser QA claim. See docs/reviewed-learning-verification-2026-11-05.md for limitations.
Final post-review Java verify: BUILD SUCCESS; 211 tests, zero failures/errors, six optional native/GPU skips. Scoped reviewer accepted both fixes. No remaining findings.
Final delivery: r2appZIP107,184,770bytes (195,110,595extracted), offlineZIP2,592,555,193bytes (2,729,076,593extracted), standalone optionaltoolkitZIP18,114bytes. Actual compact launcher generation/restart/history passed on8080 with spaces, source restoredPID42816READY4B with finalJARmatchingZIPs, compatibilityanswerREADYoffline. All authorized implementation complete; no commit/push or consumerrepository changes. Browservisual/fullfirewall/realtraining limitations explicitly recorded.
