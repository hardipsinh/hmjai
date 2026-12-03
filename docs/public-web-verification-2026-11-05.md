# Public web verification — 5 November 2026

Status: implemented on the Windows x64 workstation. See [public web search](public-web-search.md) for configuration and [storage](public-web-storage.md) for schema and locking. These observations describe this installation; they are not latency or answer-accuracy guarantees.

## Configuration and automated checks

- Eclipse Temurin 25.0.5+8, Spring Boot 3.5.16, PostgreSQL 18.1/pgvector, embedded llama.cpp b11960, pinned Qwen3-4B-Instruct-2507 Q4_K_M and BGE-small-en-v1.5 Q8_0. The running model uses CPU.
- Full final Maven package: **260 tests, zero failures, zero errors, six skipped**. Dedicated database suites used `hmjai_test`; production was not used for destructive tests. Logs: `.local/web-release-java-verification.log`.
- Skips: optional native-model, Intel Vulkan and native-template checks were not enabled, and the Windows symbolic-link test could not create its fixture. This feature did not revalidate GPU performance or train a model.
- React/TypeScript production build passed; **66 UI tests passed across ten files**. Coverage includes mode/query controls, guest gating, exact revision/version review conflicts, previews and evidence display.
- PostgreSQL tests cover pending isolation, immutable revisions, exact-version conflicts, approval/indexing, revocation, dataset eligibility, cache invalidation, concurrent answer commit versus revocation, and historical provenance. Mocked transport tests cover providers, fallback, challenge/empty results, redirect/payload restrictions, bounded concurrency, cancellation and deadlines.
- Packaging helper checks passed: Java-only installation, relocatable paths, model-free package plan, exclusion of credentials/history/dependency trees, and inventory/UI asset checks.
- Final read-only code review found historical source dependencies missing from follow-up requests. Fixed by carrying owner-scoped historical revision IDs into access checks, capture provenance and atomic answer dependencies; scoped rereview accepted the fix. History views mark withdrawn evidence without changing persisted answers.

## Live observations

The application was restarted through its authenticated owned-process management endpoint after a private database backup. Flyway applied V7 while preserving existing knowledge. UI/API share `http://127.0.0.1:8080`; no separate frontend service was started.

A production-transport search probe fell back to Bing RSS and returned ten results. A guest `ONLINE` request fetched readable pages from java.com, oracle.com and w3schools.com. Its answer reported `searchOutcome:SUCCESS`, `evidenceStatus:PENDING`, `internetUsed:true`, three revision IDs, source URLs and retrieval dates. The short answer took **40,441 ms**, including **35,476 ms** model prompt processing for 2,070 input tokens. Acquisition and saved retrieval together took approximately 3,065 ms. This demonstrates why online evidence can increase CPU inference time.

Administrator bulk approval published two exact fetched revisions. A new guest's `OFFLINE` question about the saved Java update returned the page's release date, with approved revision provenance, `internetUsed:false`, `cacheHit:false`, in **28,945 ms**. Bulk revocation then applied to both exact versions. History returned `REVOKED` source references, and an offline follow-up depending on that history returned **409 WEB_SOURCE_UNAVAILABLE**. Guest source-administration access returned **403**. A separate tutorial revision was approved for the post-restart offline check.

An initial test with a small output limit returned `OUTPUT_TRUNCATED`; it was not recorded as a successful answer. A broad offline question failed to retrieve the approved download source at the current BGE similarity threshold; a more specific query retrieved it. Representative paragraph/task evaluation and retrieval calibration remain necessary. Saved knowledge is not a guarantee that every paraphrase will retrieve the appropriate passage.

After the final application restart, an offline question retrieved the retained approved Java tutorial revision and returned `Java` in **22,309 ms** with `internetUsed:false`. Repeating the identical request under the same guest identity returned the exact cache result in **57 ms**, also offline. Evidence: `.local/web-offline-after-restart.json`. This verifies persistence and a compatible exact cache hit, not semantic caching or an OS firewall test. Measured release sizes are recorded separately after the final archives are sealed. The source `.local` evidence files hold synthetic prompts/public-page answers and are excluded from distributions.

## Practical boundaries

Free search endpoints can block, change layout, return challenges or omit relevant results. Pages requiring login, subscriptions, PDF parsing or JavaScript are unsupported. A fetched citation does not establish correctness; numerical truth probabilities are not used.

Outbound-firewall disconnection and a fresh visual browser walkthrough were not exercised for this change. Offline tests assert zero web acquisition, and live offline requests report no internet usage. Browser automation remains restricted on this workstation; component tests and HTTP/static asset checks are the executed UI evidence. Installation has no new service or search dependency; PostgreSQL remains an external prerequisite.

Default fresh installations keep web search disabled. This workstation has it explicitly enabled with guest access; settings survive restart. The test source review states remain visible in Web Sources. Private prompts, histories, datasets, credentials and local logs are not copied into release packages. No consumer repository was changed, no external AI provider was called, and no training or model promotion occurred.
