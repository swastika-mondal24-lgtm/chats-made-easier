# 0012. Import in memory, verify before anything can reach a model

- Status: Accepted
- Date: 2026-12-11

## Context

Step 7 connects the parser (ADR 0009), masking (ADR 0010) and the residual
scanner (ADR 0011) behind one entry point. The file comes from Android's
share sheet as a stream: it may be a ZIP with gigabytes of media, it may not
be reopenable, and it may change between reads. The step 7 review raised
four problems with the first design: the tag map was returned with the
result, "import succeeded" could be mistaken for "safe for a model", skipped
ZIP entries are still decompressed, and three separate reads of a stream
need not see the same bytes.

## Options considered

1. **Copy the file to the app's cache, then use ZipFile and random access.**
   Simple and fast, but puts the raw chat on disk (THREAT_MODEL T3).
2. **Read once and keep every RawMessage in memory.** One read, but raw text
   for the whole import, and masking cannot start until all senders are known anyway.
3. **Stream reopenable text, buffer only the selected transcript otherwise,
   hash every pass, and return verified and unverified conversations as
   different types.**

## Decision

Option 3.

- ZIPs are read once with `ZipInputStream`. Every decompressed byte,
  including media drained only to be skipped, counts toward the limits.
  `.txt` candidates are kept in memory, validated as chats, and the person
  chooses when there are several (by content hash, never by entry name).
- Plain text from a reopenable source is streamed on each parser pass. A
  one-shot source is buffered at once, within a limit.
- The parser gained an optional exact-sender pass, so masking knows every
  participant before the first message. Each of the three passes is hashed
  with SHA-256; different hashes stop the import (SOURCE_CHANGED).
- Decoding is strict: one invalid byte refuses the file rather than turn
  part of a phone number into U+FFFD.
- `ImportResult.Ready` carries a `VerifiedConversation`, which only this
  module can construct and which holds only MASKED messages. Flagged imports
  return `ReviewRequired` with a `PendingReview`.
- The tag map stays inside the module. `IdentityVault` restores person
  names for the screen; full entries need `@OptIn(RawIdentityAccess::class)`.
- The pipeline keeps no state between questions (date order, transcript
  choice); the app runs it again with the answer.

## Consequences

- Up to 64 MB of transcript bytes may sit in memory during an import of a
  ZIP or a one-shot source, never on disk.
- A ZIP's media is decompressed once to be skipped. A 2 GB export costs that
  much CPU; the limit is 4 GB.
- A damaged file that a lenient decoder would have accepted is refused, and
  the person must export again.
- Analysis code (step 10) should accept only `VerifiedConversation`.
