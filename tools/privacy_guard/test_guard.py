"""Unit tests for the privacy guard.

Run:  python3 -m unittest discover -s tools/privacy_guard -p "test_*.py" -v

Every "bad" sample below is assembled at runtime from pieces (for example
"sk-" + "ant-"), so this file never contains a literal secret, phone number
or email that the guard itself would flag when it scans the repository.
The values are random and synthetic.
"""

import os
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import guard  # noqa: E402  (import after the path tweak above)

EMPTY = guard.Allowlist(set())


def rules(line: str, allow: guard.Allowlist = EMPTY) -> set[str]:
    return {rule for rule, _ in guard.scan_line(line, allow)}


def make_luhn(prefix: str, length: int) -> str:
    """Build a Luhn-valid number so no real card number appears in this file."""
    for check in "0123456789":
        candidate = prefix + "0" * (length - len(prefix) - 1) + check
        if guard.luhn_valid(candidate):
            return candidate
    raise AssertionError("unreachable")


def make_verhoeff(prefix11: str) -> str:
    for check in "0123456789":
        if guard.verhoeff_valid(prefix11 + check):
            return prefix11 + check
    raise AssertionError("unreachable")


class ChecksumTests(unittest.TestCase):
    def test_luhn_accepts_valid_and_rejects_single_digit_change(self):
        n = make_luhn("4", 16)
        self.assertTrue(guard.luhn_valid(n))
        broken = n[:-1] + str((int(n[-1]) + 1) % 10)
        self.assertFalse(guard.luhn_valid(broken))

    def test_verhoeff_accepts_valid_and_rejects_single_digit_change(self):
        n = make_verhoeff("27183946501")
        self.assertTrue(guard.verhoeff_valid(n))
        broken = n[:-1] + str((int(n[-1]) + 1) % 10)
        self.assertFalse(guard.verhoeff_valid(broken))


class SecretTests(unittest.TestCase):
    def test_provider_keys_are_flagged(self):
        samples = {
            "anthropic-api-key": "key = " + "sk-" + "ant-" + "a1B2" * 10,
            "aws-access-key": "AKI" + "A" + "Q3EXAMPLE7ZZ4K2X",
            "github-token": "gh" + "p_" + "x" * 36,
            "google-api-key": "AI" + "za" + "B" * 35,
            "private-key": "-----" + "BEGIN RSA PRIVATE KEY-----",
        }
        for rule, line in samples.items():
            with self.subTest(rule=rule):
                self.assertIn(rule, rules(line))

    def test_hardcoded_credential_flagged_but_placeholder_allowed(self):
        self.assertIn("hardcoded-credential", rules('apiKey = "' + "Zq8" * 6 + '"'))
        self.assertNotIn("hardcoded-credential", rules('apiKey = "your_api_key_here"'))
        self.assertNotIn("hardcoded-credential", rules('password = "${ENV_PASSWORD}"'))


class PersonalDataTests(unittest.TestCase):
    def test_email_outside_example_domains_flagged(self):
        self.assertIn("email", rules("contact " + "priya" + "@" + "gmail.com"))
        self.assertNotIn("email", rules("contact " + "priya" + "@" + "example.com"))
        self.assertNotIn("email", rules("contact " + "priya" + "@" + "chat.test"))
        self.assertNotIn("email", rules("git" + "@" + "github.com:owner/repo.git"))

    def test_indian_mobile_formats_flagged(self):
        number = "9" + "8123" + "45067"
        for line in (number, "+91 " + number[:5] + " " + number[5:], "0" + number, "+91-" + number):
            with self.subTest(line=line):
                self.assertIn("phone-in", rules("call " + line))

    def test_ten_digits_inside_longer_tokens_ignored(self):
        self.assertNotIn("phone-in", rules("sha " + "a" + "98123" + "45067" + "f"))
        self.assertNotIn("phone-in", rules("id_" + "98123" + "45067"))

    def test_allowlisted_synthetic_number_passes(self):
        number = "9" + "8123" + "45067"
        allow = guard.Allowlist({"+91 " + number[:5] + " " + number[5:]})
        self.assertNotIn("phone-in", rules("call " + number, allow))

    def test_aadhaar_only_when_checksum_valid(self):
        valid = make_verhoeff("27183946501")
        spaced = f"{valid[:4]} {valid[4:8]} {valid[8:]}"
        self.assertIn("aadhaar", rules("id " + spaced))
        invalid = valid[:-1] + str((int(valid[-1]) + 1) % 10)
        self.assertNotIn("aadhaar", rules("id " + invalid))

    def test_card_only_when_luhn_valid(self):
        card = make_luhn("5", 16)
        self.assertIn("card-number", rules("card " + card))
        self.assertNotIn("card-number", rules("card " + card[:-1] + str((int(card[-1]) + 1) % 10)))

    def test_pan_and_upi(self):
        self.assertIn("pan", rules("pan " + "BQZ" + "P" + "K4821M"))
        self.assertIn("upi-id", rules("pay " + "riya.k" + "@" + "okaxis"))


class PathTests(unittest.TestCase):
    def path_rules(self, path, size=10):
        return {f.rule for f in guard.check_path(path, size)}

    def test_forbidden_types(self):
        for path in ("app/data/chat.db", "x/chat.db-wal", "keys/release.jks",
                     "models/qwen.gguf", "local.properties", ".env.production"):
            with self.subTest(path=path):
                self.assertTrue(self.path_rules(path) & {"forbidden-file-type", "forbidden-file"})

    def test_env_example_allowed(self):
        self.assertEqual(self.path_rules(".env.example"), set())

    def test_whatsapp_export_names(self):
        self.assertIn("chat-export-name", self.path_rules("WhatsApp Chat with Someone.txt"))
        self.assertNotIn("chat-export-name", self.path_rules("core/parser/src/main/kotlin/WhatsAppParser.kt"))

    def test_tag_map_data_file_but_not_source(self):
        self.assertIn("tag-map-file", self.path_rules("debug/tagmap.json"))
        self.assertEqual(self.path_rules("core/privacy/src/main/kotlin/TagMap.kt"), set())

    def test_fixture_naming(self):
        self.assertIn("fixture-not-synthetic", self.path_rules("testing/fixtures/chats/family.txt"))
        self.assertEqual(self.path_rules("testing/fixtures/chats/synthetic_family.txt"), set())
        self.assertEqual(self.path_rules("testing/fixtures/README.md"), set())

    def test_zip_only_in_fixtures(self):
        self.assertIn("zip-outside-fixtures", self.path_rules("docs/export.zip"))
        self.assertEqual(self.path_rules("testing/fixtures/archives/synthetic_small.zip"), set())

    def test_size_limit(self):
        self.assertIn("file-too-large", self.path_rules("docs/big.md", guard.MAX_FILE_BYTES + 1))


class ExportContentTests(unittest.TestCase):
    def export_lines(self, n):
        return [(i, f"12/03/26, 10:{i:02d} - Person {i}: hello") for i in range(1, n + 1)]

    def test_pasted_chat_outside_fixtures_flagged(self):
        findings = guard.check_content("docs/notes.md", self.export_lines(6), EMPTY)
        self.assertIn("chat-export-content", {f.rule for f in findings})

    def test_few_example_lines_allowed(self):
        findings = guard.check_content("ParserTest.kt", self.export_lines(2), EMPTY)
        self.assertEqual(findings, [])

    def test_ios_header_recognised(self):
        self.assertTrue(guard.EXPORT_HEADER.match("‎[12/03/26, 10:30:12 AM] Person: hi"))

    def test_chats_allowed_inside_fixtures(self):
        findings = guard.check_content("testing/fixtures/chats/synthetic_a.txt", self.export_lines(20), EMPTY)
        self.assertEqual(findings, [])


class OutputSafetyTests(unittest.TestCase):
    def test_findings_never_print_the_full_value(self):
        secret = "sk-" + "ant-" + "Q7w" * 10
        for _, detail in guard.scan_line(secret, EMPTY):
            self.assertNotIn(secret, detail)


class GitModeTests(unittest.TestCase):
    """End-to-end: build a throwaway git repo and run the real modes on it."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.cwd = os.getcwd()
        os.chdir(self.tmp.name)
        for args in (["init", "-q", "-b", "main"], ["config", "user.email", "t@example.com"],
                     ["config", "user.name", "Test"], ["config", "commit.gpgsign", "false"]):
            subprocess.run(["git", *args], check=True)

    def tearDown(self):
        os.chdir(self.cwd)
        self.tmp.cleanup()

    def commit(self, path, text):
        os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
        subprocess.run(["git", "add", "-A"], check=True)
        subprocess.run(["git", "commit", "-q", "-m", "c"], check=True)
        return subprocess.run(["git", "rev-parse", "HEAD"], check=True,
                              capture_output=True, text=True).stdout.strip()

    def test_secret_added_then_deleted_is_caught_by_history_not_tree(self):
        base = self.commit("README.md", "hello\n")
        self.commit("config.txt", "key " + "sk-" + "ant-" + "Z9" * 15 + "\n")
        head = self.commit("config.txt", "removed\n")
        self.assertEqual(guard.scan_tree(EMPTY), [])
        history = guard.scan_history(base, head, EMPTY)
        self.assertIn("anthropic-api-key", {f.rule for f in history})

    def test_staged_mode(self):
        self.commit("README.md", "hello\n")
        with open("notes.md", "w", encoding="utf-8") as f:
            f.write("mail " + "someone" + "@" + "gmail.com\n")
        subprocess.run(["git", "add", "notes.md"], check=True)
        self.assertIn("email", {f.rule for f in guard.scan_staged(EMPTY)})


if __name__ == "__main__":
    unittest.main()
