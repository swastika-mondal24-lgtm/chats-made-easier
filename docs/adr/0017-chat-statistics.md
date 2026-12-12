# 0017. Exact chat statistics from checked input only, and search inside the encrypted database

- Status: Accepted
- Date: 2026-12-13

## Context

Step 11 is the first analysis. ADR 0014 says analysis may read only the
analysis pathway (`VerifiedConversation`), never display data. Saved chats are
read back from storage as masked messages, not as a `VerifiedConversation`.

## Decision

- A new pure-Kotlin module, `:core:analysis`, with one input type,
  `AnalysisInput`, whose constructor is private. It is built only from:
  - `AnalysisInput.of(VerifiedConversation)`, or
  - `AnalysisInput.ofSaved(...)`, marked `@VerifiedWhenSaved` (Kotlin opt-in,
    compile error without `@OptIn`). It returns null for a saved chat that
    needs re-checking (parser, masking or scanner changed since it was saved).
- Statistics are exact counts in one pass (`ChatStats.of`), no model and no
  estimates. Counting rules are documented on `ChatStats`.
- Words skip tags, numbers, one-letter words and English and Hinglish filler.
  Links are counted from URL tags, because masking replaced every link.
- Charts use Compose's Canvas; no chart library.
- Search is a `LIKE` query on masked text inside the SQLCipher database, at
  most 200 results, newest first. No separate search index (an FTS table would
  be one more copy of the text to protect and delete). A member's saved name
  is translated to their tag before searching.
- Statistics and search results are private display data: dropped when the
  chat is closed, the app times out in the background, or a chat is deleted.

## Consequences

- Analysis can never see originals, reveals or a chat still under review.
- `LIKE` scans the chat's rows: fine at 50,000 messages; an FTS index can be
  added later if the S24+ shows it is needed (it would need its own ADR).
- Saved names are not in the text, so search for a name finds tag mentions.
