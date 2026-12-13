# ADR 0022: People questions from counted evidence, timetable dates in code, smarter work sharing

Status: Accepted (Phase 2, step 13d)

## Context

After step 13c, Swastika tested the app on the Galaxy S24+ and asked:

> "I want to ask things like, who is most responsible, who is taking the lead on
> merchandise, who is rude. These kind of answers are still not good. The app is
> just taking keywords and searching and quoting chats. Also improve the
> functionality and features of timetable and share work."

The cause: "Ask" retrieves messages by keyword ([ContextPicker]). A question
about people has no keyword. "Responsible" never appears in the messages that
show it ("main kar dungi", "bhej diya", "kab tak?"), so retrieval found the
wrong messages and the 2-4B model could only quote them. Judging a person also
needs the whole chat, not a 6,000-character slice.

The timetable asked the model for dates. Small models get weekday arithmetic
wrong ("kal" in a Thursday message is Friday), and the rows had no link back to
the chat. Work sharing used activity only, so a task someone had already
claimed in the chat could go to someone else.

## Decision

### 1. Questions about people (`People`, `Cues`)

1. Code reads the question: a trait (responsible, leading, rude, helpful,
   funny, active, or involved in a topic), most or least, a topic
   ("merchandise"), and any members it compares ("PERSON_2 or PERSON_3"). A
   trait word is needed, so "who is coming tomorrow?" stays an ordinary
   question.
2. Code reads every message in the period for cues, in English and Hinglish.
   The cues are promises, work done, "sorry, could not", reminders, plans
   proposed, jobs given to others, answers to others' questions, files and
   links shared, thanks and laughs received, insults, brush-offs, capitals and
   angry words. Each count is exact. With a topic, only the conversation
   around it counts: each topic message and the 2 messages after it.
3. Each trait weighs the cues. For example, leading weighs jobs given at 3 and
   plans, follow-ups and starting the topic at 2. People are ranked, and each
   person's 3 strongest messages are kept as evidence.
4. If a model is loaded, it reads only the counts and about 12 evidence
   messages. It writes the judgement, with reasons and message numbers.

The screen always shows the ranking, the counts and the evidence messages,
which open in the chat. This part works without a model.

### 2. Timetable (`Dates`, `Schedule`)

- Code finds every date and time in the chat: today, tomorrow, kal, parso,
  weekdays in English and Hindi, "15 March", "15/3", "5 pm", "5 baje",
  "saade 5". Each is turned into a calendar date, counted from the day the
  message was sent.
- With a topic ("exam timetable"), only plans about it are used.
- If a model is loaded, it gets the worked-out dates as "[n] = Mon 23 Mar 2026
  10:00" and writes rows that cite [n].
- Code then checks every row: it gives the row a real date, sorts by date and
  time, and marks rows that are past or that clash (same day, less than an
  hour apart). It also links each row to its message.
- With no model, or no usable row, the rows come straight from the chat's
  dates.
- "Add to calendar" opens the phone's calendar app with the event filled in.
  The event is added only when the person saves it there. No calendar
  permission is needed.

### 3. Work sharing (`WorkShare`)

- **Find tasks in chat** adds to-dos from the chat to the list, for example
  "kaun karega", "need to" and "karna hai". The person edits the list before
  sharing it.
- **Claimed:** if someone promised in the chat to do a task, the task goes to
  them. The newest promise wins.
- **Topic fit:** otherwise, talking about a task's subject raises a member's
  weight in the existing weighted round robin, with a dampened logarithm so
  that it does not overload them.
- Every task shows why it went where it did: claimed, talked about it, by
  activity, or moved by you.
- The person can move any task to another member.

## Alternatives considered

- **Send the whole chat to the model and ask it to judge.** This does not fit.
  A 4,096-token window holds about 150 messages, and a 2B model cannot count
  patterns across them.
- **Many model calls, one summary per member.** This means minutes of waiting
  on the phone, and the summaries still miss cues. Counting in code is exact
  and instant. The model is used only where it is good: reading a few messages
  and explaining them.
- **A sentiment or toxicity model for "rude".** That would be another download,
  and it would be weak on Hinglish. The Mood word list and an insult list
  cover the clear cases, and the evidence is shown for the rest.
- **Calendar permission to write events directly.** That needs a sensitive
  permission. The insert intent needs none, and the person stays in control.

## Consequences

- Answers about people can be checked, because they show the messages behind
  them, and they work with no model.
- Cues are words, not understanding. They miss sarcasm, inside jokes and work
  done outside the chat, and a quiet member may simply work offline. The
  screen says so under every people answer.
- The timetable's dates are deterministic and testable. An ambiguous "kal" is
  read as tomorrow, and a time from 1 to 7 with no am or pm is read as
  afternoon or evening.
- The cue lists live in one file (`Cues.kt`), so they can be extended as real
  chats show gaps.
