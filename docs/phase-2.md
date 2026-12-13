# Phase 2: The local model on the phone

Phase 2 adds an on-device language model and the features built on it:
step 12 (model setup, PR 18), step 13 (Assist, PR 19) and step 14 (this
check). The app still has no INTERNET permission. The Galaxy S24+ is the
reference device, not the minimum (ADR 0018).

## Acceptance checklist

Rows marked **CI** are already proven by the pipeline on `main`. Rows marked
**S24+** need one run on the phone; record the results in
`docs/benchmarks/s24plus.md` under "Phase 2".

| # | Criterion | How it is checked | Status |
|---|---|---|---|
| 2.1 | The app builds with LiteRT-LM pinned, lint clean, no new permission, 16 KB native libraries | `android` check on main | CI, passed |
| 2.2 | A model file is accepted only if size and SHA-256 match `KnownModels`; anything else is deleted | `ModelStoreTest` (6) | CI, passed |
| 2.3 | Assist never sends a member's name to the model; citations not in the prompt are dropped | `AssistantTest`, `AssistFlowTest` | CI, passed |
| 2.4 | Hindi, Hinglish and English questions get answers in the same language | `LanguageAndNamesTest`; on the phone, step 5 below | CI + S24+ |
| 2.5 | Gemma 4 E2B installs from the picked file and the hash check passes | S24+ step 2 | S24+ |
| 2.6 | Speed check: load under 15 s, first words under 5 s, 8 or more pieces per second | S24+ step 3 | S24+ |
| 2.7 | Ask answers with sources that open the right message | S24+ step 5 | S24+ |
| 2.8 | Decisions on a 30-day period finish in under 3 minutes with progress shown, and Stop works | S24+ step 6 | S24+ |
| 2.9 | Replies, Timetable and Share work give usable results; Copy puts names back | S24+ step 7 | S24+ |
| 2.10 | Leaving Assist frees the model: no crash after opening and leaving it 5 times | S24+ step 8 | S24+ |
| 2.11 | Gemma 4 E4B (optional) installs in place of E2B and runs the speed check | S24+ step 9 | S24+, optional |

The time limits in 2.6 and 2.8 are targets for the S24+ only. A slower phone
may take longer and still pass if it finishes without crashing.

## S24+ run, step by step

Before you start: battery above 50 %, power saving **off**, phone not hot,
other apps closed. The model file needs about 2.6 GB free (E2B) plus 0.5 GB.

1. **Install the debug build.** In Android Studio, pull `main`, select the
   S24+, Run. Check: the app opens and the home screen shows "On-device model".
2. **Install the model.** On a computer or the phone, download
   `gemma-4-E2B-it.litertlm` from the litert-community Gemma 4 E2B page on
   Hugging Face (the exact file named in `KnownModels`). In the app: Home,
   On-device model, Pick the model file, choose it. Expected: a progress bar
   while it copies (about 1 to 2 minutes), then "Ready". If it is refused, the
   screen shows the file's SHA-256; compare it with the download page.
3. **Speed check.** Tap "Check speed". Write down: backend (GPU or CPU), load
   time, time to first words, pieces per second, and whether the answer reads
   sensibly.
4. **Open a chat.** Share a synthetic or your own WhatsApp export to the app,
   choose "Just look", finish the checks, open the chat, tap **Assist**.
   Expected: "Loading the model" for a few seconds, then no message.
5. **Ask.** Period "All". Ask one question in English, one in Hinglish
   ("report kab submit karna hai?") and one in Hindi script. Expected: each
   answer in the question's language with [n] markers; the sources list
   opens the chat at that message. Write down the time each answer took.
6. **Decisions.** Period "Last 30 days", tap Find decisions. Expected:
   "Parts read: x of y", then dated decisions. Time it. Start it again and
   tap Stop: it stops within a few seconds.
7. **Reply, Timetable, Share work.** Pick "Which one is you?", draft replies
   with and without a wish; copy one and paste it in a notes app (names, not
   tags). Ask for a timetable ("study plan for next week"). Type 4 tasks in
   Share work and share them out; then write the announcement.
8. **Memory.** Leave Assist and open it again 5 times. Expected: no crash;
   each time "Loading the model" appears, then the tabs work.
9. **Optional E4B.** Install `gemma-4-E4B-it.litertlm` the same way (it
   replaces E2B), run the speed check, and ask the step 5 questions again.

Paste the numbers and anything odd into the thread; I add them to
`docs/benchmarks/s24plus.md` and tick the rows above.

## Known limits carried into Phase 3

- Answers can be wrong; Assist always shows sources and says so on screen.
- Decisions read at most the newest 8 slices (about 1,000 to 1,500 messages)
  of the chosen period, and say from which date they cover.
- The model reloads each time Assist opens (seconds); kept loaded only while
  Assist is open to save memory.
- `ImportViewModel` is over 1,200 lines; Assist, search and statistics
  should move into their own controllers.
- Import speed on the S24+ is still above target (Phase 1 item 1.11, PR 17).
