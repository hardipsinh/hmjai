# Qwen3 1.7B speed and accuracy evaluation — 5 November 2026

The requested Qwen3-1.7B Q4_K_M model is downloaded and tested in the existing embedded Java runtime. Keep **Qwen3-4B-Instruct-2507 Q4_K_M** as the default: 1.7B is faster but failed important integration checks. Both files remain selectable in Administration. All original model/runtime settings were restored after the comparison.

## Artifact

- File: `D:/Development/models/hmjai/Qwen3-1.7B-Q4_K_M.gguf`
- Bytes: `1359279776`
- Verified SHA-256: `3d0b790534fe4b79525fc3692950408dca41171676ed7e21db57af5c65ef6ab6`
- Registry manifest: `https://registry.ollama.ai/v2/library/qwen3/manifests/1.7b`
- Download: the model blob pinned in [artifacts.lock.json](../artifacts.lock.json). GGUF metadata confirms Qwen3 1.7B, architecture `qwen3`, quantization type 15/Q4_K_M. The registry config also identifies Q4_K_M.

The Hugging Face metadata request was reset by the remote connection. The selected model was obtained from Ollama's distribution registry as a raw GGUF; no Ollama service was installed or called for inference. Thinking is disabled through the existing Qwen3 prompt handling.

## Method

Intel i9-14900, 64 GB RAM, embedded llama.cpp b11960 CPU profile. Original settings retained: 8,000-token context, 4,096 saved maximum output, 8 generation threads and 24 prompt threads. No competing test-suite/build load or knowledge embedding jobs were intentionally run during inference measurements. Browser checks and light documentation operations occurred during the run.

The same seven synthetic integration fixtures were used for both models. Inputs and grading predicates match the earlier 4B/8B comparison. This run overrides the per-request output cap to 4,079 for both models to bypass pre-existing exact answer cache entries; all fourteen initial fixture calls reported no cache hit. The existing 55-second integration deadline remains unchanged. No testcase-automation consumer code, telephone, audio or external AI calls were exercised.

A separate identical prompt asked for about 400 words explaining local knowledge retrieval versus model training. Both models used a 1,024-token output ceiling, a 180-second deadline and an empty native prompt prefix after model activation. This measures long generation while retaining the saved long-output configuration. It does not establish a production latency guarantee.

## Observations

| Check | 4B Instruct 2507 | Qwen3 1.7B, thinking disabled |
|---|---:|---:|
| Correct fixed fixtures | 5/7 | 2/7 |
| Positive equivalence grader | Correct, 39.651 s | Incorrect, 16.069 s |
| Missing requirement grader | Correct, 25.441 s | Correct, 11.034 s |
| Refusal equivalence grader | Correct, 34.155 s | Incorrect, 12.901 s |
| Decomposed structured grader | Correct, 28.294 s | Invalid multiple JSON objects, 9.162 s |
| Saved-fact router | Deadline exceeded, 55.090 s | Wrong answer ID, 24.936 s |
| Refusal router | Deadline exceeded, 55.079 s | Wrong answer ID, 9.260 s |
| Spanish/Unicode fixture | Correct, 7.344 s | Correct, 2.536 s |
| Exact answer-cache replay | 56 ms | 55 ms |
| Long answer: first token at client | 3.075 s | 1.462 s |
| Long answer: completion | 57.935 s | 30.934 s |
| Long answer: emitted words / native output tokens | 407 / 515 | 489 / 574 |
| Long answer: native decode time | 54.702 s | 29.373 s |

1.7B's grading mistakes are substantive: it recognizes matching meaning in its explanation but sets `pass:false`, invents a confirmation requirement in a refusal case, and selects `answer_0` where the fixture requires `answer_1`. The multi-object output is not repaired because these compatibility requests did not request schema-constrained generation. Do not count syntactically valid but wrong output as a pass.

Long answers differ in length and content; completion times are not equal-token comparisons. Native decode throughput in this sample is approximately 9.4 output tokens/s for 4B and 19.5 for 1.7B. These single observations do not establish percentiles or general accuracy. Neither model demonstrated a complete roughly 400-word answer in 10 seconds. Streaming provides earlier visible text.

## Use and recommendation

To test 1.7B manually: Administration → Configuration → Refresh models → select `Qwen3-1.7B-Q4_K_M.gguf` → Save configuration → Activate model while idle. The API alias remains `hmjai-local`. To return, select the 4B Instruct 2507 file, save and activate again.

Use 4B for the current integrations until a candidate meets their correctness requirements. A future speed experiment can simplify overly broad caller instructions or evaluate another small instruction model on the same fixtures. A faster wrong answer is unsuitable for acceptance decisions or routing. Better dedicated GPU hardware is a separate performance option when long accurate output is required.

Machine-readable evidence: `.local/smaller-model-benchmark.json`; incremental progress: `.local/smaller-model-benchmark.log`; harness: `.local/smaller-model-benchmark.mjs`. These are local evidence files, not portable release contents. The existing portable ZIP remains its earlier snapshot and does not include this candidate or the new text-ingestion changes.
