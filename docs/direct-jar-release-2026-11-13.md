# Direct-JAR release verification — 13 November 2026

End-user operation now uses one Java process for Spring Boot, the bundled React UI and embedded inference. No Node process or PowerShell launcher is required. The release contains an external `config/application.properties`, compact Java 25 runtime, pinned Windows native libraries and documentation. The offline variant includes the pinned 4B chat and BGE embedding GGUFs; the small variant omits models.

## Executed checks

- Maven `verify`: 275 tests, zero failures/errors, six optional skips; `.local/direct-jar-verify.log`. New regressions cover direct Windows socket setup, explicit overrides, Linux defaults remaining unchanged, relocated Spring configuration and external secrets/port/model overrides.
- Packaging helper tests passed: compiled UI assets, executable-JAR native-access declaration, installed configuration mapping, no Node/frontend dependency trees and existing path/inventory protections.
- Both distributions were actually built and their ZIP SHA-256 values independently verified. Packaging verified the compact-runtime inventory, native source archive and model checksums. The JAR contains `Enable-Native-Access: ALL-UNNAMED`, the UI and the new launch setup class.
- The unpacked offline distribution was moved into `.local/direct jar installation with spaces` and launched with its bundled compact Java using only `-jar ... --server.port=8095`. Its child environment contained the required test-database/admin settings but no development model/runtime settings and no Node on PATH. No `.env`, `.local/runtime.json`, `start.ps1` or separate inference server was used by the application.
- UI HTML and its referenced JavaScript asset returned HTTP 200. Database migrations validated against the dedicated `hmjai_test` database. Runtime status reported the pinned Qwen3 4B fingerprint and embedded CPU inference. A unique offline prompt returned `READY`, cache miss, in 5,336 ms. This short smoke result is not a long-answer performance guarantee.
- Process inspection found one JVM and a Windows `conhost.exe` console helper, with no Node or llama-server child service. The temporary process was stopped and the installation folder restored. The existing application on 8091 was left in place.

The first test harness incorrectly inherited empty environment overrides and did not activate the model. The repeat used an explicit child environment with those development keys removed. This was test isolation, not a package/model change. The final result and fresh answer are in `.local/direct-jar-live-result.json` and `.local/direct-jar-live-answer.json`; native/startup logs are `.local/direct-jar-live.out.log` and `.local/direct-jar-live.err.log`.

## Sealed artifacts

The files below are in `.local/bundles/`. Decimal sizes include the full archive or extracted inventory respectively; uncompressed totals were measured before the live smoke created runtime socket directories.

| Distribution | ZIP bytes | Uncompressed bytes | Files |
|---|---:|---:|---:|
| `hmjai-direct-jar-app-2026-11-13.zip` | 107,363,973 | 195,417,192 | 405 |
| `hmjai-direct-jar-offline-2026-11-13.zip` | 2,592,734,622 | 2,729,383,190 | 407 |

SHA-256:

```text
592b6ec148bf7034b392399c31153bcad4a2da0d9aedda95a9bb5c03b6b7a076  hmjai-direct-jar-app-2026-11-13.zip
6a6729d6561a22973503e1561ff9744f17b38188fc55096f2f6e7acf971fad23  hmjai-direct-jar-offline-2026-11-13.zip
```

This report and source documentation index updates were written after archive sealing. Each archive includes the direct-JAR operation guide; existing older sealed releases remain unchanged. Future packages use the updated packaging script. No credentials, histories, private datasets, PostgreSQL data or training libraries were exported.

## Boundaries

PostgreSQL 17+ and enabled pgvector remain prerequisites. Database/role creation is separate from normal startup; Flyway handles versioned table/index upgrades. Java does not parse `.env` automatically. Configure real credentials through the environment or the external Spring properties file.

Current native inference and the included Java runtime are Windows x64 only. Linux native inference has not been implemented or validated. Direct-JAR admin restart is unavailable by design because that JVM is not owned by the legacy PowerShell process manager; restart it through its terminal or service manager. See [direct-JAR installation](direct-jar-install.md) for commands, configuration, whole-bundle integrity verification and the supported managed-launcher alternative.
