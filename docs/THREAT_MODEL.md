# Threat model

What we protect, from whom, and how. Each threat lists its defences and the
phase that delivers them. Reviewed at the end of every phase; checked against
the OWASP Mobile Application Security Verification Standard (MASVS) before
any public release.

## Assets

| Asset | Why it matters |
| --- | --- |
| Chat content | Private conversations of the user and of people who never agreed to analysis |
| Tag map (alias to real name) | Undoes the masking if leaked |
| Contact details in chats | Phone numbers, emails, UPI IDs, Aadhaar, PAN, card and bank numbers |
| Database encryption key | Unlocks all stored chats |
| Claude API key (proxy only) | Financial abuse |
| Source repository | Public; anything committed is permanent |

## Trust boundaries

1. Imported file to app (untrusted input).
2. App process to storage (data at rest).
3. App to any LLM, local or cloud (untrusted output, possible injected instructions).
4. Phone to proxy to Anthropic (data in transit, third party).
5. Developer machine to public GitHub repository.

## Threats and defences

| # | Threat | Boundary | Defences | Phase |
| --- | --- | --- | --- | --- |
| T1 | Malicious or corrupted file (ZIP bomb, huge file, path traversal, wrong type) crashes the app or exhausts storage | 1 | Container check (ZIP, text, known binaries refused), every decompressed byte counted including skipped media, ratio, entry, name and size limits, entry names validated and never used as paths, nested archives never opened, no extraction to disk, strict decoding, sanitised error codes (ADR 0012) | 1 |
| T2 | Parser silently drops or merges messages, so AI answers are wrong while looking complete | 1 | State-machine parser, whole-file date detection, quality report, never claims completeness, golden fixtures | 1 |
| T3 | Raw text persisted in cache, temp files, database or logs | 2 | Stream from share URI, raw types never stored, cleanup on next launch, logging wrapper silent in release | 1 |
| T4 | Stolen or lost phone (offline copy of the files), or another app reads storage | 2 | App-private `noBackupFilesDir`; SQLCipher (AES-256) with a random key wrapped by a hardware-backed Keystore AES-GCM key (software keys refused); plaintext fallback impossible; checked on emulators and the S24+ (ADR 0013). Does not cover a phone taken while unlocked with the app open: app lock is a later step | 1 |
| T5 | Chats copied off-device through backups | 2 | `allowBackup=false`, data-extraction rules exclude everything | 0 (PR 2) |
| T6 | Screenshots, recent-apps preview or clipboard leak content | 2 | `FLAG_SECURE` when screen capture is switched off (on by default, see T38), copy off by default | 2 |
| T7 | Masking misses an identifier, which then reaches a model or storage | 3 | Masking engine (ADR 0010) followed by a residual scanner with complementary methods (ADR 0011): number words, look-alike digits, split messages, link contents, lower-case and stretched names, honorific names; only Passed messages are AI-eligible; recall and false-alarm tests | 1 |
| T8 | Re-identification from context despite masking | 3, 4 | Honest claims, minimal messages per request, Claude off by default; strict contextual masking is a later option | 1, 3 |
| T9 | Prompt injection: a message tells the model to lie or misbehave | 3 | Fenced prompts mark chat as untrusted data, no tools for the summary model, schema-checked output, claims must cite real message IDs, UI links claims to messages | 2 |
| T10 | Cloud request carries private data | 4 | Opt-in per chat, preview before first send, residual scan with the stricter OUTBOUND policy on the exact payload (title, metadata and prompt included), proxy stores no bodies | 3 |
| T18 | Text crafted to look already masked ("PHONE_1 98...") or to dodge patterns (spelt-out digits, look-alike letters, zero-width characters, a number split across messages) | 1, 3 | Aliases trusted only at the positions the engine recorded; untrusted alias shapes flagged; scanner normaliser drops every Unicode FORMAT character; number-word, homoglyph and cross-message checks | 1 |
| T19 | Hostile message makes a scanner hang or crash, so checks are skipped | 1 | Bounded regexes and a hand-written digit scan, input size cap (blocked, not skipped), findings cap, cancellation flag, any exception or stack overflow becomes Failed (treated as Blocked); hostile-input tests | 1 |
| T20 | The shared file changes between import passes, so masking uses a stale participant list | 1 | Every pass hashed with SHA-256; any difference discards the import (SOURCE_CHANGED) | 1 |
| T21 | A flagged message or the tag map reaches analysis or a prompt by mistake | 3 | Only `ImportResult.Ready` carries a `VerifiedConversation` (internal constructor, MASKED messages only); tag map kept inside `:core:ingestion`, raw entries behind `@OptIn(RawIdentityAccess)` | 1 |
| T22 | Key lost or invalidated, or key files damaged, and the app "recovers" by silently making a new key or deleting data | 2 | Fail-closed key lifecycle: every case is a typed `StorageProblem`, files are kept; no destructive migration; SQLCipher error handler never deletes; reset only on explicit request, crash-safe with a marker (ADR 0013) | 1 |
| T23 | Database key or decrypted chats read from memory of a running app (rooted phone, debugger, memory dump) | 2 | Out of scope for the baseline guarantee. Mitigations only: key bytes never become Strings and are zeroed after close; database closed on demand. Release builds are not debuggable | 1 |
| T24 | A re-import corrupts a saved chat: messages merged or dropped on a guess, aliases renumbered so PERSON_1 becomes someone else, or two saves interleave | 2 | Target chosen before import; alias continuity by keyed digests; aligned-run matching keeps repeats and asks when unsure; one transaction per save with a revision check; idempotent batches (ADR 0013, step 8b) | 1 |
| T25 | Display data (originals, revealed values) reaches analysis, or a review shortcut marks a chat checked without the scanner agreeing | 3 | `LocalDisplay` and `VerifiedConversation` are separate types; only `ReviewSession.finish` after a full rescan or a fully passing import verifies; "not private" refused for blocked findings and known values and counted; revision-bound actions (ADR 0014) | 1 |
| T26 | Another app sends a crafted share (many files, `file://` paths, a disguised PDF or zip bomb) | 1 | `ShareIntake` accepts exactly one `content://` stream; content sniffing and archive limits from step 7; a refused share never interrupts an open chat; a second share asks before replacing | 1 |
| T27 | Someone else sees the chat on screen: screenshots, screen recording, recent-apps thumbnail, a phone left unlocked | 1 | FLAG_SECURE on every screen when screen capture is switched off (on by default, T38), secrets dotted until tapped, no copy, chat discarded after 5 minutes in the background or on process death | 1 |
| T28 | Saved member names, or a wrong merge, expose or corrupt a saved chat (names leak into analysis; an export is added to the wrong chat; replace without consent) | 3 | Names only for senders, in the encrypted database, screen only, never overwritten; destination chosen before import, never guessed; preview before writing; replace and delete-all need explicit confirmation (ADR 0015) | 1 |
| T29 | The debug speed test damages or exposes the person's saved chats (a reset in a shared Keystore namespace deletes the real key; a debug launcher entry is reachable by other apps) | 3 | Separate folder and alias namespace, tested on devices; `@SpeedTestOnly` opt-in; synthetic data only; reads nothing from its intent; code only in the debug source set and CI proves the release APK has none (ADR 0016) | 1 |
| T30 | Analysis reads data it must not (originals, reveals, a chat under review or saved with an outdated check), or statistics, search results or "which one is you" outlive the open chat | 3 | `AnalysisInput` has a private constructor: only `VerifiedConversation` or `@VerifiedWhenSaved` stored messages, refused when re-checking is needed; search runs on masked text only; all step 11 state is in memory and dropped with the chat and on background timeout (ADR 0017) | 1 |
| T11 | API key extracted from the app | 4 | Key only on the proxy; app authenticates with Play Integrity and a per-install token; rate limits and a budget cap | 3 |
| T12 | Man-in-the-middle on proxy traffic | 4 | HTTPS only, certificate pinning to the proxy, no cleartext traffic allowed | 3 |
| T13 | Tampered model download | 4 | HTTPS plus SHA-256 check before first load | 2 |
| T14 | Third-party SDK collects data | 2, 4 | No analytics, telemetry, crash or ad SDKs (ADR 0007); dependency review in every PR | 0 onward |
| T15 | Real chat, tag map, database or key committed to the public repo | 5 | Synthetic-only fixtures, privacy guard in CI and pre-commit, GitHub secret scanning and push protection, protected `main` | 0 (PR 1) |
| T16 | Compromised build dependency or CI action | 5 | Versions pinned in one catalog, Gradle wrapper checksum, CI actions pinned to commit SHAs, read-only CI token | 0 |
| T17 | Debug-only code (Ollama engine, verbose logs) ships in release | 2, 4 | Debug engines in debug-only modules; release build checks | 2 |
| T31 | A swapped, corrupted or malicious model file is run, or the model library adds network access | 3 | Size and SHA-256 pinned per model, checked before the file is kept; refused files deleted; CI fails if any permission other than INTERNET (needed only for opt-in cloud AI, ADR 0024) appears in the APK; the model library runs only behind the TextGenerator interface and cloud requests go only through core:cloud's host allow list; models get masked text only (ADR 0018) | 1 |
| T32 | The model leaks names or originals through prompts, or its output is trusted blindly | 3 | Prompts are built only from AnalysisInput (masked); typed member names become tags first; names restored only on screen and in copies; citations outside the prompt removed; work split computed in code; copies marked sensitive; model closed when Assist closes (ADR 0019) | 1 |
| T33 | Mood labels become a judgement of people: shown without context, saved, shared, or trusted as fact, or a runaway model reply drains the battery | 3 | Mood is computed from masked text only and held in memory with the open chat, never saved; every label opens its message; the screen says it is a guess and can be wrong; counts are done in code, not by the model; replies have per-task length caps, a no-repeat setting and a loop guard that stops the model (ADR 0020) | 1 |
| T34 | Names of people mentioned and links stored with saved chats leak from a stolen or shared phone, or a phone number or ID is stored by mistake through the same path | 3 | Stored only after the person chose it; encrypted with the chat (SQLCipher, key in Keystore) and deleted with it; the store accepts only PERSON and URL tags that appear in the saved messages, whatever the app passes; values are bounded; shown on screen and in copies only, never in prompts; copies are marked sensitive; links open only as http(s) and only on an explicit tap (ADR 0021) | 2 |
| T35 | Text the person kept "as it is" in review (a phone number, or a password or card number after a second warning) is saved unmasked and read by the on-device model; a later off-phone feature could send it | 3 | Offered only per finding, never for tag-like text; secrets need a second, explicit yes that says what happens; counted separately and in the person-approved count; cloud AI (ADR 0024) scans every outgoing prompt again and refuses to send a phone number, card or secret, kept or not | 2 |
| T36 | A people answer ("who is rude", "who is lazy") is taken as a verdict on a person, screenshotted or shared, or wrong cues single someone out | 3 | Ranking from exact counts in code, with every count and evidence message shown and openable; the model sees only masked counts and evidence and is told to describe what people wrote, not what they are; a "least" ranking ignores people with under 5 messages (silence is not evidence); a fixed note under every answer says what the cues miss; held in memory only, never saved; copies marked sensitive (ADR 0022) | 2 |
| T37 | "Add to calendar" puts chat text into the calendar app, which may sync it to a cloud account | 3 | Only on an explicit tap per row; the calendar app shows the event before anything is saved and the person can edit or cancel it; no calendar permission, so the app can neither read the calendar nor add silently; only the row's short "what" text goes, with names as the person sees them (ADR 0022) | 2 |
| T38 | With "Allow screenshots and screen recording" on, chat text and names are captured by screenshots, recordings, screen sharing or another app recording the screen, and Recents shows the screen | 2, 3 | On by default at Swastika's request (ADR 0023); turning it off restores FLAG_SECURE at once and the choice is kept; turning it back on needs a confirmation that says what can be captured; the switch shows its state on the home screen and turns protection back on at once; nothing about chats is stored with the choice (ADR 0023) | 2 |
| T39 | The person's cloud API key is stolen: read from storage, a backup, logs, a crash report, or sent to the wrong host | 2, 4 | Sealed with AES-GCM by a Keystore key (StrongBox or TEE), provider name as GCM additional data; stored in noBackupFilesDir, backups off; never shown again or logged, CloudException and HttpRequest never print it; sent only in a header, only over HTTPS, only to the provider's host; redirects not followed; user-added CAs not trusted; "Delete key" removes it (ADR 0024) | 2 |
| T40 | Chat text sent to a cloud provider is kept, read or used by the provider, including Google using free-tier Gemini requests to improve its products | 3 | Off by default; masked by default; the card and the consent dialog say that Gemini free-tier requests may be used by Google; a consent dialog per open chat names the provider and what is sent; the badge shows cloud is in use; only the messages a task picks are sent; provider terms apply and the app says so (ADR 0024) | 2 |
| T41 | The masking missed something, or the person typed a number or secret into the question, and it is sent to the cloud | 3 | The independent residual scanner re-reads every outgoing prompt with the OUTBOUND policy; HIGH or CRITICAL findings and scanner failures block the send ("Nothing was sent"); this also covers "Keep as it is" text; LOW and MEDIUM findings pass, a documented trade-off (ADR 0024) | 2 |
| T42 | With "Send real names and links" on, people in the chat are identified to the provider | 3 | Opt-in only, with a second confirmation that says what is sent; numbers, emails and IDs stay masked even then; the consent dialog and badge show the mode; one tap back to masked (ADR 0024) | 2 |

## Out of scope

- A rooted or otherwise fully compromised phone.
- What WhatsApp, the user's file manager or other apps do with the exported file.
- People in the chat recognising themselves in an AI summary the user chooses to share.

## Residual risks we accept, for now

- The guard, the masking engine and the residual scanner are pattern-based
  and will miss unusual formats. Two layers with different methods reduce the
  chance, but they can still share a blind spot (for example a name nobody
  told us about, written in lower case with no honorific). Both are tested
  and improved as gaps are found; passing both is not a guarantee.
- On-device model output can be wrong or biased even without an attack. The UI
  presents AI output as a draft with sources, not as fact.
