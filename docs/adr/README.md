# Architecture Decision Records

An ADR records one significant decision: the context, the options considered,
what was chosen and why, and the consequences we accept. ADRs are never
rewritten after they are accepted. If a decision changes, a new ADR
supersedes the old one, so the history of *why* stays readable.

Format: [0000-template.md](0000-template.md). File names are
`NNNN-short-title.md`.

| ADR | Decision | Status |
| --- | --- | --- |
| [0001](0001-record-architecture-decisions.md) | Record decisions as ADRs | Accepted |
| [0002](0002-kotlin-compose-android-only.md) | Kotlin + Jetpack Compose, Android only | Accepted |
| [0003](0003-local-first-llm-behind-engine-interface.md) | Local-first LLM behind one engine interface; Claude opt-in via a proxy | Accepted |
| [0004](0004-store-masked-text-encrypted.md) | Store masked text only, encrypted; save by default | Accepted |
| [0005](0005-public-repo-synthetic-fixtures-privacy-guard.md) | Public repository with synthetic-only fixtures and a privacy guard | Accepted |
| [0006](0006-incremental-modules-defer-hilt.md) | Add Gradle modules when needed; defer Hilt | Accepted |
| [0007](0007-no-network-permission-until-needed.md) | No network permission or third-party SDKs until a feature needs them | Accepted |
| [0008](0008-separate-raw-and-masked-message-types.md) | Separate raw and masked message types, enforced by the compiler | Accepted |
| [0009](0009-two-pass-streaming-parser.md) | Parse exports in two streaming passes, deciding the format per file | Accepted |
| [0010](0010-hybrid-privacy-engine.md) | Hybrid, fail-closed privacy engine with context-aware detection | Accepted |
| [0011](0011-independent-residual-scanner.md) | Check masked text with a second scanner that uses different methods | Accepted |
| [0012](0012-import-pipeline.md) | Import in memory, verify before anything can reach a model | Accepted |
| [0013](0013-encrypted-storage.md) | Encrypted storage: Room 3 on SQLCipher, Keystore-wrapped key, fail closed | Accepted |
| [0014](0014-display-and-analysis-pathways.md) | Keep a display pathway beside the analysis pathway; only a full re-check verifies | Accepted |
| [0015](0015-saved-chats-and-member-names.md) | Choose the destination before import; save only checked chats; keep member names for the screen | Accepted, amended by 0021 |
| [0016](0016-on-phone-speed-test.md) | Measure speed on the phone with a debug-only speed test in its own store | Accepted |
| [0017](0017-chat-statistics.md) | Chat statistics, search and "found in this chat", without a model | Accepted |
| [0018](0018-on-device-model.md) | On-device model: Gemma 4 through LiteRT-LM, picked by the person, pinned by hash | Accepted |
| [0019](0019-assist-features.md) | Assist: ask, decisions, replies, timetable and work split on the phone | Accepted |
| [0020](0020-answer-quality-and-mood.md) | Better Assist answers (sampling, Hinglish-aware search, prompts) and Mood without retraining | Accepted |
| [0021](0021-names-links-keep-as-is-chat-names.md) | Real names and links in answers, "Keep as it is" in review, a name for each saved chat | Accepted |
| [0022](0022-people-questions-timetable-work-share.md) | Questions about people from counted evidence, timetable dates worked out in code, work sharing with claims and topic fit | Accepted |
| [0023](0023-screen-capture-setting-and-subtasks.md) | Allow screenshots and screen recording as a setting (off by default); the model breaks one task into subtasks, shared by activity, experience, evenly or the person's rule | Accepted |
| [0024](0024-cloud-ai-own-key-no-server.md) | Optional cloud AI (Claude first) with the person's own key, straight from the phone with no server; masked by default, unmasked as a confirmed opt-in; INTERNET is the only permission | Accepted |
