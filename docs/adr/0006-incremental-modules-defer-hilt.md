# 0006. Add Gradle modules when their step arrives; defer Hilt

- Status: Accepted
- Date: 2026-12-10

## Context

The design lists about 16 Gradle modules and Hilt for dependency injection.
Creating all of them on day one gives a beginner many empty folders and build
files to understand with no code to motivate them.

## Options considered

1. **Full module skeleton and Hilt in Phase 0.** Structure visible early; lots
   of empty ceremony.
2. **Single module, split later.** Simplest start; splitting later is painful
   and the privacy boundary is not enforced by the build.
3. **Two modules now (`:app`, `:core:model`), each further module added by the
   step that first needs it; Hilt added at the first real dependency to inject.**

## Decision

Option 3.

## Consequences

- Every new module arrives with code, tests and an explanation of why it is separate.
- Pure-Kotlin modules (parser, privacy) are plain JVM libraries, so their tests
  run on a laptop in seconds without an emulator.
- Hilt is expected around the data-layer step (Phase 1), with its own explanation.
