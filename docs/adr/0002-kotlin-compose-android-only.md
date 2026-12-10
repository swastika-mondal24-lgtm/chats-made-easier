# 0002. Build a native Android app with Kotlin and Jetpack Compose

- Status: Accepted
- Date: 2026-12-10

## Context

The original plan used React Native and Expo to target Android and iOS. The
product is now Android only. The hardest parts of the app are native: running
an LLM through C++ libraries, hardware-backed key storage (Android Keystore),
encrypted databases, and streaming large files from share intents.

## Options considered

1. **React Native + Expo.** One codebase for two platforms, and an existing
   JavaScript privacy layer with 88 tests. But every native capability goes
   through a bridge or a community library (for example `llama.rn`), and the
   iOS benefit no longer applies.
2. **Flutter (Dart).** Cross-platform with good UI performance. Native work
   goes through plugins or platform channels; Dart is a new language with no
   payoff on an Android-only product.
3. **Kotlin + Jetpack Compose.** Google's default for new Android apps.
   Direct access to Keystore, BiometricPrompt, SQLCipher, JNI (Java Native
   Interface, how Kotlin calls C++), LiteRT-LM and ML Kit GenAI. One toolchain
   (Android Studio) for UI, logic and native debugging.

## Decision

Kotlin + Jetpack Compose, Android only. Approved by the project owner on
10 Dec 2026.

## Consequences

- The JavaScript privacy layer is ported to Kotlin. Its test cases are the
  valuable part and are reused as the specification.
- iOS later would mean Compose Multiplatform (sharing Kotlin logic) or a
  separate app. The pure-Kotlin core modules (no Android dependencies) keep
  that door open.
- The owner learns Kotlin as the project goes; the developer guide explains
  new concepts as they appear.
