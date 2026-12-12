# Phase 1: Import, privacy, saved chats and statistics (no model)

Phase 1 turns a WhatsApp export into a checked, masked conversation on the
phone, saves it encrypted if the person chooses, and gives exact statistics
and search. No network, no model. Each step shipped as its own PR, reviewed
and merged by the owner.

## Acceptance checklist

| # | Criterion | How it is checked | Status |
|---|---|---|---|
| 1.1 | Parser reads Android and iPhone exports (12/24 h, date orders, multi-line, system lines) | `:core:parser` tests, synthetic fixtures | Done |
| 1.2 | Masking replaces names, phones, emails, IDs, links and secrets with stable tags; fail-closed | `:core:privacy` tests | Done |
| 1.3 | Residual scan re-checks the whole masked chat; anything doubtful goes to review | `:core:privacy-verify` tests | Done |
| 1.4 | Import from the share sheet and the file picker, ZIP or text, with review and final check | `:core:ingestion` tests, ImportFlowTest on API 29 and 35 | Done |
| 1.5 | Display and analysis pathways are separate; analysis reads only `VerifiedConversation` | ADR 0014, compile-time opt-ins | Done |
| 1.6 | Saved chats in SQLCipher with a Keystore-wrapped key; delete one or all | `:core:storage` device tests (21) | Done |
| 1.7 | Newer exports add only new messages | storage tests; S24+ speed test (1,000 of 1,000 added) | Done |
| 1.8 | App times out and discards an open chat after 5 minutes in the background | SavingFlowTest, ImportViewModel tests | Done |
| 1.9 | Statistics, search and "found in this chat" without a model | `:core:analysis` tests (13), SavingFlowTest | Done (PR 16) |
| 1.10 | No permissions, no INTERNET, no analytics; speed test only in debug builds | CI permission and apkanalyzer checks | Done |
| 1.11 | S24+ speed: 50,000 messages import and check in 10 s | Speed test, [results](benchmarks/s24plus.md) | **Missed: 27.5 s (power saver on)** |
| 1.12 | S24+ speed: save in 5 s, open in 300 ms, peak heap under 256 MB | Speed test | Done (3.1 s, 16 ms, 118 MB) |

## Carried into Phase 2 as debt

- **1.11 import speed** (owner's call, 2026-12-13: optimise later). Plan:
  rerun with power saver off; then mask and scan on several cores, and cut
  parser passes. The residual-scan index fix is already in.
- Link kinds (form, meeting, document) are unknown after masking (ADR 0017).
- Emoji counted per code point.
