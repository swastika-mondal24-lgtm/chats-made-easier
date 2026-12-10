## What this PR does

<!-- One or two sentences. Link the step in the phased plan. -->

## Files added or changed

<!-- For each new file: what it is responsible for and how it connects to existing code. -->

## How to test it

<!-- Exact commands or steps, the edge cases covered, and the expected output. -->

## Flags

- **Security:** <!-- new risks, or "none found" -->
- **Performance:** <!-- bottlenecks, or "none found" -->
- **Technical debt:** <!-- shortcuts taken on purpose, and when they get paid back -->

## Privacy checklist

- [ ] Every fixture or test input is synthetic (`synthetic_*`), never a real chat, even an edited one.
- [ ] No API keys, credentials, signing keys, databases or tag maps are included.
- [ ] No new network access, analytics, telemetry or third-party SDK, or it is justified in an ADR.
- [ ] Nothing logs message text, names or file names of imported chats.
- [ ] The privacy guard passes locally: `python3 tools/privacy_guard/guard.py tree`

## Decisions

<!-- Link any new or updated ADR in docs/adr. -->
