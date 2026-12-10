#!/usr/bin/env python3
"""Privacy guard: stops secrets and private chat data from entering this repository.

Why this exists
---------------
The repository is public. GitHub's own secret scanning and push protection catch
well-known API key formats, but they know nothing about this app's private data:
WhatsApp exports, phone numbers, Aadhaar or PAN numbers, databases, or the
pseudonymisation map (alias -> real name). This script covers that gap.

It cannot prove that a chat is synthetic. It catches the common accidents:
committing a real export, a database, a key, or a real contact detail.

Modes
-----
  guard.py tree               scan every tracked file (what CI runs on each PR)
  guard.py staged             scan files staged for commit (the pre-commit hook)
  guard.py history BASE HEAD  scan every line added by the commits in BASE..HEAD,
                              so a secret added and then deleted in a later commit
                              is still caught (git history is public too)

Exit codes: 0 clean, 1 findings, 2 usage or git error.

Only the Python standard library is used, so CI needs nothing installed.
Findings never print the matched value in full, because CI logs are public.
"""

from __future__ import annotations

import os
import re
import subprocess
import sys
from dataclasses import dataclass
from pathlib import PurePosixPath

# ----------------------------------------------------------------------------
# Configuration
# ----------------------------------------------------------------------------

MAX_FILE_BYTES = 5 * 1024 * 1024  # 5 MB: models and databases are far larger

FIXTURES_DIR = "testing/fixtures/"
ALLOWLIST_PATH = "tools/privacy_guard/allowlist.txt"

# Files whose *content* is not scanned. The allowlist necessarily contains the
# synthetic values it allows, so scanning it would always fail.
CONTENT_EXEMPT_PATHS = {ALLOWLIST_PATH}

FORBIDDEN_EXTENSIONS = {
    # databases
    ".db", ".db-journal", ".db-wal", ".db-shm", ".sqlite", ".sqlite3", ".realm",
    # keys and certificates
    ".jks", ".keystore", ".p12", ".pfx", ".pem", ".key",
    # on-device model files
    ".gguf", ".litertlm", ".tflite", ".task",
    # media and contacts from exports
    ".opus", ".vcf",
    # build artifacts and heap dumps (heap dumps contain whatever was in memory)
    ".apk", ".aab", ".hprof",
}

FORBIDDEN_FILENAMES = {
    "local.properties", "google-services.json", "googleservice-info.plist",
    "keystore.properties", "signing.properties", "secrets.properties", ".env",
}

# Data-file extensions for the tag-map rule. Source code such as TagMap.kt is
# fine; a serialised map (tagmap.json) is not.
DATA_EXTENSIONS = {".json", ".csv", ".tsv", ".txt", ".yaml", ".yml", ".xml", ".properties"}

TAG_MAP_NAME = re.compile(r"tag[_-]?map|alias[_-]?map|pseudonym.*map", re.IGNORECASE)
WHATSAPP_EXPORT_NAME = re.compile(r"whatsapp[ _-]?chat", re.IGNORECASE)

# A file outside the fixtures folder with this many lines that look like
# WhatsApp export headers is treated as a pasted chat. Single example lines
# inside unit tests stay allowed.
EXPORT_LINE_THRESHOLD = 5


@dataclass(frozen=True)
class Finding:
    path: str
    line: int  # 0 when the finding is about the file itself
    rule: str
    detail: str

    def render(self) -> str:
        where = f"{self.path}:{self.line}" if self.line else self.path
        return f"{where}: [{self.rule}] {self.detail}"


# ----------------------------------------------------------------------------
# Checksums used to cut false positives on numbers
# ----------------------------------------------------------------------------

def luhn_valid(digits: str) -> bool:
    """Payment card checksum. Random 16-digit numbers pass only 1 time in 10."""
    total = 0
    for i, ch in enumerate(reversed(digits)):
        d = int(ch)
        if i % 2 == 1:
            d *= 2
            if d > 9:
                d -= 9
        total += d
    return total % 10 == 0


_VERHOEFF_D = [
    [0, 1, 2, 3, 4, 5, 6, 7, 8, 9], [1, 2, 3, 4, 0, 6, 7, 8, 9, 5],
    [2, 3, 4, 0, 1, 7, 8, 9, 5, 6], [3, 4, 0, 1, 2, 8, 9, 5, 6, 7],
    [4, 0, 1, 2, 3, 9, 5, 6, 7, 8], [5, 9, 8, 7, 6, 0, 4, 3, 2, 1],
    [6, 5, 9, 8, 7, 1, 0, 4, 3, 2], [7, 6, 5, 9, 8, 2, 1, 0, 4, 3],
    [8, 7, 6, 5, 9, 3, 2, 1, 0, 4], [9, 8, 7, 6, 5, 4, 3, 2, 1, 0],
]
_VERHOEFF_P = [
    [0, 1, 2, 3, 4, 5, 6, 7, 8, 9], [1, 5, 7, 6, 2, 8, 3, 0, 9, 4],
    [5, 8, 0, 3, 7, 9, 6, 1, 4, 2], [8, 9, 1, 6, 0, 4, 3, 5, 2, 7],
    [9, 4, 5, 3, 1, 2, 6, 8, 7, 0], [4, 2, 8, 6, 5, 7, 3, 9, 0, 1],
    [2, 7, 9, 3, 8, 0, 6, 4, 1, 5], [7, 0, 4, 6, 9, 1, 3, 2, 5, 8],
]


def verhoeff_valid(digits: str) -> bool:
    """Aadhaar checksum (the Verhoeff algorithm)."""
    c = 0
    for i, ch in enumerate(reversed(digits)):
        c = _VERHOEFF_D[c][_VERHOEFF_P[i % 8][int(ch)]]
    return c == 0


# ----------------------------------------------------------------------------
# Content rules
# ----------------------------------------------------------------------------
# Some patterns are assembled from pieces so that this file does not match
# its own rules when the guard scans the repository.

_BEGIN = "-----" + "BEGIN"

SECRET_PATTERNS: list[tuple[str, re.Pattern[str]]] = [
    ("private-key", re.compile(_BEGIN + r" (?:[A-Z]+ )*PRIVATE KEY-----")),
    ("aws-access-key", re.compile(r"\b(?:AKIA|ASIA)[0-9A-Z]{16}\b")),
    ("anthropic-api-key", re.compile(r"\bsk-ant-[A-Za-z0-9_\-]{20,}")),
    ("openai-api-key", re.compile(r"\bsk-(?:proj-)?[A-Za-z0-9]{32,}")),
    ("google-api-key", re.compile(r"\bAIza[0-9A-Za-z_\-]{35}\b")),
    ("github-token", re.compile(r"\b(?:gh[pousr]_[A-Za-z0-9]{36}|github_pat_[A-Za-z0-9_]{50,})\b")),
    ("slack-token", re.compile(r"\bxox[abprs]-[A-Za-z0-9\-]{10,}")),
]

# key = "value" style assignments of credentials. Placeholders are allowed.
GENERIC_SECRET = re.compile(
    r"(?i)\b[\w.]*(?:api[_\-]?key|secret|passw(?:or)?d|token|credential)[\w.]*\s*[:=]\s*[\"']([^\"'\s]{12,})[\"']"
)
PLACEHOLDER_HINTS = ("example", "placeholder", "changeme", "your_", "your-", "xxxx",
                     "${", "<", "dummy", "fake", "redacted", "sample")

EMAIL = re.compile(r"\b[A-Za-z0-9._%+\-]+@([A-Za-z0-9\-]+(?:\.[A-Za-z0-9\-]+)*\.[A-Za-z]{2,})\b")
ALLOWED_EMAIL_DOMAINS = {"example.com", "example.org", "example.net",
                         "users.noreply.github.com"}
ALLOWED_EMAIL_TLDS = (".example", ".test", ".invalid", ".localhost")
ALLOWED_EMAILS = {"git@github.com", "noreply@github.com", "noreply@anthropic.com"}

# Indian mobile numbers: 10 digits starting 6-9, optional +91 / 91 / 0 prefix,
# optional single space or hyphen after the fifth digit.
INDIAN_MOBILE = re.compile(r"(?<![\w+])(?:\+?91[\s\-]?|0)?([6-9]\d{4})[\s\-]?(\d{5})(?![\w])")
# Other international numbers written in E.164 style.
INTERNATIONAL = re.compile(r"(?<![\w+])\+(?!91)(\d{1,3})[\s\-]?(\d[\d\s\-]{7,14}\d)(?![\w])")

AADHAAR = re.compile(r"(?<![\w])([2-9]\d{3})[\s\-]?(\d{4})[\s\-]?(\d{4})(?![\w])")
PAN = re.compile(r"\b[A-Z]{3}[ABCFGHLJPT][A-Z]\d{4}[A-Z]\b")
CARD = re.compile(r"(?<![\w])(\d(?:[\s\-]?\d){12,18})(?![\w])")
UPI_HANDLES = ("okaxis", "okhdfcbank", "okicici", "oksbi", "ybl", "ibl", "axl",
               "paytm", "upi", "apl", "jupiteraxis", "fbl", "axisbank", "icici",
               "sbi", "hdfcbank", "kotak", "yesbank", "pingpay", "waicici", "waaxis")
UPI = re.compile(r"\b[A-Za-z0-9._\-]{2,}@(" + "|".join(UPI_HANDLES) + r")\b", re.IGNORECASE)

# WhatsApp export header, Android ("12/03/26, 10:30 - Name: text") and
# iOS ("[12/03/26, 10:30:12 AM] Name: text"). U+200E is an invisible
# left-to-right mark that iOS exports often put at the start of a line.
EXPORT_HEADER = re.compile(
    r"^‎?\[?\d{1,2}[/.\-]\d{1,2}[/.\-]\d{2,4},?\s+\d{1,2}[:.]\d{2}(?:[:.]\d{2})?"
    r"(?:\s?[AaPp]\.?\s?[Mm]\.?)?\]?\s*(?:-|–)?\s*[^:\n]{1,60}:\s"
)


def _mask(value: str) -> str:
    """Show just enough to find the value, never the value itself."""
    value = value.strip()
    if len(value) <= 4:
        return "*" * len(value)
    return f"{value[:2]}{'*' * (len(value) - 4)}{value[-2:]}"


def _digits(value: str) -> str:
    """Digits only, with an Indian country code (91) or trunk zero removed, so
    the same mobile number written with or without a prefix compares equal."""
    d = re.sub(r"\D", "", value)
    if len(d) == 12 and d.startswith("91") and d[2] in "6789":
        return d[2:]
    if len(d) == 11 and d.startswith("0") and d[1] in "6789":
        return d[1:]
    return d


class Allowlist:
    """Exact synthetic values that may appear in fixtures and tests.

    One value per line in allowlist.txt; '#' starts a comment. Numbers are
    compared by their digits only, everything else case-insensitively.
    Every entry is visible in review, which is the point: adding a value
    is a deliberate, reviewed act.
    """

    def __init__(self, entries: set[str]) -> None:
        self._text = {e.lower() for e in entries}
        self._digits = {_digits(e) for e in entries if _digits(e)}

    @classmethod
    def from_text(cls, text: str) -> "Allowlist":
        entries = set()
        for raw in text.splitlines():
            line = raw.split("#", 1)[0].strip()
            if line:
                entries.add(line)
        return cls(entries)

    def allows(self, value: str, numeric: bool = False) -> bool:
        if numeric:
            return _digits(value) in self._digits
        return value.strip().lower() in self._text


def scan_line(line: str, allow: Allowlist) -> list[tuple[str, str]]:
    """Return (rule, masked detail) pairs for one line of text."""
    hits: list[tuple[str, str]] = []

    for rule, pattern in SECRET_PATTERNS:
        for m in pattern.finditer(line):
            hits.append((rule, f"looks like a secret: {_mask(m.group(0))}"))

    for m in GENERIC_SECRET.finditer(line):
        value = m.group(1)
        if not any(h in value.lower() for h in PLACEHOLDER_HINTS) and not allow.allows(value):
            hits.append(("hardcoded-credential", f"credential-like assignment: {_mask(value)}"))

    for m in EMAIL.finditer(line):
        address, domain = m.group(0), m.group(1).lower()
        if (address.lower() in ALLOWED_EMAILS or domain in ALLOWED_EMAIL_DOMAINS
                or domain.endswith(ALLOWED_EMAIL_TLDS) or allow.allows(address)):
            continue
        hits.append(("email", f"email address outside example domains: {_mask(address)}"))

    for m in UPI.finditer(line):
        if not allow.allows(m.group(0)):
            hits.append(("upi-id", f"UPI ID: {_mask(m.group(0))}"))

    for m in INDIAN_MOBILE.finditer(line):
        if not allow.allows(m.group(0), numeric=True):
            hits.append(("phone-in", f"Indian mobile number: {_mask(m.group(0))}"))

    for m in INTERNATIONAL.finditer(line):
        if not allow.allows(m.group(0), numeric=True):
            hits.append(("phone-intl", f"international phone number: {_mask(m.group(0))}"))

    for m in AADHAAR.finditer(line):
        digits = "".join(m.groups())
        if verhoeff_valid(digits) and not allow.allows(digits, numeric=True):
            hits.append(("aadhaar", f"Aadhaar-valid number: {_mask(digits)}"))

    for m in PAN.finditer(line):
        if not allow.allows(m.group(0)):
            hits.append(("pan", f"PAN-shaped value: {_mask(m.group(0))}"))

    for m in CARD.finditer(line):
        digits = _digits(m.group(1))
        if 13 <= len(digits) <= 19 and luhn_valid(digits) and not allow.allows(digits, numeric=True):
            hits.append(("card-number", f"Luhn-valid card number: {_mask(digits)}"))

    return hits


# ----------------------------------------------------------------------------
# File-level rules
# ----------------------------------------------------------------------------

def check_path(path: str, size: int | None) -> list[Finding]:
    """Rules that depend only on a file's name, location and size."""
    findings: list[Finding] = []
    p = PurePosixPath(path)
    name = p.name.lower()
    suffix = p.suffix.lower()
    # ".db-wal" and friends have no dot-suffix of their own in pathlib's view
    double_suffix = next((ext for ext in FORBIDDEN_EXTENSIONS if name.endswith(ext)), None)
    in_fixtures = path.startswith(FIXTURES_DIR)

    if double_suffix:
        findings.append(Finding(path, 0, "forbidden-file-type", f"'{double_suffix}' files must never be committed"))
    if name in FORBIDDEN_FILENAMES or (name.startswith(".env.") and name != ".env.example"):
        findings.append(Finding(path, 0, "forbidden-file", "local config or credential file"))
    if name.startswith("msgstore") or name.startswith("wa.db"):
        findings.append(Finding(path, 0, "forbidden-file", "looks like a WhatsApp database"))
    if WHATSAPP_EXPORT_NAME.search(name):
        findings.append(Finding(path, 0, "chat-export-name", "file name looks like a real WhatsApp export"))
    if TAG_MAP_NAME.search(name) and suffix in DATA_EXTENSIONS:
        findings.append(Finding(path, 0, "tag-map-file", "serialised pseudonymisation map"))
    if suffix == ".zip" and not in_fixtures:
        findings.append(Finding(path, 0, "zip-outside-fixtures", "archives are only allowed as synthetic fixtures"))
    if in_fixtures and name not in {"readme.md", ".gitkeep"} and not name.startswith("synthetic_"):
        findings.append(Finding(path, 0, "fixture-not-synthetic", "fixture files must be named synthetic_*"))
    if size is not None and size > MAX_FILE_BYTES:
        findings.append(Finding(path, 0, "file-too-large", f"{size} bytes; limit is {MAX_FILE_BYTES}"))
    return findings


def check_content(path: str, lines: list[tuple[int, str]], allow: Allowlist) -> list[Finding]:
    """Rules that read a file's text. `lines` is (line number, text) pairs."""
    if path in CONTENT_EXEMPT_PATHS:
        return []
    findings: list[Finding] = []
    export_lines = 0
    for number, text in lines:
        for rule, detail in scan_line(text, allow):
            findings.append(Finding(path, number, rule, detail))
        if EXPORT_HEADER.match(text):
            export_lines += 1
    if export_lines >= EXPORT_LINE_THRESHOLD and not path.startswith(FIXTURES_DIR):
        findings.append(Finding(path, 0, "chat-export-content",
                                f"{export_lines} lines look like a WhatsApp export; "
                                f"synthetic chats belong in {FIXTURES_DIR} as synthetic_*"))
    return findings


def decode_text(data: bytes) -> str | None:
    """Return text, or None for binary files (which are checked by name only)."""
    if b"\0" in data[:8192]:
        return None
    return data.decode("utf-8", errors="replace")


# ----------------------------------------------------------------------------
# Git plumbing
# ----------------------------------------------------------------------------

def git(*args: str) -> bytes:
    return subprocess.run(["git", *args], check=True, capture_output=True).stdout


def load_allowlist() -> Allowlist:
    try:
        with open(ALLOWLIST_PATH, encoding="utf-8") as f:
            return Allowlist.from_text(f.read())
    except FileNotFoundError:
        return Allowlist(set())


def scan_blob(path: str, data: bytes, allow: Allowlist) -> list[Finding]:
    findings = check_path(path, len(data))
    text = decode_text(data)
    if text is not None:
        findings += check_content(path, list(enumerate(text.splitlines(), start=1)), allow)
    return findings


def scan_tree(allow: Allowlist) -> list[Finding]:
    findings: list[Finding] = []
    for raw in git("ls-files", "-z").split(b"\0"):
        if not raw:
            continue
        path = raw.decode("utf-8", errors="replace")
        if not os.path.isfile(path):  # deleted in the working tree
            continue
        with open(path, "rb") as f:
            findings += scan_blob(path, f.read(), allow)
    return findings


def scan_staged(allow: Allowlist) -> list[Finding]:
    findings: list[Finding] = []
    names = git("diff", "--cached", "--name-only", "--diff-filter=ACMR", "-z")
    for raw in names.split(b"\0"):
        if raw:
            path = raw.decode("utf-8", errors="replace")
            findings += scan_blob(path, git("show", f":{path}"), allow)
    return findings


def scan_history(base: str, head: str, allow: Allowlist) -> list[Finding]:
    """Scan lines added by each commit in base..head, plus each added file's name and size."""
    findings: list[Finding] = []
    commits = git("rev-list", "--reverse", f"{base}..{head}").decode().split()
    for sha in commits:
        short = sha[:8]
        for raw in git("diff-tree", "--no-commit-id", "-r", "--name-only", "--diff-filter=AMR", "-z", sha).split(b"\0"):
            if raw:
                path = raw.decode("utf-8", errors="replace")
                size = int(git("cat-file", "-s", f"{sha}:{path}").decode().strip())
                for f in check_path(path, size):
                    findings.append(Finding(f"{path} @{short}", f.line, f.rule, f.detail))

        patch = git("show", "--format=", "--unified=0", "--no-color", "--no-ext-diff", sha)
        path = None
        added: dict[str, list[tuple[int, str]]] = {}
        new_line = 0
        for line in patch.decode("utf-8", errors="replace").splitlines():
            if line.startswith("+++ "):
                path = None if line == "+++ /dev/null" else line[6:]  # strip "+++ b/"
                continue
            if line.startswith("@@"):
                m = re.search(r"\+(\d+)", line)
                new_line = int(m.group(1)) if m else 0
                continue
            if path and line.startswith("+"):
                added.setdefault(path, []).append((new_line, line[1:]))
                new_line += 1
        for p, lines in added.items():
            for f in check_content(p, lines, allow):
                findings.append(Finding(f"{p} @{short}", f.line, f.rule, f.detail))
    return findings


def main(argv: list[str]) -> int:
    if not argv or argv[0] not in {"tree", "staged", "history"}:
        print(__doc__)
        return 2
    allow = load_allowlist()
    try:
        if argv[0] == "tree":
            findings = scan_tree(allow)
        elif argv[0] == "staged":
            findings = scan_staged(allow)
        else:
            if len(argv) != 3:
                print("usage: guard.py history BASE HEAD")
                return 2
            findings = scan_history(argv[1], argv[2], allow)
    except subprocess.CalledProcessError as e:
        print(f"privacy guard: git failed: {e.stderr.decode(errors='replace').strip()}")
        return 2

    if not findings:
        print("privacy guard: clean")
        return 0
    print(f"privacy guard: {len(findings)} finding(s)\n")
    for f in findings:
        print("  " + f.render())
    print("\nIf a value is synthetic and intended, add it to "
          f"{ALLOWLIST_PATH} in the same PR so the reviewer sees it.")
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
