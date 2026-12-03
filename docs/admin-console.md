# Accounts, administration and Intel GPU

The startup launcher accepts `-Port`, defaulting to 8080. For example, `./scripts/start.ps1 -SkipDatabase -Port 8091` serves chat and `/admin` on 8091. Administration restart preserves that port using the verified process record; it does not target an unrelated service on 8080. See [startup operations](operations.md#select-the-application-port).

Current installed UI/API share `http://127.0.0.1:8080/`; use `/admin` for the separate administration console. Port 5173 is the explicit developer preview or a historical format 1 installation. Administrators can switch between chat and administration.

Chat opens immediately and starts an isolated guest session automatically. **Sign in** sits at the bottom of the left navigation and opens a centered login/registration dialog. Administrators can also create accounts under **Users**. Each account has private conversations. Guest sessions have separate histories; signing out or restarting the server ends access to that guest identity. Guest records remain in PostgreSQL until a retention policy is implemented; ending access does not delete those records. Only administrators receive the Administration link. The admin console and chat have links to switch views in the same tab.

For a fresh database, supply `HMJAI_ADMIN_USERNAME` and `HMJAI_ADMIN_PASSWORD` to the launcher through the process environment or ignored `.env`. The first startup stores a BCrypt hash, then later startups use that account without requiring the seed password. Remove the seed password after initialization. Credentials and CSRF payloads are omitted from the request log. Sessions use HttpOnly, SameSite Strict cookies and CSRF-protected mutations. This deployment stays on loopback.

The admin console contains:

- **API logs:** request/response inspection, outcome, duration and filters. Captured bodies are bounded and common secret fields are redacted. AI prompts and answers may appear here, so only administrators can read this view.
- **Configuration:** a full-page form for GGUF paths, embedded/server mode, CPU/Vulkan selection, context/output limits, prompt/generation threads and the live website allowlist. Save and activate to apply model settings.
- **Knowledge Library:** full-page source browsing, text/URL ingestion and job status, accessible only to administrators. **Edit text** loads an existing local entry's full content for version-checked updates and background re-indexing. Web pages retain their separate ingestion/review workflow. Normal chat automatically retrieves relevant approved saved knowledge without exposing the library-management API. See [text editing](text-knowledge.md#edit-saved-text).
- **Web Sources:** public search enablement, guest policy, provider order, blocked domains, concurrency/rate limits and immutable page review. Search defaults disabled. Preview page content before confirming bulk approval/rejection/revocation; stale review versions produce individual conflicts. Pending pages are private to the acquisition owner/conversation and expire after seven days. Approval creates shared knowledge; revocation withdraws dependent cache/retrieval/dataset eligibility. Search settings apply without model activation. See [public web search](public-web-search.md) and [storage/API](public-web-storage.md).
- **Users:** create normal or administrator accounts; passwords are hashed and never returned.
- **Management:** JVM/runtime/memory status, Spring Boot Actuator inspection and a confirmed full backend restart. Restart waits for a quiet model, validates the project-owned process and relaunches the built JAR. PostgreSQL and the frontend remain running. Sessions end after restart.

Actuator health, info, metrics, loggers, thread dump, mappings, scheduled tasks, caches, conditions, configuration properties, environment, beans, Flyway and HTTP exchanges are available only to administrators. Environment/configuration values are masked. Heap dumps and generic shutdown are disabled.

## Model selection

Knowledge Library now supports administrator [direct text entry](text-knowledge.md) alongside web page ingestion. Text is published to the shared workspace immediately and indexed locally; it does not train GGUF weights.

Configuration lists local chat and embedding models separately, with filenames, size, architecture and quantization. **Refresh** rescans the selected directory; **Browse / Select** navigates only within configured server roots. The default root is `D:/Development/models/hmjai`; set `HMJAI_MODEL_ROOTS` to a semicolon-separated list of explicit absolute folders for another installation. The browser does not upload multi-gigabyte files.

Choosing a file changes the draft. **Save configuration** validates/persists it; **Activate model** applies the saved settings when generation is idle. Selected, saved and active identities are shown separately. Unsupported or malformed GGUFs cannot be selected as a valid model. BGE-small English v1.5/384 remains the supported embedding family. Changing a loaded native-library folder requires a Java restart.

## Intel UHD 770 acceleration

Run `scripts/install-gpu.ps1` to download and verify the pinned llama.cpp b11960 Vulkan archive. In Configuration select **Embedded**, native directory `D:\Development\code\hmjai\.local\tools\llama-b11960-vulkan`, **Vulkan**, device `Vulkan0`, and GPU layers 16 or 99. Changing a previously loaded native directory requires a full Java restart; subsequent CPU/Vulkan changes within the same directory use model activation. Embeddings remain on CPU. An unavailable requested GPU causes a clear activation error rather than silently changing devices.

The Vulkan archive is checksum-pinned alongside the CPU archive. All native DLLs are checked against the b11960 manifest before loading. No driver or global Java configuration is changed. The model is loaded directly inside Java through FFM; the optional server mode retains a managed loopback llama.cpp process.

The workstation microbenchmark (256 prompt tokens, 64 generated tokens, two repetitions, 8 generation threads) measured:

| GPU layers | Prompt tokens/s | Generated tokens/s |
|---|---:|---:|
| 0 (CPU) | 85.85 | 7.72 |
| 16 | 92.95 | 8.66 |
| 99 | 104.22 | 8.42 |

These are microbenchmark observations, not an API latency guarantee. The iGPU shares system memory and gives modest gains. Long answers still require substantial generation time. Output limits remain configurable up to 4,096 tokens; acceleration does not shorten answers. Cancellation/deadlines are checked between native batches and generated tokens. The native abort callback can interrupt CPU work; Vulkan submissions may finish before cancellation is observed.

The subsequent Java `/v1/responses` check with the production 32,000-token context, 8 generation threads, 24 prompt threads, identical input, no knowledge retrieval, and a 512-token request cap produced these uncached complete answers:

| Profile | Answer tokens | First token | Total HTTP time |
|---|---:|---:|---:|
| CPU | 181 | 3.18 s | 21.37 s |
| Vulkan, 16 layers | 182 | 6.68 s | 36.52 s |
| Vulkan, 99 layers | 184 | 2.25 s | 24.83 s |

Native floating-point differences produced slightly different answers, so token counts differ. This single-prompt comparison does not establish a general benchmark. CPU remains the active default because it completed this representative answer fastest. Vulkan is fully implemented, verified on the actual Intel GPU and selectable in Configuration; the Vulkan-capable native directory also supports CPU without another directory change. No 10-second long-answer guarantee is supported by these results.

Run `scripts/verify.ps1 -Database -Native -Gpu` for the separate test database, actual GGUF generation/embedding, CPU and Vulkan cancellation/recovery, backend tests and frontend checks. First-time test database startup also needs a test-only admin seed in the process environment; never point the test database variable at the application database.

The later 4B/8B comparison uses the currently saved 8,000-token context (the 32,000-token GPU comparison above is historical). See [the 5 November model evaluation](stronger-model-evaluation-2026-11-05.md) for exact fixtures, actual consumer results and the Qwen3 template fix.
