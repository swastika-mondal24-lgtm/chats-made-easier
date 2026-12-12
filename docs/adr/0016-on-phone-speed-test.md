# 0016. Measure speed on the phone with a debug-only speed test

- Status: Accepted
- Date: 2026-12-12

## Context

Every 50,000-message number so far came from a desktop JVM (import about
3.4 s). The Galaxy S24+ is the reference device (not the minimum). We need real
numbers for import, privacy check, encrypted save, opening a saved chat,
appending a newer export and deleting, before building analysis on top.

## Options considered

1. **Jetpack Macrobenchmark** (separate module, `androidx.benchmark`). Most
   precise (it can lock clocks and drives the real UI), but it adds a module
   and a library, and every run needs a computer with adb connected over USB.
2. **In-app speed test in the debug build only (chosen by Swastika).** A
   screen with its own launcher icon in debug APKs runs the real code on a
   synthetic chat and shows the median of 3 runs, with a Copy button.
3. **Time real imports in the release app.** Measures real chats, but mixes
   private data with telemetry-like logging. Rejected.

## Decision

- Code in `app/src/debug` (never compiled into release). CI checks the
  release APK's manifest and code for any trace of it.
- Synthetic chats only ([SyntheticChat]), generated on the phone.
- A **separate store** (`SavedChatStorage.forSpeedTest`): its own folder
  (`speed-test`) and its own Keystore alias namespace (`cme.speedtest.kek.v1.`).
  A reset deletes every key in its own namespace, so sharing the namespace
  would have wiped the person's saved chats. The function is marked
  `@SpeedTestOnly` (Kotlin opt-in, compile error without `@OptIn`).
- The phone run uses the app's hardware-key policy; only the CI emulator smoke
  test allows software keys.
- Targets on the S24+ at 50,000 messages: import and privacy check 10 s or
  less, save 5 s or less, first page of a saved chat 300 ms or less, peak Java
  heap 256 MB or less. A miss is fixed in a follow-up step, not by changing
  the target. Results are recorded in `docs/benchmarks/s24plus.md`.

## Consequences

- One tap on the phone gives repeatable numbers; no USB setup.
- Less precise than Macrobenchmark (no clock locking, thermal state varies);
  the report includes thermal status and power-saver state for context.
- Screen smoothness (dropped frames) is not measured; that needs JankStats or
  Macrobenchmark, deferred until the analysis screens exist.
- The debug APK has a second, exported launcher activity. It reads nothing
  from its intent and touches only synthetic data in its own store.
