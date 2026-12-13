# 0015. Choose the destination before import, save only checked chats, and keep member names for the screen

- Status: Accepted; amended by [ADR 0021](0021-names-links-keep-as-is-chat-names.md) (saved chats also keep names of people mentioned and links)
- Date: 2026-12-12

## Context

Step 9b connects the 9a screens to the encrypted storage from step 8. Three
questions had to be settled:

1. When does the person choose where a chat goes? A saved chat keeps its
   tags across re-imports only if the import numbers people with the saved
   chat's alias history (step 8b), so the target must be known before reading.
2. What exactly is written? 9a keeps originals and every tag's value in memory
   for the screen.
3. A saved chat of tags only (PERSON_1, PERSON_2) is hard to read. Should real
   names be stored?

## Options considered

For (3):

1. **Masked only.** Strongest privacy, poor usability until an identity vault exists.
2. **Store the full tag map** (names, numbers, emails). Useful, but turns the
   database into a copy of everything the masking removed.
3. **Store chat members' display names only (chosen by the person).** The
   names of people who sent messages, nothing else: no phone numbers, emails,
   IDs or names merely mentioned in messages.

## Decision

- The app asks "New saved chat / Add to a saved chat / Just look" before it
  reads the export. Nothing is guessed from titles or participants.
- Only a `VerifiedConversation` can be saved: messages left out in review,
  unchecked messages and originals are never written.
- Before saving, the app shows the store's preview (new, adds N, nothing new,
  already saved, or needs a choice) and writes only after a tap. "Replace" is
  a separate, confirmed choice; "Save as a separate chat" imports again.
- Members' display names are stored in `participants.display_name` (schema 2,
  auto-migrated from 1), inside the SQLCipher database, deleted with the chat.
  They are used only by the screen; message text, digests and anything for
  analysis keep tags. A stored name is never overwritten by a later import.
- Home lists saved chats; a saved chat is read 500 messages at a time. An open
  saved chat is closed after 5 minutes in the background.
- Delete one chat (confirmed) or all (typed confirmation). A storage problem
  is explained and never "fixed" silently.

## Consequences

- Saved chats read naturally ("Asha Rao: ...") while analysis still sees tags.
- Someone with the unlocked database learns members' names. That is the same
  exposure as the masked text, and the person chose it.
- The Original view and tag values other than member names are not available
  for saved chats.
- On emulators the default key policy refuses software-only keys, so the save
  flow is tested on the JVM (view model with a fake shelf) and the storage on
  devices; the full app save flow is checked by hand on the S24+.
