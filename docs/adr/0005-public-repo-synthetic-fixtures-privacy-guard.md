# 0005. Keep the repository public, with synthetic fixtures and a privacy guard

- Status: Accepted
- Date: 2026-12-10

## Context

The owner chose to keep the repository public for now. The app processes
some of the most private data people have. One careless commit of a real chat,
a database, a tag map or an API key would be permanent: deleting it later
does not remove it from git history, forks or caches.

## Options considered

1. **Private repository.** Removes most of the exposure; the owner prefers public for now.
2. **Public, relying on `.gitignore` and care.** `.gitignore` is bypassed by `git add -f`
   and does not look inside files.
3. **Public, with GitHub secret scanning and push protection only.** Catches known
   provider key formats, but not phone numbers, Aadhaar, chat exports or tag maps.
4. **Public, with 3 plus a project-specific guard in CI and an optional pre-commit hook.**

## Decision

Option 4. GitHub secret scanning and push protection stay on. A small
standard-library Python script (`tools/privacy_guard/guard.py`) runs in CI on
every pull request and push to `main`. It checks file names and types,
contents (keys, credentials, emails outside reserved domains, Indian and
international phone numbers, checksum-valid Aadhaar and card numbers, PAN,
UPI IDs, pasted chat exports), file size, and every commit in the PR, not just
the final state. `main` requires the check to pass.

All fixtures are synthetic and named `synthetic_*`. Checksum-valid synthetic
values must be listed in a reviewed allowlist.

Python was chosen over a third-party scanner (for example gitleaks) because it
adds no external dependency or downloaded binary, the owner already knows
Python, and the rules are specific to this app.

## Consequences

- The guard can produce false positives (for example a 13-digit timestamp that
  happens to pass the card checksum). The fix is an allowlist entry, visible in review.
- The guard cannot prove a chat is synthetic; it catches accidents, not intent.
  The PR checklist and review remain necessary.
- If the repository is made private later, the guard stays: private data
  should not be in a private repository either.
