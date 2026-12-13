# 0020. Better Assist answers, and Mood (emotion and sentiment) without retraining

- Status: Accepted
- Date: 2026-12-13

## Context

On the Galaxy S24+ the owner found Assist's answers "very poor", and asked
how the Gemma model could analyse emotion and sentiment in chats. Reading the
step 13 code against the LiteRT-LM 0.19.1 sources showed five causes, most
likely first:

1. **No sampling settings.** Every conversation used the model's defaults
   (about temperature 1.0): random word choice, fine for chat, bad for facts.
2. **Weak message search.** Exact keywords only: "acha" did not find
   "accha", a question in Hindi script did not find the same words in English
   letters, "kal" did not find "tomorrow", and common words weighed as much
   as rare ones. A small model answers only as well as the messages it gets.
3. **Long, rule-heavy prompts with no example.** Small models copy an example
   far better than they follow a description.
4. **No length cap and no loop guard.** A model that starts repeating itself
   ran on for minutes.
5. **Lost words.** The library streams through a 64-piece buffer and drops
   pieces when it is full.

## Decision

- **Sampling per task** (`Sampling`, mapped to LiteRT-LM's `SamplerConfig`
  and `maxOutputToken`): answers temperature 0.2 and 400 tokens; line lists
  (decisions, timetable, mood labels) 0.1 and 700; reply drafts and
  announcements 0.7 and 300. The engine window is set to 4,096 tokens.
- **Loops are stopped twice:** the library's no-repeat-ngram setting bans any
  16-token run from appearing twice, and the app stops the model as soon as
  the streamed text's last 60 characters have appeared 3 times
  (`Read.looping`).
- **Every streamed piece is kept** with an unlimited buffer on the library's
  flow (Kotlin flow "operator fusion" resizes the library's own channel).
- **Search that fits Indian group chats** (`Words`, `ContextPicker`):
  - a spelling "skeleton" (first letter plus consonants, Devanagari
    transliterated) so Hinglish spellings and Hindi script match each other;
  - English endings removed (meeting, meetings, meet);
  - 20 small bilingual synonym groups (kal and tomorrow, paise and money);
  - rare words count more (inverse document frequency, as in TF-IDF);
  - a member's tag finds what they wrote as well as what others said about them;
  - "when", "how much" and "link" questions favour messages with a date, an
    amount or a link.
- **Prompts** (`Prompts`): the task and the question first, the chat, short
  rules, then the question again just before "Answer:"; one worked example
  per list format; the answer language stated with an example sentence. The
  chat is shown with the date once per day, which saves about a fifth of the
  prompt.
- **Output is tidied** (`Read.clean`): thinking blocks, markdown symbols, a
  leading "Answer:" and repeated lines are removed. Duplicate decisions are
  merged only when they name the same people and numbers and share most
  words, so "meet at 5" and "meet at 6" both stay.
- **Mood**, a sixth Assist tab, in two layers:
  1. A word and emoji list (`MoodWords`, English, Hinglish and Hindi, with
     negation such as "not happy" and "tension nahi", and intensifiers such as
     "bahut") labels every message at once, with no model.
  2. With a model, the newest messages worth a closer look (at most 150:
     longer ones and ones the list found emotional) are labelled again in
     batches of 30, as `[n] | feeling | strength` lines, from 8 fixed
     feelings: happy, grateful, excited, neutral, confused, worried, sad,
     angry. The model's label wins where it gave one.
  Code adds the labels up: the overall mix, each feeling's count, each day,
  each member, and the strongest messages either way, each opening the chat
  at the message. Mood works without a model (word list only).

## Alternatives rejected

- **Fine-tuning Gemma for emotions (LoRA).** Needs a labelled Hinglish
  dataset, training off the phone, conversion to a LiteRT-LM file and a
  second pinned download. Prompting with a fixed label set and an example
  gets most of the benefit now. Kept as a later step once an on-phone
  evaluation set shows where prompting falls short.
- **A separate sentiment model** (a small BERT-style classifier): another
  download and runtime, usually English-only, weak on Hinglish.
- **Embeddings for search:** see ADR 0019; still a later upgrade.
- **Letting the model count or summarise moods:** small models miscount.
  The model only labels single messages; code does the arithmetic.
- **A repetition penalty instead of no-repeat-ngram:** it also pushes the
  model away from words it must repeat (tags, numbers, list formats).

## Consequences

- Answers should be steadier and better grounded; they can still be wrong,
  and the screen still shows sources.
- Mood is an inference about people's feelings, so it is treated as
  sensitive: memory only, never saved, shown with a plain disclaimer
  (PRIVACY_DESIGN, THREAT_MODEL T33).
- Mood with the model takes up to 5 model calls (about a minute on the S24+).
- The word list and synonym groups need upkeep; both are small and tested.
