# Developer's guide

This guide grows with the project. Each pull request that adds a module, a
concept or a decision adds a section here. The goal is that you can explain
and debug every major part of the app without the AI that helped write it.

Last updated: Phase 1, step 3 (core data types).

## 1. What the app does, in one paragraph

You export a chat from WhatsApp and share it to the app. The app reads the
file on the phone, splits it into messages, replaces names and contact details
with tags (`PERSON_1`, `PHONE_1`), checks the result a second time, and stores
only the masked text in an encrypted database. Stats and search are plain
code. Summaries and answers come from an AI model running on the phone, which
also sees only masked text. Real names are put back only on screen.

## 2. Architecture at a glance

```
Share sheet / file picker
        |
  Import session  (validate file, stream transcript, cancel, clean up)
        |
  Parser           (detect format, state machine, classify system lines)
        |
  PrivacyShield    (stable aliases, mask everything)
        |
  Residual scan    (independent second check)
        |
  Review screen    (quality report, date range, save or forget)
        |
  Encrypted DB     (masked text + tag map)  ---> stats, search
        |
  LLM engine       (on-device first; Claude opt-in later, via proxy)
        |
  Restorer         (aliases back to names, on screen only)
```

Full design: [docs/PRIVACY_DESIGN.md](docs/PRIVACY_DESIGN.md),
[docs/THREAT_MODEL.md](docs/THREAT_MODEL.md), and the decisions in
[docs/adr/](docs/adr/).

## 3. Repository map

| Path | What it is |
| --- | --- |
| `README.md` | Front page of the repository |
| `DEVELOPERS_GUIDE.md` | This file |
| `.gitignore` | Files git must never track: build output, secrets, private data |
| `.gitattributes` | Line-ending rules; keeps test fixtures byte-exact |
| `.github/pull_request_template.md` | The checklist every PR fills in |
| `.github/workflows/privacy-guard.yml` | CI job that runs the privacy guard on every PR |
| `tools/privacy_guard/guard.py` | The privacy guard script |
| `tools/privacy_guard/test_guard.py` | Its unit tests |
| `tools/privacy_guard/allowlist.txt` | Reviewed synthetic values the guard may accept |
| `tools/privacy_guard/install_hook.sh` | Installs the guard as a local pre-commit hook |
| `testing/fixtures/` | Synthetic test chats only (rules in its README) |
| `docs/PRIVACY_DESIGN.md` | Data inventory, encryption, deletion, logging |
| `docs/THREAT_MODEL.md` | Threats and defences |
| `docs/adr/` | Architecture Decision Records |
| `docs/phase-0.md` | Phase 0 acceptance criteria |
| `settings.gradle.kts` | Lists the modules and where libraries are downloaded from |
| `build.gradle.kts` | Root build file: plugin versions, ktlint tasks |
| `gradle/libs.versions.toml` | Version catalog: every dependency version, pinned |
| `gradle/wrapper/`, `gradlew`, `gradlew.bat` | Gradle wrapper: downloads the exact Gradle version, checksum-verified |
| `gradle.properties` | Build settings (memory, AndroidX) |
| `.editorconfig` | Code style read by ktlint and Android Studio |
| `app/` | The Android application module |
| `app/src/main/AndroidManifest.xml` | App identity, entry point, no permissions, backups off |
| `app/src/main/kotlin/.../MainActivity.kt` | Entry point; hands drawing to Compose |
| `app/src/main/kotlin/.../ui/theme/Theme.kt` | Material 3 colours (dynamic colour on Android 12+) |
| `app/src/main/res/` | Resources: strings, icon, backup rules |
| `core/model/` | Pure Kotlin module: the data types every other module passes around (section 8) |
| `core/parser/` | Pure Kotlin module: reads a WhatsApp export into `RawMessage`s (section 9) |
| `core/privacy/` | Pure Kotlin module: masks `RawMessage`s into `MaskedMessage`s (section 10) |
| `core/privacy-verify/` | Pure Kotlin module: the residual scanner that checks masked text (section 11) |
| `core/ingestion/` | Pure Kotlin module: imports a shared export end to end (section 12) |
| `core/storage/` | Android library: the encrypted database for saved chats (section 13) and the conversation store (section 14) |
| `tools/ci/check_16kb.py` | CI check that 64-bit native libraries are aligned for 16 KB memory pages |
| `.github/workflows/android.yml` | CI: build, tests, lint, ktlint, permission check |
| `.github/dependabot.yml` | Weekly update PRs for pinned versions |
| `tools/ci/check_permissions.sh` | Fails CI if the APK requests a permission |

## 4. How we work

1. Every change is a branch and a pull request (PR). `main` is protected: no
   direct pushes, no force pushes, and the `privacy-guard` check must pass.
2. Each PR description follows the template: what it does, each new file's
   job, how to test it, and explicit flags for security, performance and
   technical debt.
3. Decisions that are expensive to reverse get an ADR (`docs/adr/`).
4. The owner reviews and merges. Nothing proceeds to the next step without that.

### Git words you will see

| Term | Meaning | Analogy |
| --- | --- | --- |
| Branch | A separate line of commits | A copy of a folder you can edit safely, then merge back |
| Pull request | A proposal to merge a branch into `main`, with review and checks | A code review ticket with automated tests attached |
| CI (continuous integration) | Scripts GitHub runs on every PR | Like running `pytest` automatically on a server for every change |
| Workflow | A CI definition file in `.github/workflows/` (YAML) | A Makefile target that GitHub runs for you |
| Required check | A CI job that must pass before merge is allowed | A failing unit test blocking a release |

## 5. The privacy guard

### Why it exists

The repository is public and git history is permanent. GitHub's secret
scanning recognises known API key formats but not this app's private data:
chat exports, Indian phone numbers, Aadhaar, PAN, UPI IDs, databases or tag
maps. The guard covers that gap (ADR 0005).

### How it works

`guard.py` has three modes:

| Mode | When it runs | What it scans |
| --- | --- | --- |
| `tree` | CI, on every PR and push to `main` | Every file git tracks |
| `history BASE HEAD` | CI, on every PR | Every line added by every commit in the PR, so a secret added and later deleted is still caught |
| `staged` | Your pre-commit hook | Files you are about to commit |

Each file goes through two kinds of rules:

- **Path rules** (`check_path`): forbidden types such as `.db`, `.jks` or
  `.gguf`; names like `WhatsApp Chat with …`; serialised tag maps; ZIPs outside
  fixtures; fixtures not named `synthetic_*`; files over 5 MB.
- **Content rules** (`scan_line`, `check_content`): API keys and private keys,
  credential assignments, emails outside reserved domains, Indian and
  international phone numbers, Aadhaar (only if the Verhoeff checksum passes),
  card numbers (only if the Luhn checksum passes), PAN, UPI IDs, and five or
  more WhatsApp-style lines in one file outside the fixtures folder.

Checksums cut false positives: a random 12-digit number passes the Aadhaar
checksum only 1 time in 10, the same for cards with Luhn.

Findings print the rule and a masked value such as `98******67`, never the
full value, because CI logs on a public repository are public.

### Running it yourself

```sh
python3 -m unittest discover -s tools/privacy_guard -p "test_*.py" -v   # its tests
python3 tools/privacy_guard/guard.py tree                              # scan the repo
sh tools/privacy_guard/install_hook.sh                                 # once per clone
```

Expected output of a clean scan: `privacy guard: clean`, exit code 0.

### When it flags something

1. If the value is real: remove it, and if it was already committed in this
   PR, rewrite the branch's history before merging (ask for help; never merge
   it, because `main` is public).
2. If the value is synthetic and intended: add it to
   `tools/privacy_guard/allowlist.txt` with a comment saying where it is used.
3. If the rule itself is wrong: fix the rule and add a test in
   `test_guard.py` that shows the case.

### Python notes on the code

- `@dataclass(frozen=True)` makes `Finding` an immutable record. Kotlin's
  `data class` with `val` properties is the same idea; you will see it in PR 2.
- Patterns are built from pieces (`"-----" + "BEGIN"`) so the guard does not
  flag its own source code. The tests do the same with their fake secrets.
- `git ls-files -z` and `split(b"\0")` handle file names with spaces safely.

### Known limits (technical debt)

- Pattern-based: unusual formats can be missed, and some numbers can be false
  positives. Both are handled by tests and the allowlist.
- It cannot tell a real chat from a synthetic one; it catches accidents. The
  PR checklist and review still matter.
- `history` mode trusts the PR's base commit. A force-pushed `main` would
  bypass it, which branch protection prevents.

## 6. Building and running the app

### One-time setup

1. Install the latest stable **Android Studio**. It bundles a JDK (Java runtime),
   the Android SDK and an emulator.
2. Open the cloned folder in Android Studio (File, Open). It reads
   `settings.gradle.kts`, downloads Gradle 9.6.1 through the wrapper, checks its
   SHA-256, and downloads the pinned libraries. The first sync takes a few minutes.
3. On the Galaxy S24+: Settings, About phone, Software information, tap
   **Build number** seven times to unlock Developer options. Then Settings,
   Developer options, turn on **USB debugging**. Connect by USB and accept the
   "Allow USB debugging?" prompt on the phone.
4. `sh tools/privacy_guard/install_hook.sh` if you have not already.

### Everyday commands

Run these from the repository root (Android Studio's Terminal tab works).

| Command | What it does | Python / C++ analogy |
| --- | --- | --- |
| `./gradlew assembleDebug` | Builds a debug APK in `app/build/outputs/apk/debug/` | `make` |
| `./gradlew installDebug` | Builds and installs it on the connected phone | `make install` |
| `./gradlew test` | Runs unit tests on your computer | `pytest` |
| `./gradlew lint` | Android Lint: Android-specific bug and security checks | `pylint` with Android rules |
| `./gradlew ktlintCheck` | Code-style check | `black --check` |
| `./gradlew ktlintFormat` | Fixes style issues it can | `black .` |
| `./gradlew build` | Everything above, as CI runs it | `make all && make test` |

In Android Studio, the green Run button does `installDebug` and starts the app.

**Expected result on the phone:** an app called "Chats Made Easier" with a
speech-bubble icon. Opening it shows the title and "Phase 0 build. Nothing to
analyse yet." The colours follow your wallpaper (dynamic colour).

### Checking the no-permissions rule yourself

Android Studio: open `app/src/main/AndroidManifest.xml`, then the
**Merged Manifest** tab at the bottom. It combines your manifest with those of
every library. You should see exactly one permission,
`…DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, added by AndroidX Core. It is
private to this app (signature level) and grants no access to anything; CI
allows only that one. On the phone: long-press the app icon, App info,
Permissions should show "No permissions requested".

## 7. Kotlin, Gradle and Android concepts

Concepts are added here the first time they appear in the code.

### Gradle, modules and the version catalog (PR 2)

- **Gradle** is the build tool. Think of it as CMake plus pip: it resolves
  dependencies, compiles Kotlin, packages the APK and runs tests. Its scripts
  are written in Kotlin (`*.gradle.kts`).
- **The wrapper** (`gradlew`) is a tiny script plus `gradle-wrapper.jar` that
  downloads the exact Gradle version named in `gradle-wrapper.properties` and
  checks it against `distributionSha256Sum`. Everyone, including CI, builds with
  the same Gradle. CI also checks the jar itself against Gradle's published checksum.
- **Modules** (`:app`, `:core:model`) are like Python packages whose
  dependencies are declared explicitly. `:app` lists
  `implementation(project(":core:model"))`; `:core:model` cannot see `:app` at
  all. The build enforces the arrows, which is how we will keep raw chat data
  away from network code later.
- **Version catalog** (`gradle/libs.versions.toml`): a pinned
  `requirements.txt` for the whole project. `libs.androidx.activity.compose` in a
  build file refers to the entry `androidx-activity-compose` (dashes become dots).
- **BOM** (bill of materials): one version that pins a tested set of
  libraries, so the Compose libraries carry no version of their own.
- **Plugins**: `com.android.application` builds an Android app and, since AGP 9,
  also compiles Kotlin. `org.jetbrains.kotlin.plugin.compose` adds the Compose
  compiler. `org.jetbrains.kotlin.jvm` builds a plain Kotlin library.
- **`implementation` vs `debugImplementation` vs `testImplementation`**: like
  separate requirement files for runtime, debugging tools, and tests.

### Android basics (PR 2)

- **APK**: the installable package, like a `.zip` of compiled code and
  resources. A release APK is shrunk and obfuscated by **R8**.
- **Manifest**: the app's declaration to Android: its identity, its screens
  (activities), and its permissions. Android enforces it.
- **applicationId** vs **namespace**: the first is the app's permanent identity
  on the phone and on Play; the second is the Kotlin package for generated code.
  Ours are the same.
- **minSdk / targetSdk / compileSdk**: oldest Android that can install the app
  (29 = Android 10); the Android version whose behaviour rules we follow (37);
  the API we compile against (37).
- **Activity**: a window Android can start. We have one, `MainActivity`, and
  Compose draws everything inside it.
- **Resources** (`res/`): strings, icons and XML config, referenced from code
  as `R.string.app_name`. Keeping text in `strings.xml` makes translation possible later.

### Kotlin syntax seen in PR 2

| Kotlin | Meaning | Python / C++ equivalent |
| --- | --- | --- |
| `class MainActivity : ComponentActivity()` | Inherit from `ComponentActivity`, calling its constructor | `class MainActivity(ComponentActivity):` |
| `override fun onCreate(savedInstanceState: Bundle?)` | Override a parent method. `Bundle?` means "may be null" | `def on_create(self, state: Bundle \| None):` with `virtual`/`override` in C++ |
| `object ModelModule { const val NAME = "core-model" }` | A singleton with a compile-time constant | A module-level constant; a C++ `static constexpr` |
| `val` / `var` | Read-only / reassignable variable | `const auto` / `auto` in C++ |
| `fun HelloScreen(modifier: Modifier = Modifier)` | Function with a default argument | `def hello_screen(modifier=Modifier):` |
| `setContent { ... }` | A lambda passed as the last argument, written outside the parentheses | `set_content(lambda: ...)` |
| `Scaffold { innerPadding -> ... }` | Lambda with one named parameter | `lambda inner_padding: ...` |
| `when { cond -> a; else -> b }` | An expression version of if/elif/else | `a if cond else b`, or `switch` |
| `content: @Composable () -> Unit` | Parameter whose type is a function taking nothing and returning nothing (`Unit`) | `Callable[[], None]`; `std::function<void()>` |
| `"${x}"` | String template | f-string `f"{x}"` |

### Jetpack Compose (PR 2)

- A **@Composable** function describes UI for the current state; it returns
  nothing and "emits" UI elements. When state changes, Compose calls it again
  and updates only what changed. This is like React components, or a function
  that redraws a frame from data.
- **Modifier** chains (`Modifier.fillMaxSize().padding(24.dp)`) set size,
  spacing and behaviour, applied in order.
- **@Preview** renders a composable inside Android Studio without running the app.
- **Theme**: `MaterialTheme` supplies colours and typography to everything inside it.

### Known technical debt (PR 2)

- CI has no Gradle cache yet, so each run downloads dependencies (about 5 to 8
  minutes). A pinned cache action can be added if this slows reviews down.
- detekt (a second static-analysis tool) was left out for now. Its stable
  line (1.23) is built against Kotlin 2.0 and tends to fail when a project uses
  a newer Kotlin; detekt 2 is still an alpha. Android Lint plus ktlint cover
  Phase 0. Revisit when detekt 2 is stable.
- No instrumented (on-phone) tests yet; the first arrive with the import flow.

## 8. Module `:core:model` (Phase 1, step 3)

### Purpose

The shared vocabulary of the app: what a message, a conversation and an
import report are. Pure Kotlin, no Android, no dependencies beyond the Kotlin
standard library and `java.time`. Every other module depends on it; it
depends on nothing. Decision record: [ADR 0008](docs/adr/0008-separate-raw-and-masked-message-types.md).

### Files

All under `core/model/src/main/kotlin/io/github/swastikamondal24/chatsmadeeasier/core/model/`.

| File | Contents | Used by (later steps) |
| --- | --- | --- |
| `Ids.kt` | `ChatId`, `MessageId` (UUIDs), `Alias` (`PERSON_3`), `Fingerprint` (HMAC hex, v1.1) | Every module |
| `MessageKind.kt` | TEXT, MEDIA_OMITTED, DELETED and six system kinds, each with `requiresSender`, `countsAsContribution`, `hasAnalysableText` | Parser (sets it), stats and AI (read it) |
| `Statuses.kt` | `ParseStatus`, `PrivacyStatus` (+ `isEligibleForAi`), `TimestampPrecision`, `StorageMode` | Parser, privacy, storage |
| `RawMessage.kt` | Parser output with real names; memory only; redacted `toString` | Parser produces, privacy consumes |
| `MaskedMessage.kt` | The only form stored or given to models | Privacy produces; storage, search, AI consume |
| `ImportReport.kt` | Line and record counts, date range, format, date order and how it was decided | Parser produces; review screen shows |
| `Conversation.kt` | One imported chat for the home screen | Storage, chat list |

Tests are in the matching `src/test/...` folder: 34 tests across six files,
plus `TestData.kt`, which builds valid objects so each test changes only the
field it is about.

### How the pieces fit

```
Export text --(parser, step 4)--> RawMessage + ImportReport
RawMessage  --(privacy, steps 5-6)--> MaskedMessage   (only conversion point)
MaskedMessage --> database, search, stats, AI         (RawMessage cannot go here: compile error)
```

### Rules the types enforce (and the tests check)

- People's messages (TEXT, MEDIA_OMITTED, DELETED) must have a sender or alias;
  system events may not have one.
- `sequence` starts at 0; `sourceLines` start at 1 and are never empty.
- `parserVersion` starts at 1.
- Aliases match `^[A-Z]+_[1-9][0-9]{0,5}$`; IDs are canonical lower-case UUIDs.
- Import report: no negative counts, ambiguous records are a subset of
  recognised ones, records cannot exceed lines, and the date range has both
  ends in order or neither.
- Printing a `RawMessage` or `MaskedMessage` never shows text or names.

### Kotlin concepts introduced

| Kotlin | What it means | Python / C++ equivalent |
| --- | --- | --- |
| `data class Foo(val a: Int, val b: String)` | A class whose main job is holding data. Kotlin generates `equals`, `hashCode`, `toString` and `copy` | `@dataclass(frozen=True)`; a C++ struct with `operator==` |
| `val` in a constructor | Read-only property, set once | Frozen dataclass field; `const` member |
| `@JvmInline value class Alias(val value: String)` | A distinct type that is just a String at runtime | `typing.NewType("Alias", str)`; strong typedef |
| `init { require(cond) { "message" } }` | Code run on construction; `require` throws `IllegalArgumentException` if false | `__post_init__` with `if not cond: raise ValueError(...)` |
| `String?` | Nullable: may be `null`. Plain `String` can never be null, checked at compile time | `Optional[str]` but enforced; a nullable pointer |
| `sender.isNullOrBlank()` | Null-safe helper callable on a nullable value | `not sender or not sender.strip()` |
| `enum class Kind(val flag: Boolean) { A(true), B(false) }` | Enum whose constants carry properties | `Enum` with tuple values |
| `Kind.entries` | All constants of an enum, in order | `list(Kind)` |
| `IntRange`, `1..3` | Inclusive range of integers | `range(1, 4)` |
| `companion object { fun random() = ... }` | Members on the class itself, not on an instance | `@staticmethod` / `@classmethod`; C++ `static` |
| `val category: String get() = ...` | Computed property, recalculated on each read | `@property` |
| `override fun toString()` | Replaces the generated text form | `def __repr__(self)` |
| `internal` | Visible only inside this module | A leading underscore by convention, but enforced |
| `try { ... } catch (_: E) { false }` as an expression | `try` returns a value; `_` ignores the exception | `try: return x except E: return False` |

### How to test

```sh
./gradlew :core:model:test
```

Expected: `BUILD SUCCESSFUL`; the report at
`core/model/build/reports/tests/test/index.html` lists 34 passing tests.
These run on your computer in seconds, with no phone or emulator.

### Edge cases covered

Empty message text (allowed: the export can drop content), a blank sender
(rejected), `PERSON_0` and `PERSON_01` (rejected), upper-case or short-form
UUIDs (rejected), an empty transcript report (valid), a single-message chat
whose first and last times are equal (valid), and a message printed with
`toString` (no text or names).

### Flags

- **Security:** none new. The redacted `toString` and separate types reduce
  the risk of raw text reaching logs or models.
- **Performance:** value classes add no runtime cost. A 50,000-message chat as
  `MaskedMessage` objects is a few tens of MB in memory; the parser will stream
  and store in batches rather than hold everything at once.
- **Technical debt:** `Fingerprint` and `MaskedMessage.fingerprint` are unused
  until v1.1 incremental imports. `MessageKind` coverage of WhatsApp's system
  lines is defined by the parser fixtures in step 4.

## 9. Module `:core:parser` (Phase 1, step 4)

### Purpose

Turns the text of a WhatsApp export into `RawMessage` objects plus an
`ImportReport`. Pure Kotlin, no Android, depends only on `:core:model`.
Nothing here masks or stores anything: that is steps 5 to 8. Decision record:
[ADR 0009](docs/adr/0009-two-pass-streaming-parser.md).

### Files

All under `core/parser/src/main/kotlin/io/github/swastikamondal24/chatsmadeeasier/core/parser/`.

| File | Responsibility |
| --- | --- |
| `WhatsAppParser.kt` | The only entry point. Runs pass 1 and pass 2, builds the `ImportReport`, reports progress and checks for cancellation every 1,000 lines |
| `ParseOutcome.kt` | Public result types: `Success`, `NeedsDateOrder` (with both readings), `Unsupported` (empty, not an export, year-first, conflicting), plus the `MessageSink` and `ProgressListener` callbacks |
| `BoundedLineReader.kt` | Reads lines with any line ending, drops a leading BOM, and cuts lines over 64 KB so one huge line cannot exhaust memory |
| `HeaderGrammar.kt` | Regexes for Android (`23/04/26, 21:05 - `) and iOS (`[23/04/2026, 21:05:12] `) headers. Tolerates no-break spaces, the narrow no-break space before AM/PM, direction marks, and Hindi AM/PM words. Reads shape only |
| `TimestampParser.kt` | Turns header numbers into a `LocalDateTime` or null (31/02, 13 PM, 24:00). Handles 12 AM = midnight and 12 PM = noon. No time zone |
| `FormatDetector.kt` | Pass 1. Picks the majority header style, the clock (12h if most headers have AM/PM), and the date order for the whole file from lines like "23/04" that can only be read one way |
| `SenderDirectory.kt` | Counts every possible sender name in pass 1 so "Dr: Rao: hello" splits as sender "Dr: Rao" when that name recurs |
| `MessageClassifier.kt` | A table of English WhatsApp phrases: media omitted, deleted, missed calls, and group notices (joined, left, subject changed, ...). Also strips `<This message was edited>` |
| `RecordAssembler.kt` | Pass 2. The state machine that groups lines into messages, handles tentative header-like lines and impossible dates, and counts everything for the report |

Fixtures are in `testing/fixtures/chats/`: 13 synthetic exports, 7 of them with
a hand-written `.expected.tsv` (one row per message: sequence, time,
precision, sender, kind, status, source lines, text with `\n` escaped).

### How the pieces fit

```
openText() --pass 1--> BoundedLineReader -> HeaderGrammar -> FormatDetector (+ SenderDirectory)
                                     decides: style, clock, date order (or asks / refuses)
openText() --pass 2--> BoundedLineReader -> HeaderGrammar -> TimestampParser
                                     -> MessageClassifier -> RecordAssembler -> MessageSink
                                                                    \-> ImportReport
```

How a header line is decided in pass 2:

1. Wrong style (for example an iOS line inside an Android export): plain text,
   part of the message before it.
2. Impossible date: counted as failed; the line is kept inside the previous
   message, which becomes AMBIGUOUS. Before the first message it is an orphan.
3. Has a sender: a message. The classifier picks TEXT, MEDIA_OMITTED, DELETED
   or CALL_EVENT, or a group notice on iOS (text starting with U+200E).
4. No sender and matches a known notice: a system record, sender null.
5. No sender and matches nothing: *tentative*. When the next certain record
   arrives, if the tentative time sits between its neighbours it becomes an
   UNKNOWN record marked AMBIGUOUS; if it is out of order it was typed text and
   is joined to the previous message, unchanged.

### Kotlin concepts introduced

| Kotlin | What it means | Python / C++ equivalent |
| --- | --- | --- |
| `sealed interface ParseOutcome` with `data class Success(...) : ParseOutcome` | A closed set of result types. `when (outcome)` must handle every one, or it does not compile | A `Union[Success, NeedsDateOrder, Unsupported]` that the type checker forces you to exhaust; `std::variant` + `std::visit` |
| `data object Conflicting` | A single-instance case of a sealed type, with a readable `toString` | A module-level sentinel; a singleton |
| `fun interface MessageSink { fun accept(m: RawMessage) }` | An interface with one method, so a lambda can be passed: `MessageSink { list.add(it) }` | A `Callable[[RawMessage], None]`; `std::function<void(RawMessage)>` |
| `object HeaderGrammar` | A singleton: one instance, created on first use | A module with functions; a class with only `static` members |
| `when { cond -> a; else -> b }` | `if/else if` chain that returns a value | `a if cond else b`, chained; `switch` that yields |
| `val x = expr ?: return foo` | "If `expr` is null, return `foo` from the function now" | `x = expr; if x is None: return foo` |
| `reader.use { ... }` | Closes the reader afterwards, even on an exception | `with open(...) as f:`; RAII |
| `private inline fun readLines(..., onLine: (Line, Int) -> Unit)` | The function body and lambda are pasted into the caller, so calling the lambda per line costs nothing | A C++ template taking a functor |
| `buildString { append(...) }` (tests) | Builds a String with a `StringBuilder` in scope | `"".join(parts)`; `std::ostringstream` |
| `generateSequence { reader.next() }` (tests) | A lazy sequence that stops at the first null | A generator with `iter(callable, None)` |
| `HashMap.getOrPut(key) { default }` | Get, or insert and return the default | `dict.setdefault(key, default)` |
| `"‎"` | A Unicode escape. Source files stay plain ASCII so invisible characters are visible in review | `"‎"` in Python |

### How to test

```sh
./gradlew :core:parser:test
```

Expected: `BUILD SUCCESSFUL`, 32 tests in five classes. The performance test
prints `Parsed 50,000 messages in N ms` (about 270 ms on my CI-like machine;
the budget is 2,000 ms). To run one class: `./gradlew :core:parser:test --tests '*GoldenFixturesTest'`.

| Test class | What it checks |
| --- | --- |
| `GoldenFixturesTest` | Each fixture against its hand-written `.expected.tsv`, plus report counts |
| `OutcomeTest` | Empty, not-an-export, year-first, conflicting dates, the date-order question and answer, cancellation, progress |
| `ComponentsTest` | Line endings and BOM, line truncation, header shapes, impossible times, classifier phrases, sender names with colons |
| `RoundTripTest` | 60 random chats (3 styles x 20 fixed seeds x 200 messages) rendered to text and parsed back unchanged |
| `RobustnessTest` | 500 random strings and 650 mutated fixtures never crash or break invariants; 200 KB lines and 1.5 MB messages are cut and marked PARTIAL; 50,000 messages under 2 s |

To debug a fixture by hand, add a test that calls
`ParserTestSupport.parseFixture("synthetic_x.txt")` and prints
`ParserTestSupport.toRow(it)` for each message.

### Edge cases covered

Midnight and noon in 12h clocks, the narrow no-break space before AM/PM,
two-digit years, `.` and `-` date separators, 29 February in leap and
non-leap years, CRLF and lone CR line endings, a byte-order mark, multi-line
messages whose lines contain ": " or look like headers, a group subject that
contains ": ", iOS notices after U+200E, media, deleted and edited messages,
Bengali and Hinglish text, lines before the first message, impossible dates,
and inputs that are empty, prose, year-first or contradictory.

### Flags

- **Security:** the parser handles untrusted text, so every unbounded input
  is capped: 64 KB per line and 1,000,000 characters per message, both marked
  PARTIAL. The regexes are anchored and have no nested quantifiers, so they
  run in linear time (no ReDoS). Fuzzing found one bug before merge: an
  impossible date before the first message was counted twice, which crashed
  the report check; fixed, with a regression test.
- **Privacy:** `RawMessage` holds real names and text in memory only and
  prints redacted. The parser logs nothing.
- **Performance:** two passes read the text twice but keep memory flat.
  About 270 ms for 50,000 messages on a desktop JVM; expect several times that
  on a phone. To be measured on the S24+ in step 7.
- **Technical debt:**
  - **Hindi system notices are not included.** I could not verify the exact
    strings a Hindi-locale phone writes, and guessed strings would misread real
    messages. Hindi chats still parse (dates, Hindi AM/PM words, senders, text);
    only Hindi notices such as "joined" come out as UNKNOWN + AMBIGUOUS. Fix:
    add rows to `MessageClassifier` from a synthetic copy of a real Hindi
    export's notices. This deviates from the approved design, which listed Hindi.
  - Year-first dates (`2026-04-23`) are refused with `YEAR_FIRST_DATES`.
  - A sender whose name contains ": " and who sent only one message is split
    at the first ": ".
  - The tentative-line rule is a heuristic; its records are marked AMBIGUOUS.

## 10. Module `:core:privacy` (Phase 1, step 5)

### Purpose

The only place a `RawMessage` becomes a `MaskedMessage`. It finds personal and
sensitive information, replaces it with stable aliases (`PERSON_1`, `PHONE_2`),
and keeps the alias-to-value **tag map** for on-screen restoration. Pure
Kotlin, depends only on `:core:model`, no third-party libraries. Decision record:
[ADR 0010](docs/adr/0010-hybrid-privacy-engine.md). What it guarantees and what
it does not: [PRIVACY_DESIGN](docs/PRIVACY_DESIGN.md#masking-phase-1-step-5).

Masking is **pseudonymisation**: it hides the identifiers it detects. It does
not make a chat anonymous, and it does not find names it has never been told.

### Files

All under `core/privacy/src/main/kotlin/io/github/swastikamondal24/chatsmadeeasier/core/privacy/`.

| File | Responsibility |
| --- | --- |
| `PrivacySession.kt` | Entry point, one per chat. `mask(rawMessage, parserVersion)` returns `MaskOutcome.Masked` or `MaskOutcome.Failed` (no text). `maskText(text)` for titles and tests. Holds the registry and the directory |
| `DetectionText.kt` | The original text plus a folded copy for detection (all Unicode digits to 0-9, invisible characters dropped, odd spaces and dashes normalised), with an offset map back to the original |
| `PiiType.kt` | The 26 categories, each with alias prefix, conflict rank and protection level (ESSENTIAL, DEFAULT_ON, DEFAULT_OFF) |
| `PiiDetector.kt` | The `PiiDetector` interface (the plug-in point for future detectors), plus `Rule` and `RuleDetector` for regex-based rules |
| `StructuredRules.kt` | Shape-based identifiers: API keys, URLs, email, UPI, phones, Aadhaar, cards, accounts, IFSC, PAN, passport, voter ID, licence, vehicle, GPS, address, handles |
| `ContextualRules.kt` | Keyword-dependent values: OTP, password/PIN/CVV, tokens, transaction refs, DOB, card expiry, ID numbers, personal amounts; and `LongNumberDetector`, the fallback |
| `ParticipantDirectory.kt` | Sender names, nicknames and confirmed merges; all searchable spellings; ambiguity rules |
| `NameDetector.kt` | Finds directory names in text with Unicode-aware boundaries, the capital-letter rule and Indic suffixes |
| `Checksums.kt` | Luhn and Verhoeff, used as confidence signals |
| `ConflictResolver.kt` | Merges overlapping detections into one span per cluster |
| `Canonicalizer.kt` | One key per identity: phone spellings, name case and spacing |
| `PrivacyPolicy.kt` | STANDARD and custom policies; refuses to disable ESSENTIAL categories |
| `IdentityRegistry.kt` | Issues aliases; `TagMap` and `TagEntry` with redacted `toString`; `restore` for re-imports |
| `PiiDetection.kt`, `PrivacyResult.kt` | Data records: a detection, a masked span, review reasons, outcomes |

### Data flow

```
RawMessage --> PrivacySession.mask
   sender --> ParticipantDirectory key --> IdentityRegistry --> PERSON_n
   text   --> DetectionText (original + folded + offset map)
          --> reserved alias-like tokens (keep ours, escape others)
          --> all detectors on the same folded text --> policy filter
          --> ConflictResolver (one span per overlapping cluster)
          --> IdentityRegistry (stable alias per canonical key)
          --> replace spans in the ORIGINAL text, right positions via offset map
   --> MaskOutcome.Masked(MaskedMessage, spans, review reasons)  or  MaskOutcome.Failed
```

A message is `REVIEW_REQUIRED` when a name part is ambiguous, when the text
already contained one of our aliases, or when the sender was not known up front.

### Review points: what was accepted, narrowed or rejected

| Review point | Decision | Why |
| --- | --- | --- |
| Regex can't find every name; add a hybrid, pluggable architecture | Accepted | `PiiDetector` interface; dictionary + rules + context now, NER later. Limits documented, not hidden |
| Checksums as confidence, not gates; partial identifiers | Accepted | Bad checksum + context still masks; no context falls to the long-number fallback; `XXXX XXXX XXXX 4821` masked near "card" |
| Not all dates/amounts are safe | Accepted, narrowed | DOB, expiry, OTP, PIN, transaction refs masked by context. Salary/balance is a policy option (off by default) rather than always masked, to keep summaries useful |
| Two representations, offset mapping, all Unicode digits | Accepted | Was already planned; generalised from Hindi/Bengali to every decimal-digit script |
| Conflict resolver | Accepted, strengthened | Overlaps merge into one span covering the whole cluster, so no fragment leaks |
| More categories (P0, P1) | Accepted, narrowed | P0 and structured P1 added (26 categories). P2 (organisations, indirect identifiers) rejected for now: needs NER |
| Canonicalisation and ambiguity | Accepted | Phone spellings share an alias; similar names never merge automatically; shared name parts get their own alias and a review flag |
| "Unlinkable" overclaim | Accepted | Wording fixed here and in PRIVACY_DESIGN |
| Registry lifecycle and storage | Accepted | In memory per chat; encrypted storage in step 8; `restore` for re-imports; no memory-erasure promise |
| Placeholder collisions, idempotency | Accepted | Our aliases kept, others escaped (`PERSON-1`); idempotency tested on 2,000 random inputs |
| Confidence scores per detection | Accepted | `PiiDetection.confidence` and `reasons`; no raw text inside |
| Separate raw/masked types; internal constructor | Narrowed | Separate types already exist (ADR 0008). A cross-module constructor restriction is not possible in plain Kotlin; analysis APIs will accept only `MaskedMessage` (step 10). Logged as debt |
| Residual scanner | Deferred to step 6 | Already planned as a separate module so it stays independent |
| Fail-closed | Accepted | `MaskOutcome.Failed` has no text; the caller must abort |
| Standard / Strict / Custom modes | Narrowed | Standard and Custom implemented; essential categories locked on. Strict not offered until there is a detector for places and organisations |
| Precision/recall metrics and acceptance targets | Accepted, with a caveat | Per-category recall and precision on a labelled synthetic corpus, thresholds 99.5% / 98%. Same author wrote fixtures and rules, so this is a regression floor, not a real-world measurement |
| PR 6 and the JS code | Answered | PR 6 changes one docs section only. JS code: you chose to write fresh; it stays out of this repo, so there is one implementation |

### Kotlin concepts introduced

| Kotlin | What it means | Python / C++ equivalent |
| --- | --- | --- |
| `interface PiiDetector { fun detect(...): List<PiiDetection> }` | A contract several classes implement | `abc.ABC` with an abstract method; a pure virtual class |
| `object NameDetector : PiiDetector` | A singleton that implements an interface | A module-level instance of a class |
| `class Rule(..., val evaluate: (Candidate) -> Score?)` | A property holding a function | Storing a `Callable` on an object; `std::function` member |
| `Rule(...) { c -> ... }` | Trailing lambda: the last function argument written after the parentheses | Passing a `lambda` as the last argument |
| `enum class PiiType(val prefix: String, val rank: Int, ...)` | Enum constants with properties | `Enum` with tuple values |
| `compareByDescending<T> { it.rank }.thenByDescending { ... }` | Builds a comparator from key functions | `sorted(key=lambda d: (-d.rank, -d.confidence))` |
| `sealed interface MaskOutcome` | A closed set of result types; `when` must handle each | `Union[...]` checked for exhaustiveness |
| `IntArray(n)` | A primitive `int[]`, no boxing | `array('i')` / `std::vector<int>` |
| `by lazy { ... }` | Computed on first use, then cached | `functools.cached_property` |
| `Map` vs `MutableMap`, `HashMap` | Read-only view vs changeable map | `Mapping` vs `dict` |
| `java.text.Normalizer.normalize(s, NFKC)` | Unicode compatibility normalisation | `unicodedata.normalize("NFKC", s)` |
| `try { ... } catch (e: CancellationException) { throw e } catch (e: Exception) { ... }` | Let cancellation through, turn other failures into a result | Re-raising `asyncio.CancelledError` before a broad `except` |

### How to test

```sh
./gradlew :core:privacy:test
```

Expected: 38 tests pass. The log prints per-category recall, overall recall and
precision (both 1.0000 on the synthetic corpus), the time to mask 50,000
messages (about 1.2 s locally, budget 5 s on CI), and the time for each hostile
input (under 0.1 s each locally, budget 3 s).

| Test class | What it checks |
| --- | --- |
| `ReviewExamplesTest` | Every concrete case from the review: UPI overlap, five phone spellings, Bengali digits, hidden characters, DOB and expiry, checksum handling, partial card, placeholder escaping, Rose/May, Sharma ji, Indic suffix, ambiguous names, merges, nicknames, emoji, tag map |
| `EngineTest` | Checksums, offset mapping, sender and system-event masking, unknown senders, fail-closed, policy rules, credentials, ordinary numbers left visible, registry restore |
| `LabelledCorpusTest` | Recall and precision per category on 2,000 generated sentences |
| `RobustnessTest` | Idempotency, random input, planted values never survive, hostile 100-200 KB inputs, 50,000-message speed |

Test values are generated at run time (`Synthetic.kt`) so no complete phone,
card, Aadhaar or PAN number appears in the source.

### Edge cases covered

Same number in five spellings and in Devanagari or Bengali digits; zero-width
characters inside a number; an emoji ZWJ sequence and accented letters next to
masked text; a name inside a UPI ID or email; a participant whose name is a
common word; two participants sharing a first name; a Bengali name with a
case suffix; text that already contains `PERSON_1`; a mistyped Aadhaar number;
a partly hidden card; "I forgot my password again" and "pin this message"
(nothing masked); salaries visible by default.

### Flags

- **Security:** fail-closed by design. Regex repetitions are bounded, and the
  long-number scan is hand-written, because the first hostile-input runs found a
  pattern that took minutes on a crafted 100 KB message, another that
  overflowed the stack, and one that took 1.5 s on a 200 KB line of "x". All
  fixed (bounded repetitions, patterns anchored to the start of a run) and
  guarded by tests.
- **Privacy:** the tag map reverses masking. It is never logged (redacted
  `toString` everywhere), lives in memory during import, and is stored only
  encrypted in step 8. Unknown names and indirect references are not detected.
- **Performance:** about 1.2 s per 50,000 messages on a desktop JVM; expect
  several times that on a phone. A cheap prefilter (`Prefilter` in
  `PiiDetector.kt`) skips a type's regexes when the message has no digit or
  none of the type's keywords. If a new rule needs a keyword that is not in
  its type's hint list, the prefilter would hide its matches, so update both
  together. To be measured on the S24+ in step 7.
- **Technical debt:**
  - Name matching uses one big regex alternation; switch to Aho-Corasick if
    groups with hundreds of members prove slow.
  - Nothing yet stops other modules constructing a `MaskedMessage` directly; an
    architecture test or lint rule should enforce that only `:core:privacy`
    and `:core:data` do.
  - Hindi-language keywords exist only for Aadhaar and account; more languages
    need verified examples.
  - The residual scanner (step 6, section 11) is written by the same author;
    it uses different methods rather than relying on separate code alone.

## 11. Module `:core:privacy-verify` (Phase 1, step 6)

### Purpose

A second, independent check on masked text. It reads what `:core:privacy`
produced and reports anything that still looks private, so a miss in the
first layer does not silently reach storage or a model. It never changes
text. Decision record: [ADR 0011](docs/adr/0011-independent-residual-scanner.md).
What it promises: [PRIVACY_DESIGN](docs/PRIVACY_DESIGN.md#residual-scan-phase-1-step-6).

**Why a separate module, and why that is not enough.** The module depends
only on `:core:model`, so Gradle refuses any import from `:core:privacy`. But
separate code can still share blind spots: two scanners that both look for
digit-shaped phones both miss "nine eight seven...". So each detector here
targets something step 5 does not do (table in ADR 0011).

### Architecture

```
MaskedMessage text + AliasSpans (where the engine put each alias)
   --> provenance check: each AliasSpan must match the text exactly
   --> ScanText: own normalisation (digits from any script, FORMAT chars dropped,
       full-width folded); trusted aliases become one sentinel character
   --> 8 detectors on the same ScanText, each returning Hits
   --> Hits mapped back to original UTF-16 positions --> PrivacyFinding
   --> overlapping findings merged (most severe wins)
   --> ResidualRiskPolicy --> Passed | ReviewRequired | Blocked
   (any exception --> Failed; cancel flag --> Cancelled)

scanConversation(messages): the above per message, then CrossMessageCheck
over neighbouring messages, then the policy.
```

Dependencies: `:core:model` (main); JUnit and `:core:privacy` (tests only,
for the combined-recall measurement). No third-party libraries.

### Files

All under `core/privacy-verify/src/main/kotlin/io/github/swastikamondal24/chatsmadeeasier/core/privacyverify/`.

| File | Responsibility |
| --- | --- |
| `ResidualPiiScanner.kt` | Entry point. `scan(text, aliases, sequence)`, `verify(maskedMessage, aliases)`, `scanConversation(messages)`. Provenance check, size cap, fail-closed wrapper, overlap merging. Also `ScanMessage` and `ConversationScan` |
| `ScanText.kt` | The scanner's own normalised text with an offset map back to the original; alias sentinels; cheap `hasDigit`/`hasAt`/`hasDot` facts for prefilters |
| `ScanResult.kt` | `AliasSpan`, the sealed `ScanResult`, `ScanLimits`, and `ResidualRiskPolicy` (IMPORT and OUTBOUND presets) |
| `PrivacyFinding.kt` | `Severity`, `FindingCategory`, `FindingReason`, `RecommendedAction`, and `PrivacyFinding` (no matched text) |
| `Detectors.kt` | The internal `ResidualDetector` interface, `Hit`, shared keyword sets (`Context`) and a local Luhn check |
| `NumberDetectors.kt` | `NumberRiskDetector` (hand-written digit-run scanner with shape and context scoring, look-alike letters) and `NumberWordDetector` (English, Hinglish, romanised Bengali) |
| `ShapeDetectors.kt` | Regex shapes (email, obfuscated email, payment handle, social handle, PAN in any case, IFSC, vehicle, letter-digit IDs, key prefixes, high-entropy tokens); `ContextValueDetector`; `HonorificDetector`; `UntrustedPlaceholderDetector` |
| `UrlRiskDetector.kt` | Finds links and judges what is inside them; one-pass percent-decoding |
| `KnownValues.kt` | Builder for known names, numbers and texts; exposes nothing but counts and matches |
| `CrossMessageCheck.kt` | Values split across consecutive short messages; short codes answering a credential question |

### Severity and decisions

| Severity | Examples | IMPORT policy | OUTBOUND policy (Phase 3) |
| --- | --- | --- | --- |
| CRITICAL | Phone/card/12-digit shape, OTP after "otp is", known value, email, PAN, key, credential URL | Blocked | Blocked |
| HIGH | 9+ digit run, payment handle, invite or share link, known name part, number words (6-9 digits) | ReviewRequired | Blocked |
| MEDIUM | Honorific name, untrusted alias shape, shortened link, IFSC, vehicle plate, PIN code | ReviewRequired | ReviewRequired |
| LOW | Bare domain, 6-8 digit number with no context, known name that is a common word | Passed (recorded) | ReviewRequired |

Blocked and ReviewRequired both store `PrivacyStatus.REVIEW_REQUIRED`; the
difference is for the review screen (step 9), which shows Blocked first.

### Review points: what was accepted, narrowed or rejected

| Review point | Decision | Why |
| --- | --- | --- |
| "Independent code cannot share blind spots" is wrong | Accepted | Wording removed everywhere; detectors chosen to differ in method (ADR 0011 table) |
| Three sources: participants, known values, independent detectors | Accepted | `KnownValues` (names, numbers, texts) plus 7 detectors that need no prior knowledge |
| Known values through a restricted interface | Accepted | Builder in, counts and matches out; redacted `toString`; the tag map itself never reaches this module |
| Variant-aware name matching | Accepted | Case, stretched letters, Indic suffixes, multi-word names |
| Long digit runs are too simplistic; score by context | Accepted | Length, shape (phone, card, 12-digit), credential/account/address/phone words; amounts, dates, year ranges kept visible; short PINs and OTPs only near credential words |
| Number words | Accepted, extended | English, Hinglish and romanised Bengali, "double"/"triple", mixed digits and words; ambiguous words ("do", "no") need strong neighbours |
| Look inside links | Accepted | Credentials, secret-named parameters, upi://, wa.me numbers, invites, payment and share links, map coordinates, shorteners. No link is ever opened |
| Unicode variations | Accepted, independent | Own normaliser: every FORMAT character dropped by Unicode category, every decimal digit folded, full-width folded |
| Multiple scanning levels: message, window, final request | Accepted, narrowed | Message level and a window of up to 5 same-sender digit fragments, plus a short code after a credential question. Arbitrary text is not joined across messages (false alarms on every pair of prices). The final-request level belongs to the outbound gateway |
| Outbound privacy gateway and full-payload scan | Narrowed | `ResidualRiskPolicy.OUTBOUND` is ready and `scan()` takes any text (title, metadata, prompt). The gateway itself waits for Phase 3: there is no network permission (ADR 0007) |
| Immutable verified payloads, hash binding (TOCTOU) | Deferred | Meaningful once there is a store (step 8) and a sender (Phase 3). Until then the only consumer is on-device code reading `PrivacyStatus` |
| Severity-based policy instead of "always prefer false alarms" | Accepted | Four severities, two policies, LOW passes on import |
| Remediation and review workflow | Narrowed | Each finding has a `RecommendedAction`; the scanner never edits text. The review screen is step 9; after a fix, the message is scanned again |
| Placeholder provenance | Accepted | Aliases trusted only at `MaskedSpan.outputStart/outputEnd` (added to step 5 in this PR); mismatched metadata is HIGH; alias-shaped text elsewhere is MEDIUM |
| Structured results, no values | Accepted | `PrivacyFinding` (id, sequence, category, severity, positions, confidence, detector, reason, action); sealed `ScanResult` with Passed, ReviewRequired, Blocked, Failed, Cancelled |
| Performance and lifecycle | Accepted | Size cap (blocked, not skipped), findings cap (never Passed when exceeded), cancellation flag, bounded regexes, prefilters, hostile-input tests; 50,000 messages in about 1.1 s locally |
| Aho-Corasick for many names | Rejected for now | Names are matched with one map lookup per word; measure on the S24+ before adding complexity |
| Measure incremental recovery (R1, R2, combined) | Accepted | `CombinedRecallTest` runs step 5 then step 6 in test code only |
| Independent test dataset | Narrowed | Corpora and generators are separate from step 5's, but written by the same author, and that is stated next to every number. Real measurement waits for step 11, on the phone |
| Acceptance targets (95% recovery, 99.9% combined, <=1% false alarms) | Accepted as test floors | Recovery and combined are 100% and false alarms 0% on our corpora; the tests fail below 100% recovery and above 1% false alarms |
| NER, deep URL decoding, separate packages per layer | Rejected for now | NER needs a model and data; URL decoding is one pass; 10 small files in one package are easier to follow than a deep tree |

### Kotlin concepts introduced

| Kotlin | What it means | Python / C++ equivalent |
| --- | --- | --- |
| `class ResidualPiiScanner internal constructor(...)` plus a public secondary `constructor(...)` | Tests in this module can inject detectors; other modules can only use the public one | A "private" `__init__` argument used only by tests; a private constructor plus a public factory |
| `isCancelled: () -> Boolean` | A function-typed parameter | Passing a callback; `std::function<bool()>` |
| `data object Cancelled : ScanResult` | A singleton case of a sealed type with a readable `toString` | A sentinel object like `None` with a name |
| `enum class Severity { LOW, MEDIUM, HIGH, CRITICAL }` and `a >= b` | Enums compare by declaration order | `IntEnum`; an ordered `enum class` |
| `private inline fun guarded(block: () -> ScanResult)` | The lambda is pasted into the caller, so `return` and exceptions behave as if written there | A decorator / RAII-style wrapper without call overhead |
| `object : ResidualDetector { ... }` | An anonymous object implementing an interface | An inline anonymous class; a lambda capturing state |
| `return@flatMap emptyList()` | Return from the lambda only, not the outer function | `continue` inside a comprehension's helper |
| `api(project(":core:model"))` vs `testImplementation(project(":core:privacy"))` | Main code may use the first; only test code sees the second | A runtime dependency vs a dev/test-only dependency in `pyproject.toml` |

### How to test

```sh
./gradlew :core:privacy-verify:test
```

Expected: 44 tests pass (plus 1 new test in `:core:privacy`). The log prints:

- `Leak corpus: 1840/1840 caught` over 23 leak kinds;
- `Clean corpus: 0/5000 flagged`;
- the R1/R2/combined table: engine 0.5333, scanner on misses 1.0000, combined 1.0000;
- `50k messages: ... ms` (about 1,100 locally; budget 5,000 on CI).

| Test class | What it checks |
| --- | --- |
| `DetectorTest` | One behaviour per test: phone formats, scripts, zero-width, look-alike letters, OTP context, amounts and dates kept, number words, emails, PAN, keys, link verdicts, context values, honorifics, known values, provenance, cross-message |
| `CorpusTest` | 1,840 generated leaks must all be caught; 5,000 clean masked messages must stay at or under 1% flagged |
| `CombinedRecallTest` | Step 5 then step 6 on an evasion corpus; shows how step 7 builds `KnownValues` from the tag map |
| `RobustnessTest` | 17 hostile 60 KB inputs under 2 s each, 50k messages, size and findings caps, failing and overflowing detectors, coroutine cancellation rethrown, cancel flag, determinism, and the known false alarms |

### Edge cases covered

A phone in Bengali or full-width digits, with a word joiner inside, with "O"
for zero; "(987) 654..."; an OTP after "otp is" vs "otp aaya?"; Rs, rupee
sign, "/-", "lakh" amounts and dates kept visible; "nine eight double seven";
"do you know no one cares" passing; "rahul.k (at) gmail (dot) com"; a
lower-case PAN; "%74oken=" in a link; "user:pass@" in a link; a known name as
"RAHUUUL" or with a Bengali suffix; "Sunny" in "a sunny day" passing; an
alias with wrong metadata; "PHONE_1" typed by a person; a number split into
two messages; "4500" then "or 5200" not joined.

### Flags

- **Security:** fail-closed throughout. A detector exception or stack
  overflow yields Failed; a text over 64 KB is Blocked without scanning; more
  than 50 findings can never Pass. Coroutine cancellation is rethrown, not
  swallowed.
- **Privacy:** `KnownValues` holds real names and numbers in memory for one
  import; it is never logged and should be dropped when the import ends.
  Findings contain no matched text.
- **Performance:** about 1.1 s for 50,000 messages on a desktop JVM, after
  prefilters skip detectors that cannot match (most lines have no digit, "@"
  or "."). To be measured on the S24+ in step 7. If a new rule needs a
  character the prefilter skips, update the prefilter too.
- **False alarms we accept:** 10-digit PNRs that start with 6-9 look like
  phones; 40-character commit hashes look like keys; "Mr Bean" looks like a
  person. Step 9 lets the person dismiss them.
- **Technical debt:**
  - The corpora are self-written; real false-alarm and recall rates are
    unknown until step 11 measures them on the phone.
  - Number words in Devanagari or Bengali script are not recognised.
  - `scanConversation` joins only digit fragments; spelt-out numbers split
    across messages are missed.
  - Severity thresholds are first guesses; tune them with real (on-device)
    review outcomes.

## 12. Module `:core:ingestion` (Phase 1, step 7)

### Purpose

One shared file in, one `ImportResult` out. It opens the file (text or ZIP),
picks the chat transcript, decodes it strictly, runs the parser, masks every
message as it is parsed, runs the residual scanner over the masked
conversation, and decides whether the result is safe for analysis. It stores
nothing; saving is step 8. Decision record:
[ADR 0012](docs/adr/0012-import-pipeline.md).

It is the only module that depends on both `:core:privacy` and
`:core:privacy-verify`, so the scanner stays independent of the engine.

### Architecture

```
ImportSource.open()
  container check (first 8 KB): ZIP | text | binary (refused)
  ZIP:  ArchiveReader, one sequential pass
          every entry name validated; every decompressed byte counted (media too)
          .txt entries that look like text kept in memory (limits)
        pick transcript: 1 candidate -> it; several -> dry-parse each,
          keep real chats; 1 -> it; more -> NeedsTranscriptSelection (by hash id)
  text: reopenable -> stream on each pass; one-shot -> buffer now (limit)
encoding: BOM (UTF-32 refused, UTF-16 LE/BE, UTF-8) else strict UTF-8
WhatsAppParser.parse(..., onSendersKnown)
  pass 1 format, pass 2 exact senders -> PrivacySession, pass 3 each RawMessage masked
  every pass SHA-256 hashed; all equal or SOURCE_CHANGED
StructureCheck (enough of the file is chat)
ResidualPiiScanner.scanConversation (KnownValues from tag map + senders)
  all passed -> Ready(VerifiedConversation)   else -> ReviewRequired(PendingReview)
```

### Files

All under `core/ingestion/src/main/kotlin/io/github/swastikamondal24/chatsmadeeasier/core/ingestion/`.

| File | Responsibility |
| --- | --- |
| `ImportPipeline.kt` | Orchestrates everything above; maps every failure to a result (never throws, except coroutine cancellation); `StructureCheck`; `ImportProgress` |
| `ImportSource.kt` | `ImportSource` (how the app hands over a file), `ImportOptions` (answers to questions), `ImportLimits` |
| `ImportResult.kt` | Sealed `ImportResult` with seven cases, `TranscriptCandidate`, `UnsupportedImport`, `ImportStage`, `ImportError`, `ImportSummary` (no names, safe to log) |
| `Conversations.kt` | `VerifiedConversation` (internal constructor, MASKED messages only), `PendingReview` with `excludeFlagged()`, `IdentityVault`, `IdentityEntry`, the `RawIdentityAccess` opt-in annotation |
| `ArchiveReader.kt` | Sequential ZIP reading with byte, ratio, entry and name limits; keeps text candidates |
| `SourceSniffer.kt` | Container check: ZIP signatures, common binary signatures, NUL bytes |
| `TextDecoding.kt` | BOM policy and strict, hashing readers |
| `KnownValuesAdapter.kt` | Tag map + senders -> the scanner's `KnownValues` |

Also changed: `WhatsAppParser.parse` has a new optional `onSendersKnown`
parameter that adds one pass and reports the exact senders before the first
message (section 9's pass description still holds when it is not used).

### Results and what the app does with each

| Result | Meaning | App (step 9) |
| --- | --- | --- |
| `Ready` | Every message passed | Save (step 8), offer analysis |
| `ReviewRequired` | Imported, some messages flagged | Show findings; "exclude flagged" or fix each (step 9), then analysis |
| `NeedsDateOrder` | Dates read both ways | Ask, run again with `ImportOptions(dateOrder)` |
| `NeedsTranscriptSelection` | Several chats in the ZIP | Ask (counts and dates, no names), run again with `transcriptId` |
| `Unsupported` | A reason the person can act on | Explain (for example how to export a chat) |
| `Failed` | Stage and code, no text | Apologise; offer to retry |
| `Cancelled` | The person cancelled | Nothing kept |

### Review points: what was accepted, narrowed or rejected

| Review point | Decision | Why |
| --- | --- | --- |
| Returning the tag map undermines masking | Accepted | The tag map stays in this module. `IdentityVault.displayName` restores people only; everything else needs `@OptIn(RawIdentityAccess::class)`, an error-level opt-in that shows up in code review |
| Import success confused with privacy success | Accepted | `Ready` vs `ReviewRequired`; `VerifiedConversation` only constructible here and checks every message is MASKED |
| `sessionId` in the suggested results | Rejected | A session would keep raw data in memory while the person thinks. The pipeline is stateless; the app re-runs it with the answer |
| ZipInputStream decompresses skipped entries | Accepted | Every byte counted, media drained explicitly in bounded reads, cancellation between reads, archive abandoned on any violation. Docs say media is decompressed to be skipped |
| Use ZipFile when possible | Rejected for now | ZipFile needs a file path; getting one from a shared document means copying it to disk (T3) |
| Three reads may see different bytes | Accepted | SHA-256 of every pass; mismatch gives SOURCE_CHANGED |
| Fold format detection and sender collection into one pass | Narrowed | Pass 1's name counts include text before ": " in message bodies; exact senders need the finished counts. The parser now does an exact sender pass (3 reads, not the 4 a separate parse would take) |
| In-memory fallback undefined | Accepted | Decided when the stream is opened (`reopenable`), within `maxTranscriptBytes`; ZIPs buffer only the chosen transcript; never disk |
| Magic bytes cannot identify text | Accepted | Container check plus semantic check: the parser's header evidence and `StructureCheck` (enough of the file looks like a chat) |
| Transcript selection | Accepted | Candidates validated as chats; several -> the person chooses, by content hash; entry names never shown or logged |
| Path validation beyond ".." | Accepted | Absolute, backslash, drive letter, NUL, over-long, case-insensitive duplicates |
| Nested archives | Accepted, explicit | Never opened, drained like media (chats can legitimately contain shared ZIPs); a `.txt` that is really a ZIP is not a candidate |
| Encoding beyond BOM | Accepted | BOM first (UTF-32 checked before UTF-16, refused), otherwise strict UTF-8; no detection library |
| Invalid bytes can defeat masking | Accepted | Strict decoding (`CodingErrorAction.REPORT`): the file is refused. Quarantining single records is deferred: it needs byte-level line splitting |
| Split multi-byte characters | Accepted | `InputStreamReader` keeps decoder state; tested with 1-, 2-, 3- and 5-byte reads |
| Sub-second claim needs benchmarking | Accepted | Claim dropped; desktop JVM numbers only (50k messages in 3.4 s); phone measurement in step 9 |

### Kotlin concepts introduced

| Kotlin | What it means | Python / C++ equivalent |
| --- | --- | --- |
| `@RequiresOptIn(level = ERROR) annotation class RawIdentityAccess` | Calling a marked function fails to compile unless the caller writes `@OptIn(RawIdentityAccess::class)` | A function you can only call after importing it from a module named `_unsafe`, enforced by the compiler |
| `class VerifiedConversation internal constructor(...)` | Anyone can read it, only this module can create it | A class whose `__init__` is private to the package; a C++ private constructor with a friend factory |
| `implementation(project(":core:privacy"))` vs `api(...)` | Callers of ingestion cannot see privacy types | A private dependency that does not leak into your public API |
| `stream.use { ... }` | Closes the stream however the block ends | `with open(...) as f:`; RAII |
| `object : FilterReader(reader) { override fun close() ... }` | Anonymous subclass that adds behaviour to one method | Subclassing inline; a decorator around a file object |
| `class Cancelled : Exception(null, null, false, false)` | An exception without a stack trace, used for control flow cheaply | Raising a lightweight sentinel exception |
| `java.util.zip.ZipInputStream`, `MessageDigest`, `CharsetDecoder` | JDK zip, SHA-256 and strict decoding | `zipfile` (stream mode), `hashlib.sha256`, `codecs` with `errors="strict"` |

### How to test

```sh
./gradlew :core:ingestion:test :core:parser:test
```

Expected: 23 ingestion tests and 33 parser tests pass. The log prints the
50,000-message import time (about 3.4 s locally; budget 20 s on CI).

| Test class | What it checks |
| --- | --- |
| `PipelineTest` | Clean chat is Ready with no names; every fixture gives its expected result; date-order round trip; random text refused; planted phones, number words, names, OTPs, emails and honorific names never in a MASKED message; vault; nothing printed; one masking failure stops all; source changing between passes; IO failure; one-shot source and its limit; cancellation; 50k speed |
| `ArchiveAndEncodingTest` | Export with media (deflated and stored) with skipped bytes counted; ZIP bomb by size and by ratio; entry and transcript limits; six kinds of bad names and duplicates; no chat, empty, truncated and garbled archives; picking the chat among notes, nested ZIPs and fake `.txt`; two chats asking and selecting by hash in any order; PDF, PNG and NUL-byte files; UTF-16 LE/BE and UTF-8 BOM; UTF-32 and invalid bytes refused; a genuine U+FFFD accepted; multi-byte characters split across reads |

All archives and chats are built at test run time from synthetic text.

### Flags

- **Security:** every failure is a result with a code, never an exception
  message (which could contain chat text). Limits: 64 MB per transcript,
  128 MB of candidates, 4 GB decompressed, 20,000 entries, ratio 200:1 after
  64 MB, 512-character names, 256 MB streamed text.
- **Privacy:** transcript bytes may be in memory for the length of an import
  (ZIP or one-shot source). `IdentityVault` holds real names and values: keep
  it away from prompts, logs and exports; only step 8's encrypted store should
  opt in to `entries()`.
- **Performance:** text is read three times (cheap); ZIP media is
  decompressed once. 50k messages take about 3.4 s on a desktop JVM: expect
  several times that on a phone. To be measured on the S24+ in step 9.
- **Technical debt:**
  - A single bad byte refuses the whole file; per-record quarantine later.
  - Exports in other encodings (UTF-16 without BOM, legacy code pages) are refused.
  - The masking-failure test uses an injected masker; a real failure path
    depends on step 5's own fail-closed tests.
  - `StructureCheck` rejects a chat of a few messages with a very long pasted
    text (fewer than 1 header per 20 lines); revisit with real exports.

## 13. Module `:core:storage` (Phase 1, step 8a)

### Purpose

The encrypted database for saved chats. Step 8a builds the foundation: the
database key, its life cycle, the encrypted database and its tables, and
proof on Android that the files on disk are encrypted. Step 8b adds the
repository that saves a `VerifiedConversation`, merges re-imports and deletes
chats. No screen uses storage until step 9. Decision record:
[ADR 0013](docs/adr/0013-encrypted-storage.md).

### Architecture

```
SavedChatStorage (one per app process; Mutex; work on Dispatchers.IO)
  open(createIfMissing)
    KeyLifecycle.unlock            pure Kotlin, tested on the JVM
      reset marker? finish reset first
      envelope?  decode -> KEK exists? hardware? -> Keystore unwraps DEK
      none?      create only if asked: KEK -> DEK -> envelope (atomic) -> read back + unwrap
      any problem -> Unavailable(StorageProblem), files kept
    EncryptedDatabaseOpener.open   Android
      load SQLCipher (or CIPHER_UNAVAILABLE, never plain SQLite)
      pre-check connection: cipher_version, key decrypts, schema not newer
      Room 3 database on our SQLCipher driver (foreign keys + secure_delete on every connection)
      database id inside == envelope's database id
  close()      close Room, then zero the key bytes
  deleteAll()  close, then KeyLifecycle.reset (marker, keys, files, verify)
```

Files on the phone, all in `noBackupFilesDir/saved-chats/` (private to the
app, never backed up): `chats.db` and its `-wal`, `-shm` or `-journal`
sidecars, `dek.envelope`, and `reset.marker` only during a reset.

### Files

All under `core/storage/src/main/kotlin/io/github/swastikamondal24/chatsmadeeasier/core/storage/`.

| File | Responsibility |
| --- | --- |
| `KeyEnvelope.kt` | On-disk format of the wrapped key: versioned, explicit lengths, strict decoding; builds the authenticated data (AAD) |
| `DatabaseKey.kt` | The unwrapped key as SQLCipher's raw-key literal `x'…'`; zeroed by `destroy()` after the database closes |
| `KeyProtector.kt` | Interface for the Keystore key (wrap, unwrap, create, delete), `KeyBacking`, `KeyPolicy`, `KeyProtectorException` |
| `KeystoreKeyProtector.kt` | Android Keystore implementation: AES-256-GCM, StrongBox first, real security level from `KeyInfo` |
| `StorageFiles.kt` | File layout; atomic envelope write; reset marker |
| `KeyLifecycle.kt` | The key state machine (table in its KDoc), `StorageProblem`, `UnlockResult`, `ResetResult` |
| `Entities.kt` | Room tables (schema version 1) |
| `ChatDatabase.kt` | Room database and DAOs (all `internal`) |
| `EncryptedDatabaseOpener.kt` | Opens the database through SQLCipher only; pre-checks; our driver |
| `SavedChatStorage.kt` | The process-wide owner the app will use: open, close, delete all |

Tests: `src/test` (JVM: `KeyEnvelopeTest`, `DatabaseKeyTest`,
`KeyLifecycleTest`, with `FakeKeyProtector` using the JDK's real AES-GCM)
and `src/androidTest` (`EncryptedStorageTest`, on an emulator or phone).
`core/storage/schemas/` holds the exported table layout, checked in CI.

### Tables (schema version 1)

| Table | Holds | Key and constraints |
| --- | --- | --- |
| `storage_meta` | database id (binds the file to its envelope) | key |
| `conversations` | masked title, times, revision, counts, tool versions, verification status, per-chat digest secret | id (random UUID) |
| `participants` | aliases in order of appearance | (chat_id, alias); cascade |
| `import_batches` | one row per committed import: keyed digest of the source, counts, mode | id; unique (chat_id, source_digest); cascade |
| `messages` | masked text, local time, precision, kind, sender alias, keyed content digest | id; unique (chat_id, sequence); sender must be a participant of the same chat (composite foreign key); cascade |
| `alias_keys` | keyed digest of a real identity, its alias | (chat_id, digest); unique (chat_id, alias); cascade |
| `scan_findings` | counts by category and severity | (batch_id, category, severity); cascade |

The content digest is not unique on purpose: "Yes" sent twice in one minute
is two messages. Step 8b matches re-imports by aligned runs of digests.

### Review points: what was accepted, narrowed or rejected

| Review point | Decision | Why |
| --- | --- | --- |
| Prove SQLCipher is really used; no plaintext fallback | Accepted | Pre-check reads `cipher_version`; emulator tests check the header, canary bytes in every file, that Android's own SQLite cannot read it, wrong key fails, `cipher_integrity_check` passes |
| Missing / invalidated / partial keys must not reset data | Accepted | `KeyLifecycle` table; 17 JVM tests including crash and race cases |
| Versioned envelope, AAD, atomic write, single init lock | Accepted | `KeyEnvelope`, `StorageFiles.writeEnvelopeAtomically`, `synchronized` lifecycle |
| Raw-key mode must be verified, not assumed | Accepted | Read SQLCipher's source: `sqlite3_key` with the `x'…'` literal; device tests open, reopen and reject a wrong key |
| Key lifetime across pooled connections | Accepted | The driver reuses the key array for new connections, so it is zeroed only in `close()` |
| StrongBox is a runtime capability; decide software fallback | Accepted | `KeyInfo` level; software keys refused in the app, allowed only in emulator tests |
| Create the key on first save, not on launch | Accepted | `unlock(createIfMissing)` |
| Crash-safe delete-all with a marker | Accepted | `reset()` / `finishReset()`; keys destroyed before files |
| Composite chat-scoped participant references | Accepted | Composite foreign key on messages |
| Message hash must not be unique | Accepted | Column not unique; alignment in 8b |
| Defer the raw identity vault | Accepted | Removed from the design; keyed alias digests instead |
| Android encrypted tests as a merge gate, not debt | Accepted | `device-tests` CI job (API 29, API 35 16 KB pages) |
| 16 KB alignment check on the final APK | Accepted | `check_16kb.py` (ELF) plus `zipalign -c -P 16` |
| Per-chat cryptographic erasure | Rejected for now | Needs per-chat keys, breaks querying and search; documented limit |
| Separate `derived_artifacts` table now | Rejected for now | Nothing derived exists yet; added with summaries, with cascade |
| `PRAGMA cipher_integrity_check` on every open | Narrowed | It reads every page (slow on large stores); run in tests, later an on-demand "check saved data" |
| Low-storage, busy and I/O errors as typed outcomes | Accepted | Open path typed in 8a; save path typed in 8b (`StoreError`, section 14) |
| Benchmarks (p95 budgets) | Narrowed | Recorded as proposals; measured on the S24+ in step 9 |
| Biometric app lock | Deferred | Separate step; no badge until it works |
| Encrypted export | Deferred | P2 |

Found while reading SQLCipher's source (not in the review):
- SQLCipher re-applies its configuration (foreign keys OFF) to every new
  pooled connection, so Room's one-time `PRAGMA foreign_keys = ON` would not
  hold on all of them. Our driver enables foreign keys in the configuration.
- Its default corruption handler deletes database files unless encryption is
  active. We pass a handler that never deletes.

### Kotlin and Android concepts introduced

- **`suspend fun`**: a function that can pause while waiting (disk, database)
  without blocking a thread. Python: `async def` + `await`, except the call
  site needs no `await` keyword. Room 3 makes every DAO function `suspend`.
- **`withContext(Dispatchers.IO)`**: run this block on the thread pool meant
  for blocking I/O. Python: `await loop.run_in_executor(...)`.
- **`Mutex` / `withLock`**: a coroutine-friendly lock; waiting suspends instead
  of blocking. Python: `asyncio.Lock`.
- **KSP**: Kotlin Symbol Processing, a compiler plugin that reads annotations
  (`@Entity`, `@Dao`) and writes code (`ChatDatabase_Impl`). C++ analogy: code
  generation at build time, like a template expanding, but producing source files.
- **Android Keystore**: a system service that holds keys in secure hardware.
  The app gets a handle; the key's bytes never enter the app.
- **`noBackupFilesDir`**: app-private folder that backup and transfer skip.
- **`internal`**: visible only inside this Gradle module. Screens in `:app`
  cannot see the DAOs, entities or the key.

### How to test

JVM tests (any machine, no Android needed):

```
./gradlew :core:storage:testDebugUnitTest
```

Expected: 26 tests pass (`KeyEnvelopeTest` 6, `DatabaseKeyTest` 3,
`KeyLifecycleTest` 17).

On a phone or emulator (Galaxy S24+ with USB debugging, or an emulator):

```
./gradlew :core:storage:connectedDebugAndroidTest
adb logcat -s EncryptedStorageTest
```

Expected: 10 tests pass. The log line `key backing=…` should read
`STRONGBOX` on the S24+ (emulators usually show `SOFTWARE` or
`TRUSTED_ENVIRONMENT`). Report that line back; it is the device evidence the
review asked for.

Recorded on the reference device (12 December 2026, `main` after step 8a):
Galaxy S24+ (SM-S926B), Android 14 (API 34). `connectedDebugAndroidTest`
BUILD SUCCESSFUL; logcat `key backing=STRONGBOX, cipher=4.21.0 community`
and `new KEK backing=STRONGBOX`. So on the S24+ the wrapping key lives in
StrongBox (the dedicated secure chip), and SQLCipher 4.21.0 is the cipher in use.

Edge cases covered: wrong key; envelope deleted, truncated or repointed; KEK
missing, invalidated or software-only; key store outage; disk full while
writing the envelope; crash in the middle of creation or reset; eight threads
saving for the first time at once; a stale copy of the database after reset.

### Flags

- **Security:** saved data is readable whenever the app runs (no app lock
  yet). Software-only key stores are refused, which disables saving on such
  phones. Memory dumps on a rooted phone are out of scope (T23).
- **Privacy:** deleting one chat is logical deletion, not cryptographic
  erasure (shared key). "Delete everything" destroys the key.
- **Performance:** SQLCipher adds about 2 MB per CPU type to the APK (four
  types). Opening uses the raw key, so no PBKDF2 delay.
- **Technical debt:** `cipher_integrity_check` only in tests; KEK rotation and
  DEK rekey not implemented; the emulator job does not exercise StrongBox
  (only the S24+ does); `SavedChatStorage` is a process-wide singleton until
  dependency injection is introduced (ADR 0006).

## 14. The conversation store (Phase 1, step 8b)

### Purpose

`ConversationStore` is the only way chats go into encrypted storage and come
back out. It saves a verified chat, adds the new messages of a later export of
the same chat, replaces a saved chat when the person asks, deletes one chat,
lists saved chats and reads them a page at a time. Still no screen uses it
until step 9.

### Architecture

```
person picks "new chat" or a saved chat
        │
ConversationStore.prepare(target) ──► SaveTicket (chat id, chat secret, revision, alias continuation)
        │
ImportPipeline.run(source, ticket.importOptions())   (step 7, now numbers people from the saved chat)
        │
VerifiedConversation (+ alias digests, file hash, tool versions, finding counts)
        │
ConversationStore.preview(ticket, conversation) ──► NewChat / Append / NothingNew / AlreadyImported / NeedsChoice
        │
ConversationStore.save(ticket, conversation, replace)
        └─ one write transaction: rows + messages + revision check ──► Saved / NotSaved / Failed(StoreError)
```

Alias continuity: the saved chat keeps, per identity, only
`HMAC(chat secret, type | version | canonical value)` and its alias. On
re-import, masking computes the same digest for each person it meets and reuses
the alias, so "Ravi" stays PERSON_2 even if he speaks first in the new export.
Newcomers get the next free number.

Re-import matching: each message gets a keyed digest of (time as written,
precision, kind, sender alias, masked text). Position is left out on purpose,
because it shifts between exports. `OverlapMatcher` looks for the stored
chat's last messages, one for one and in order, inside the new export:

```
stored    A B C D E               stored    A B C D E
incoming      C D E F G  → append F G       incoming  X B C D E F → ask the person
```

### Files

| File | Responsibility |
| --- | --- |
| `core/ingestion/.../Continuity.kt` | `AliasContinuation` (secret + known digests), `AliasDigest`, `ToolVersions`, `FindingCount` |
| `core/privacy/.../IdentityRegistry.kt` | Accepts a lookup for previous aliases and the aliases already taken |
| `core/ingestion/.../Conversations.kt` | `VerifiedConversation` now carries the file hash, tool versions, finding counts, alias digests and which continuation it was imported with |
| `core/storage/.../KeyedDigests.kt` | HMAC digests of messages and files with the chat's secret |
| `core/storage/.../OverlapMatcher.kt` | Pure alignment of stored and incoming digests |
| `core/storage/.../ConversationStore.kt` | The public repository: tickets, preview, save, delete, list, page, typed errors |
| `core/storage/.../ChatDatabase.kt` | New queries: revision, guarded publish, digests, summaries as a `Flow`, pages |

### Review points: what was accepted, narrowed or rejected (8b)

| Review point | Decision | Why |
| --- | --- | --- |
| Repository accepts only verified conversations | Accepted | `save` takes `VerifiedConversation` only; its constructor is internal to the import |
| Typed save errors, no raw exceptions | Accepted | `StoreError`; SQL exception messages can quote data, so they never leave the store |
| Idempotent imports | Accepted | Batch id per ticket, plus keyed hash of the file per chat |
| Re-import by message hash | Narrowed | Hashes are not identities (repeated "ok"), so matching is by aligned runs; unclear cases ask the person instead of merging |
| Stable aliases across re-imports | Accepted | Keyed alias digests; the raw identity vault stays deferred |
| Store tool versions; re-verify after upgrades | Accepted | Versions per chat; `needsReverification` in the chat list. Re-running the check is step 9 |
| Concurrency | Accepted | Store work runs under the storage lock; revision check catches a ticket made before another save |
| Detect "same chat" automatically from title or people | Rejected | Titles and people are masked and can collide; the person chooses the target |
| Merge two different exports message by message | Rejected | No message ids in exports; a wrong merge silently corrupts history. Replace or keep separate instead |

### Kotlin and Android concepts introduced

- **`sealed interface`** (`SavePreview`, `SaveResult`, `Outcome`): a closed set
  of result types; `when` must handle each. C++ analogy: `std::variant` with
  `std::visit`; Python: a tagged union checked by a type checker.
- **`Flow<List<...>>`**: a stream of values over time; Room emits a new list
  whenever a table it reads changes. Python: an async generator.
- **`withWriteTransaction { }`**: Room 3 runs the block in one SQLite
  `BEGIN IMMEDIATE ... COMMIT`; any exception rolls everything back.
- **Identity comparison `===`**: same object, not equal contents. Used to tie a
  conversation to the exact ticket it was imported with.

### How to test

```
./gradlew :core:storage:testDebugUnitTest :core:ingestion:test :core:privacy:test
./gradlew :core:storage:connectedDebugAndroidTest
```

Expected: 42 storage JVM tests (adds `OverlapMatcherTest` 11 and
`KeyedDigestsTest` 5), 6 continuity tests in ingestion, and 19 device tests
(adds `ConversationStoreTest` 9).

Edge cases covered: retry with the same ticket; the same file twice; an export
starting later in the chat; repeated identical messages; a newcomer; first
speaker swapped; an unrelated export (asks, then replaces); a stale ticket; a
conversation imported for another chat; deleting one of two chats; storage
closed; a target chat that no longer exists.

### Flags

- **Privacy:** keyed digests reveal nothing without the database key, but they
  are stored inside it, so a person with the unlocked database can test
  guesses. Same exposure as the masked text itself.
- **Performance:** a save reads all stored digests of that chat (32 bytes per
  message; about 3 MB for 100,000 messages). Inserts are chunked in 1,000s in
  one transaction. Measured on the S24+ in step 9.
- **Technical debt:** a ticket held across an app restart is lost (the person
  imports again); re-verification after an upgrade only marks chats so far.

## 15. The first real screens: import, review and viewing (Phase 1, step 9a)

### Purpose

The app now does something end to end: share a WhatsApp export to it (or pick
the file), see an import report, review the messages the privacy check
flagged, and read the chat in Original, Masked or Compare view. Nothing is
saved yet; saving, the saved-chat list and merging a later export come in 9b.
Design decisions: [ADR 0014](docs/adr/0014-display-and-analysis-pathways.md).

### Architecture

```
WhatsApp share / file picker
        │  Intent (MainActivity)            content:// Uri
        ▼
ShareIntake.check ──► UriImportSource ──► ImportViewModel.offer
                                               │ (Dispatchers.Default)
                                               ▼
                                     ImportPipeline.run (step 7)
                                               │
                 ┌─────────────────────────────┴──────────────────────────┐
         Ready (all passed)                                  ReviewRequired
   VerifiedConversation + LocalDisplay          PendingReview.startReview() → ReviewSession
                 │                                                        │ typed actions, undo
                 │                                                        ▼
                 │                                ReviewSession.finish (full rescan)
                 └──────────────► VerifiedConversation ◄──────────────────┘
                                               │
             AppState (StateFlow) ──► AppRoot ──► Report / Review / Conversation / Dictionary / Insights
```

Two pathways, never mixed:

- **Analysis**: `VerifiedConversation`, masked text only, built only by a
  passing import or `ReviewSession.finish`.
- **Display**: `LocalDisplay` (originals, tag values, dictionary), on screen only.

### Files

| File | Responsibility |
|---|---|
| `core/ingestion/.../ReviewSession.kt` | The review engine: findings per message, typed actions bound to a revision, local rescans, undo, final full rescan. |
| `core/ingestion/.../Display.kt` | `LocalDisplay`: originals within a memory budget, reveal of a tag's value with its risk level, the masking dictionary. |
| `core/privacy/.../PrivacySession.kt` | New `redact`: masks a value the person chose, through the same alias registry, so it gets a stable tag. |
| `app/.../importing/ShareIntake.kt` | Checks an incoming share (pure Kotlin, JVM-tested). |
| `app/.../importing/UriImportSource.kt` | Reads a `content://` Uri; errors carry no file names. |
| `app/.../importing/ImportState.kt` | Immutable screen state: which screen, the session, view choices, notices. |
| `app/.../importing/ImportViewModel.kt` | Owns the import and review; survives rotation, not process death (on purpose). |
| `app/.../ui/AppRoot.kt` | Picks the screen, system back, dialogs, file picker, snackbar notices. |
| `app/.../ui/screens/*.kt` | Home, progress and questions, report, review, conversation, dictionary and insights. |
| `app/.../ui/MessageText.kt` | Builds styled message text: tappable tags, dotted secrets, highlighted findings. |
| `app/.../ui/Labels.kt` | Maps every engine enum to plain-language text (a new enum value fails compilation until it has words). |
| `app/.../ui/theme/Theme.kt` | Dark design tokens: colours, spacing, shapes. |
| `app/.../MainActivity.kt` | FLAG_SECURE, share intents, background timer. |

### Kotlin and Android concepts introduced

- **ViewModel**: an object Android keeps across rotation (the Activity is
  rebuilt, the ViewModel is not). Python analogy: a controller held by a
  registry outside the window. It does not survive process death, which is
  exactly the privacy rule here.
- **StateFlow**: an observable value. The screen collects it with
  `collectAsStateWithLifecycle()` and redraws when it changes, but only while
  the app is visible.
- **Coroutines and dispatchers**: `viewModelScope.launch { withContext(work) { ... } }`
  runs heavy work on a background pool and returns to the main thread for the
  result (Python: `await loop.run_in_executor(...)`). The work dispatcher is a
  constructor parameter so tests can run it deterministically.
- **sealed interface**: a closed set of types (`Screen`, `ProblemKind`,
  `ReviewAction`); `when` over it must handle every case, so a new screen
  cannot be forgotten. C++ analogy: `std::variant` with exhaustive `visit`.
- **LazyColumn with keys**: only the rows on screen are composed; the key
  (message sequence) keeps scroll position stable when a review action
  changes the list. Duplicate keys crash, which is why date headers are keyed
  by their first message, not their date.
- **AnnotatedString and LinkAnnotation.Clickable**: text with styled, tappable
  ranges (like HTML spans with click handlers); used for tags, not for links
  inside messages.
- **produceState**: starts a coroutine from a composable and exposes its
  result as state (the dictionary is built off the main thread this way).
- **Intents and `launchMode="singleTop"`**: a share arrives as an Intent; with
  singleTop a second share reaches the open window through `onNewIntent`.
- **FLAG_SECURE**: a window flag that blocks screenshots, recording and the
  recent-apps thumbnail.
- **Activity Result API**: `rememberLauncherForActivityResult(OpenDocument())`
  opens the system picker; it grants access to one file, so no storage
  permission is needed.

### How to test

```
./gradlew :core:ingestion:test :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest   # emulator or the S24+
```

Expected: 43 ingestion tests (adds `ReviewSessionTest` 14), 18 app JVM tests
(`ShareIntakeTest` 8, `ImportViewModelTest` 10) and 3 app device tests
(`ImportFlowTest` 1, `MainActivityTest` 2).

By hand on the S24+:

1. In WhatsApp, export a test chat without media and share it to the app.
   Expected: progress, then the import report with counts.
2. If messages need review, tap Review. Try Hide this value, Leave this
   message out, Undo, and This is not private on a name. Expected: blocked
   items never offer "not private"; Finish shows "Privacy checks completed".
3. In the conversation, switch Original, Masked and Compare; tap a tag;
   try Show names and details. Expected: passwords, codes and card numbers stay
   dotted until tapped one by one.
4. Try a screenshot. Expected: blocked or black.
5. Put the app in the background for over 5 minutes. Expected: "The chat was
   closed" on return.
6. Share the chat again while one is open. Expected: a question before the
   open chat is replaced.

### Edge cases covered

A share with several files, no file, or a `file://` path; a non-chat file;
a stale review action; a double tap while an action runs; finishing with open
items; undo; "leave out all remaining" (with confirmation); a chat too large
to keep originals; exports whose dates go backwards (date headers); rotation
(keeps the chat) versus process death (clears it, and says so).

### Flags

- **Security:** FLAG_SECURE has no off switch yet. Display-only state is
  never saved to a Bundle, so rotation keeps it but process death clears it.
- **Performance:** originals roughly double the memory of an open chat (16M
  character budget). The dictionary walks all messages, off the main thread.
  The 50k-message S24+ benchmark is still to run.
- **Debugging note:** never replace the Activity's intent with `setIntent(Intent(...))`
  to "consume" a share. ActivityScenario (and Android in places) match an
  activity to the intent that started it by action, type and component; a
  new intent breaks that match ("Activity never becomes requested state").
  The app marks the share handled with an extra instead.
- **Technical debt:** navigation is a small hand-written back stack (no
  navigation library); free-form redaction by selecting text and identity
  merging are deferred; no screenshot regression tests yet.

## 16. Saved chats (Phase 1, step 9b)

Decision record: [ADR 0015](docs/adr/0015-saved-chats-and-member-names.md).

### Purpose

Step 9a let you look at a chat and forget it. Step 9b lets you keep a checked
chat in the encrypted database from step 8, open it later, add newer exports
to it, and delete it.

### The flow

```
Share or pick export
  -> ChooseDestination (New saved chat / Add to <chat> / Just look)
       |  Add or New: ChatShelf.prepare() -> PreparedSave (wraps a SaveTicket)
       |  options = prepared.optionsFor(...)   // alias history for "Add"
  -> import + privacy check (9a, unchanged)
  -> Report / Review (must finish: only a VerifiedConversation can be saved)
  -> SaveChat: preview (New N / Adds N / Nothing new / Already saved / Needs a choice)
  -> tap Save -> ChatShelf.save(prepared, verified, replace, memberNames)
  -> Home, saved chat opens (Masked view, real member names)
```

### Files

| File | Responsibility |
|---|---|
| `core/storage/.../Entities.kt` | `ParticipantEntity.displayName`, schema version 2 |
| `core/storage/.../ChatDatabase.kt` | `AutoMigration(1 -> 2)`, `participantNames`, `setDisplayNameIfMissing` |
| `core/storage/.../ConversationStore.kt` | `save(..., memberNames)` cleans names (senders only, trimmed, max 200 chars), `memberNames(chatId)` |
| `app/.../importing/Saving.kt` | App-side types: `Destination`, `SavePlan`, `SaveOutcome`, `ShelfProblem`, `interface ChatShelf` |
| `app/.../importing/StoreShelf.kt` | The only app file that touches storage: maps `ConversationStore` results to app types |
| `app/.../importing/ImportViewModel.kt` | Destination, save and saved-chat actions |
| `app/.../ui/screens/HomeScreen.kt` | Saved-chat list, storage problem card, delete all with typed DELETE |
| `app/.../ui/screens/SavingScreens.kt` | Destination, Save and SavedChat screens |
| `app/src/test/.../SavingFlowTest.kt` | 11 JVM tests of the whole flow with a fake shelf |

### Kotlin and Android concepts

- **Interface + fake (`ChatShelf`)**: like an abstract base class in C++ or a
  `Protocol` in Python. The view model only knows the interface, so tests pass
  a `FakeShelf` that keeps chats in a map, and the app passes `StoreShelf`.
  `ChatShelf.NONE` is a companion-object constant, like a `static const` instance.
- **Opaque handle (`PreparedSave`)**: the view model holds it but cannot look
  inside; only `StoreShelf` can unwrap the `SaveTicket`. Same idea as a C file
  handle (`FILE*`).
- **Room `AutoMigration`**: Room compares the committed schema JSON for
  versions 1 and 2 and generates the `ALTER TABLE ... ADD COLUMN` for you. The
  JSON files in `core/storage/schemas` must be committed; CI checks this.
- **Paging by hand**: the saved chat loads 500 messages at a time when the list
  gets within 20 items of the end (`LazyListState.layoutInfo`). We did not add
  the Paging 3 library: one more dependency for one screen.

### Alternatives and why not

- A separate `SavedChatsViewModel`: cleaner on paper, but the import, save and
  saved-chat screens share one back stack and one timeout; splitting needs a
  navigation library or shared state. Kept one view model; revisit when
  analysis screens arrive (technical debt, flagged).
- Guessing the target chat from the title: wrong merges are silent and hard to
  undo. The person chooses.

### How to test

- JVM: `./gradlew :app:testDebugUnitTest` (SavingFlowTest, 11 tests).
- Device: `./gradlew :core:storage:connectedDebugAndroidTest` includes
  `memberNamesAreSavedForSendersOnlyAndDeletedWithTheChat`.
- On the S24+ (by hand):
  1. Share a synthetic export, choose New saved chat, finish review, Save.
     Expected: Home lists it with member names and message count.
  2. Share the same export again, choose Add to that chat. Expected: "Nothing new".
  3. Share a longer export of the same chat. Expected: "Adds N (M already saved)".
  4. Open the saved chat, send the app to the background for 5+ minutes.
     Expected: it closes with "Closed for privacy".
  5. Delete all: the button stays disabled until you type DELETE.

### Edge cases

- Target chat deleted between choosing and saving: "That saved chat is gone".
- Export overlaps but does not line up: Save offers Replace (confirmed) or
  Save as a separate chat.
- Storage key lost or device has no secure lock screen: card explains it;
  you can still "Just look".

### Flags

- **Security**: member names are now at rest (encrypted). Names mentioned in
  messages, numbers and emails are still never stored.
- **Testing gap**: emulators have only software keystores, so the app save path
  cannot run there with the default key policy; it is covered by JVM tests and
  must be checked by hand on the S24+.
- **Performance**: not measured yet. The 50k-message benchmark is the next step.

## 17. The on-phone speed test (Phase 1, step 10)

Decision record: [ADR 0016](docs/adr/0016-on-phone-speed-test.md). Results:
[docs/benchmarks/s24plus.md](docs/benchmarks/s24plus.md).

### Purpose

Measure, on the S24+, how long a 50,000-message chat takes to import, check,
save, open, extend with a newer export and delete, and how much memory it
uses. The S24+ is the reference device: the targets describe it, not the
slowest phone we support.

### Architecture

```
SpeedTestActivity (debug launcher "CME speed test")
  -> SpeedTestModel (AndroidViewModel: survives rotation)
       -> SpeedTest.run(messages, runs = 3)
            SyntheticChat.bytes(n) and bytes(n + 2%)   (made on the phone)
            SavedChatStorage.forSpeedTest(...)          (own folder + own key namespace)
            ImportPipeline.run -> ConversationStore.save/messages/delete   (the app's real code)
            MemorySampler thread (every 20 ms)
       <- Report.asText(device lines) -> screen + Copy
```

| File | Responsibility |
|---|---|
| `app/src/debug/.../speedtest/SyntheticChat.kt` | Deterministic made-up export; a longer one starts with the shorter one |
| `app/src/debug/.../speedtest/SpeedTest.kt` | Runs and times the stages; always deletes its store at the end |
| `app/src/debug/.../speedtest/SpeedTestActivity.kt` | Screen, ViewModel, device and thermal info, Copy |
| `app/src/debug/AndroidManifest.xml` | Adds the debug-only launcher entry |
| `core/storage/.../SpeedTestOnly.kt` | Opt-in marker for the speed-test-only storage factory |
| `core/storage/.../KeyProtector.kt` etc. | `aliasPrefix`: each store owns its own Keystore namespace |
| `app/src/test/.../SyntheticChatTest.kt` | 5 JVM tests of the generator |
| `app/src/androidTest/.../SpeedTestSmokeTest.kt` | 5,000-message run on the CI emulators |

### Kotlin and Android concepts

- **Source sets**: `src/main` goes into every build, `src/debug` only into the
  debug build. Like `#ifdef DEBUG` in C++, but per file, and enforced by the
  build: release code cannot even reference a debug class.
- **Manifest merging**: Gradle merges `src/debug/AndroidManifest.xml` into the
  debug app's manifest, so the extra launcher icon exists only there.
- **`@RequiresOptIn`**: a marker annotation that turns a call into a compile
  error unless the caller writes `@OptIn(...)`. A deliberate speed bump.
- **`AndroidViewModel`**: a ViewModel that also has the Application, so it can
  create storage without holding an Activity (which would leak on rotation).
- **Median of 3**: the middle value; one slow run (first-run JIT, a background
  sync) does not move it, unlike the mean.

### Alternatives

- Macrobenchmark: more precise, but a new module and library and a USB cable
  for every run (ADR 0016).
- Reusing the app's store: rejected. A store reset deletes every key in its
  namespace, which would have deleted the person's saved chats. This was the
  most important finding of this step (flagged as a security issue below).

### How to test

1. JVM: `./gradlew :app:testDebugUnitTest --tests '*SyntheticChatTest*'` (5 tests).
2. Emulator: `./gradlew :app:connectedDebugAndroidTest` runs
   `SpeedTestSmokeTest` (5,000 messages, one run). Its report is in logcat
   under the tag `SpeedTest`; CI prints it.
3. Storage: `:core:storage:connectedDebugAndroidTest` includes
   `speedTestStoreNeverTouchesTheSavedChatsKey`.
4. On the S24+: on `main`, install the debug build from Android Studio (Run
   with the "app" configuration, or `./gradlew installDebug`; CI does not
   publish APKs). Open "CME speed test", tap "Run with 50,000 messages"
   (1 to 3 minutes, phone on charge), tap Copy and paste the report.

Expected: every stage listed with three times, "OK" or "MISSED" beside the
four targets, flagged 0, "added by newer export: 1,000", no PROBLEM line.

### Edge cases

- Phone has no hardware-backed key: the run stops with "speed-test storage
  could not be opened".
- Leaving the screen during a run: the ViewModel keeps running; closing the
  task cancels it, and the store is still deleted (finally block).
- Phone hot or in power-saving mode: numbers are slower; the report records both.

### Flags

- **Security (found and fixed in this step)**: before `aliasPrefix`, any second
  store would have deleted the first store's key on creation or reset.
- **Tech debt**: no frame-time (jank) measurement yet.
- **Performance**: targets are proposals until the first S24+ run.

## 18. Chat statistics and search (Phase 1, step 11)

Decision record: [ADR 0017](docs/adr/0017-chat-statistics.md).

### Purpose

The first analysis, with no model: exact numbers about a chat, a search
that works on temporary and saved chats, and "found in this chat" (messages
that mention links, media, questions, amounts, dates and times, or you), each
opening the messages behind it.

### Architecture

```
Temporary chat (checked) --VerifiedConversation--> AnalysisInput.of ---------\
Saved chat --StoreShelf.allMessages (page by page)--> list of AnalysisMessage --+
                                                                                |
  ImportViewModel.openMessages(): loaded once per open chat, memory only         |
      |                                                                          |
      +--> statistics: AnalysisInput (ofSaved refuses "Check again")             |
      |      .within(period) --> ChatStats.of + ChatFinder.found(period, me)     |
      |      --> StatsView --> StatisticsScreen (tap a "found" row --> search)   |
      |                                                                          |
      +--> search: ChatFinder.find(words, "phrases", names->tags, sender,        |
             period, filter, me) --> FindView --> SearchScreen                   |
             tap a result: saved chat reloads 5 messages before it and scrolls;  |
             temporary chat scrolls to it                                        |
```

| File | Responsibility |
|---|---|
| `core/analysis/.../AnalysisInput.kt` | The only input statistics accept; private constructor, two checked doors; `within(period)` |
| `core/analysis/.../ChatStats.kt` | All statistics in one pass; counting rules in its KDoc |
| `core/analysis/.../Finder.kt` | `ChatFinder` (search, found counts), `FindFilter`, `Period`, `FindQuery`, `Found` |
| `core/analysis/.../Signals.kt` | Regexes for amounts and explicit dates/times; links, questions, mentions |
| `core/analysis/.../Text.kt` | Words (any script), filler words, emoji, tags |
| `app/.../importing/StoreShelf.kt` | `allMessages`: the whole saved chat, a page at a time |
| `app/.../importing/ImportViewModel.kt` | Statistics, period, "which one is you", search and opening a result |
| `app/.../ui/screens/StatisticsScreen.kt` | Period chips, "found" card, "which one is you", Canvas charts |
| `app/.../ui/screens/SearchScreen.kt` | Search box, filter/period/sender chips, results |

### Kotlin concepts

- **Private constructor + factory functions** (`AnalysisInput`): like a C++
  class with a private constructor and static `create` functions that check
  their arguments. Nothing else can make one.
- **`@RequiresOptIn`** (`@VerifiedWhenSaved`): calling the function is a
  compile error unless the caller writes `@OptIn(...)`, a visible promise.
  `ImportViewModel.refreshStats` is the one caller.
- **`enum class Period(val days: Long?)`**: an enum whose entries carry a
  value, like a Python `Enum` with a tuple value.
- **Generic composable `ChipRow<T>`**: one function for filters, periods,
  senders and members (C++ template, Python `TypeVar`).
- **Canvas**: a Composable you draw on with `drawRoundRect`, like an HTML canvas.

### Alternatives

- A chart library: one more dependency for two bar charts. Rejected.
- Search in SQL (`LIKE`) or an FTS index: SQL alone cannot do names, filters
  and phrases together; FTS writes another copy of the text. The chat is in
  memory anyway for statistics, so search runs there.
- Statistics from the screen's display data: would mix the display and
  analysis pathways (ADR 0014). Rejected.
- Keyword "action items" or "deadlines": would look certain and be wrong
  often. Only "mentions a date" now; meaning comes with the model.

### How to test

- `./gradlew :core:analysis:test` (13 tests: statistics, search, filters,
  periods, signals, the 50,000-message timing).
- `./gradlew :app:testDebugUnitTest` (SavingFlowTest: 8 statistics and search tests).
- On the S24+:
  1. Open a chat (Just look). After the checks, tap Search, type a word, then
     a member's name, then try Questions and Amounts. Tap a result: the chat
     scrolls to it.
  2. Tap Statistics. Change the period to Last 7 days: numbers change. Pick
     yourself under "Which one is you?": "Mentions of you" appears. Tap it.
  3. Repeat on a saved chat; a result opens the chat at that message, and
     "Back to the start" returns to the top.

### Edge cases

- One member: no sender chips, no "which one is you". Empty or system-only chat: zeros.
- A saved chat marked "Check again": statistics refused with an explanation; search works.
- More than 200 results: the newest 200 are shown with the total.
- Search with nothing typed and no filter: shows a hint, not the whole chat.
- "Rs 500" and "500/-" count as amounts; "500 people" does not. "13/14" is not a date; "1/2" is (1 February).
- Leaving the app for 5 minutes: the chat, its statistics, search and "which one is you" close.

### Flags

- **Privacy**: top words can be personal; they live only while the chat is open.
- **Performance**: the open chat is held in memory (about 10 MB at 50,000 messages).
- **Tech debt**: emoji counted per code point; signals are regexes tuned for
  English and Indian formats; link kinds are unknown until masking keeps a category.

## 19. On-device model setup (Phase 2, step 12)

Decision record: [ADR 0018](docs/adr/0018-on-device-model.md).

### Purpose

Add the language model that Phase 2 features run on, without giving the app
internet access: the person picks a downloaded model file, the app checks it,
keeps it privately, can delete it, and can measure its speed.

### Architecture

```
Home "On-device model" -> ModelScreen
  "Pick the model file" -> system file picker -> modelFileOf(uri): size + opener
  -> ImportViewModel.installModel -> ModelManager.install (AppModelManager)
     -> ModelStore.install: size known? free space? copy + SHA-256 -> pinned? rename : delete
  "Check speed" -> ModelManager.speedCheck -> LiteRtRuntime.load (GPU, else CPU)
     -> LocalModel.generate(fixed synthetic prompt) -> SpeedResult -> close
```

| File | Responsibility |
|---|---|
| `core/llm/.../KnownModels.kt` | Pinned models: file name, exact size, SHA-256, source, licence |
| `core/llm/.../ModelStore.kt` | Install with hash check, one model at a time, delete; plain java.io |
| `core/llm/.../LocalModel.kt` | The interface the app uses (`generate`, `cancel`, `close`) |
| `core/llm/.../LiteRtRuntime.kt` | LiteRT-LM engine: GPU first, CPU fallback, one conversation per prompt |
| `app/.../model/ModelManager.kt` | What the view model needs; `NONE` for tests; `SpeedResult` |
| `app/.../model/AppModelManager.kt` | Real manager: files dir, cache dir, speed check |
| `app/.../model/UriModelFile.kt` | Size and stream from a picked content URI |
| `app/.../ui/screens/ModelScreen.kt` | States: none, copying, ready, refused; speed report |

### Kotlin and Android concepts

- **`AutoCloseable` + `use { }`**: Python `with`, C++ RAII. The model's
  native memory is freed when the block ends, even on an error.
- **`sealed interface InstallResult`**: a closed set of outcomes; `when`
  must handle every one (like a Rust enum or a tagged union).
- **`uses-native-library`**: lets the app load the phone's OpenCL driver for
  the GPU. Not a permission; `required="false"` keeps the app installable.
- **Content URI**: the picker hands a one-time readable handle, not a path.

### Alternatives

See ADR 0018 (in-app download, llama.cpp, Gemini Nano, unpinned files).

### How to test

- `./gradlew :core:llm:test` (6 tests: install, wrong byte refused with its
  hash, unknown size refused before copying, no space, cancel, read error,
  oversize file, pins well-formed).
- `./gradlew :app:testDebugUnitTest` (ModelFlowTest: 4 tests with a fake model).
- On the S24+:
  1. Download `gemma-4-E2B-it.litertlm` from
     huggingface.co/litert-community/gemma-4-E2B-it-litert-lm.
  2. Home, "On-device model", "Pick the model file", choose it. Expect a
     progress bar for the 2.6 GB copy, then "Ready".
  3. "Check speed". Expect "Runs on: GPU", a load time, and a short English
     summary of the made-up Hinglish example. Paste the numbers in the thread.
  4. Pick any other file: expect "Not a supported model file" at once.

### Edge cases

- File picked from a cloud provider without a size: copied, then checked.
- App killed while copying: the partial file is removed on the next visit.
- Not enough space: refused before copying, with both numbers.
- Phone without OpenCL: runs on CPU (slower); the report says which.

### Flags

- **Security**: hashes were read from Hugging Face's file listing on
  2026-12-13; if Google re-uploads a file, the app refuses it until the pin
  is updated (shown hash helps check).
- **Performance**: loading takes seconds and hundreds of MB; never on the
  main thread; closed right after use.
- **Tech debt**: the speed check counts streamed pieces, close to but not
  exactly tokens.

## 20. Assist: ask, decisions, replies, timetable, work split (Phase 2, step 13)

Decision record: [ADR 0019](docs/adr/0019-assist-features.md).

### Purpose

Use the on-device model on the open chat: answer questions with sources,
list the decisions the group made, draft replies in the chat's language,
make a timetable, and share tasks among members by how active they are.

### Architecture

```
Chat screen "Assist" -> ImportViewModel.openAssist -> ModelManager.load (kept while Assist is open)
  Run -> assistInput() (the AnalysisInput door) -> within(period)
      -> Assistant (core:assist)
           ContextPicker: pick messages (keywords + tags, neighbours, 6,000-char budget)
           Prompts: build the prompt (tags only, answer language, line format)
           TextGenerator: the model (streams pieces to the screen)
           Read: parse lines, drop citations and decisions not in the prompt
      -> AssistView (masked) -> AssistScreen puts names back (Names.restore)
  Share work -> WorkShare (exact counts, no model) -> optional announcement by the model
```

| File | Responsibility |
|---|---|
| `core/assist/.../Language.kt` | Hindi (Devanagari), Hinglish or English, by counting letters and common words |
| `core/assist/.../Names.kt` | Typed member names to tags before the model; tags to names for the screen |
| `core/assist/.../ChatContext.kt` | The numbered message lines a prompt contains, and number-to-message lookup |
| `core/assist/.../ContextPicker.kt` | Which messages go into a prompt: relevant, recent, or all in slices |
| `core/assist/.../Prompts.kt` | Every prompt, in one place |
| `core/assist/.../Results.kt` | Result types and `Read`, the tolerant line parsers |
| `core/assist/.../WorkShare.kt` | Activity per member and the weighted round-robin split |
| `core/assist/.../Assistant.kt` | The five features end to end, given a `TextGenerator` |
| `app/.../importing/ImportViewModel.kt` | Assist section: load, run, stop, release the model |
| `app/.../ui/screens/AssistScreen.kt` | Tabs, inputs, streaming text, results, sensitive copy |

### Kotlin and Android concepts used here

- **`fun interface TextGenerator`** is an interface with one method, so a
  lambda can implement it: `TextGenerator { prompt, onPiece -> ... }`.
  Python: any callable with the right signature. C++: a `std::function`.
- **`suspend fun`** can pause without blocking a thread, like `async def`.
  `currentCoroutineContext().ensureActive()` between decision slices is the
  check that makes Stop work between model calls (like checking a cancel flag).
- **Lambdas returning lambdas** in `runAssist`: the background work returns
  "how to change the state" (`(AssistView) -> AssistView`), which is applied
  on the main thread. Python: returning a function from a function.
- **`invokeOnCompletion`** runs code when a coroutine has really finished.
  Used to close the engine only after the coroutine reading from it stops.
- **`ClipDescription` extras**: the `IS_SENSITIVE` flag tells Android 13+
  not to show the copied text in its clipboard preview.

### Alternatives and why not

- Embeddings for retrieval: second model, slower import, weak Hindi. Later.
- JSON output: breaks often with 2-4B models. Line formats degrade gracefully.
- Model-made work split: not repeatable, poor at counting. Code does it.

### How to test

JVM (no phone): `./gradlew :core:assist:test :app:testDebugUnitTest`.
Expected: 23 tests in `:core:assist`, and `AssistFlowTest` (4) in the app.

On the S24+ (model installed):
1. Import a chat with "Just look", finish checks, open the chat, tap **Assist**.
   Expected: "Loading the model" for a few seconds, then the tabs work.
2. Ask "report kab hai?" in a Hinglish chat. Expected: a Hinglish answer
   with [n] markers and a source list; tapping a source opens that message.
3. Decisions, period "Last 30 days": progress "Parts read: x of y", then
   dated rows. A long chat says "Covers messages from ...".
4. Reply: pick "Which one is you?", optional wish. Expected: 3 drafts; Copy
   puts names back. On Android 13+ the clipboard preview hides the text.
5. Timetable: "exam study plan for next week". Expected: rows; rows the
   model invented are marked "Suggested".
6. Share work with no model installed: type tasks one per line. Expected:
   the split, days active and messages per person; members who wrote
   nothing listed separately. Tap a member to leave them out.
7. Leave Assist and check memory in Android Studio's profiler: native memory
   drops when the model closes.

Edge cases: empty question (button disabled), a period with no messages
("No messages to read"), a saved chat marked "Check again" (Assist refuses),
model missing ("Set up the model"), a model error mid-answer ("stopped
with an error"), Stop during decisions.

### Flags

- **Security:** text the person types that is not a member name (for example
  a phone number in a question) reaches the model as typed. It stays on the
  phone (no network), and is never stored. Recorded in PRIVACY_DESIGN.
- **Performance:** decisions over a long period cost up to 8 model calls.
  Loading the model takes seconds each time Assist opens; keeping it loaded
  across screens would save that at the cost of hundreds of MB.
- **Technical debt:** `ImportViewModel` is over 1,200 lines; Assist, search
  and statistics should move into their own controllers. Prompt quality is
  measured only by unit tests with a fake model; a small on-phone evaluation
  set (synthetic chats with known answers) is the next step.

## 21. Better answers and Mood (Phase 2, step 13b)

Decision record: [ADR 0020](docs/adr/0020-answer-quality-and-mood.md).

### Purpose

Make Assist's answers steadier and better grounded, and add Mood: the
emotion and sentiment of a chat, per day and per member, from the same
on-device model with no retraining.

### Why the answers were poor, and what changed

| Cause | Fix | Where |
|---|---|---|
| The model sampled with its defaults (about temperature 1.0), so word choice was random | Per-task sampling: answers 0.2, lists 0.1, drafts 0.7, each with a token cap | `Generation.kt` (`Sampling`), `LocalModel.kt` (`GenerateOptions`), `LiteRtRuntime.kt` |
| Search missed "acha" for "accha", Hindi script, synonyms; common words counted like rare ones | Spelling skeletons, Hindi-to-English letters, synonym groups, inverse document frequency, member tags match sender | `Words.kt`, `ContextPicker.kt` |
| Long rule lists, no example of the output | Task and question first, chat, short rules, question again last, one worked example | `Prompts.kt` |
| Loops ran for minutes | No-repeat-ngram in the engine, plus a loop guard that stops the model | `LiteRtRuntime.kt`, `Read.looping`, `ImportViewModel.generatorOf` |
| Streamed words could be dropped | Unlimited buffer on the library's flow | `LiteRtRuntime.kt` |
| Markdown, "Answer:" and repeated lines on screen | `Read.clean` | `Results.kt` |

### How Gemma does emotion analysis here (no retraining)

A general model like Gemma already "knows" what thanks, worry or anger look
like, in English and in Hinglish. What it lacks is a fixed vocabulary and a
format we can count. So:

1. **Fixed labels.** The prompt lists 8 feelings (happy, grateful, excited,
   neutral, confused, worried, sad, angry) and a strength 1 to 3. Eight is
   about the most a 2-4B model labels consistently.
2. **One worked example** of four Hinglish messages and their labels, so the
   model copies the format.
3. **One line per message**, `[n] | feeling | strength`, read back by
   `Read.mood`: unknown feelings and numbers that were not in the batch are
   dropped, common synonyms ("anxious") are accepted.
4. **Small batches** (30 messages) so the model never has to keep track of
   hundreds of lines.
5. **Code does the arithmetic.** Small models miscount, so they only label
   single messages; `Mood.report` counts per feeling, per day and per member,
   and picks the strongest messages either way.

A word and emoji list (`MoodWords`) labels every message first, instantly
and with no model, so Mood works even with no model installed. With a
model, the newest 150 messages worth a closer look are relabelled by it,
because it reads tone, sarcasm and Hinglish phrasing the list cannot.

Fine-tuning (LoRA) is possible later: it needs a labelled Hinglish dataset,
training on a computer, conversion to a LiteRT-LM file, and a new pinned
download. Do it only once an evaluation set shows prompting is not enough.

### Architecture

```
Assist "Mood" tab -> ImportViewModel.runAssist (works with no model) -> Assistant.mood
    Mood.byWords: every text message -> MoodWords.feel (emoji, words, negation, "bahut")
    with a model:
      Mood.worthChecking (newest first, skip "ok"/"haan") -> Mood.batches (30 or 6,000 chars)
      -> Prompts.mood -> TextGenerator (Sampling.LIST) -> Read.mood -> the model's label wins
    Mood.report: counts, days, members, brightest and darkest messages
-> AssistView.mood (memory only) -> AssistScreen MoodResult
```

| File | Responsibility |
|---|---|
| `core/assist/.../Generation.kt` | `Sampling` (temperature and token cap per task) and `TextGenerator` |
| `core/assist/.../Words.kt` | Word keys for matching: lower case, English stem, spelling skeleton, Hindi to English letters |
| `core/assist/.../ContextPicker.kt` | Message search with concepts, synonyms, IDF weights, question types; slices for long jobs |
| `core/assist/.../ChatContext.kt` | Prompt lines: date once per day, then `[n] 18:05 PERSON_2: text` |
| `core/assist/.../Prompts.kt` | Every prompt, now with worked examples, plus the mood prompt |
| `core/assist/.../Results.kt` | `Read.clean`, `Read.looping`, `Read.mood`, decision de-duplication |
| `core/assist/.../Mood.kt` | `Feeling`, `Labelled`, `MoodReport`; word layer, batching, the report |
| `core/assist/.../MoodWords.kt` | The word and emoji list with negation and intensifiers |
| `core/llm/.../LocalModel.kt` | `GenerateOptions` for one reply |
| `core/llm/.../LiteRtRuntime.kt` | Sampler, token caps, no-repeat-ngram, unlimited buffer, safe stop |
| `app/.../importing/ImportViewModel.kt` | `generatorOf` (options and loop guard); Mood runs without a model |
| `app/.../ui/screens/AssistScreen.kt` | The Mood tab and `MoodResult` |

### Kotlin and Android concepts used here

- **Temperature, top-k, top-p.** The model scores every possible next word;
  sampling picks one. Temperature near 0 almost always picks the top word
  (Python: `max(scores)`), higher spreads the choice (`random.choices` with
  flatter weights). Top-k and top-p limit the choice to the likeliest words.
- **`Flow.buffer(Channel.UNLIMITED)`** on a `callbackFlow` resizes the
  library's own queue (operator fusion) instead of adding a second one.
  C++: replacing a fixed-size ring buffer with a `std::deque`.
- **`takeWhile`** on a flow stops collecting when the condition fails, like
  `itertools.takewhile`. It does not stop the native generation, so the code
  then calls `model.cancel()`.
- **`enum class Feeling(val label: String, val valence: Int)`**: an enum
  whose values carry data, like a Python `Enum` with a tuple value.
- **`groupingBy { }.eachCount()`**: counts by key, like
  `collections.Counter(f(x) for x in xs)`.
- **`LinkedHashMap`** keeps insertion order, like a Python `dict`.
- **`checkNotNull(model) { "..." }`** throws `IllegalStateException` with the
  message when null, like `assert model is not None, "..."` that is never
  compiled out.
- **Inverse document frequency** `ln((N + 1) / (df + 0.5))`: a word in 2 of
  1,000 messages weighs about 6, one in 500 about 0.7.

### Alternatives and why not

- Fine-tuning: see above; later, with data.
- A separate sentiment classifier: another download, weak on Hinglish.
- JSON output for mood labels: one broken bracket loses the whole batch.
- Repetition penalty instead of no-repeat-ngram: it also discourages
  repeating tags, numbers and list formats, which answers need.

### How to test

JVM (no phone): `./gradlew :core:assist:test :app:testDebugUnitTest`.
Expected: 51 tests in `:core:assist` (new: `WordsTest`, `MoodTest`, more in
`ContextPickerTest`, `ReadTest`, `AssistantTest`), and `AssistFlowTest` (7).

On the S24+ (model installed), with a synthetic or your own chat:
1. **Ask** "report kab submit karna hai?" in a Hinglish chat. Expected: one
   to four short Hinglish sentences with [n] markers, no `**` or "Answer:",
   the same answer when asked twice.
2. **Ask** with a different spelling than the chat ("acha" vs "accha") or in
   Hindi script. Expected: the same sources as with the chat's spelling.
3. **Decisions**: expected fewer duplicates; "meet at 5" changed to "meet
   at 6" shows both.
4. **Reply**: three different drafts in the chat's style.
5. **Mood with no model** (delete the model or before installing): tap Mood,
   "Read the mood". Expected: instant result, "Read closely by the model:
   0 of N".
6. **Mood with the model**: expected progress "Parts read: x of y" (up to 5),
   then the mix, bars, days (newest first), members, warmest and hardest
   messages; tapping one opens the chat at it.
7. Leave and reopen the chat: the mood result is gone (memory only).

Edge cases: a chat with only media (Mood: "No messages to read"); sarcasm
("great, cancelled again" should be angry or sad with the model, may be
happy without); "not happy" and "tension nahi" are not counted as happy or
worried by the word list; Stop during Mood; a saved chat marked "Check
again" (refused, as for all of Assist).

### Flags

- **Security and privacy:** mood is an inference about people; it is kept in
  memory only, never saved, and shown with a disclaimer (PRIVACY_DESIGN,
  THREAT_MODEL T33). The model still receives tags only.
- **Performance:** Mood with a model is up to 5 calls of about 300 output
  tokens each. The loop guard runs on every streamed piece but is a substring
  search over at most a few thousand characters.
- **Technical debt:** the word list and synonym groups are hand-made and
  need upkeep. Prompt quality still has no on-phone evaluation set; build one
  from synthetic chats with known answers and known moods before any
  fine-tuning. `ImportViewModel` keeps growing; Assist should move to its
  own controller.

## 22. Names and links in answers, "Keep as it is", chat names (Phase 2, step 13c)

Decision record: [ADR 0021](docs/adr/0021-names-links-keep-as-is-chat-names.md).

### Purpose

Four fixes asked for after testing on the S24+:

1. AI answers showed tags such as PERSON_2 instead of names.
2. Links (and links to files) should come back when the person asks.
3. Review needed a third choice besides hiding a value or leaving the message
   out: keep the text as it is.
4. A saved chat should be able to have its own name.

### Why tags were still showing

- `Names.restore` matched only `PERSON_2`; small models also write
  "Person_2", "PERSON 2", "person-2" and "Person2".
- Only senders had names. People who are only mentioned (and ambiguous first
  names, which get their own tag) had nothing to put back.

### Architecture

```
temporary chat: LocalDisplay.namesAndLinks(kept messages)  -- PERSON and URL only
saved chat:     participants.display_name + shown_values   -- same two families
        |
        v
AssistView.values / FindView.values / SavedChatView.values  (memory only)
        |
        +-> Names.toTags(question, values)   people only -> the prompt has tags
        +-> Names.restore(text, values)      tolerant, one pass -> the screen
        +-> Names.found(text, values)        which links an answer gives -> Links list
```

| File | Responsibility |
|---|---|
| `core/assist/Names.kt` | Tolerant `restore`, `found`; `toTags` now uses every person's name, never links |
| `core/assist/ContextPicker.kt` | LINK and FILE question types; links and files listed even when no topic word matches; shared files are searchable by name |
| `core/assist/ChatContext.kt` | `fileName`, `isFile`; the model sees `<file: Notes.pdf>` |
| `core/assist/Prompts.kt` | Explains `<file: ...>`; "if asked for links or files, list every one" |
| `core/ingestion/Display.kt` | `namesAndLinks`: the one place that decides what may be shown over a tag |
| `core/ingestion/ReviewSession.kt` | `ReviewAction.KeepAsIs`, `ReviewPolicy.canKeepAsIs` and `needsConfirmToKeep`, `ReviewDecisions.keptAsIs` |
| `core/storage/Entities.kt`, `ChatDatabase.kt` | `conversations.custom_name`, table `shown_values`, schema version 3 with an automatic migration |
| `core/storage/ConversationStore.kt` | `save(..., shownValues, chatName)`, `shownValues`, `rename`; cleans and bounds everything |
| `app/importing/Saving.kt` | `SaveExtras`, `defaultChatTitle`, new shelf calls |
| `app/importing/ImportViewModel.kt` | `shownValues(session)` (cached per session), `setSaveName`, `renameSaved` |
| `app/ui/Links.kt` | `LinkRow` (Copy, Open), `Links.webUri` (http and https only), shared `copySensitive` |
| `app/ui/screens/*` | Links list under answers; name field on the save screen; Rename; "Keep as it is" with a second check for secrets |

### Kotlin and Android notes

- `Regex.replace(text) { m -> ... }` takes a function, like Python's
  `re.sub(pattern, fn, text)`. Doing every tag in one call means a restored
  link is never scanned again.
- `ConcurrentHashMap.getOrPut` caches one compiled pattern per set of tag
  families, like `functools.lru_cache` on a function that builds a regex.
- `Map - keys` (`shownValues(session) - names.keys`) returns a new map
  without those keys, like a Python dict comprehension that skips them.
- A Kotlin interface can give a function a body
  (`suspend fun rename(...): Boolean = false`), so test fakes that do not
  need it still compile. C++ analogy: a virtual function with a default
  implementation instead of a pure virtual one.
- Room `@Insert(onConflict = OnConflictStrategy.IGNORE)` is SQL's
  `INSERT OR IGNORE`: a value already stored for an alias is kept.
- An `Intent(ACTION_VIEW, uri)` with `CATEGORY_BROWSABLE` asks Android for an
  app that can open a web link (the browser). The app needs no internet
  permission for that; the browser does the fetching.

### Decisions and alternatives

- **Tolerant reading instead of a stricter prompt only.** Small models vary
  however clear the prompt is; reading "Person 2" correctly is cheap and
  tested. "person 2" in lower case with a space stays as written, because it
  is more often ordinary language.
- **Only names and links.** Phone numbers, emails and IDs are not needed to
  make answers readable, and storing them would make a stolen phone worse.
- **The store filters values itself.** `ConversationStore.save` drops every
  alias family except PERSON and URL, and every alias that is not in the saved
  messages, whatever the app passes (defence in depth).
- **"Keep as it is" next to "Hide", not next to "This is not private".** The
  two would do the same thing on screen; "not private" stays the low-risk
  correction, "keep as it is" the informed choice, counted apart.
- **No tap-to-open inside answer text.** A separate Links list shows the
  whole link and an explicit Open button.

### How to test

Unit tests (no phone):

```
./gradlew :core:assist:test :core:ingestion:test :app:testDebugUnitTest
```

- `LanguageAndNamesTest`: loose tags become names; "every person 2 slices"
  stays; a restored link that contains "PERSON_1" is not changed again;
  `found` lists links in order; `toTags` never touches links.
- `ContextPickerTest`: "give me all the links", "send the drive link" and
  "links bhejo" reach the link messages; a topic match comes first; "send the
  physics pdf" finds the shared file; file names in prompt lines.
- `ReviewSessionTest`: keep as it is survives the final full check, is
  counted apart, can be undone, works "everywhere", is refused for unknown
  findings; secrets need a second yes; `namesAndLinks` never returns a phone.
- `SavingFlowTest`: a typed chat name and the link reach the shelf; the open
  chat shows the link; rename updates the title; a blank name keeps the
  members' names.
- `AssistFlowTest`: the link never reaches the prompt; "Url 1" and "Person 2"
  in the model's answer come back as the link and the name.

Device tests (`:core:storage:connectedDebugAndroidTest`, run by CI):
`linksAndNamesOfPeopleMentionedAreKeptOnlyForTheirTagsAndGoWithTheChat` and
`aChatCanBeRenamedAndGoBackToItsDefaultTitle`.

On the S24+:

1. Import a chat that has a link and a name mentioned by someone who never
   writes. Ask "give me all the links": the answer lists them and a Links list
   appears under it with Copy and Open. Ask "what did <that name> say": the
   answer shows the name, not a tag.
2. Import a chat with a phone number written in words ("nine eight seven
   ..."): review offers Hide, Keep as it is, Leave this message out. Keep as it
   is, finish: the number stays in the saved text. Try a card number: a
   second question appears first.
3. Save a new chat with a name: Home lists it by that name. Open it, Rename,
   clear the name: the members' names come back.
4. Open a chat saved before this update: it opens normally (database version
   3). Its links show as tags until another export is added.

Edge cases and expected results:

| Case | Expected |
|---|---|
| The model writes "Person 2", "person-2" or "PERSON 2" | The name is shown |
| The model writes "person 2" (lower case, space) | Left as written |
| A tag with no stored value (PHONE_1, EMAIL_1) | Stays a tag |
| A link without http(s) ("example.com/x", "intent:...") | Copy only, no Open |
| A link longer than 2,048 characters | Not saved; shown as a tag in a saved chat |
| A chat name with line breaks or over 80 characters | One line, cut at 80 |
| "Keep as it is" on text that looks like a tag (someone typed "PERSON_1") | Not offered |
| A chat saved before this update | Opens; no names of people mentioned or links until the next export |

### Flags

- **Security:** saved chats now keep names of people mentioned and links
  (THREAT_MODEL T34), and kept-as-is text can include a secret the person
  confirmed (T35). Both stay encrypted on the phone. Any future off-phone
  feature must scan the text again before it leaves.
- **Performance:** `namesAndLinks` is one regex pass over the kept messages
  (tens of milliseconds for 50,000 messages), done once per session and
  cached. Restoring is one pass per string drawn, with the pattern compiled
  once.
- **Technical debt:** the 3.json schema file was written by a script from
  2.json (the Android SDK is not available where this was built); CI's schema
  check compares it with what Room generates. Mentioned names are only as
  good as the masking engine's name detection.

## 23. Questions about people, timetable dates, smarter work sharing (Phase 2, step 13d)

Decision record: [ADR 0022](docs/adr/0022-people-questions-timetable-work-share.md).

### Purpose

Three things asked for after testing on the S24+:

1. Questions like "who is most responsible", "who is taking the lead on
   merchandise" and "who is rude" got keyword search and quotes, not
   judgements.
2. The timetable should be more useful.
3. Share work should be more useful.

### Architecture: count in code, explain with the model

```
question --Names.toTags--> People.question()  (trait, least?, topic, compared members)
              | null: an ordinary question -> ContextPicker + Prompts.ask (unchanged)
              v
       People.rank(all messages in the period)
         for each message: People.cues() -> (who, Signal) pairs   [Cues.kt patterns]
         weights[trait] -> score per person, 3 strongest messages each
              v
       Prompts.people(counts + ~12 evidence messages)  ->  model judgement citing [n]
              v
       Answer(text, sources, read, people = PeopleRanking)  ->  screen: judgement + ranking + evidence
```

The design principle: a small model is good at "read these 12 messages and
explain" and bad at "find the pattern in 2,000 messages". So code does the
counting over every message, which is exact, instant and the same on every
phone. The model gets only the summary. That is also why people answers work
with no model: the ranking is the answer.

New files in `core/assist`:

| File | Responsibility |
|---|---|
| `Cues.kt` | Regex patterns for what a message does: promise, done, missed, follow-up, plan, assignment, offer, rude, dismissive, thanks, laugh, to-do. English and Hinglish. One place to extend. |
| `People.kt` | Reads people questions, counts cues per person, weighs them per trait, picks the evidence. |
| `Dates.kt` | Dates and times in messages, resolved from the day the message was sent. |
| `Schedule.kt` | Checks timetable rows: real dates, sorting, past and clash marks, rows straight from the chat. |

Changed: `WorkShare.kt` (claims, topic fit, reasons, `move`, `findTasks`),
`Assistant.kt` (people path, new timetable flow), `Prompts.kt` (`people`, and
`timetable` with worked-out dates), `Results.kt` (`Answer.people`, new `Slot`
fields), and `ContextPicker.kt` (`topicMatcher`, and synonyms such as merch,
merchandise, tshirt and hoodie).

### Kotlin concepts used here

- **`enum class Signal` with a `Map<Trait, Map<Signal, Double>>`**: a lookup
  table of weights, like a Python `dict` of `dict`s. Changing how a trait is
  judged means changing one number, not code.
- **`groupingBy { it.signal }.eachCount()`**: counts by key, like Python's
  `collections.Counter(e.signal for e in hits)`.
- **`partition { it.past }`**: splits one list into two by a test, like
  `[x for x in l if p(x)], [x for x in l if not p(x)]`, in one pass.
- **`(?<![\p{L}\p{N}])...(?![\p{L}\p{N}])`** in `Cues.words`: a word boundary
  that also works for Devanagari, where `\b` (ASCII word characters only, as
  in Python's `re.ASCII`) does not.
- **`Duration.between(a, b) <= REPLY_WINDOW`**: `java.time` compares durations
  directly, like `b - a <= timedelta(minutes=60)` in Python.
- **`data class Slot(..., val date: LocalDate? = null)`**: new fields with
  defaults keep every old `Slot(...)` call compiling. This is like Python
  keyword arguments with defaults.

### Data flow details

- **Who gets credit.** Most cues count for the sender. Thanks and laughs count
  for the person thanked or laughed at: a tag in the message, or else the
  previous speaker if they wrote within an hour. "Answered" means the message
  came right after someone else's question and is not a question itself.
- **Topic.** With a topic, a message counts if it matches the topic or is one
  of the 2 messages after a match. That is how "ok main kar dunga" in reply to
  "merch ka order kaun karega?" counts. The person who opens the topic after a
  6-hour gap gets STARTED.
- **Least questions.** "Laziest" and "least responsible" rank from the bottom,
  but only among people with at least 5 messages, because silence is not
  evidence.
- **Timetable.** `Dates.plans` -> topic filter -> the model gets the plan
  messages plus the best matches, and "[n] = date" lines ->
  `Read.timetable(text, context)` reads an optional `[n]` cell ->
  `Schedule.finish(rows, messages, today)`.
- **Work split.** For each task: a claim (a promise message matching at least
  half the task's subject words) wins. Otherwise the member with the lowest
  `(given + 1) / (weight * (1 + 0.6 * ln(1 + fit)))` gets it.

### Alternatives considered

These are covered in ADR 0022. In short:
- whole-chat prompts do not fit the model's window;
- a summary per member takes minutes on the phone;
- a toxicity model is another download and weak on Hinglish;
- calendar permission is not needed when the insert screen works.

### Testing

Unit tests (JVM):
- `PeopleTest`: question reading in English and Hinglish, topic scoping,
  responsible, rude, funny and helpful rankings, prompts carrying tags only,
  citations checked, and the ranking with no model.
- `DatesTest`: relative words from the send date, Hindi weekdays, absolute
  dates, half past, morning and evening, and things that are not dates ("10
  marks", "1-2 hours", "I am"). It also covers timetables without a model
  (sorted, past, clash) and with one (topic filter, worked-out dates in the
  prompt).
- `WorkShareTest`: finding tasks, claimed tasks, topic fit, moving a task.
- `AssistFlowTest`: a people question, a timetable and found tasks with no
  model installed.

On the S24+, open a real group chat, then Assist:

| Try | Expected |
|---|---|
| Ask "who is most responsible" | A short judgement (with a model), then a ranking. Each person has counts such as "Reported work done 5" and up to 3 messages that open in the chat. |
| Ask "who is taking the lead on merchandise" | Only merch talk counts. The organiser, who gives jobs, proposes and follows up, comes first. |
| Ask "who is rude" in a calm chat | "No clear signs", or low counts, with the note about what cues miss. |
| Ask "kaun sabse funny hai" | Ranked by laughs received. |
| Ask "who is coming tomorrow" | An ordinary answer, not a ranking. |
| Timetable, "exam timetable" | Real dates, earliest first. Past rows sit under "Already past", and clashes are marked. "Add to calendar" opens the calendar app filled in. |
| Timetable with no model installed | Rows straight from the chat's dates. |
| Share work, then **Find tasks in chat** | To-dos are added to the box. |
| Share out the tasks | Each task shows why it went there. Tap a task to move it. |

Edge cases:
- If nobody wrote anything in the period, the screen shows the "no clear
  signs" card.
- A question naming two members ("Ravi or Meena, who is more responsible")
  ranks only those two.
- Very long chats are fine: the counting is linear and runs on the worker
  thread.

### Flags

- **Accuracy:** cues are word patterns. They miss sarcasm and inside jokes,
  and they can count "done" (meaning "agreed") as work done. The evidence on
  screen is the guard. Extend `Cues.kt` when real chats show misses.
- **Fairness:** "rude" and "lazy" judge people. The prompt forbids insults,
  the note under each answer says what is missed, and nothing is saved
  (T36).
- **Privacy:** Add to calendar sends one row's text to the calendar app, only
  on a tap and through its review screen (T37).
- **Performance:** `People.rank` reads every message once, plus at most 3
  earlier messages each. On a 20,000-message chat that takes milliseconds on
  the worker thread. `WorkShare` topic fit is tasks x 400 messages x words,
  which is also fine.
- **Technical debt:** "kal" is always read as tomorrow, and a time from 1 to 7
  with no am or pm as evening. Both are documented guesses.

## 24. Screen recording setting, subtasks from one task (Phase 2, step 13e)

Decision record: [ADR 0023](docs/adr/0023-screen-capture-setting-and-subtasks.md).

**Screen capture.** `ui/ScreenCapture.kt` stores one boolean in
`SharedPreferences` and adds or clears `FLAG_SECURE` on the window.
`MainActivity.onCreate` sets `FLAG_SECURE`, then applies the saved choice before anything is drawn. Capture is allowed by default (`ScreenCapture.DEFAULT = true`, Swastika's request). The
home screen's switch (`ScreenCaptureSwitch`) asks for confirmation before
turning protection off. `findActivity()` unwraps a Compose `LocalContext` to
its Activity. It is `tailrec`: the compiler turns the recursion into a loop,
much like hand-written iteration in C++.

**Subtasks.** `Assistant.subtasks` follows these steps:
1. `ContextPicker.forQuestion(goal)` finds what the chat says about the task.
2. `Prompts.subtasks` builds the prompt. When the person gave a rule, it asks
   for the format "subtask | PERSON_n", limited to the allowed members.
3. `Read.subtasks` keeps only those names.
4. `WorkShare.split(..., criterion, fixed)`. `fixed` holds the rule's choices
   (`Why.RULE`). `Criterion.EVEN` hands tasks out in turn (`Why.EVEN`).
   `EXPERIENCE` raises the topic-fit bonus from 0.6 to 3.0.

Python analogy: `fixed` is a `dict` of pre-placed items, and the rest go
through a priority queue keyed by the criterion.

**Testing (S24+).**
- Fresh install: screen recording shows the app at once (on by default).
- Home: turn off "Allow screenshots and screen recording". Recording is blank
  and Recents shows a blank card. Restart the app: still blank. Turn it on and
  confirm: recording works again.
- Assist, then Share work: type "organise the farewell party", pick "Evenly"
  and run "Break into subtasks and assign". Expect 3 to 8 subtasks in the
  list, shared one each in turn and marked "Shared evenly".
- Add the rule "food to Ravi" and run it again. Expect the food subtasks with
  Ravi, marked "Given by your rule".

**Flags.**
- **Security:** capture is ON by default (your choice), so anyone recording or
  screen-sharing sees original messages and names. Turn it off before using
  real chats around others (T38).
- **Accuracy:** a 2B model can produce vague subtasks. The list is editable,
  and the rule is applied only within valid members.

## 25. Cloud AI with your own key, no server (Phase 2, step 14a)

Decision record: [ADR 0024](docs/adr/0024-cloud-ai-own-key-no-server.md).

**Purpose.** Assist can use a cloud model (Claude or Gemini) instead of the
on-device Gemma when the person turns it on and saves their own API key. It
is off by default. The phone talks straight to the provider, with no server
of ours in between.

**Architecture.**

```
Assist (VM) --TextGenerator--> CloudGenerator (core:cloud)
                                 1. OutgoingCheck: residual scan of the masked prompt
                                 2. Unmasker.reveal (UNMASKED only: names, links)
                                 3. ClaudeClient -> HttpTransport (HTTPS, host allow list)
                                 4. stream text_delta pieces -> screen
                                 5. Unmasker.hide (reply back to tags)
key: ApiKeyVault (core:storage, Keystore AES-GCM) <- AppCloudAccess (app)
```

**Files.**

| File | Responsibility |
|---|---|
| `core/cloud/CloudProvider.kt` | Providers and their single allowed host; `SendMode` (MASKED, UNMASKED). |
| `core/cloud/HttpTransport.kt` | One POST with a streamed reply. `UrlConnectionTransport` refuses anything but HTTPS to an allowed host and follows no redirects. |
| `core/cloud/Json.kt` | A small JSON writer and reader, with depth and size limits. No library. |
| `core/cloud/SseStream.kt` | What every provider shares: the read loop, stop and cancel handling, failure kinds, and the system text. |
| `core/cloud/ClaudeClient.kt` | Builds the Messages API request and reads the server-sent events. |
| `core/cloud/GeminiClient.kt` | Builds the `streamGenerateContent` request (`gemini-3.8-flash`) and reads its chunks. Skips thought parts. |
| `core/cloud/OutgoingCheck.kt` | The last privacy check, plus `Unmasker` for unmasked mode. |
| `core/cloud/CloudGenerator.kt` | All of the above behind `TextGenerator`. |
| `core/cloud/CloudException.kt` | A closed list of failure kinds. Never holds text or the key. |
| `core/storage/ApiKeyVault.kt` | Encrypted key files, one per provider. |
| `core/storage/ApiKeyVaultFactory.kt` | The Android factory (Keystore, noBackupFilesDir). |
| `app/.../importing/CloudAccess.kt` | What the VM needs: the current choice and a generator. |
| `app/.../cloud/AppCloudAccess.kt` | The settings in preferences, and the key in the vault. |
| `app/.../ui/screens/CloudCard.kt` | The home-screen card: switch, key, masked or unmasked. |
| `res/xml/network_security_config.xml` | No plain HTTP; system CAs only. |

**How a request works.**
1. `openAssist` reads `cloud.current()`. With cloud on, no local model is
   loaded and the badge reads "Cloud: Claude, masked".
2. `runAssist` and `splitAssistGoal` call `generatorFor`. The first run on an
   open chat sets `cloudAsk`, and the dialog appears. `allowCloud()` runs it.
3. `CloudGenerator.generate` runs on `Dispatchers.IO`, a pool of threads for
   blocking I/O, like Python's `run_in_executor`. Cancelling the coroutine
   stops reading at the next line of the stream.
4. Server-sent events are plain text, one `data: {json}` line per event.
   Python analogy: `for line in response.iter_lines()`. Only
   `content_block_delta` with `text_delta` is shown. `message_delta` brings
   the stop reason, and "refusal" means the model declined.

**Kotlin notes.**
- `fun ApiKeyVault.Companion.forApp(...)` is an extension on the companion
  object, which acts like a class's static methods. It is declared in a
  separate file, so the vault's logic compiles and tests on the plain JVM.
  It is like a C++ free function that is a friend of the class.
- `Any?.field("a", "b")` walks parsed JSON the way `d.get("a", {}).get("b")`
  does in Python.

**Testing (S24+), Gemini (free):**
1. Open aistudio.google.com on the phone, tap "Get API key" and create a key.
   It starts with "AQ." (Google's current key format). Older keys start with
   "AIza" and still work if Google has not retired them. Use "Copy key" to copy
   the whole key, not the shortened one in the list.
2. On the home screen, under Cloud AI, pick "Gemini (Google)", paste the key,
   tap "Save key" and turn the switch on. The card warns about the free tier.
3. In Assist, the badge reads "Cloud: Gemini, masked". The consent dialog
   includes the free-tier note.

**Testing (S24+), Claude:**
1. In the Claude Console, create an API key, or sign in with
   `ant auth login` on a computer to manage keys. Never paste a key into a
   chat or an issue.
2. Home screen, "Cloud AI: Claude (Anthropic)":
   - Paste the key and tap "Save key". Expect "Key saved", with the field gone.
   - Turn the switch on.
3. Open a chat, then Assist. Expect the badge "Cloud: Claude, masked".
   - Ask a question. The dialog appears. Tap "Send". The answer streams in.
   - Ask again. There is no dialog this time (once per open chat).
4. Ask "call 98xxxxxxxx" with a real-looking 10-digit number. Expect "Nothing
   was sent: the text still looked private".
5. Edge cases:
   - With airplane mode on, expect "No connection to the provider".
   - With a wrong key (a fake one that starts with sk-ant-), expect "The
     provider did not accept your key".
6. Choose "Send real names and links" and confirm. The badge reads "names".
   The answer shows real names, which the app sees as tags.
7. Tap "Delete key". The switch turns off, and Assist uses the phone model
   again.

**Flags.**
- **Security:**
  - The key lives in memory as a `String` during a request. Java strings
    cannot be wiped, and this is accepted for a short-lived request.
  - Keystore protects the key at rest. It is not protected from malware on a
    rooted phone (out of scope).
- **Privacy:** the outgoing check lets LOW and MEDIUM findings through
  (ADR 0024). Unmasked mode sends names. Both are documented choices.
- **Cost:** requests are billed to the person's own account. `effort` "low"
  for drafts and "medium" otherwise keeps cost down. The adaptive-thinking
  budget is `MAX_TOKENS = 16000`.
- **Technical debt:**
  - Gemini and ChatGPT adapters come next.
  - The JSON reader is minimal. If more of the API is needed, switch to the
    official SDK (ADR 0024).

## 26. Settings screen and a new Home (Phase 2, step 14b)

**Why:** Home had grown into a list of switches. Screen capture, cloud AI and
the model button sat above the chats, and every saved chat was always open.

**What changed**

| File | Responsibility |
|---|---|
| `ui/screens/SettingsScreen.kt` | New screen with four groups. **AI** has the on-device model row (shows "Ready: Gemma 4 E2B" and opens the model screen) and the cloud AI card. **Privacy** has the screen-capture switch. **Data** has "Delete all saved chats", shown only when there are some. **About** says what stays on the phone. |
| `ui/screens/HomeScreen.kt` | Hero (logo, app name, tagline), "Open chat export", saved chats as one section that opens and closes (closed by default), four feature tiles, and the export guide only until the first chat is saved. The top bar has the "On device" or "Cloud: Gemini" badge and a Settings button. |
| `ui/components/Brand.kt` | `AppLogo` (drawn with Canvas, so no image file), `AppWordmark` (app name in the display serif, last word in mint) and `FeatureTile`/`TileRow`. |
| `ui/theme/Theme.kt` | `Wordmark` text style using DM Serif Display. |
| `res/font/dm_serif_display.ttf` | The display font, bundled. SIL Open Font License, text in `docs/licenses/DM-Serif-Display-OFL.txt`. |
| `importing/ImportState.kt`, `ImportViewModel.kt` | `Screen.Settings` and `openSettings()`, which also reads which model is installed. |

**Navigation:** Home, then Settings, then the model screen. Back goes one step
at a time (the back stack, like a Python list used as a stack).

**Decisions**
- *Bundled font vs. a downloadable Google font:* bundled. A downloadable font
  is fetched by Play services at run time. Bundling costs about 75 KB of APK
  and keeps the "nothing is fetched unless you turn on cloud AI" promise.
  Only the wordmark uses it. Everything else keeps the system font for
  readability.
- *Canvas logo vs. a PNG:* Canvas is sharp at every size and uses the theme
  colours. A vector drawable would also work. Canvas keeps it next to the
  colours.
- *Emoji in feature tiles vs. an icon library:* emoji, because the Material
  icons artifact is a new dependency for four glyphs. The emoji are
  decorative and TalkBack skips them.
- *Saved chats closed by default:* the count and "needs a check" line are
  visible without opening it, so nothing important is hidden.

**How to test (S24+)**
1. Fresh install: Home shows the logo, "Chats Made Easier" in the serif with
   "Easier" in mint, the tagline, the button, the four tiles and the export guide.
2. Save a chat: Home shows "Saved chats: 1", closed. Tap it and the list
   opens. The export guide is gone.
3. Tap Settings. Check the model row ("Not added yet" or "Ready: ..."), the
   cloud card, the capture switch and Delete all. Tap the model row and then
   go back. You return to Settings, then to Home.
4. Turn cloud AI on in Settings and go back. The Home badge says "Cloud: Gemini"
   or "Cloud: Claude".
- Unit test: `ModelFlowTest` "settings shows the installed model...".
- Device test: `MainActivityTest.settingsHoldsTheSwitchesThatLeftHome`.

**Flags**
- *Performance:* Home reads the cloud setting from SharedPreferences once
  per composition (a small file, cached by Android after the first read).
- *Technical debt:* the logo is not yet the launcher icon. That needs
  adaptive-icon XML and is a separate step.
