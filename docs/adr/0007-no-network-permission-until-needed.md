# 0007. No network permission or third-party SDKs until a feature needs them

- Status: Accepted
- Date: 2026-12-10

## Context

An app that never declares the `INTERNET` permission cannot send data
anywhere; Android enforces this. That is a far stronger privacy guarantee than
any promise in a privacy policy. Analytics, crash-reporting and ad SDKs are
common sources of accidental data collection.

## Options considered

1. **Add `INTERNET` and common SDKs up front.** Convenient, but weakens the
   strongest guarantee the app has, for no current feature.
2. **Never use the network.** Not possible: on-device models must be
   downloaded, and Claude is a planned opt-in.
3. **Add network access only in the step that needs it, with an ADR, and keep
   it out of every module that handles chat content.**

## Decision

Option 3. Phase 0 and Phase 1 declare no permissions at all. The first network
use is expected in Phase 2 (model download, and the debug-only Ollama engine).
No analytics, telemetry, crash-reporting or ads SDKs are used in any phase
unless a future ADR justifies one that can be shown never to receive chat data.

## Consequences

- CI checks the merged manifest for permissions from PR 2 onward.
- Crash diagnosis relies on local logs (stripped of message text) and on
  reproducing with synthetic fixtures.
