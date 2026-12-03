# Reviewed learning

Reviewed learning is an optional layer around the existing model. It stores authorized examples and corrections; it does not change GGUF weights after a question. All generation still uses `/api/v1/ask` or the responses adapter.

## Configure and capture

Administration → Learning has independent switches for feedback/review, request capture, example retrieval, dataset export and training integration. Review/export default on; capture/examples/training default off. The two chat checkboxes default unchecked. Guests cannot capture or submit persistent feedback. A signed-in account can capture only its own completed requests. Failed/cancelled generation does not create a learning case or partial successful exchange.

```json
{"text":"Decide from this paragraph: …","recordForLearning":true,"useExamples":false}
```

Capture includes the complete effective instructions and authorized conversation/context, original output, schema and model/prompt/evidence identities. Enabling capture therefore explicitly includes the context accompanying that request. Historical chats are never bulk-imported automatically. Treat exported examples as potentially sensitive data.

The compatibility names are `record_for_learning` and `use_examples`, also false by default. `/v1/responses` is a stateless service identity: it cannot create personal learning submissions. A signed-in cookie session can use `/api/v1/responses` with CSRF protection for the same response format and an accountable capture owner. Existing testcase-automation code has not been modified to forward either option.

## Review and reuse

Accept or correct a captured answer using its message controls. These actions create pending feedback; they do not approve the answer. An administrator examines the original context and proposed output in Learning, supplies a scenario group, and approves or rejects an immutable revision. Shared example retrieval and dataset export require separate explicit permissions, both initially off. Owners can withdraw feedback even while review is disabled. Administration can archive reviews to revoke permissions.

An approved correction can replay for its owner only when the full request identity matches: input/context, schema, model/prompt/runtime generation settings and knowledge/example dependencies. A follow-up with different history is a different request. Pending, rejected or withdrawn corrections are never exact approved results. Any review history blocks the ordinary answer cache for that identity, preventing stale answers from returning after invalidation. Original conversation answers remain preserved.

Example retrieval is independent of exact replay. When explicitly enabled, one bounded query embedding ranks stored BGE-small 384-dimensional review embeddings, with lexical fallback. Approval creates a durable embedding job. At most four examples and 2,500 characters enter the prompt. Examples are guidance rather than factual authority: changed numbers, negation, missing conditions and different evidence require a new decision. Private examples remain owner-scoped; shared examples require administrator permission.

## Export datasets

An administrator requests an export in Learning. A durable PostgreSQL job creates an immutable membership snapshot and a checksummed ZIP outside the database, under `${user.home}/.hmjai/learning` or `HMJAI_LEARNING_ARTIFACT_ROOT`. The limit is 1,000 unique examples and 32 MiB of JSONL (64 MiB archive download limit). Optional training checkpoints and private datasets are excluded from software distributions.

The archive contains `train.jsonl`, `validation.jsonl`, `test.jsonl` and `manifest.json`. Each JSONL row has a `messages` array containing the captured instructions/context/request and approved answer. The manifest records hashes, provenance, model/prompt/schema identities, review revision and scenario membership. Known benchmark requests and evaluation-only captures are excluded. Export approval is rechecked when publishing or downloading; later changes revoke dependent datasets. Already downloaded files cannot be recalled: operators must stop using revoked copies.

SHA-256 of the scenario group assigns a deterministic 80/10/10 bucket. These are target proportions, not guaranteed counts for small datasets. Turns in the same conversation default to one group; administrators must assign the same group to related variants across conversations before export. Deduplication removes identical message sequences. Independent benchmark fixtures stay outside training.

## Operations and storage

Flyway V6 adds `learning_cases`, current reviews plus immutable review revisions/audit, datasets/membership, durable jobs and model releases. Do not edit applied migrations. Jobs use renewable leases and publication fencing so an interrupted worker can recover. Review history and dataset manifests are retained for accountability. Database backup/restore and authorized data transfer are separate from packaging application software.

Supporting routes use `/api/v1/learning/{capabilities,feedback}` and administrator-only `/api/v1/admin/learning/{config,cases,reviews,datasets,jobs}`. Dataset downloads require administrator authorization and current export permission. Review updates require `expectedRevision`, avoiding approval of an unseen concurrent edit.

Weight training is a separate optional workflow; see [training](training.md). No release is usable merely because an export, process or conversion completed. Real training and evaluation of the exact quantized GGUF are required before deployment. Current Intel GPU inference results do not validate training support.

See [compact installation](compact-install.md), [operations](operations.md), and [verification](../VERIFICATION.md) for deployment and measured evidence.
