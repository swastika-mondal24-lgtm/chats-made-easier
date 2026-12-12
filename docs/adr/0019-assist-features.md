# 0019. Assist: ask, decisions, replies, timetable and work split on the phone

- Status: Accepted
- Date: 2026-12-13

## Context

The owner asked for five things on top of the step 12 model: ask questions,
a timeline of important decisions, replies framed in the chat's context, a
timetable, and sharing work among members by their activity. Hindi must
work. The model (Gemma 4 E2B by default) is small (2-4B parameters), reads a
few thousand tokens at most, and every token costs time on the phone.

## Decision

- **A pure Kotlin module, `:core:assist`.** It picks messages, builds
  prompts, and reads the model's text back into checked results. It sees the
  model only as `TextGenerator` (prompt in, text out), so every rule is tested
  on the JVM with a fake model. The app owns the loaded model.
- **Same door as statistics.** Input comes only from `AnalysisInput`
  (ADR 0014, ADR 0017): a checked temporary chat or a saved chat not marked
  "Check again". Members' names the person types become tags before any
  prompt (`Names.toTags`); names go back only on screen and in copies
  (`Names.restore`). Other tags (PHONE_1, EMAIL_1) stay tags everywhere.
- **Keyword retrieval, not embeddings.** `ContextPicker` scores messages by
  question words and tags, adds two neighbours each side, and fills a
  6,000-character budget; no match means the newest messages. The person
  also picks the period. An embedding model would mean a second download,
  slower imports and weak Hindi; kept as a later upgrade.
- **Line formats, not JSON.** Small models break JSON often; a broken line
  costs only that line. Every answer cites `[n]` message numbers; numbers
  that were not in the prompt are removed, and sources open the chat at the
  message.
- **Decisions read the whole period in slices**, newest 8 slices at most
  (about 1,000-1,500 messages), one model call each, with progress and Stop.
  The screen says from which date it covers. Duplicates across slices are
  removed.
- **Work split is computed in code, not by the model.** Weighted round robin
  by days active plus the square root of messages in the period. It is fair,
  repeatable and explainable, and works with no model installed. The model
  only words the announcement.
- **Language.** Instructions are in English (small models follow English best);
  the answer language is detected from the question (Devanagari, Hinglish or
  English) or, for replies, from recent messages.
- **The model is loaded while Assist is open** and closed on leaving it,
  opening a source, closing the chat or the background time-out. Generation
  is stopped before the engine is closed.
- **Copies are marked sensitive** (`android.content.extra.IS_SENSITIVE`), so
  Android 13+ hides them from clipboard previews.

## Alternatives rejected

- Let the model split the work: poor at counting and balance, not repeatable.
- One prompt with the whole chat: does not fit, and would take minutes.
- A chat-style memory across questions: each prompt is self-contained, so an
  answer depends only on what the person can see as its sources.

## Consequences

- Answers can be wrong; the screen says so and always shows sources.
- Long periods give partial decision timelines (stated on screen).
- Timetable and split depend on the person's typed request and task list.
