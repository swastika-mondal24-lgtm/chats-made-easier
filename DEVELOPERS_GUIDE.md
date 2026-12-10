# Developer's guide

This guide grows with the project. Each pull request that adds a module, a
concept or a decision adds a section here. The goal is that you can explain
and debug every major part of the app without the AI that helped write it.

Last updated: Phase 0, PR 1 (repository hygiene).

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

## 6. Kotlin and Android concepts

Starts in Phase 0, PR 2 (Gradle, modules, Compose, the manifest).
