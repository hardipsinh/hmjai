# Reviewed learning and compact deployment verification

Evidence date: 5 November 2026. Windows x64, Intel i9/64 GB workstation; existing PostgreSQL 18.1 and pgvector 0.8.7. The default model remains Qwen3 4B Instruct 2507 Q4_K_M. No consumer repository changes or model-weight training were performed.

## Executed checks

- Final Java release verification after review fixes: 211 tests, zero failures/errors, six optional native/GPU tests skipped. Real PostgreSQL learning tests were executed, not skipped.
- React: 60 tests across nine files passed; production TypeScript/Vite build passed.
- Optional toolkit: 12 Python standard-library tests passed without importing or installing ML dependencies. Exact environment locks, dataset shape/checksums/splits and drift rejection were exercised with synthetic files.
- Real PostgreSQL focused learning verification: nine tests passed, including ownership, schema rejection, immutable review history, correction invalidation, disabled-review revocation, grouped datasets, export reproducibility/lease recovery, stored embeddings and transitive export-permission rejection. Both export-permission regressions failed before their fixes and passed afterward.
- Setup helper created only `hmjai_installcheck` and its dedicated role using supplied bootstrap credentials; repeated setup passed. No shared PostgreSQL server restart or global Java/Node change was made.
- Actual compact jlink runtime: 19 modules, 55,817,655 bytes including manifest, 217 files. Native CPU/Intel Vulkan loading, FFM, JDBC, HTTPS certificate verification, HTTP, bean introspection and management smoke passed, including a path containing spaces.
- Relocated compact application booted on test port 18085, applied all six migrations to fresh `hmjai_installcheck/public`, served `/`, `/admin`, `/admin/` and built assets, created a guest, and returned JSON errors instead of React HTML for unknown API/assets. The separate test JVM was stopped using verified executable/PID/start identity.
- The main installation upgraded its existing `hmjai` schema from V5 to V6 through the protected owned-process restart. A private pre-upgrade backup was retained outside distributions. Saved model settings were preserved.

## Live learning flow

A signed-in administrator captured a unique synthetic request through `/api/v1/ask`; the completed history retained `learningCaseId`. Guest capture and administration access returned 403. A correction remained pending until explicit approval. Identical new-conversation input replayed the exact owner-scoped approved result; changed conversation history missed replay. Withdrawal invalidated ordinary cache use and revoked the dataset. The downloaded JSONL ZIP passed the separate toolkit validator. Default feature switches were restored after the check.

Single samples, with a 32-token maximum and supplied input only:

| Operation | Wall time |
|---|---:|
| Fresh local generation | 5,311 ms |
| Approved exact replay | 107 ms |

These measurements do not establish long-answer or automation decision deadlines. Reviewed retrieval on similar text still requires new model inference; it does not replay a prior decision automatically. Historical task accuracy and longer response latency remain documented in the model evaluation guides.

## Explicit limits

No real LoRA run, merged checkpoint, quantized trained release or quality improvement was produced. Training remains disabled/unready without the separately provisioned locked environment. Candidate registration never implies a usable/active model. Actual operational and independent accuracy evaluation are required before deploying trained weights.

Rendered visual QA could not run: enterprise policy blocked Edge remote debugging, bundled Chromium failed to spawn, and the in-app browser returned `failed to write kernel assets` with Windows error 3. Component interactions, production build, HTTP assets and live API workflows were verified; responsive appearance and browser-console inspection remain unverified for this change.

An outbound-firewall-blocked full run and a clean Windows VM without existing workstation prerequisites were not performed in this change. Offline smoke uses local models and no external AI provider; it is not evidence of a system-wide network isolation test. PostgreSQL/pgvector and appropriate native/GPU drivers remain target prerequisites.

Distributions exclude credentials, histories, logs, datasets, training libraries/checkpoints, optional candidate models, Node/npm dependencies, Maven and the full JDK. ZIP/file manifests and measured sizes are provided in the final package report.


## Final supported launcher and restored service

The final r2 app package passed `start-portable.ps1 -VerifyIntegrity` on the supported port 8080 from a directory containing spaces, with copied/pinned models and the compact Java 25 runtime. Configuration reached READY, actual embedded generation succeeded, protected admin restart changed PID 35064 → 23212, and both persisted conversation messages remained accessible afterward. An earlier attempt correctly received MODEL_SWITCHING while embeddings were still loading; the successful smoke waits for Configuration READY instead of assuming the chat-model availability flag means activation is complete.

The main source installation was restored with final r2 JAR checksum `3e6521b9a9f4a9f228dabf43659d8638eeb6da1bf52995cad3ff866637de74c9`. Final health: PID 42816, READY, EMBEDDED, original 4B fingerprint, UI/admin HTTP 200. `/v1/responses` returned READY with internetUsed=false. Capture/examples/training remain false; review/export remain true. The optional Vite preview was stopped; installed UI and API use 8080.

Both final ZIPs and sidecar checksums are complete; see [package report](package-report-2026-11-05.md). No real ML environment was installed or trained. No commits were created.

