# Bundled third-party software and model artifacts

The compact Java runtime includes its legal directory. Installed format 2 packages do not contain Node. The native Vulkan archive includes `LICENSE-LLVM-OpenMP`; the complete extracted archive is retained. Frontend production dependency license texts and package/version inventory are retained under `licenses/frontend`, extracted from the pinned installed npm dependencies before bundling. The portable manifest records every bundled file checksum.

| Component | Upstream | License / included text |
|---|---|---|
| llama.cpp b11960 | https://github.com/ggml-org/llama.cpp/tree/b11960 | MIT, `licenses/llama.cpp-LICENSE.txt` |
| Qwen3 4B Instruct 2507 and optional Qwen3 1.7B / 8B | https://github.com/QwenLM/Qwen3 | Apache 2.0, `licenses/Apache-2.0.txt`; upstream README states all open-weight models use Apache 2.0 |
| BGE small English v1.5 | https://huggingface.co/BAAI/bge-small-en-v1.5 | MIT; related FlagEmbedding project license retained at `licenses/FlagEmbedding-LICENSE.txt` |

The selected GGUF conversions, artifact URLs and SHA-256 values are recorded in `artifacts.lock.json`. Conversion provenance is separate from the original model license. HMJ AI does not claim ownership of these model weights or third-party runtimes.

License texts were retrieved on 5 November 2026 from the pinned llama.cpp tag, Apache's license site and the FlagEmbedding project. The original BGE model repository was unreachable from this workstation during packaging; its model card remains the authoritative source for model-specific notices. Preserve these notices and upstream licenses when redistributing the bundle.
