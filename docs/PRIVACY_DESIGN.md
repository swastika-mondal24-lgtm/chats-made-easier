# Privacy design

This document says what personal data the app handles, where each piece
lives, how it is protected, and how it is deleted. It describes the target
design; each section notes the phase that implements it. When code and this
document disagree, that is a bug in one of them.

## Principles

1. **On the phone by default.** Parsing, masking, storage, search, stats and
   local AI run on the device. With cloud AI off (the default), no chat
   content leaves it.
2. **Mask early.** Raw text exists only in memory during an import. Everything
   stored or sent to any model, local or cloud, is masked.
3. **Two independent checks.** `PrivacyShield` masks; a separately written
   `ResidualPiiScanner` re-checks. A hit keeps that message away from every model.
4. **Least data.** Only the messages a task needs are given to a model.
5. **Honest claims.** Masking is *pseudonymisation*, not anonymisation. The
   app removes the direct identifiers it can detect. It never claims a chat is
   anonymous or that every name is found, because context ("the only third-year
   from my department") can still identify someone, and names not known to the
   app ("tell R", "my professor") are not detected. Separate aliases per chat
   remove one easy link between chats; they do not make chats unlinkable.
6. **User control.** The user chooses save or forget per chat, can delete any
   chat, and can delete everything.

## Data inventory

| Data | Contains personal data? | Where it lives | Protection | Deleted when | Phase |
| --- | --- | --- | --- | --- | --- |
| Raw export file | Yes | WhatsApp's share URI; never copied by the app | Read as a stream | Not ours: the app tells the user their export copy remains | 1 |
| Raw messages | Yes | Memory, during import only | Cleared when the import ends or is cancelled | Import end | 1 |
| Masked messages | Reduced | Room database on SQLCipher | AES-256, key wrapped by Android Keystore | Chat deleted | 1 |
| Tag map (alias to real name) | Yes, directly | Same database, separate table | Same; never logged, exported or sent | Chat deleted | 1 |
| Chat title | Often (for example "Chat with Dr …") | Masked like a message; real title in the tag map | Same | Chat deleted | 1 |
| Import quality report | Counts only | Same database | Same | Chat deleted | 1 |
| AI results | Reduced (aliases) | Same database | Same; names restored only on screen | Chat deleted | 2 |
| Fingerprint key (for duplicate detection) | No | Android Keystore | Hardware-backed | App uninstall or "Delete everything" | 1.1 |
| Model files | No | App-private files | SHA-256 verified | User removes model | 2 |
| Proxy token (Claude) | No | DataStore encrypted with a Keystore key | Keystore | Sign-out | 1.2 |

## Encryption and key management

Implemented in step 8a (ADR 0013).

- **Database:** SQLCipher 4 (AES-256) under Room 3, in
  `noBackupFilesDir/saved-chats`. Storage is created only when the person
  first saves a chat; "Analyse once" never creates it.
- **Key wrapping:** a random 256-bit database key, stored only wrapped by an
  AES-256-GCM key inside Android Keystore (StrongBox when the phone has it,
  else the TEE). Where the key lives is read from the platform at run time;
  software-only keys are refused. The wrapped key file binds the database id
  and Keystore alias as authenticated data.
- **Failure:** a missing, invalidated or altered key, or an unreadable
  database, shows a "saved data unavailable" state. Files are kept; nothing
  is reset unless the person asks.
- **App lock (later step):** until an authentication-bound key exists, saved
  data is encrypted at rest but readable whenever the phone is unlocked and
  the app is open. The app will not show a fingerprint badge before then.
- **Delete everything:** destroys the Keystore keys first, then the wrapped
  key, database and sidecar files; crash-safe (finishes on next start if
  interrupted). Without the key, any bytes left on flash storage cannot be
  decrypted. The app does not claim secure erasure of flash memory, and this
  does not touch the person's WhatsApp chats or export files.

## Storage contents (step 8)

| Stored | Not stored |
| --- | --- |
| Masked text of messages that passed the residual scan | Raw text, raw names, numbers, the tag map |
| Aliases (PERSON_1), and keyed digests of real identities (HMAC with a per-chat secret) so a re-import keeps the same aliases | The real values behind those digests |
| Counts of residual findings by category and severity | The matched text or its position |
| Tool versions (parser, engine, scanner) | Anything from an "Analyse once" chat |
| Keyed digests of each message (HMAC with the chat's secret) to line up re-imports, and of each imported file's SHA-256 to recognise the same file | Plain hashes that could be checked against guessed text, or the file's name |

Words for the app to use: "encrypted local storage for conversations that
passed our privacy checks". Not "anonymous", and not "unreadable in every
loss scenario".

## Android backups

App data is excluded from Google cloud backup and device-to-device transfer:
`android:allowBackup="false"` plus `dataExtractionRules` that exclude every
domain. A restored phone therefore starts with no chats, by design.

## Logging and diagnostics

- Release builds log no message text, names, file names, chat titles or
  prompts. Logging goes through one wrapper that is silent in release.
- No analytics, telemetry, crash-reporting or ad SDKs (ADR 0007).
- Errors shown to the user describe the problem, never the content.

## Screen and clipboard

- `FLAG_SECURE` (when "Allow screenshots and screen recording" is off; it is on by default, ADR 0023) on every screen (set before the first frame) hides the app
  from screenshots, screen recording and the recent-apps preview. Step 9a has
  no switch to turn it off; one may come with a clear warning later.
- Chat text is not selectable, so it cannot be copied. Links in messages are
  never made clickable (a message could carry a malicious link). Copying a
  summary restores real names only if the user asks (later phase).

## Deletion

| Action | Effect |
| --- | --- |
| Cancel or fail an import | Nothing is committed; app-controlled temporary data is cleared |
| Delete a chat | Its rows in every table are deleted in one statement (foreign keys cascade), with `secure_delete` on, then the write-ahead log is checkpointed so deleted pages do not stay in it. Best effort: not cryptographic erasure, because one key protects the whole database |
| Replace a saved chat with a new export | Its messages, participants, batches and finding counts are deleted and the new export written in one transaction |
| Delete everything | Keystore keys destroyed first, then the wrapped key and all database files; resumes after a crash |
| App start after a crash | Leftover temporary files from an interrupted import are removed |

## Local AI

Even the on-device model receives masked text only. That keeps one code path
for every engine and ensures stored AI results never contain real names.
Prompts treat chat content as untrusted data (see THREAT_MODEL, prompt injection).

## Cloud AI (opt-in, step 14a, ADR 0024)

- Off by default. The person turns it on on the home screen with their own
  API key. A dialog asks before the first request on each open chat, and a
  badge shows while a cloud model is in use.
- No server: requests go from the phone straight to the provider (Claude
  first). INTERNET is the app's only permission, HTTPS only, to the
  provider's host only, and only system certificate authorities are trusted.
- Masked by default: the same text the on-device model sees. "Send real names
  and links" is a confirmed opt-in. Numbers, emails, IDs and secrets stay
  masked in both modes.
- The residual scanner re-reads the exact outgoing prompt. A HIGH or CRITICAL
  finding, or a scanner failure, blocks the request.
- The key is sealed by a Keystore key and kept out of backups. It is never
  shown again, never logged, and can be deleted.
- The provider's own data-retention terms apply to what is sent, and the
  consent dialog says so.

## Masking (Phase 1, step 5)

Implemented in `:core:privacy`; design in [ADR 0010](adr/0010-hybrid-privacy-engine.md).

- **What is masked.** 26 categories. Always masked, whatever the policy:
  names of participants and nicknames, phones, emails, URLs, UPI IDs, Aadhaar,
  PAN, cards, card expiry, bank accounts, OTPs, passwords/PINs/CVVs, API keys
  and tokens, transaction references, dates of birth, passport, voter ID and
  driving-licence numbers. Masked by default but optional: IFSC, vehicle plates,
  GPS coordinates, addresses (PIN codes, house numbers), handles, student or
  employee or patient IDs, and any other long number. Visible by default but
  optional: personal amounts such as salary or balance.
- **What stays visible.** Ordinary dates, times and amounts, so statistics and
  summaries still work. A date after "DOB" or an expiry after "valid thru" is masked.
- **Fail-closed.** If masking a message fails, the import stops. No code path
  passes raw text onward.
- **Aliases.** Stable within a chat, separate across chats. The tag map is
  in memory during import and stored only in the encrypted database (save mode).

## Residual scan (Phase 1, step 6)

Implemented in `:core:privacy-verify`; design in [ADR 0011](adr/0011-independent-residual-scanner.md).

- **What it does.** Reads every masked message and reports anything that
  still looks private, using methods the masking engine does not: numbers in
  words, look-alike digits, values split across messages, the contents of
  missed links, known names in odd spellings, unknown names after honorifics,
  leftover "password: ..." context. It never changes text.
- **What happens to a finding.** CRITICAL blocks the message from every model;
  HIGH and MEDIUM require review; LOW is only recorded. A blocked or
  review-required message is stored with `REVIEW_REQUIRED` and is shown to the
  person, never sent to a model, until the finding is masked (step 9) and the
  message passes a fresh scan.
- **Fail-closed.** A scanner failure, an over-long message or too many
  findings can never produce Passed.
- **No values in findings.** Findings hold positions, category and reason
  only, so the import report and logs cannot leak what was found.
- **Not a guarantee.** Passing both layers means neither found anything, not
  that the text is anonymous.

## Import (Phase 1, step 7)

Implemented in `:core:ingestion`; design in [ADR 0012](adr/0012-import-pipeline.md).

- **Nothing on disk.** The shared file is streamed; for a ZIP or a one-shot
  stream, only the chat transcript is held in memory (64 MB limit). Media in
  an export is decompressed to be skipped, never kept.
- **Raw messages live for one call.** Each parsed message is masked as soon
  as the parser produces it and then dropped.
- **Verified or not, by type.** Only a `VerifiedConversation` may go to
  analysis; it holds only messages that passed masking and the residual scan.
  Flagged messages stay readable on screen in a `PendingReview`.
- **The tag map stays inside the import module.** The screen can restore a
  person's name through `IdentityVault.displayName`; nothing else is restorable
  except through an opt-in API meant for encrypted storage (step 8).
- **No names in reports.** Archive entry names (chat titles) and file names are
  never put into results, summaries or errors.

## Review and temporary viewing (Phase 1, step 9a)

Design in [ADR 0014](adr/0014-display-and-analysis-pathways.md).

- **Two pathways.** What the person sees (`LocalDisplay`: originals, tag
  values, the dictionary) is a separate type from what analysis may read
  (`VerifiedConversation`). Nothing converts one into the other.
- **Originals in memory only**, up to 16 million characters, for this
  session. Never in a Bundle, saved state, log or file. Beyond the budget the
  original view says it is unavailable.
- **Secrets stay covered.** Passwords, codes, card, bank and ID numbers are
  drawn as dots in the original view and never shown by "Show names and
  details"; each is shown only when tapped. A message the scanner thinks holds
  an unmasked secret is covered whole until tapped.
- **Review decisions are bounded.** "Not private" is refused for blocked
  findings and for known values; every decision is counted; the whole chat is
  re-scanned before it is marked checked.
- **Short life.** The chat is discarded after 5 minutes in the background, on
  "Close chat", on a new import, and when Android kills the app. After a
  restart the app says the chat was closed instead of silently showing home.
- **Shares are checked first.** One `content://` file only; `file://`, several
  files or a share without a file are refused before any byte is read. The
  real bytes decide the format, not the declared MIME type.

## Saved chats (Phase 1, step 9b)

Design in [ADR 0015](adr/0015-saved-chats-and-member-names.md).

- **Nothing is saved unless the person chooses it**, and only after the
  privacy check passed for the whole chat. Left-out and unchecked messages and
  original text are never written.
- **What is stored:** masked messages, keyed digests, finding counts (step 8),
  and, by the person's choice, the display names of the chat's members. No
  phone numbers, emails, IDs or names mentioned inside messages.
- **Names are for the screen only.** Message text and anything used for
  analysis keep tags.
- **Storage is created on the first save**, not when the app starts.
- **Deleting** removes a chat with its names and digests; "Delete all" removes
  every chat and the key, after the person types DELETE.

## Statistics and search (Phase 1, step 11)

Design in [ADR 0017](adr/0017-chat-statistics.md).

- Statistics read only checked, masked messages (`AnalysisInput`); never
  originals, reveals, or a chat that still needs review or re-checking.
- Search and "found in this chat" read the same masked messages in memory.
  Links are already `URL_n` tags, so the app cannot tell a form from a
  meeting link, and does not try.
- "Which one is you?" is kept in memory only while the chat is open; it is
  never saved.
- Nothing is computed off the phone, stored, or sent. No search index is
  written. Everything is dropped when the chat closes or the app times out.
- Top words may still be personal (topics, places). They are treated like the
  chat itself: shown only while the chat is open.

## Speed test (Phase 1, step 10, debug builds only)

Design in [ADR 0016](adr/0016-on-phone-speed-test.md).

- Uses only chats it generates itself; never reads an export or a saved chat.
- Writes to its own encrypted store with its own key, and deletes both at the
  end of every run, including after a failure.
- Results stay on the phone; the person copies them by hand. No logging,
  analytics or network.
- Not present in release builds (checked in CI).

## Known limits

- Masking is pattern- and dictionary-based. Names that are not participants or
  user-added nicknames are not found; nor are indirect references. A future
  on-device NER detector can plug into the same interface.
- Names that are also common words ("May", "Rose") are masked when capitalised,
  even when they mean the month or the flower: privacy wins over readability.
- Detection quality is measured on synthetic, self-written fixtures; real-world
  recall is unknown until tested on real chats on the phone (never in the repo).
  The residual scanner's 0% false-alarm rate on its clean corpus is the same
  kind of number: the person who wrote the rules wrote the corpus.
- The residual scanner cannot open links (no network), so a shortened link is
  flagged for review rather than judged. Number words are recognised in
  English, Hinglish and romanised Bengali only, not in Devanagari or Bengali
  script.
- WhatsApp's own exported file stays wherever the user saved or shared it.
- A rooted or compromised phone can read app memory; the design protects data
  at rest and in transit, not against a fully compromised device.

## On-device model (Phase 2, step 12)

Design in [ADR 0018](adr/0018-on-device-model.md).

- Still no INTERNET permission: the person downloads the model file and picks it.
- The file is not personal data, but it is stored app-private and is
  excluded from backups like everything else.
- Only files with a pinned SHA-256 are kept and run.
- The speed check uses a made-up, already masked example, never a chat.
- From step 13, prompts contain masked text only; names are restored on screen.

## Assist (Phase 2, step 13)

- The model reads only masked messages from the analysis door (ADR 0014,
  ADR 0017). A saved chat marked "Check again" is not read.
- Names the person types (for example "what did Ravi say") are turned into
  the member's tag before the prompt is built. Words that are not member
  names, such as a number typed into a question, are passed as typed; they
  stay on the phone because the model runs on the phone and has no network.
- Answers, timelines, drafts and timetables are kept in memory only while the
  chat is open, and are never saved. Names are put back on screen and in
  copies only.
- Copies are marked sensitive so Android 13 and later hide them from the
  clipboard preview.
- Work sharing uses exact message counts and active days per member, not the model.

## Mood (Phase 2, step 13b)

- Mood is an inference about how people feel, which is sensitive even when
  the chat itself is masked. It is therefore:
  - computed only from masked text through the same analysis door as Assist;
  - kept in memory with the open chat and dropped with it, never saved,
    never exported, never part of a backup;
  - shown with a plain note that it is a guess from words, emoji and the
    model's reading, can be wrong with sarcasm and inside jokes, and is for
    noticing patterns, not judging people;
  - always traceable: every highlighted message opens the chat at it, and
    every number on the screen is a count of per-message labels.
- The word and emoji list runs on the phone in microseconds; the model, when
  used, runs on the phone too and receives tags, never names.
- No per-person "mood score" is stored or compared over time.

## Names, links, "Keep as it is" and chat names (Phase 2, step 13c)

- **What answers may show.** Answers, search results and saved chats put
  back names of people (members and people mentioned) and links over their
  tags, on screen and in copies only. One function decides this,
  `LocalDisplay.namesAndLinks`; phone numbers, emails, ID numbers, payment
  IDs and secrets are never included and stay tags. The model still receives
  only tags.
- **What saved chats keep.** By the owner's choice ("Keep links and names"),
  a saved chat also keeps the names of people mentioned and the links, in the
  `shown_values` table: encrypted with the chat, deleted with it, bounded in
  length, and limited by the store itself to PERSON and URL tags that appear
  in the saved messages. Members' names stay where they were (ADR 0015).
- **Opening a link.** The Links list shows each link whole. Open hands only
  http and https links to the phone's browser; the app itself still has no
  internet permission and fetches nothing. Other links can only be copied.
- **"Keep as it is".** The person may keep flagged text as written. It is
  then part of the masked text that is saved and analysed on the phone. For
  passwords, OTPs, card, bank and ID numbers the app asks a second time and
  says this plainly. Kept text is counted (`keptAsIs`) and included in the
  person-approved count of the conversation. Any future feature that sends
  text off the phone must scan it again first (ADR 0021).
- **Chat names.** The person's own name for a saved chat is their words and
  may contain a real name: it is stored encrypted with the chat, shown on
  this phone only, never sent to analysis, and deleted with the chat.

## Questions about people, timetable and work sharing (Phase 2, step 13d)

- **People answers (ADR 0022).** "Who is most responsible", "who is rude" and
  similar questions are ranked in code from cues in the masked messages:
  promises, work done, thanks received, insults and others. The model, if one
  is loaded, reads only the per-person counts and about 12 evidence messages,
  all masked, with people as tags. It is told to describe what people wrote,
  not what they are. The ranking, counts and evidence are shown so the person
  can check them. Like Mood, the results stay in memory with the open chat and
  are never saved. A note under every answer says what the cues miss.
- **Timetable.** Dates are worked out in code from the masked text. "Add to
  calendar" hands one row to the phone's calendar app through the standard
  insert screen, with its short text and with names as the person sees them.
  The person reviews the event and saves it there. The app has no calendar
  permission, so it cannot read the calendar or write to it on its own. If the
  person's calendar syncs to a cloud account, a saved event goes with it, as
  with any event they add.
- **Work sharing.** "Find tasks in chat" copies to-do messages, masked, into
  the task box for the person to edit. Claims and topic fit are computed in
  code. Nothing new is stored.

