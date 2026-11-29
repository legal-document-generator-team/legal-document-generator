import importlib.util
import contextlib
import io
import pathlib
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("secret_scan", pathlib.Path(__file__).with_name("scan-secrets.py"))
scanner = importlib.util.module_from_spec(spec)
spec.loader.exec_module(scanner)


class SecretScanTests(unittest.TestCase):
    def test_recognizes_private_key_and_token_without_requiring_real_credentials(self):
        self.assertEqual(scanner.findings(b"-----BEGIN " + b"PRIVATE KEY-----"), ["private-key"])
        self.assertEqual(scanner.findings(b"gh" + b"p_" + b"A" * 36), ["github-token"])

    def test_normal_placeholders_and_binary_content_are_not_reported(self):
        self.assertEqual(scanner.findings(b"PASSWORD=<set locally>"), [])
        self.assertEqual(scanner.findings(b"\0-----BEGIN " + b"PRIVATE KEY-----"), [])

    def test_signing_containers_and_local_environment_files_are_flagged_by_name(self):
        for name in ("signing.p12", "signing.JKS", ".env", ".env.production"):
            self.assertTrue(scanner.sensitive_path(pathlib.Path(name)), name)
        self.assertFalse(scanner.sensitive_path(pathlib.Path(".env.example")))

    def test_project_credentials_are_detected_but_references_and_placeholders_are_not(self):
        key = b"LEGAL_DB_" + b"PASSWORD"
        model = b"DASHSCOPE_" + b"API_KEY"
        self.assertIn("project-secret", scanner.findings(key + b"=fake-example-value"))
        self.assertIn("project-secret", scanner.findings(b'"' + model + b'": "fake-model-value"'))
        self.assertNotIn("project-secret", scanner.findings(key + b"=${LEGAL_DB_PASSWORD}"))
        self.assertNotIn("project-secret", scanner.findings(key + b"=<set locally>"))

    def test_staged_secret_is_detected_even_when_working_file_is_missing(self):
        synthetic_token = b"gh" + b"p_" + b"A" * 36
        path = b"nonexistent-staged-only.txt\0"

        def git_output(command, **kwargs):
            if command[1] == "ls-files":
                return path
            if command[1] == "diff":
                return path
            if command[1] == "show":
                return synthetic_token
            raise AssertionError(command)

        output = io.StringIO()
        with patch.object(scanner.subprocess, "check_output", side_effect=git_output), contextlib.redirect_stdout(output):
            self.assertEqual(scanner.main(), 1)
        self.assertIn("staged", output.getvalue().lower())
        self.assertNotIn(synthetic_token.decode(), output.getvalue())


if __name__ == "__main__":
    unittest.main()
