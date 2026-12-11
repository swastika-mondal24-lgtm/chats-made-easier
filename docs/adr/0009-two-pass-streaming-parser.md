# 0009. Parse exports in two streaming passes, deciding the format per file

- Status: Accepted
- Date: 2026-12-11

## Context

A WhatsApp export is plain text with no escaping. The same line shape
("12/03/26, 10:30 - Name: text") is used for real messages and can also be
typed inside a message. Date order (day/month or month/day) depends on the
exporting phone's region and is not written anywhere in the file. Chats can
have hundreds of thousands of lines and the parser runs on a phone.

## Options considered

1. **One pass, decide each line on its own.** Simple and fast, but "03/04"
   cannot be read correctly without knowing the rest of the file, and sender
   names containing ": " cannot be learned before they are needed.
2. **Load the whole file into memory, then analyse.** Easy to reason about,
   but memory grows with the chat (a large export is tens of MB of text, more
   as Kotlin strings), which is risky on mid-range phones.
3. **Two streaming passes over a reopenable source.** Pass 1 reads every line
   once and only keeps counters (format, clock, date-order evidence, sender
   name counts). Pass 2 parses and streams each message to a sink. Memory stays
   flat; the cost is reading the text twice.

## Decision

Option 3. The format and date order are decided once for the whole file. If
the file cannot decide the date order, the parser returns `NeedsDateOrder`
with both readings and the user chooses. If the evidence contradicts itself
(below 95 % agreement), the parser refuses the file instead of guessing.

Header-like lines without a sender that match no known notice are held as
*tentative* and decided by the timestamps of the certain records around them.

## Consequences

- Easier: correct dates on every line, constant memory, cancellation and
  progress per pass, and a parser with no Android dependency that is tested on
  any JVM.
- Harder: the caller must supply `openText` that can reopen the source (a
  file or content URI, not a one-shot stream). Step 7 (ingestion) copies the
  shared file into app-private storage first, which satisfies this.
- Watch for: the tentative-line rule is a heuristic; its results are marked
  AMBIGUOUS so the review screen can show them. Language coverage of system
  notices is data in `MessageClassifier` and grows with verified fixtures.
