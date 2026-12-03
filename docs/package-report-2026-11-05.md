# Windows x64 release packages

Final release artifacts are the **r2** archives under `.local/bundles`. Earlier local archives are implementation snapshots. Package manifests identify every bundled file, version and checksum; adjacent `.sha256` files verify ZIP transport integrity.

| Distribution | Compressed bytes | Extracted bytes | Models |
|---|---:|---:|---|
| `hmjai-compact-app-2026-11-05-r2.zip` | 107,184,770 | 195,110,595 | None; acquire/copy separately |
| `hmjai-compact-offline-2026-11-05-r2.zip` | 2,592,555,193 | 2,729,076,593 | Default Qwen3 4B Instruct Q4_K_M and BGE small Q8 |
| `hmjai-training-toolkit-2026-11-05.zip` | 18,114 | Small optional source toolkit | None; no ML environment included |

Sizes are actual file measurements, not estimates. The compact Java runtime occupies 55,817,655 bytes including its own manifest and legal files. The application JAR contains the production React build. Both normal packages retain the verified b11960 CPU/Vulkan native archive, including the optional server-mode executable. Node, npm dependencies, Maven and a full JDK are excluded.

## Release checksums

```text
0ba6cbe9317444e5e089260accf7986a58f9b15f6a814a8e4b177da25623f7d5  hmjai-compact-app-2026-11-05-r2.zip
42dc5adab54a4a4fd355903366907922be39001c09e032511091b6e532d1d04b  hmjai-compact-offline-2026-11-05-r2.zip
3e6521b9a9f4a9f228dabf43659d8638eeb6da1bf52995cad3ff866637de74c9  bundled backend/target/hmjai-0.1.0.jar
```

The app-only ZIP was extracted into a separate path containing spaces and passed the launcher integrity preflight. The actual compact JVM also passed FFM, JDBC, native CPU/Vulkan and certificate-verified HTTPS smoke with the final JAR. Fresh database setup, repeated setup, migration upgrade, UI/API assets and guest authorization were checked separately. See [verification](reviewed-learning-verification-2026-11-05.md) and the root verification record for the final launcher/generation/restart evidence and limits.

The offline inventory contains exactly the default two GGUFs. Training libraries/checkpoints, optional candidate models, credentials, `.env`, histories, logs, runtime process records, database data and private datasets are excluded. Knowledge/dataset transfers require a separately authorized data export or database recovery workflow.

## Install

Follow [compact installation](compact-install.md): PostgreSQL 17+ with pgvector is a target prerequisite. Extract the selected archive, verify checksums, explicitly provision the dedicated database/role using setup-only PostgreSQL credentials, configure the application account and initial application administrator, then launch `scripts/start-portable.ps1 -VerifyIntegrity`. UI/API share `http://127.0.0.1:8080`; administration is `/admin`. No global Java or Node changes are required.

For app-only installs, `scripts/acquire-model.ps1` can copy or download pinned models with SHA-256 verification. The standalone training toolkit is optional and requires a separately reviewed Python/ML environment, source model weights and converter tools. Its exact installed environment must be locked before readiness; no usable trained model is supplied.
