# 0008. Separate raw and masked message types, enforced by the compiler

- Status: Accepted
- Date: 2026-12-10

## Context

The most important privacy rule in the app is that raw chat text never
reaches storage, logs or any AI model. Rules that rely on every developer
remembering a check eventually fail. The data model is the cheapest place to
make the mistake impossible rather than merely discouraged.

## Options considered

1. **One `Message` class with an `isMasked` flag.** Simple, but every consumer
   must check the flag at runtime; forgetting once leaks a chat.
2. **A sealed `Message` parent with `Raw` and `Masked` subclasses.** Clear
   naming, but any function that accepts `Message` accepts raw messages too.
3. **Two unrelated classes, `RawMessage` and `MaskedMessage`.** Code that
   stores or sends text takes `MaskedMessage`; passing a `RawMessage` does not
   compile.

## Decision

Option 3, plus three supporting rules:

- `RawMessage.toString()` and `MaskedMessage.toString()` are overridden so
  text and sender names never appear in logs or crash messages. Kotlin data
  classes print every field by default.
- Identifiers (`ChatId`, `MessageId`, `Alias`, `Fingerprint`) are value classes:
  distinct types at compile time, plain strings at runtime.
- Constructors validate their invariants with `require`, so malformed data
  fails where it is created, not three modules later.

Message times use `java.time.LocalDateTime` (wall-clock time as written in the
export, no invented timezone). It is part of Android since API 26, so no
library is added. kotlinx-datetime was considered and deferred: it would only
pay off with Kotlin Multiplatform, which is not planned.

The alias-to-name map is deliberately not in `:core:model`; it belongs to
`:core:privacy`, so the model module never holds names next to aliases.

## Consequences

- The privacy module is the only code that turns a `RawMessage` into a
  `MaskedMessage`, which makes it the single place to review.
- Converting between the two types is explicit and slightly verbose. That
  friction is intended.
- Overridden `toString` methods make debugging slightly harder; tests compare
  fields directly instead of printed output.
