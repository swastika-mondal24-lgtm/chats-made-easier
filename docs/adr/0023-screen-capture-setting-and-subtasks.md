# ADR 0023: A setting to allow screen capture, and subtasks from one task

Status: Accepted (Phase 2, step 13e)

## Context

Swastika asked for two things:
- "Change the settings of the app so I can screen record the app with my
  phone."
- "For Share work, make it like the user types a task. You, an LLM, divide it
  into subtasks and assign subtasks to everyone based on activity or a
  criterion by the user."

## Decision

### Screen capture

- Swastika asked for screenshots and screen recording to be **on by default**
  (she records the app). So FLAG_SECURE (ADR 0008) is lifted unless the
  person turns the switch off. `MainActivity` still sets it before the first
  frame and then applies the saved choice, so the window starts secure.
- A home-screen switch, **Allow screenshots and screen recording**, turns it
  off (protection back on at once) and on again.
  Turning it on needs a confirmation that says everything on screen,
  including names and original messages, can then be captured.
- The choice is one boolean in private preferences and contains no chat data.
- The switch applies at once and stays until it is turned off.

The alternative was to remove FLAG_SECURE in debug builds only. Swastika
records the installed app, and a per-person, visible, reversible choice is
more honest than a build flag.

### Subtasks

The person types one task and, optionally, a rule ("design work to Meena,
Ravi is away") and a criterion: by activity, by who talked about it, or
evenly.

1. The model reads the task, what the chat says about it (keyword retrieval,
   about 3,000 characters) and the members' activity. It writes 3 to 8
   subtasks.
2. With a rule, the model also names who does each subtask, chosen only from
   the members who can take tasks. Code drops any name outside that set.
3. Every subtask without a valid name is shared out in code (`WorkShare.split`)
   by the chosen criterion:
   - Activity: unchanged.
   - Experience: topic fit weighted 5 times more.
   - Evenly: round robin.
4. The person can edit the list, share it again or move tasks, as before.
   Moving keeps what the rule decided.

The model only words the subtasks and applies the person's rule. Fairness and
balance stay in code (ADR 0019).

## Consequences

- Screen capture is on by default, so by default the screen-capture defence
  (T6, T27) is off until the person turns the switch off. This is a deliberate
  trade of privacy for demo convenience; THREAT_MODEL T38 records this.
- Subtasks need the model. Typed task lists still work without one.
