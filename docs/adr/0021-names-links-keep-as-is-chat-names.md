# 0021. Real names and links in answers, "Keep as it is" in review, and a name for each saved chat

- Status: Accepted
- Date: 2026-12-13
- Amends: [ADR 0015](0015-saved-chats-and-member-names.md) (what a saved chat stores for the screen)

## Context

Testing step 13b on the Galaxy S24+, the owner asked for four changes:

1. Some AI answers still showed tags such as PERSON_2 instead of names.
2. Links (and links to files) should come back to the person when they ask
   for them.
3. Review offered "Hide this value" or "Leave this message out" for most
   findings. A third choice was wanted: keep the text as written.
4. A saved chat should be able to have its own name.

Reading the code showed why tags were still visible:

- `Names.restore` matched only the exact form `PERSON_2`. Small models also
  write "Person_2", "PERSON 2", "person-2" and "Person2".
- Only members (people who sent messages) had names. People who are only
  mentioned, and names the engine could not tie to one member (an ambiguous
  first name gets its own tag), had no name to put back, in temporary and
  saved chats alike. Saved chats stored members' names only (ADR 0015).

Links were masked as URL_n everywhere, and the question "give me all the
links" found nothing: "links" was treated as a topic word, and no message
contains that word, only a URL tag.

## Decision

### Names and links go back over tags, on screen only

- `Names.restore` accepts the loose forms above, for the tag families it has
  values for, in one pass (a restored link is never scanned again). A
  lower-case word, a space and a number ("person 2", "url 3") is left alone:
  it is ordinary language more often than a mangled tag.
- What may be shown over a tag is decided in one place,
  `LocalDisplay.namesAndLinks`: **names of people (PERSON) and links (URL)**
  from the messages that were kept. Never phone numbers, emails, ID numbers,
  payment IDs or secrets; those stay tags in answers and search results and
  can still be revealed one by one in the chat view of a temporary chat.
- The model still never sees a name or a link: prompts are built from masked
  text, and only tags go in (ADR 0014, ADR 0019). Restoring happens when
  drawing and copying.
- Questions about links and files: "link(s)", "url(s)", "website", "file(s)",
  "attachment(s)", "document(s)" and "media" are question types, not topics.
  A links question also lists links that match no topic word (a link is only
  a tag, so "send the drive link" cannot match it by its words), after the
  messages that do match. Shared files are searchable by name, and the model
  sees `<file: Notes.pdf>` instead of a bare media marker.
- Under an answer, a **Links** list shows each link whole, with Copy and Open.
  Open hands http and https links to the browser; anything else
  ("javascript:", "intent:", "file:") can only be copied.

### Saved chats keep names of people mentioned and links

The owner chose "Keep links and names" when asked. A new table,
`shown_values(chat_id, alias, kind, value)`, stores them, encrypted with the
rest of the chat (SQLCipher) and deleted with it (foreign key, cascade):

- Only PERSON and URL aliases whose tag appears in the saved messages; the
  store drops every other family whatever the caller passes, so a bug in the
  app cannot save a phone number here.
- Members' names stay in `participants.display_name` (ADR 0015).
- Values are bounded (names 200 characters, links 2,048; a longer link is
  dropped, not cut). A value already stored for an alias is kept: aliases are
  stable across imports of one chat (`alias_keys`), so the same tag is the
  same value. Replacing a chat's messages deletes its values first.

### "Keep as it is" in review

- A new action, `ReviewAction.KeepAsIs`, keeps the flagged text exactly as
  written in what analysis reads and what is saved. "Keep it here and in N
  other messages" does the same for the same value elsewhere, like "Hide it
  everywhere".
- It is offered for anything that could be hidden, except text that looks
  like one of the app's tags: kept, a member's typed "PERSON_1" would later be
  shown as that member's name, which is a wrong answer, not a choice.
- For passwords, OTPs, card, bank and ID numbers the screen asks a second
  time and says plainly that the value will be saved (encrypted) and read by
  the on-device model.
- It is shown only where "This is not private" is not (that already keeps
  names and places flagged by mistake). The decision survives the full
  re-check at the end because it is matched by message, detector, category
  and exact text, like "not private". It is counted separately
  (`ReviewDecisions.keptAsIs`) and included in the conversation's
  person-approved count.

### A name for each saved chat

- `conversations.custom_name`, nullable: set from the save screen (new chats)
  or with Rename on the saved chat; blank goes back to the members' names.
  One line, at most 80 characters, cleaned by the store. A rename is not a
  new revision, so it never makes a save in progress fail.

### Database version 3

Room's automatic migration 2 to 3 adds the nullable column and the new table.
Nothing is rewritten or deleted; old chats show links and names of people
mentioned once another export is added to them.

## Alternatives considered

- **Ask the model to write names instead of tags.** Rejected: the model
  would have to see names, which ADR 0014 rules out.
- **Strict tags only, with a stronger prompt.** Kept the prompt line ("copy
  tags exactly, like PERSON_2"), but small models still vary; tolerant reading
  is cheap and testable.
- **Store every tag's value for saved chats (an identity vault).** Rejected
  again (ADR 0013): phone numbers, emails and IDs are not needed to show
  answers, and storing them would make a stolen, unlocked phone worse.
- **Make "Keep as it is" the same button as "This is not private".**
  Rejected: "not private" is a false-alarm correction limited to low-risk
  findings; "keep as it is" is an informed choice for anything, and the two
  are counted apart.
- **Open links on tap inside the answer text.** Rejected: a stray tap on a
  link from a chat should not open a browser. The Links list shows the whole
  link next to an explicit Open button.

## Consequences

- Answers read naturally and links are one tap from Copy or Open.
- Saved chats now hold two more kinds of personal data: names of people
  mentioned and links (THREAT_MODEL T34). Both are encrypted at rest, shown
  only on screen and deleted with the chat.
- Kept-as-is text is plain in the masked text that is saved and analysed
  (THREAT_MODEL T35). Any future feature that sends text off the phone (the
  planned opt-in Claude support) must scan the text again before it leaves,
  and must not trust the person-approved count as proof that nothing private
  is left.
