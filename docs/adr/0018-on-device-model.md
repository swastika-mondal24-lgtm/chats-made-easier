# 0018. On-device model: Gemma 4 through LiteRT-LM, picked by the person, pinned by hash

- Status: Accepted
- Date: 2026-12-13

## Context

Phase 2 adds a language model for questions, summaries, decisions, reply
drafts and timetables. The app has no INTERNET permission (ADR 0007) and
must stay that way. The owner needs Hindi. The Galaxy S24+ is the reference
device, not the minimum.

## Decision

- **Runtime: LiteRT-LM** (`com.google.ai.edge.litertlm:litertlm-android`,
  pinned in the version catalog). Google's current on-device runtime;
  MediaPipe LLM Inference is maintenance-only. GPU (OpenCL) first, CPU
  fallback. Declared with `uses-native-library ... required="false"`, which
  is not a permission.
- **Models (owner's choice, 2026-12-13): Gemma 4 E2B by default, Gemma 4 E4B
  optional.** Both are Apache-2.0 and trained on 140+ languages including
  Hindi. Gemma 3 1B was rejected: English only.
- **No download in the app.** The person downloads the exact file from
  Hugging Face and picks it with the system file picker.
- **Pinned by size and SHA-256** (`KnownModels`). The size is checked before
  copying (an unknown file is refused at once); the hash is computed while
  copying into app-private storage. Anything else is deleted and the hash is
  shown so the person can compare it with the download page. One model at a
  time.
- **Loaded only while used** (`LocalModel` is AutoCloseable). Step 12 loads it
  only for the speed check; step 13 will load it per task.
- **Only masked text goes in** (ADR 0014): prompts are built from analysis
  input, so the model sees tags such as `PERSON_2`, never names or originals.
  Real names are put back on screen only.

## Alternatives

- In-app download: needs INTERNET. Rejected.
- llama.cpp: our own native build and GGUF files; more work, no gain here.
- Gemini Nano (AICore): only on some phones, needs Google services, opaque.
- Accepting any `.litertlm` file: a model decides what the app tells people;
  only reviewed files run.

## Consequences

- A model update on Hugging Face needs an app update (new pin).
- Files are 2.6 GB (E2B) and 3.7 GB (E4B); the app checks free space first.
- A phone model reads a few thousand words at a time, so step 13 picks the
  relevant messages first (step 11 search and periods), then asks the model.
