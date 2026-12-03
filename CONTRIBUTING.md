# Development and documentation rules

Start with [the documentation index](docs/README.md), [project concepts](docs/project-concepts.md) and [operations](docs/operations.md). Use [the HMJ Brain design](docs/knowledge-learning-design.md) when working on learning features; it is a proposal and must not be treated as an implemented API.

## Keep documentation with every change

Every behavior/configuration/API/schema/startup change must update the relevant Markdown guide in the same change. A new engineer should be able to understand the reason for a component, run the supported installation and identify unimplemented features without reading chat history.

| Change | Required documentation |
|---|---|
| Architecture or process boundary | `docs/project-concepts.md`, relevant design/decision record |
| New feature or unfinished proposal | Feature design with explicit Current / Proposed / Historical status |
| Startup, dependency, configuration or supported platform | `docs/operations.md`, `docs/portable-install.md`, `.env.example` when applicable |
| Browser/API contract or consumer behavior | `README.md`, `docs/local-provider-integration.md` or the feature's API guide |
| Admin menus, permissions or management | `docs/admin-console.md` and relevant architecture section |
| Database migration or knowledge lifecycle | Feature design, operations/backfill/rollback guidance |
| Executed verification or benchmark | `VERIFICATION.md` and a dated result document with configuration and limitations |
| New document | Add a link and status in `docs/README.md` |
| Release packaging contents | Update packaging allowlist, portable guide and release manifest; previously built ZIPs do not update automatically |

Use repository-relative links inside Markdown so the source tree can move. Use installation-specific absolute paths only where documenting a specific validated workstation or measured artifact. Provide configurable/portable instructions alongside such examples. Never put real passwords, API keys, session cookies or private chat/training content in documentation.

## Required content for a substantial feature design

State the problem, intended user behavior, current/proposed status, architecture and ownership boundaries, API/schema changes, configuration, failure/recovery behavior, data migration, acceptance checks, operational instructions and practical limits. Distinguish concept sketches from runnable commands. Do not invent endpoints, tables, environment settings, performance targets or training results and describe them as available.

For model/learning work, record base model revision, tokenizer/template identity, prompt/retrieval versions, dataset authorization/provenance, artifact hashes and evaluation configuration. Training examples and held-out evaluations must stay separate. Do not edit an evaluation fixture solely to turn a failure into a pass.

## Implementation rules

- Preserve unrelated local changes. Run appropriate checks and inspect their output before claiming completion.
- Keep AI generation unified behind `/api/v1/ask` and the documented compatibility adapter. Supporting account/knowledge/job administration can have dedicated routes.
- Preserve offline policy: no source acquisition or external AI call from an offline request.
- Keep tests in the separate test database. Add new forward-only Flyway migrations; do not rewrite applied migrations.
- Keep GGUFs, training checkpoints, credentials, runtime data and large datasets out of Git. Record artifact provenance and checksums.
- Keep desired settings, active runtime identity and release promotion distinct. Preserve a tested rollback path.
- Document actual supported platforms and skipped checks. The current native ABI/portable release is Windows x64.
- Changes to packaged files need a newly generated manifest/archive and integrity verification. Do not patch a sealed release and keep its old checksum claim.
- Source commits, publication and changes in other projects require the applicable user authorization; documenting a proposal does not authorize its deployment or training-data export.

Documentation-only updates normally require link/reference/consistency checks rather than rerunning model benchmarks or changing a running server. Record whether a change only adds a design or actually installs/enables a capability.
