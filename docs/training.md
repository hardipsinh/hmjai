# Optional reviewed-example training

Normal chat, retrieval, review and exports do not require Python, PyTorch, a GPU or a training environment. Training is disabled by default. Nothing in this toolkit installs packages, downloads model weights, trains automatically, changes the active model, or changes the integration client's model settings.

This is an optional operator-managed offline pipeline. It implements LoRA training with Hugging Face/PEFT, merging, llama.cpp GGUF conversion and Q4_K_M quantization, and a held-out comparison against the original GGUF. Its commands and artifact contracts are implemented in `tools/training/runner.py`. A real training/conversion/evaluation run requires the separately provisioned environment and local model weights. The application's ordinary test suite does not claim that a model has been trained or improved.

## Data approval and isolation

Capture is an explicit per-request choice by a signed-in, non-guest owner. Generation success never approves an example. An administrator must approve the current review revision and explicitly enable its export permission before creating a dataset. Dataset members retain immutable reviewed revisions and checksums. Benchmark/evaluation-only and held-out captures are excluded from learning exports. These capture flags differ from the deterministic `test` split inside a reviewed training dataset: the latter is exported for independent evaluation but is never passed to `Trainer.train()`.

The three JSONL files use deterministic scenario-group splits: SHA-256 of the scenario group, first six hex digits modulo 100, gives 0–79 train, 80–89 validation, 90–99 test. All members of a scenario group remain in one split. Exact duplicate examples are omitted. Create enough distinct scenario groups to populate every split; `TRAIN` fails closed if any split is empty. The default evaluation policy requires at least 20 test examples. Small exported datasets are useful for inspection but may be insufficient for training or evaluation.

The runner validates ZIP members without extracting arbitrary paths, expanded size, archive and per-file SHA-256, immutable example content hashes, reviewed revisions, scenario groups, split counts, and chat message structure. Training never receives the test split. It rejects oversized token sequences instead of silently truncating approved supervision. Withdrawal or any review change revokes existing datasets; the worker checks current approval throughout the operation and before publishing a result.

Captures that requested reviewed examples (`input.useExamples: true`) or contain reviewed-example provenance are excluded from datasets, even when their own review is exportable. Their effective prompts may contain another review's private guidance or held-out answers. This exclusion prevents transitive permission bypass and few-shot labels leaking across train/test splits. Existing dataset downloads and training eligibility apply the same check and reject any previously persisted augmented member. Export only direct captures that have their own explicit export approval.

Only explicitly approved dataset snapshots enter the runner. The subprocess receives a minimal environment without application database, administrator, integration API or provider credentials. Hugging Face and dataset network access are disabled. Provision required weights and tokenizer files yourself in the trusted environment.

## Provision a separate environment

Use a dedicated Python 3.12 virtual environment on the training machine. The top-level optional dependency versions are pinned in `tools/training/requirements.txt`; select compatible CPU/CUDA platform wheels for the hardware. The runner requires an exact environment lock, including transitive installed distribution versions. Nothing is added to the backend Maven or frontend npm dependencies.

Example setup, run deliberately by the operator:

```powershell
py -3.12 -m venv D:\Training\hmjai-env
D:\Training\hmjai-env\Scripts\python.exe -m pip install -r D:\Development\code\hmjai\tools\training\requirements.txt
```

Use a local Hugging Face instruct model supported by the pinned Transformers version, with its tokenizer chat template, configuration and safetensors weights. A runtime GGUF alone cannot be used as the LoRA training base. New architectures may require a separately reviewed dependency update. Model licensing and hardware capacity must be checked by the operator before using that model. The default float32/batch-size-one configuration prioritizes a simple supported pipeline; training memory needs can greatly exceed GGUF inference memory needs.

Provide a trusted llama.cpp source checkout containing `convert_hf_to_gguf.py`, its converter dependencies in the same isolated Python environment, and compatible `llama-quantize` and `llama-server` executables. Keep their exact revision/build and file checksums with your environment lock. Match the runtime's supported model architecture and chat template. Do not substitute arbitrary conversion scripts received from a chat request.

Copy `tools/training/environment.example.json` to a location outside the repository and edit its absolute paths. Set `environment_lock` to the absolute lock-file path you will generate next, outside the model and llama.cpp trees. The JSON contains no credentials. Its fields fix the local Hugging Face model, original baseline GGUF, llama.cpp checkout, quantizer, server executable, LoRA rank, epochs, learning rate, context limit and evaluation acceptance policy. Request bodies cannot override those settings or supply shell commands.

After reviewing the installed environment and local artifacts, generate its lock explicitly:

```powershell
D:\Training\hmjai-env\Scripts\python.exe -I D:\Development\code\hmjai\tools\training\runner.py --environment D:\Training\environment.json --lock-environment D:\Training\environment.lock.json
```

Lock generation refuses missing or incorrectly pinned top-level dependencies. The lock records Python version/executable/platform, exact versions of every installed distribution, trusted configuration digest, hashes of every local HF base-model file, baseline GGUF, converter, gguf-py source tree and llama executable files. Lock files and corresponding environment/configuration should be retained with candidate artifacts. Changing any of these requires deliberate re-review and a new lock; the application never regenerates it automatically. The command hashes potentially large local models and may take time. Files linking outside their configured model/tool roots are rejected.

Check the isolated environment:

```powershell
D:\Training\hmjai-env\Scripts\python.exe -I D:\Development\code\hmjai\tools\training\runner.py --check --environment D:\Training\environment.json
```

The check reports missing pinned packages, local models, tools or a mismatched environment lock, and verifies current versions and content hashes. It does not load the full model or certify that hardware has enough memory. Binary compatibility and actual model support are exercised by the explicit jobs. Configured backend readiness caches the bounded check for five minutes; each actual operation independently revalidates the full lock, and the backend verifies the trusted runner checksum again before executing it. Missing/disabled environments do not hash models or launch Python. Validate an exported dataset using only the Python standard library:

```powershell
python tools/training/runner.py --validate D:\Training\reviewed-dataset.zip
python tools/training/test_runner.py
```

## Enable the backend contract

Set these server environment variables before a deliberately scheduled backend launch:

| Variable | Meaning |
| --- | --- |
| `HMJAI_TRAINING_PYTHON` | Absolute path to the isolated Python executable |
| `HMJAI_TRAINING_RUNNER` | Absolute path to the trusted `tools/training/runner.py` |
| `HMJAI_TRAINING_RUNNER_SHA256` | Lowercase SHA-256 of that exact runner file |
| `HMJAI_TRAINING_ENV` | Absolute path to the trusted environment JSON |
| `HMJAI_TRAINING_ARTIFACT_ROOT` | Private durable output root; defaults to the user's `.hmjai/training` directory |
| `HMJAI_TRAINING_TIMEOUT_SECONDS` | Per-operation wall time, default 7200, bounded to 60–86400 seconds |

On Windows, obtain the runner hash with `Get-FileHash -Algorithm SHA256`; convert its hex string to lowercase. A mismatch prevents readiness and execution. Recompute it deliberately after reviewing changes to the runner. Keep this artifact root outside the repository and model discovery roots. Artifact paths and the training environment are server configuration, not API input.

Set `trainingEnabled: true` through the existing administrator learning configuration. Capture, review, examples and export remain separate flags. Training requires export to remain enabled while obtaining the dataset. A missing environment reports unavailable readiness and does not prevent application startup. Enabling or configuring training does not start training without an explicit job request.

## Administration API

All routes require an administrator session; mutations also require the normal CSRF token.

| Method and route | Contract |
| --- | --- |
| `GET /api/v1/admin/learning/training/readiness` | `{enabled, ready, reasons: string[], operations: ["TRAIN","CONVERT","EVALUATE"]}` |
| `POST /api/v1/admin/learning/training/jobs` | `{type, datasetId, parentJobId?}` → HTTP 202 `{jobId}` |
| `GET /api/v1/admin/learning/training/releases` | Candidate release summaries; no automatic activation |
| `GET /api/v1/admin/learning/jobs/{id}` | Durable job status and verified result metadata |

Queue `TRAIN` for a complete, currently approved dataset. Queue `CONVERT` with the completed `TRAIN` job as its parent and the same dataset ID. Queue `EVALUATE` with the completed `CONVERT` job as its parent. Wrong job types, incomplete parents, other datasets, absent verified artifacts and arbitrary command/path fields are rejected.

The backend invokes only an argument array of the configured executable, `-I`, verified runner, fixed operation flags and server-generated JSON request paths. It does not invoke a command shell. Each backend runs at most one optional training process at a time. Durable database leases renew during subprocess execution; a lost lease, disabled training, revoked dataset, timeout or shutdown terminates the process tree. Expired leases can be reclaimed after a backend restart. Failed explicit operations report failure and require a new deliberate job request; jobs interrupted by a backend crash can resume through lease recovery. A retry repeats the operation rather than restoring an optimizer checkpoint.

The runner publishes `result.json` atomically within a directory unique to the job's lease token, so a stale worker cannot overwrite a recovered job's results. The backend verifies operation type, completion marker, artifact containment, file checksum, current approvals and the current lease before persisting results. Conversion must produce a GGUF magic header. Converted artifacts create only a `CANDIDATE` release, never a validated or active model. Artifacts include dependency versions, environment checksum and dataset checksum. Preserve the source environment lock and baseline artifacts with those records.

## What the operations do

`TRAIN` uses the base model's chat template, PEFT LoRA targeting linear layers, deterministic seeds, batch size one, gradient accumulation four and the configured bounded hyperparameters. Its objective is causal language modeling over the complete reviewed conversation. It evaluates loss on the validation split, saves the adapter in safetensors, merges it with the original model and records checksums for every merged file. Test examples are excluded from model fitting and validation loss.

`CONVERT` verifies the parent adapter and merged model checksums, runs the fixed llama.cpp HF-to-GGUF converter to an F16 intermediate, then runs the fixed quantizer to Q4_K_M. It leaves the output in the private training artifact directory for review.

`EVALUATE` starts a bounded loopback llama-server for the original baseline and then the converted candidate. Both receive the same independent test conversations, temperature zero, seed 42 and configured output-token/context limits. It computes exact answer accuracy, canonicalizing JSON object ordering and trimming ordinary text. Acceptance requires the configured minimum accuracy and maximum permitted regression against the baseline. Reports contain outcome booleans and aggregate metrics without copying private prompts or generated responses. A `COMPLETE` evaluation job may still report `accepted: false`; completion only means that the comparison ran. An `accepted` evaluation is evidence for review; it never changes release status or selects an active model.

This metric is deliberately narrow. It does not certify safety, general quality, resistance to injected instructions, schema validity beyond exact reviewed-answer equivalence, or performance on unrelated workflows. Before manually considering activation, run the application's independent benchmark and schema checks, inspect held-out failures, assess latency/memory and instruction behavior, and retain the original baseline for rollback. If the candidate fails, keep it as a rejected experiment and continue using the original model.

## Compatibility API capture

`/v1/responses` is stateless and uses the integration service identity. `record_for_learning: true` is rejected for that identity; a service API key does not establish a human owner or grant permission to export private service traffic. Ordinary compatibility requests continue working with learning disabled.

Signed-in owners can use the browser-session alias `/api/v1/responses` with the normal CSRF token and explicit `record_for_learning` choice. That alias preserves the real owner and enforces capture settings and the non-guest requirement. Approval and export still require the separate review process. A future authenticated service-owner scheme would require an explicit identity/consent design; this toolkit does not infer one.
