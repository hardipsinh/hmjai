# Remaining HMJ AI delivery work

Scope: keep existing testcase routing and repository unchanged, preserve all local edits, keep one native workload at a time, and finish the local demo and deployment tools. No live calls or external AI.

1. Fix the guest/login race in AuthPortal and AuthController. Reproduce with a delayed guest request and an existing authenticated session; serialize browser mutations and make guest entry idempotent against saved session authentication.
2. Add an administrator-only, bounded catalog under explicit model roots. Read GGUF metadata without tensor loading; reject traversal and canonical escapes; distinguish chat and embedding models. Provide folder browsing, refresh and draft-only selection inside the existing full-page Configuration screen.
3. Verify database/backend/frontend changes, reload only an idle owned server, and inspect the real browser. Keep Save and Activate separate and retain rollback/admission guards.
4. Verify the already-downloaded Qwen3 8B checksum. Compare identical saved synthetic fixtures against the current 4B baseline with unchanged active context/output/thread settings. Label exact cache, cold context and prefix reuse separately. Capture errors and diagnostic extended deadlines explicitly. Restore the original settings after evaluation.
5. Exercise the unchanged Python consumer through an isolated local harness, with actual local HTTP/native inference and its normal validation. Do not treat mocked regression tests or API-only success as a live-call success.
6. Update command-line tools for session cookies/CSRF. Make a relocatable package containing the app, Java, Node, native libraries and selected GGUFs, excluding credentials, histories and logs. Document the existing PostgreSQL/pgvector prerequisite and avoid global tool changes.
7. Refresh verification and operator documentation, retain machine-readable comparison evidence under D:/tmp/ta-logs, and report measured limitations honestly. No commits requested.

Verification boundaries: native CPU/Vulkan/cancellation tests were exercised in the prior delivery; new catalog/session tests run against the separate test DB. Do not repeat competing native workloads during the model comparison. A skipped Windows symbolic-link privilege test must be reported; the Windows junction escape test supplies actual canonical-path coverage.

## Resumed delivery status

- Completed guest/login serialization and server guest idempotence. Review found failed-auth recovery while guest setup is pending; fixed with current-session reconciliation and two additional red/green regressions.
- Completed bounded administrator model catalog and full-page model picker. Browser checks verified draft-only selection, browse and refresh.
- Backend/database verification: 174 tests, zero failures/errors, five documented skips; native template integration included. Initial frontend suite: 45 passed, later focused AuthPortal suite: 17 passed. Final frontend rebuild follows model timing run.
- Node and PowerShell tools now support cookie/CSRF sessions. Ten Node mock HTTP tests pass and are included in verify.ps1.
- Portable defaults honor runtime/native properties and use relocatable socket paths. Packaging scripts, preview, licenses and installation guide are prepared; actual package/integrity verification follows timing run.
- Initial 8B failure evidence preserved. Root cause was b11960 ignoring the template no-thinking branch when emitting a bare assistant opener. Fixed before tokenization; seven focused checks pass. Exact cache revision bumped. Corrected comparison and unchanged consumer validation are in progress, with original settings restoration in finally.
- No testcase source/config edits, live calls, commits or external AI calls.

## Delivery completed

- Final frontend: 47 tests plus TypeScript/production build passed. Node tooling: 10 tests passed. Portable helper regressions passed on PowerShell 7 and Windows PowerShell 5.
- Corrected 4B/8B comparison and actual unchanged consumer checks completed; original model/settings restored. Both models passed 5/7 exact fixtures at the production deadline and both consumer router checks timed out. Extended 8B diagnostics were correct at 93.782s and 33.110s with prefix reuse on the second; no live calls or performance pass claimed.
- Owned backend restarted with tested Java code; frontend serves latest build. Deployed/source JAR SHA matches, runtime READY/EMBEDDED/4B, UI200, no 8081/8082 inference listeners. Live SSE cancellation, cancelled-history404, Unicode and cache replay passed.
- Actual 2.76GB portable ZIP created, extracted to a different folder with spaces, and all11411 file hashes/relative runtime paths verified through Windows PowerShell5 launcher PlanOnly. Target PostgreSQL remains external and requires its own setup.
- Review completed for auth recovery, catalog/picker, portable settings/helpers, template formatting and cache invalidation. No unresolved reviewed code blockers. Tool approval policy blocked optional deletion of two generated incomplete bundle attempts; those ignored folders were retained. No commits or testcase edits.
