# 0001. Record architecture decisions as ADRs

- Status: Accepted
- Date: 2026-12-10

## Context

The project owner is new to Kotlin and Android and must be able to explain
every major component. Decisions made in chat or in pull request threads are
hard to find later, and the reasons behind them get lost.

## Options considered

1. **Decisions only in PR descriptions.** Zero overhead, but scattered and hard to search.
2. **One long design document.** Readable, but edits overwrite the history of why things changed.
3. **ADRs: one short file per decision, never rewritten.** Small overhead per decision; the history stays intact.

## Decision

Use ADRs in `docs/adr/` for decisions that are expensive to reverse or that
someone will later ask "why?" about: language, frameworks, storage, security
boundaries, dependencies. Small implementation choices stay in code comments
and PR descriptions.

## Consequences

Each significant PR links the ADR it relies on or adds. A changed decision
gets a new ADR that marks the old one as superseded.
