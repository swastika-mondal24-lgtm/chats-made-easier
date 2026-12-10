# 0003. Run LLMs on the device first, behind one engine interface

- Status: Accepted
- Date: 2026-12-10

## Context

The product promise is that chats are analysed on the phone. Ollama, used in
early experiments, runs on a computer and cannot run inside an Android app.
Several on-device runtimes exist and the best choice depends on measurements
not yet taken. Claude is wanted later for long or mixed-language chats.

## Options considered

1. **llama.cpp through JNI.** Widest model choice (GGUF models such as Qwen 3),
   mature, but we maintain the native bridge.
2. **LiteRT-LM (Google).** Production runtime with a Kotlin API and GPU/NPU
   acceleration; narrower model catalogue (`.litertlm` format).
3. **ML Kit GenAI with Gemini Nano.** Built into supported phones (the
   reference Galaxy S24+ included), no download; only on listed devices,
   foreground only, per-app quotas.
4. **Ollama over the local network.** Fastest for developing prompts; never
   acceptable in a release build.
5. **Cloud only.** Contradicts the product promise.

## Decision

All features talk to an `LlmEngine` interface. Development starts with an
Ollama-over-LAN engine in debug builds only. A measured spike on the
reference device (speed, memory, quality on a Hinglish sample) chooses between
llama.cpp and LiteRT-LM. Gemini Nano is an optional fast path where available.
Claude is a later, opt-in engine reached only through a proxy that holds the
API key, and only after the residual privacy scan passes.

The default model is chosen by the phone's available memory. The reference
device sets the testing baseline, not the minimum: smaller phones get a
smaller model, and stats and search never depend on an LLM.

## Consequences

- Prompts, chunking and output validation live in engine-independent code.
- Each engine is a separate module, so the release build cannot contain the
  Ollama engine.
- Model files (1 to 2.5 GB) are downloaded once after consent and verified by
  SHA-256; they are never in the APK or the repository.
