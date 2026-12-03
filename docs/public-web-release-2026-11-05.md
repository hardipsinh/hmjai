# Public web release — 5 November 2026

Final Windows x64 snapshots: **web-r2**. This report was written after sealing the archives; it is an external release record. Each ZIP contains its own versioned inventory, operating documentation and licenses, with a transport SHA-256 sidecar beside the ZIP. Prior reviewed-learning r2 archives are unchanged.

## Artifacts

Files are under `.local/bundles/` on the build workstation. Sizes use decimal bytes/MB/GB, not binary MiB/GiB.

| Package | ZIP bytes | Uncompressed bytes | Files | GGUFs |
|---|---:|---:|---:|---:|
| `hmjai-compact-app-2026-11-05-web-r2.zip` | 107,084,200 | 195,108,448 | 399 | 0 |
| `hmjai-compact-offline-2026-11-05-web-r2.zip` | 2,592,454,807 | 2,729,074,446 | 401 | 2 |

The small application requires compatible models copied/downloaded separately. The offline bundle contains the pinned Qwen3 4B Instruct Q4_K_M and BGE embedding GGUFs. Both contain the compact Temurin Java runtime, verified CPU/Vulkan native runtime and Spring Boot application with built React UI. PostgreSQL/pgvector remains an external prerequisite. Node, Maven, a full JDK, training environments, optional candidate models, credentials, histories, private datasets and logs are excluded.

SHA-256:

```text
dbd6dfa178093594697a44404b229f0e7400d60ef6dea42bb9bbe02014c4cde4  hmjai-compact-app-2026-11-05-web-r2.zip
53e407e10824996b14b87c8c68329486aac8599bd693b9e5fbcc0d4fac940908  hmjai-compact-offline-2026-11-05-web-r2.zip
e0f87021de78ad37c7fc133bda87a498ba60d9b917dae6550881388c8f32bdbe  backend/target/hmjai-0.1.0.jar
```

Both bundle inventories were rehashed with `scripts/start-portable.ps1 -VerifyIntegrity -PlanOnly`. Archive SHA-256 values match their sidecars. The small package contains no GGUF; the offline inventory contains exactly the two pinned default GGUFs. Inspection found no Node/development/private-data trees.

## Build and installation evidence

- Final clean Maven package: **260 tests, zero failures/errors, six optional skips**. PostgreSQL suites used `hmjai_test`. UI: **66 tests passed**, TypeScript and production build passed. Focused regression checks distinguish reused evidence, failed search with saved evidence and `PAGES_ONLY_*` outcomes.
- The final small application was copied into `web relocation check 2026-11-05`, a directory with spaces, and both pinned models were copied using the checksum-verifying model helper. The final application and full bundle inventory were verified before launch.
- The normal portable launcher started its bundled compact JVM, native runtime and GGUFs against the isolated `hmjai_test` database on temporary port 18080. Initial administrator credentials were required on the fresh test installation; missing credentials produced the documented explicit setup error. Test credentials were supplied only to that process environment.
- UI returned HTTP 200. Guest capabilities reported search disabled by default. An offline supplied-input request returned `OK` in **3,037 ms** with `internetUsed:false`. No Node/Maven/full-JDK process was needed by this installation.
- The temporary test JVM was stopped after verifying its PID, executable, start time and installation directory. No test server remains on port 18080. Models/test extraction used only for this check can be removed after evidence is retained.
- The workstation source application was restarted with the final JAR. The active copy and source JAR hashes match the hash above; runtime is `READY`, UI/API return at port 8080, and web search remains explicitly enabled with guest access and the default limits. Fresh databases continue to default to disabled search.

See [the feature guide](public-web-search.md), [live verification](public-web-verification-2026-11-05.md), [compact installation](compact-install.md) and [storage/review contract](public-web-storage.md). No operating-system firewall disconnection, new visual browser walkthrough, GPU benchmark or real model training was performed for this release. Existing synthetic task-quality/retrieval limitations remain documented.
