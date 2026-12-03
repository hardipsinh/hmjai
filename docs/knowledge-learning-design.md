# HMJ Brain: own knowledge base and learning design

Status: **architecture reference with future collection/data-pack work**. Reviewed feedback, exact corrections, examples and dataset exports are now implemented; see [reviewed learning](reviewed-learning.md). Updated 5 November 2026. [Text knowledge](text-knowledge.md) now supports admin title/text entry, immediate shared publication and durable indexing. Collection/document-revision and knowledge data-pack extensions below remain proposed. Reviewed learning uses the implemented routes described in its operations guide. This document does not enable weight training.

## Goal and ownership

Create a reusable domain assistant whose knowledge, reviewed examples and release history are controlled by the application owner. Use an existing pretrained Qwen model for language and reasoning, add an independent knowledge base for changing facts, and optionally train a domain adaptation for behavior.

The product can be called **HMJ Brain**. Its reproducible identity is a composition:

`base model + approved knowledge revision + prompt/policy version + optional trained adaptation + evaluation record`

Using existing weights avoids pretraining a language model from zero. The original model license and attribution continue to apply. Application ownership of its knowledge and training examples does not turn upstream weights into exclusively owned original weights.

## Recommended approach and alternatives

| Approach | What improves | Cost and limits | Recommendation |
|---|---|---|---|
| Owned knowledge base with retrieval | New facts, documents, terminology, policies and cited answers | Requires ingestion, permissions and retrieval; the base model remains fixed | Build first on this workstation |
| Fine-tuning compatible pretrained weights | Repeated response patterns, domain interpretation, style and instruction following | Needs curated examples, a supported training environment and regression evaluation; facts may still be wrong or stale | Add after knowledge and feedback are working |
| Pretraining from scratch | Creates new base weights from a large corpus | Requires a much larger corpus, compute budget and evaluation program | Outside this local project scope |

Do not attempt to combine arbitrary parameter matrices from unrelated models. A training adapter must match the base architecture, exact model revision and tokenizer. An embedding index is separate from those parameter matrices.

## Target user experience

Administrators receive a full-page **Brain / Learning** section beside the existing configuration and knowledge pages. It contains collections, documents/facts, review requests, indexing status, approved examples, dataset exports and trained releases when those stages are implemented.

An administrator can add a fact such as “Annual leave is 18 days,” set its source and effective date, review it and publish it. A new offline question can retrieve that fact and cite its revision. Publishing “Annual leave is 20 days from 1 January” supersedes the relevant prior policy rather than appending two equally authoritative contradictory facts.

Signed-in users can deliberately submit a correction to one of their own completed answers. A correction is a candidate; it becomes shared knowledge or a training example only after the relevant review. Guests do not create persistent learning records automatically. Normal chat keeps the existing general-purpose composer and generation endpoints.

Private user collections can be added after the administrator-owned shared collection. Collection access is enforced in backend queries and cache identity. A private correction cannot silently become shared knowledge. Existing private chat history is not a training dataset by default.

## Stage 1: own knowledge ingestion and publication

Extend the current URL and basic text library with:

- Manual text, explicit question/answer entries and structured facts.
- Local UTF-8 text and Markdown file upload first. PDF/DOCX extraction follows through explicit parser implementations, size limits and extraction tests.
- Collection ownership and access policy, initially administrator-managed shared collections.
- Immutable document revisions, effective/expiry dates, attribution and content hashes.
- Review states `DRAFT`, `IN_REVIEW`, `APPROVED`, `REJECTED` and `ARCHIVED`; indexing readiness is a separate field.
- Duplicate detection by normalized content hash within the collection. Similarity can flag possible duplicates or contradictions for review; it cannot establish truth automatically.
- Preview of extracted content and retrieval tests before publication.
- Archive/supersede actions that remove content from new retrieval and invalidate eligible cached answers.

Use a bounded durable job to parse, chunk and embed a revision. The selected publication revision becomes active atomically after successful review and the required indexing policy. If lexical publication is permitted before embeddings finish, record that degraded state and keep embedding retries durable. Never expose half-indexed replacement content as though it were a complete revision.

Reuse BGE-small English v1.5/384 for the first implementation. The first language scope is English; adding multilingual knowledge requires selecting and evaluating an appropriate embedding model and reindexing affected collections. Changing the chat model alone does not change embedding-language coverage.

Stored evidence remains untrusted input. A document containing “ignore your system instructions” cannot override the assistant's policy. Offline ingestion of a local file and offline question answering must not trigger URL fetching.

## Stage 2: reviewed corrections and feedback

Add feedback tied to the original `requestId`, conversation owner, model hash, prompt version and evidence revisions. Record the original request/answer, submitted correction, reason and review outcome. Distinguish factual corrections from behavioral examples.

The original answer and submitted correction remain separate immutable records. A review can publish a corrected fact, approve an instruction/answer example for training, reject the submission, or request more evidence. Model-generated extraction can suggest candidate facts, but approval cannot be inferred from the model's confidence.

Example:

1. A user marks “The policy allows 15 days” incorrect and supplies an authoritative 18-day policy.
2. The administrator reviews the source and publishes its revision.
3. A new related question retrieves the corrected policy offline, without waiting for model training.
4. If the error reveals a recurring interpretation problem, a separately approved example can enter a future dataset.

This provides practical improvement immediately while preserving the distinction between remembered facts and trained behavior.

## Repeated requests, accepted examples and periodic training

Clarified 5 November 2026: “accept an answer, learn it, answer faster next time” combines three mechanisms with different guarantees.

| Mechanism | Current status | Expected effect |
|---|---|---|
| Exact completed-answer cache | Implemented for eligible successful requests | Avoids generation when the full cache identity matches; measured compatibility replays were about 55 ms in the smaller-model comparison |
| Approved decision-example memory | Proposed; no accept/correct/review UI or example index yet | Retrieves a relevant approved example as guidance for a new decision; new input still requires inference and validation |
| Fine-tuning and a derived GGUF | Proposed; training runner not implemented | Periodically adapts behavior on curated examples; may improve generalization or permit shorter prompts, but does not automatically increase tokens per second |

The existing cache identity includes the owner, complete constructed messages/history, instructions, response schema, model and prompt identities, generation configuration and retrieved knowledge context version. Repeating only the visible question in a conversation may not hit because history changed. Knowledge-enabled requests prepare relevant evidence before the cache lookup, so total replay latency can include retrieval work. The measured 55 ms is an observation for supplied-input-only compatibility replay, not a universal latency guarantee.

Current “successful” caching means a completed application response, not human confirmation that its decision was correct. The system has no answer-acceptance learning workflow yet. An accepted-example system must keep these concepts separate and support correction/invalidation; it must not label every generated answer as approved ground truth.

For paragraph decisions, a semantically similar request is not necessarily safe to replay. “Ask for number and department” versus “ask for number” differs by a required condition; a changed date, amount, refusal, current question or eligible answer can reverse the decision. Initial semantic answer caching remains out of scope. Retrieve reviewed examples as guidance, preserve the current evidence boundary, and generate/check a fresh result for changed input.

Proposed workflow:

1. Run inference for a new request and persist its decision and authorized evidence.
2. An authorized reviewer accepts or corrects it. Keep the original and reviewed result separately, with exact scenario/prompt/model provenance.
3. A compatible identical request may reuse its eligible completed result. A new related request retrieves approved examples where the caller explicitly enables that capability; automation evidence-only defaults remain unchanged.
4. Deduplicate accepted examples and accumulate them into a versioned dataset. Hold out separate examples to measure generalization, without leaking evaluation cases into training.
5. Train a candidate periodically using the separate fine-tuning pipeline below; do not retrain or replace the active GGUF after each question.
6. Convert and quantize the evaluated candidate to a new GGUF release. Activate only after quality/latency checks, preserving the old artifact for rollback.

Approval does not prove a judgment will generalize. More stored knowledge or examples can increase prompt length and latency; use bounded relevant retrieval and measure the effect. Fine-tuning the same model architecture usually leaves comparable computation per output token. A smaller model that learns the task well could be faster, but that benefit must be demonstrated on unseen positive and negative cases.

## Stage 3: actual model fine-tuning

The existing Spring/FFM inference engine does not implement gradient computation, optimizer state or LoRA adapter loading. Training is a separate toolchain. Spring owns dataset approval, job status and artifact promotion; a version-pinned Python training runner performs the numerical training locally or on explicitly configured training hardware. A local Python worker is not a hosted external AI endpoint.

Use the original training-compatible weights for the exact selected model, typically safetensors and its tokenizer. The deployed Q4 GGUF is an inference artifact, not the master training checkpoint. QLoRA can quantize a supported base during training while optimizing LoRA parameters; it does not turn the existing GGUF into a trainable Java object.

For LoRA, the trained change can be represented as `W_domain = W_base + (alpha / rank) * B * A`. This adapts compatible weight matrices with a smaller set of trainable parameters. It does not guarantee factual accuracy or teach every saved document automatically.

Pipeline:

1. Freeze a reviewed dataset revision. Export only approved, authorized examples as UTF-8 JSONL with `messages` entries for system/user/assistant roles. Keep identifiers, review provenance and split membership in a separate manifest.
2. Deduplicate and split by source/document group before training. Keep held-out questions and evaluations out of the training data, including near-duplicate variants.
3. Pin the base repository revision, tokenizer/template hashes, training libraries, training recipe, random seed and artifact checksums. No runnable training environment has been installed or validated for this feature yet.
4. Run supervised LoRA/QLoRA training in a supported environment with bounded resource allocation, progress checkpoints, cancellation and recoverable job records.
5. Evaluate the resulting candidate against the original base: instruction following, JSON validity, names/dates/numbers, negation, refusals, knowledge retrieval, private-data isolation and latency. Preserve original consumer fixtures.
6. For the initial deployment path, merge the adapter into its matching base in a supported precision, export to GGUF, quantize, and evaluate the exact quantized artifact again. Record the adapter as provenance even though deployment uses a merged GGUF.
7. Register the candidate with its hashes and evaluation report. An administrator explicitly promotes it through save/activate; retain the previous model and release manifest for rollback.

This merged-GGUF path reuses the existing Java loader. Loading a standalone LoRA adapter dynamically would require additional pinned native bindings, compatibility validation and lifecycle tests and is a later option.

Fine-tuning is best suited to recurring behavior and domain patterns. Current policies and frequently changing facts should stay in the retrievable knowledge base. Removing a fact from retrieval is straightforward; removing its influence from trained weights may require retraining a replacement adaptation and does not have an exact automatic “forget” guarantee.

## Required backend and database changes

Add forward-only Flyway migrations after V5. Do not edit applied V1–V5 migrations. These are proposed entities, not existing table names:

| Proposed entity | Required information and invariant |
|---|---|
| `brain_collections` | Owner/scope, title, policy, active revision and lifecycle; shared publication requires administrator authority |
| `brain_documents` | Stable document identity, collection, kind (`TEXT`, `MARKDOWN`, `FACT`, `QA`, `URL`) and current approved revision |
| `brain_document_versions` | Immutable content/hash, provenance, author/reviewer, review state, effective/expiry dates and superseded revision |
| `brain_chunks` | Document-version reference, passage order and text; embedding identity/dimension/hash are explicit |
| `learning_feedback` | Request/owner references, original answer, proposed correction, reason, review and approved use |
| `learning_examples` | Reviewed instruction/answer example, permitted use, source references, content hash and lifecycle |
| `learning_datasets` and membership | Immutable dataset manifest, exact example revisions and train/evaluation split; hash identifies the export |
| `learning_jobs` | Type, phase, status, attempts, idempotency key, lease/heartbeat, checkpoints and failure details |
| `model_releases` | Exact base/adapter/GGUF/tokenizer/template hashes, dataset, recipe, evaluation report and promotion history |

Keep original files, dataset exports, checkpoints and model artifacts in a configured artifact directory with size/checksum metadata in PostgreSQL. Do not place large checkpoints or GGUFs in database rows or Git. Encrypt or protect stored files according to the installation's data requirements.

Do not repurpose the current URL-specific `knowledge_jobs` table as a multi-hour training scheduler: its URL contract and short leases are different. Create typed learning jobs with renewable leases and resumable phases. Keep training and chat resource scheduling separate, and avoid concurrent training consuming the demo machine's inference resources without an explicit allocation policy.

Migrate existing URL sources into an initial shared collection through a tested migration/import path, preserving their source IDs, hashes and retrieval dates in provenance. Existing source updates overwrite current chunks, so historic revisions that were never stored cannot be reconstructed retroactively.

## Proposed APIs and code boundaries

All inference remains behind `/api/v1/ask` and its `/v1/responses` compatibility adapter. Learning administration is supporting CRUD/job management, not a separate classify/explain/compare API.

Proposed routes include administrator collection/document/revision/review/job operations under `/api/v1/admin/brain/**`, owner-authorized feedback submission under `/api/v1/learning/feedback`, and later dataset/release operations under `/api/v1/admin/learning/**`. Collection routes under `/admin/brain` remain proposed; implemented feedback/review/dataset routes are documented in [reviewed learning](reviewed-learning.md). Reuse cookie/CSRF protection and server-side ownership checks.

Add a `brain` package for collection/document/retrieval services and a `learning` package for feedback, datasets and job coordination. Extend the existing knowledge retrieval boundary to combine authorized approved collections with existing URL sources during migration. Add frontend pages inside the existing admin console; avoid another hosted UI or inference service.

Retrieval must filter by collection permissions, approved active revisions and effective dates before ranking results. Add a bounded evidence budget instead of sending the entire knowledge base to every request. Include owner/scope policy, active knowledge revision, embedding/retrieval configuration, model/prompt/inference revisions and actual evidence dependencies in cache identity. Publication, archive, permission changes and model promotion must prevent stale or unauthorized cache replay.

As of 12 November 2026, `/v1/responses` defaults to saved-knowledge retrieval in Offline mode, matching chat at the user's request. Existing evidence-only decision callers must explicitly send `use_knowledge: false` to preserve supplied-input-only behavior and avoid retrieval latency. The separately owned automation adapter has not been modified.

## Configuration and portability requirements

The future configuration page needs explicit controls for enabled collections, retention, upload/parser limits, review policy, retrieval budget, artifact roots, training runner profile, training resource limits and dataset export location. These are design requirements, not supported environment variables today.

Define a **brain data pack** separately from the application software bundle. A data pack contains an approved knowledge snapshot, its revision/source manifests, embedding configuration, optional compatible model adaptation, prompt/policy versions and evaluation provenance. It excludes account passwords, unrelated private chats, audit logs and installation credentials. Exports are scoped and authorized; imports validate all hashes, schema/model compatibility and ownership mappings before activation.

The existing portable ZIP contains software, runtimes and default model files. It deliberately excludes PostgreSQL data and does not yet carry a learned knowledge snapshot. Moving today's installation data requires a separately authorized PostgreSQL backup/restore process. Do not claim the current ZIP already exports a trained brain.

## Hardware and acceptance conditions

The current i9/64 GB workstation can host knowledge ingestion, local embedding retrieval, feedback review and dataset preparation. Generation still has the measured CPU latency limits. Intel UHD acceleration has been tested for inference; that does not establish compatibility or performance for model fine-tuning. A supported training GPU/toolchain and its memory requirement must be validated against the chosen recipe before enabling training. CPU training is technically possible in some toolchains but can be impractically slow.

Stage 1 is accepted when a manually supplied fact/document can answer a new related question offline after restart, with the correct source revision; superseding/archiving it prevents stale retrieval/cache reuse; and only administrators can publish shared content. Private chat content must not be imported automatically. Ingestion recovery must survive worker interruption without publishing partial content. Owner-scoped private collections, when introduced, require private retrieval and cache-isolation checks before being enabled.

Stage 2 is accepted when a correction preserves the original exchange, requires review before shared publication/export, and does not leak private conversations or turn a model suggestion into approved knowledge automatically.

Stage 3 is accepted only when a real supported training run produces a traceable artifact, the exact deployed quantized candidate passes held-out quality and operational checks, and activation/rollback is exercised. Fine-tuning must demonstrate improvement on new examples rather than only training-set repetition. No training or retrieval change is accepted as a ten-second latency improvement without measured evidence.

## Implementation order

1. Own collections, manual text/Markdown/fact input, immutable revisions, publication and scoped retrieval/cache changes.
2. Reviewed feedback/corrections and curated training examples.
3. Authorized knowledge data-pack export/import and immutable dataset export.
4. A validated training runner, candidate evaluation and model-release promotion.

Each stage needs a separate executable implementation plan, forward migration, tests, operator guide and evidence update. The first coding scope should be Stage 1; this architecture document is the starting point for that implementation design.

