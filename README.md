# Chats Made Easier

An Android app that reads an exported WhatsApp chat **on your phone** and turns
it into summaries, search, stats and catch-ups. Names and contact details are
replaced with tags such as `PERSON_1` before any AI model reads the text.
By default nothing leaves the phone. Sending tagged text to Claude for harder
questions is an opt-in feature planned for a later release.

> Status: **Phase 0, foundations.** The app builds and shows a placeholder
> screen. No chat features yet.

This app is not affiliated with WhatsApp or Meta. It works only with chats
that you export yourself.

## Documents

| Document | What it covers |
| --- | --- |
| [DEVELOPERS_GUIDE.md](DEVELOPERS_GUIDE.md) | How the project is organised, how to work on it, Kotlin and Android concepts as they appear |
| [docs/PRIVACY_DESIGN.md](docs/PRIVACY_DESIGN.md) | What data exists, where it lives, how it is protected and deleted |
| [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md) | What can go wrong, and the defence for each threat |
| [docs/adr/](docs/adr/) | Architecture Decision Records: each major decision, its alternatives and its reasons |
| [docs/phase-0.md](docs/phase-0.md) | Phase 0 scope and acceptance criteria |

## Ground rules for contributors

- **Never commit a real chat**, not even an edited one. Test data is synthetic
  only; see [testing/fixtures/README.md](testing/fixtures/README.md).
- Install the local privacy check once after cloning:
  `sh tools/privacy_guard/install_hook.sh`
- Every change goes through a pull request. The `privacy-guard` check must pass.

## Building

Requirements: the latest stable Android Studio (it bundles the JDK and Android SDK).

```sh
./gradlew build          # compile, unit tests, Android Lint, ktlint
./gradlew installDebug   # install on a connected phone with USB debugging on
```

Full setup, including the Galaxy S24+ reference device, is in
[DEVELOPERS_GUIDE.md](DEVELOPERS_GUIDE.md#6-building-and-running-the-app).
