# HMJ AI documentation

For an end-user handoff, begin with [installation README](../README-INSTALLATION.md). Source-checkout/development instructions and historical benchmark records below are separate from installed operation.

Latest startup evidence: [configurable port verification, 12 November 2026](startup-port-verification-2026-11-12.md). Current source launchers support an optional application port; the workstation run uses 8091.

Updated: 5 November 2026. Start here when taking over the project.

HMJ AI is a local Spring Boot service that uses an existing language model to answer general text requests. PostgreSQL holds application data and searchable knowledge. Java 25 loads pinned native llama.cpp libraries in embedded mode. Reviewed learning adds opted-in cases, administrator-approved corrections, bounded examples and immutable datasets. Training remains separately installed and requires real evaluation.

## Recommended reading order

| Document | What it explains | Status |
|---|---|---|
| [Project concepts and architecture](project-concepts.md) | Model weights, knowledge, embeddings, request flow, storage and code map | Current implementation |
| [Cloud GPU recommendation](cloud-gpu-recommendation.md) | Verified L4 server specifications, Linux/CUDA implementation gaps and benchmark requirements | Recommended pilot; cloud deployment/performance unverified |
| [Startup and operations](operations.md) | How another operator starts, checks, stops and troubleshoots an installation | Current implementation |
| [Direct-JAR installation](direct-jar-install.md) | One Java process for packaged UI/API/inference, external Spring configuration, no Node, Windows platform limits | Implemented 13 November 2026 |
| [Add/edit text knowledge](text-knowledge.md) | Admin text input/editing, version conflicts, indexing, default offline retrieval and API | Current implementation; updated 12 November 2026 |
| [Public web search](public-web-search.md) | Three modes, query privacy, no-key providers, limits, review/revocation and API | Implemented; deployment/live checks recorded separately |
| [Public web storage](public-web-storage.md) | Immutable revisions, isolated origins, exact review contract, locking and migration | Implemented; focused PostgreSQL/security evidence |
| [Public web verification](public-web-verification-2026-11-05.md) | Automated checks, live search/review/revocation evidence and limitations | Evidence dated 5 November 2026 |
| [Public web release](public-web-release-2026-11-05.md) | Final package sizes/checksums, compact JVM installation and active build | External record written after archive sealing |
| [Reviewed learning](reviewed-learning.md) | Capture, corrections, permissions, replay, datasets and provenance | Current implementation |
| [Compact installation](compact-install.md) | Small/offline packages, compact Java runtime and database setup | Current implementation |
| [Portable installation](portable-install.md) | Windows bundle, database prerequisites, configuration and integrity verification | Current implementation |
| [Own knowledge base and learning design](knowledge-learning-design.md) | Proposed HMJ Brain ownership, revisions, corrections and actual fine-tuning | Proposed beyond implemented basic text ingestion |
| [Administration](admin-console.md) | Accounts, model picker, CPU/Vulkan, logs and management | Current implementation |
| [External application integration](local-provider-integration.md) | `/v1/responses`, authentication, knowledge opt-in and caller deadlines | Current implementation |
| [Paragraph decision requirements](integrations/testcase-decision-requirements.md) | Inspected automation requests, evidence rules and proposed optimization sequence | Current consumer assessment; improvements proposed |
| [Verification record](../VERIFICATION.md) | Executed checks, skipped checks and operational limits | Evidence dated in the document |
| [4B/8B model evaluation](stronger-model-evaluation-2026-11-05.md) | Real latency, fixture results and unchanged consumer failures | Evidence dated 5 November 2026 |
| [1.7B speed and accuracy evaluation](smaller-model-evaluation-2026-11-05.md) | Smaller model timings, correctness failures and selection instructions | Evidence dated 5 November 2026 |
| [Contribution and documentation rules](../CONTRIBUTING.md) | How changes, migrations, tests and documentation must be maintained | Development policy |
| [Third-party notices](third-party-notices.md) | Runtime/model licensing and provenance | Distribution reference |

## How to interpret this documentation

Documents marked **current** describe code that exists. **Proposed** documents describe intended changes and are not installation instructions for available features. Historical benchmarks and old plans retain the configuration used at that time; they do not override the current setup guides or live admin configuration.

The source repository is the home for concepts, design and operating instructions. `.local` holds installation artifacts and local evidence and is ignored by Git. A portable application ZIP is a release snapshot: documentation added to the repository afterward is not automatically added to that existing ZIP. Current format 2 packages include this documentation directory, license texts and operations guides. Optional training tools are distributed separately.

The current native implementation and packaged runtimes target **Windows x64**. The design can be ported, but Linux, macOS and ARM installations need compatible native binaries, ABI validation and launcher work before being described as supported.



Current delivery: [reviewed learning](reviewed-learning.md), [optional training](training.md), [upgrade and rollback](upgrade-reviewed-learning.md), [release packages and sizes](package-report-2026-11-05.md), and [final verification](reviewed-learning-verification-2026-11-05.md).
