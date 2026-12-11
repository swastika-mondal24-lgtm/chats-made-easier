# 0010. Hybrid, fail-closed privacy engine with context-aware detection

- Status: Accepted
- Date: 2026-12-11

## Context

Step 5 turns raw messages into masked ones. A design review (December 2026)
pointed out that regexes cannot find every name, that checksums used as a gate
let mistyped identifiers leak, that keeping *all* dates and amounts visible
exposes dates of birth and card expiries, that independent replacement breaks
overlapping matches, and that "separate aliases" was being oversold as
"unlinkable".

## Options considered

1. **Regex replacement functions run one after another.** Simple, but the order
   decides the result and overlapping matches break ("a name inside a UPI ID").
2. **An ML entity recogniser (for example ML Kit).** Better at unknown names, but
   needs Google Play services and a model download, which Phase 0 ruled out,
   and is hard to audit.
3. **A hybrid engine in pure Kotlin.** Independent detectors (structured patterns
   with checksums as confidence, contextual keyword rules, the participant
   dictionary, a long-number fallback) all scan the same normalised copy; a
   resolver merges overlaps; a policy filters categories; a registry issues
   stable aliases. New detectors, including a future NER model, plug in through
   one interface.

## Decision

Option 3. Specifically:

- Checksums raise confidence; they never decide alone. Context ("Aadhaar",
  "card") or the long-number fallback still masks an identifier that fails them.
- Context decides which dates and amounts are sensitive.
- Overlapping detections merge into one span covering all of them, typed by the
  most specific and sensitive detection, so no fragment leaks.
- Essential categories cannot be disabled by any policy. Strict mode (places,
  organisations) is not offered until a detector can support it.
- Masking is idempotent; text that already looks like one of our aliases is escaped.
- Failure is closed: a failed message yields no text and stops the import.

## Consequences

- Easier: each rule is small, auditable and unit-tested; adding a language or a
  detector does not touch the rest.
- Harder: some over-masking (participants named May or Rose; "pin 700001" may be
  masked as a secret rather than an address). Accepted: privacy first.
- Watch for: unknown names are not detected; recall figures come from synthetic
  fixtures written by the same author; regex cost on very long messages (all
  repetitions are bounded, and a hostile-input test guards it).
