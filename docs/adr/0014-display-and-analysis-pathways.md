# 0014. Keep a display pathway beside the analysis pathway, and let only a full re-check verify

- Status: Accepted
- Date: 2026-12-12

## Context

Step 9 adds the first real screens: import, privacy review and a temporary
conversation view. People want to read their chat as they wrote it (real
names, real numbers), while everything after import (analysis, models, later
Claude) must only ever see masked text that passed the residual scanner.

The step 9 review also asked for: original, masked and compare views; tappable
tags; a masking dictionary; "reveal all"; review actions such as "mask
everywhere" and undo; and a typed result from the review.

The risk is that display data (originals, the tag map, reveal choices) leaks
into the analysis pathway, or that a review action marks a chat as safe
without the scanner agreeing.

## Options considered

1. **One model with a "show real names" flag.** Simple, but one boolean away
   from real names reaching analysis. Rejected.
2. **Restore names on the screen from the masked text using the tag map.**
   Works for tags but cannot show text the engine did not mask the way the
   person wrote it, and makes "Original" a reconstruction, not the original.
3. **Two typed pathways (chosen).** `LocalDisplay` holds originals (within a
   memory budget), alias to value reveals and the dictionary. It is a
   different type from `VerifiedConversation`, has no path into it, and is
   never saved. `VerifiedConversation` can be built only by an import where
   everything passed, or by `ReviewSession.finish`, which re-scans the whole
   chat with the updated known values.

For the review itself:

1. **Let the screen edit masked text directly.** Rejected: free text edits can
   reintroduce a value, and no-copy makes text selection a poor fit anyway.
2. **Typed actions through the engine (chosen).** `Mask`, `MaskEverywhere`,
   `Exclude`, `ExcludeAllRemaining`, `NotSensitive`, `ConfirmEngineFlags`,
   `Undo`. Each carries the revision the screen showed; a stale one is
   rejected. Masking goes through the privacy session's alias registry, so a
   value masked in review gets the same tag everywhere and in later imports.

## Decision

- Display and analysis are separate types. Only `ReviewSession.finish` (after
  a full rescan) or a fully passing import yields a `VerifiedConversation`.
- "This is not private" is allowed only for MEDIUM findings in name-like,
  number, address or location categories, never for blocked (CRITICAL)
  findings, known values, placeholders or unscannable messages, and is
  counted (`personApproved`).
- After each action the edited messages and 5 neighbours each side are
  re-scanned at once; the whole chat is re-scanned at finish.
- Secrets (passwords, codes, card, bank and ID numbers) are never shown by
  "reveal all"; only one at a time, on tap. Display choices never change the
  review revision.
- Originals are kept only up to 16 million characters; beyond that the app
  says "original unavailable" instead of failing.
- The screen is FLAG_SECURE everywhere, no text is selectable or linkified,
  and an open chat is discarded after 5 minutes in the background or when
  Android kills the process.

## Consequences

- The person can read and check their chat naturally without weakening what
  analysis receives.
- Every review decision is explainable and reversible (undo, 50 steps).
- Extra memory: originals roughly double the in-memory size of a chat. The
  50k-message benchmark on the S24+ (step 9) measures it.
- Deferred: free-form manual redaction (select text), user-confirmed identity
  merging ("Rahul" is "Rahul Sharma"), saving and merging (9b).
