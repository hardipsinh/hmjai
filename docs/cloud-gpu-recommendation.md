# Cloud GPU deployment recommendation

Checked: 6 November 2026. Status: **recommended pilot configuration; cloud deployment and performance unverified**. This document does not provision a paid resource, change the active runtime, or add Linux/CUDA support.

## Recommended first server

Use an **AWS EC2 g6.2xlarge** or an equivalent full NVIDIA L4 configuration: one L4 with **24 GB GPU memory**, **8 vCPUs** and **32 GiB system RAM**. Select Ubuntu 24.04 LTS **x86_64** as the implementation target and begin with approximately 100 GB persistent SSD storage, resizing for database, model and log retention. Keep PostgreSQL/model data on persistent storage; the instance-local NVMe storage is not the durable system of record. Region availability, GPU quota, driver/OS compatibility and current pricing must be checked before provisioning. No cloud account or instance was accessed for this assessment.

Run Spring Boot on Java 25 with embedded llama.cpp through the Panama/FFM API and a pinned CUDA backend. Start with the existing tested Qwen3 4B Instruct Q4_K_M and BGE embedding model. Retain PostgreSQL/pgvector, reviewed RAG knowledge, source approval, conversation history and exact caching. Begin with one active generation, matching the current application; GPU capacity does not automatically increase the configured concurrency.

This is a sizing recommendation for a pilot, not a minimum requirement or a validated user capacity. The 24 GB GPU provides room beyond the current quantized 4B weights, but usable context/concurrency depends on model architecture, KV-cache size, runtime buffers and other GPU allocations.

## What the current project supports

- `embedded/LlamaNative.java` already uses `java.lang.foreign`, native `Linker`, `Arena`, layouts and method handles to call llama.cpp within the JVM.
- Native bindings and library checks are explicitly **Windows x64** and pinned to llama.cpp b11960.
- `SettingsValidator` accepts **CPU or VULKAN**, validates Windows native files, and restricts GPU selection to Vulkan device names.
- `EmbeddedModel` selects a GPU only for VULKAN; it does not currently select CUDA devices. Embeddings use CPU.
- The embedded model/context is synchronized, has `n_seq_max=1`, and AskService admits one active generation with eight waiting requests. Virtual threads do not create model batching or parallel model contexts.
- The existing Windows distribution cannot be copied unchanged to a Linux GPU VM. The server-mode Windows executable validation also needs a platform-aware implementation if that optional deployment path is selected.

## Implementation needed before cloud acceptance

1. Add a CUDA compute option, generic GPU device selection and administrator configuration/health reporting while retaining CPU and Vulkan compatibility.
2. Build and checksum a compatible Linux x64 CUDA llama.cpp runtime, retaining the reviewed native ABI revision unless a deliberate ABI upgrade is implemented. Validate the FFM layouts, native calls, callbacks, model disposal and cancellation on Linux. Current DLL checks cannot be bypassed by replacing files with CUDA binaries.
3. Package the Linux Java runtime/native dependencies and add install/start/stop/service-management procedures with platform-specific manifests and licenses. Validate the NVIDIA driver and CUDA runtime combination.
4. Configure authentication, TLS, secrets, private database access, backups, storage retention and ingress controls before organizational access. Model inference itself requires no external AI provider.
5. Benchmark unchanged representative decision/rewriting/structured-output fixtures on CPU and CUDA. Measure cold/warm first-token time, full answer time, prompt/decode tokens per second, GPU memory, accuracy and failure recovery. Test concurrency separately before changing the admission/model-context design.

No paid instance provisioning, cloud access, native-port implementation or training is authorized merely by documenting this recommendation. Deployment work can be requested separately.

## Performance conclusion

A **4–5x inference speedup is a reasonable experiment target, not a confirmed property of this application on L4**. Hardware specifications and upstream CUDA support establish feasibility, not achieved latency. No cloud GPU benchmark has been run for this project. Public GPU marketing comparisons do not establish our CPU-to-GPU result.

Total API latency includes retrieval, web acquisition, queueing, model prompt processing, output generation and persistence. If a 40-second request consists of 35 seconds of inference plus 5 seconds of other work, accelerating only inference by 5x gives approximately **12 seconds**, not 8 seconds. Longer answers and waiting requests can take more time. Ten-second responses require actual task/deadline acceptance results.

RAG retrieves approved evidence into the prompt; it does not update GGUF weights or guarantee lower latency. Exact cached answers remain a separate fast path. See [project concepts](project-concepts.md), [reviewed learning](reviewed-learning.md) and [public web search](public-web-search.md).

## Official references checked

- [AWS EC2 G6 specifications](https://aws.amazon.com/ec2/instance-types/g6/): G6 uses NVIDIA L4; g6.2xlarge has one GPU, 24 GB GPU memory, 8 vCPUs and 32 GiB RAM.
- [NVIDIA L4 specifications](https://www.nvidia.com/en-us/data-center/l4/): 24 GB GPU memory.
- [llama.cpp b11960 build documentation](https://github.com/ggml-org/llama.cpp/blob/b11960/docs/build.md): CUDA build support through `GGML_CUDA=ON`.
