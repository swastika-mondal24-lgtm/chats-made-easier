# 0017. Chat statistics, search and "found in this chat", without a model

- Status: Accepted
- Date: 2026-12-13

## Context

Step 11 is the first analysis. ADR 0014 says analysis may read only the
analysis pathway (`VerifiedConversation`), never display data. Saved chats are
read back from storage as masked messages, not as a `VerifiedConversation`.

A product review of step 11 asked for features that help people act on a
group chat (students, societies, teams), not just describe it. Only the parts
that are deterministic, cheap and honest were taken now; the rest needs
context and waits for the on-device model (Phase 2).

## Decision

**Input.** A new pure-Kotlin module, `:core:analysis`, with one input type,
`AnalysisInput`, whose constructor is private. It is built only from:
- `AnalysisInput.of(VerifiedConversation)`, or
- `AnalysisInput.ofSaved(...)`, marked `@VerifiedWhenSaved` (Kotlin opt-in,
  compile error without `@OptIn`). It returns null for a saved chat that
  needs re-checking (parser, masking or scanner changed since it was saved).

**Statistics** are exact counts in one pass (`ChatStats.of`), no estimates.
A period can be chosen (whole chat, last 30 days, 7 days, 24 hours), counted
back from the last message, because an export is a snapshot.

**Search** (`ChatFinder`) runs on the open chat's masked messages in memory,
for temporary and saved chats alike: all words must appear (part of a word is
enough), "quoted phrases" are exact, a member's name also finds their tag,
and it can filter by sender, period and kind. Search is display, not
analysis, so it also works on a saved chat marked "Check again".

**Found in this chat** (`Signals`): counts of messages that mention a link,
media, a question, an amount of money, an explicit date or time, and (once
the person says which member they are) their own name. Each count opens the
messages. These are candidates: a date is not a deadline, an amount is not a
payment, a "?" is not an unanswered question. Amounts are never added up.

**Not now** (from the review), with reasons:
- Kinds of links (forms, meeting links, repositories, documents): masking
  replaced every link with `URL_n` before anything else sees the text, so
  the kind is gone. Keeping a link category next to the tag is possible but
  changes masking; it needs its own privacy decision (a later step).
- Action items, responsibilities, decisions, unanswered questions, deadline
  meaning, financial totals, catch-up summaries: need context (Phase 2).
- "Since my last import" and a custom date range: the first needs import
  history per saved chat; the preset periods cover the common case.
- A "workspace" with five sections: once the model features exist.

**How it is built.**
- Charts use Compose's Canvas; no chart library.
- No search index on disk: the chat is read into memory (about 10 MB at
  50,000 messages) while it is open. An index would be one more copy of the
  text to protect and delete.
- Statistics, search results, the loaded messages and "which one is you"
  are private display data: dropped when the chat closes, the app times out
  in the background, or a chat is deleted.

## Consequences

- Analysis can never see originals, reveals or a chat still under review.
- Search is the same for temporary and saved chats; no SQL search to keep.
- Large chats cost memory while open; to watch on small phones.
- Signals are English and Indian-format first (Rs, ₹, 14/12, "Friday").
