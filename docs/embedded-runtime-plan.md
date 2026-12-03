# Selectable inference runtimes

User approved implementation on 4 November 2026. Preserve SERVER mode and add
EMBEDDED mode using Java 25's stable Foreign Function & Memory API with the
already verified llama.cpp b11960 Windows x64 libraries. No Ollama runtime.

1. Add persisted runtimeMode and nativeLibraryDirectory settings. Old settings
   remain SERVER. Active runtime mode must be displayed independently of desired
   mode, and included in cache identity and response metadata.
2. Bind the pinned native C ABI. Validate Windows x64 and the pinned llama.dll
   digest before any downcall. Keep libraries loaded for the JVM lifetime; free
   model/context memory on switch. Reject incompatible DLLs before loading.
3. Implement in-process chat templating, tokenization, streaming greedy decoding,
   CPU abort callbacks, UTF-8 streaming and normalized BGE embeddings. Preserve
   the existing structured-output validation and bounded correction contract.
4. Route native lifecycle and inference through the selected active mode. Drain
   requests for activation, serialize embedding access against native disposal,
   preserve explicit rollback and never automatically switch modes mid-request.
5. Update Administration with a mode selector and conditional executable/library
   fields. Saving does not activate. Keep the executable path for easy fallback.
6. Verify automated tests and actual GGUF inference, embeddings, cancellation,
   stream integrity, bidirectional mode switches and rollback. Compare uncached
   equivalent prompts with the same generation/context/thread limits. Update
   launch configuration with --enable-native-access=ALL-UNNAMED and documentation.

This change does not package PostgreSQL or create a portable distribution.
The primary public endpoint and optional UI remain unchanged.
