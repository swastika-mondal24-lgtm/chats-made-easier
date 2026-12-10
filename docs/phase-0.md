# Phase 0: Foundations

Phase 0 produces a clean, safe, buildable project and no app features.
It ships as two pull requests, each reviewed and merged by the project owner
before the next one starts. Phase 1 does not start until every criterion
below is met.

## PR 1: Repository hygiene

| # | Criterion | How it is checked |
| --- | --- | --- |
| 1.1 | `privacy-guard` workflow passes on the PR | GitHub Actions check is green |
| 1.2 | The guard's own unit tests pass (25 tests) | `python3 -m unittest discover -s tools/privacy_guard -p "test_*.py" -v` |
| 1.3 | The guard reports the repository clean | `python3 tools/privacy_guard/guard.py tree` prints `privacy guard: clean` |
| 1.4 | The guard blocks a planted problem | Commit a file containing a fake key on a scratch branch; CI fails |
| 1.5 | GitHub secret scanning and push protection are on | Settings, Code security: both enabled |
| 1.6 | `main` is protected: PRs only, `privacy-guard` required, no force push, no deletion | Settings, Branches |
| 1.7 | Documents exist and are reviewed: README, DEVELOPERS_GUIDE, PRIVACY_DESIGN, THREAT_MODEL, ADRs 0001 to 0007, PR template, fixtures README | Owner reads them in the PR |

## PR 2: Android project skeleton

| # | Criterion | How it is checked |
| --- | --- | --- |
| 2.1 | A clean checkout builds with no manual steps beyond installing Android Studio | `git clone`, then `./gradlew assembleDebug` succeeds |
| 2.2 | Every dependency and plugin version is pinned in one version catalog; no `+` or `latest` versions | Review of `gradle/libs.versions.toml`; CI fails on dynamic versions |
| 2.3 | The Gradle wrapper is pinned and its download is checksum-verified | `distributionSha256Sum` set in `gradle-wrapper.properties` |
| 2.4 | CI runs build, unit tests, Android Lint, ktlint and detekt on every PR | GitHub Actions checks green |
| 2.5 | At least one real unit test runs in CI | Test report shows 1 or more tests executed, 0 failures |
| 2.6 | The app installs and launches on the reference device (Galaxy S24+) | Owner installs the debug APK from Android Studio; the Hello screen appears; no crash in 3 cold launches |
| 2.7 | The merged manifest declares **no** permissions, `INTERNET` included | Android Studio, Merged Manifest tab, or `apkanalyzer manifest permissions` prints nothing |
| 2.8 | No analytics, telemetry, crash-reporting or ads SDKs | `./gradlew :app:dependencies` reviewed; only AndroidX, Kotlin and Compose libraries |
| 2.9 | `allowBackup` is false and data-extraction rules exclude everything | Merged manifest and `data_extraction_rules.xml` |
| 2.10 | Release builds are minified (R8) | `isMinifyEnabled = true` for `release` |

**Out of scope for "reproducible":** bit-for-bit identical APKs across
machines. That needs extra tooling with little benefit at this stage. Here,
reproducible means a clean checkout produces a working build with exactly the
pinned versions, on any machine.

**Reference device, not minimum device.** The Galaxy S24+ is where
features are tested and benchmarked. It does not set the minimum
requirements; the minimum SDK and the model choice for smaller phones are
decided separately (see ADR 0003).
