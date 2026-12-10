# 0004. Store only masked text, in an encrypted database, saved by default

- Status: Accepted
- Date: 2026-12-10

## Context

The original plan kept chats in memory only, forgotten on close. That makes
re-imports necessary every time and rules out incremental imports and saved
summaries. An external review recommended temporary processing by default.

## Options considered

1. **Memory only.** Strongest privacy, poor usability for large or recurring chats.
2. **Store raw messages, encrypted.** Simple, but the most sensitive data sits on disk.
3. **Store masked messages, encrypted, with the tag map in a separate encrypted
   table.** Raw text never touches disk; names exist only in the tag map.
4. **Temporary by default, save on request.** Safer default, more friction.

## Decision

Option 3, with an explicit choice on every import ("Save this chat" or
"Analyse once, then forget"), defaulting to Save. The project owner chose Save
as the default on 10 Dec 2026. The review's concern is answered because raw
text is never persisted in either mode.

Database: Room on SQLCipher (AES-256). The database key is wrapped by an
Android Keystore key, hardware-backed (StrongBox) where the phone has it.

## Consequences

- Search by real name works by masking the query with the chat's tag map,
  then searching masked text.
- Deleting a chat deletes its tag map. "Delete everything" also destroys the
  Keystore key, which makes any leftover database bytes unreadable.
- Backups are disabled for app data (`allowBackup=false`, data-extraction rules).
