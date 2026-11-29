"""Exercise the real PowerShell entry points with isolated toolchain doubles."""

import os
from pathlib import Path
import shlex
import shutil
import subprocess
import sys
import tempfile
import unittest


ROOT = Path(__file__).resolve().parent.parent
PWSH = shutil.which("pwsh")

FAKE_TOOL = r'''import os
import sys

name, *args = sys.argv[1:]
with open(os.environ["ENTRYPOINT_TEST_LOG"], "a", encoding="utf-8") as log:
    log.write(name + " " + " ".join(args) + "\n")
if name == "javac":
    print("javac 21.0.10")
elif name == "mvn" and "--version" in args:
    print("Apache Maven 3.9.9\nJava version: 21.0.10")
elif name == "mvn":
    sys.exit(int(os.environ.get("ENTRYPOINT_MAVEN_EXIT", "0")))
elif name == "hvigorw":
    sys.exit(int(os.environ.get("ENTRYPOINT_HVIGOR_EXIT", "0")))
elif name == "node":
    if "-e" in args:
        sys.exit(int(os.environ.get("ENTRYPOINT_NODE_CHECK_EXIT", "0")))
    sys.exit(int(os.environ.get("ENTRYPOINT_NODE_EXIT", "0")))
'''


@unittest.skipUnless(PWSH, "PowerShell is required to exercise the entry points")
class ModuleEntrypointTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="legal-entrypoints-")
        self.addCleanup(self.temp.cleanup)
        self.bin = Path(self.temp.name)
        self.log = self.bin / "calls.log"
        fake = self.bin / "fake_tool.py"
        fake.write_text(FAKE_TOOL, encoding="utf-8")
        for name in ("javac", "mvn", "hvigorw", "node"):
            if os.name == "nt":
                wrapper = self.bin / (name + ".cmd")
                wrapper.write_text(f'@"{sys.executable}" "{fake}" {name} %*\r\n', encoding="utf-8")
            else:
                wrapper = self.bin / name
                wrapper.write_text(
                    f'#!/bin/sh\nexec {shlex.quote(sys.executable)} {shlex.quote(str(fake))} {name} "$@"\n',
                    encoding="utf-8",
                )
                wrapper.chmod(0o755)
        self.environment = os.environ.copy()
        system_path = [str(self.bin)]
        if os.name == "nt":
            system_path.append(str(Path(os.environ["SystemRoot"]) / "System32"))
        self.environment["PATH"] = os.pathsep.join(system_path)
        self.environment["ENTRYPOINT_TEST_LOG"] = str(self.log)

    def remove_tool(self, name):
        (self.bin / (name + (".cmd" if os.name == "nt" else ""))).unlink()

    def run_entry(self, name, module="all", **environment):
        env = self.environment | environment
        result = subprocess.run(
            [PWSH, "-NoProfile", "-File", str(ROOT / "scripts" / name), "-Module", module],
            cwd=ROOT, env=env, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=45,
        )
        calls = self.log.read_text(encoding="utf-8") if self.log.exists() else ""
        return result, result.stdout + result.stderr, calls

    def assert_status(self, output, module, status):
        self.assertRegex(output, rf"(?im)^\s*{module}\s*:\s*{status}\b")

    def test_build_runs_server_when_harmony_is_missing(self):
        self.remove_tool("hvigorw")
        result, output, calls = self.run_entry("build.ps1")
        self.assertNotEqual(result.returncode, 0, output)
        self.assertRegex(calls, r"(?m)^mvn .* verify$")
        self.assert_status(output, "server", "PASS")
        self.assert_status(output, "harmony", "BLOCKED")

    def test_build_runs_harmony_when_server_is_missing(self):
        self.remove_tool("mvn")
        result, output, calls = self.run_entry("build.ps1")
        self.assertNotEqual(result.returncode, 0, output)
        self.assertRegex(calls, r"(?m)^hvigorw assembleHap ")
        self.assert_status(output, "server", "BLOCKED")
        self.assert_status(output, "harmony", "PASS")

    def test_build_reports_java_failure_and_still_runs_harmony(self):
        result, output, calls = self.run_entry("build.ps1", ENTRYPOINT_MAVEN_EXIT="17")
        self.assertEqual(result.returncode, 17, output)
        self.assert_status(output, "server", "FAIL")
        self.assert_status(output, "harmony", "PASS")
        self.assertRegex(calls, r"(?m)^hvigorw assembleHap ")

    def test_build_returns_harmony_failure_code(self):
        result, output, calls = self.run_entry("build.ps1", ENTRYPOINT_HVIGOR_EXIT="23")
        self.assertEqual(result.returncode, 23, output)
        self.assert_status(output, "server", "PASS")
        self.assert_status(output, "harmony", "FAIL")
        self.assertRegex(calls, r"(?m)^mvn .* verify$")

    def test_build_reports_both_failures_and_retains_first_failure_code(self):
        result, output, calls = self.run_entry("build.ps1", ENTRYPOINT_MAVEN_EXIT="17", ENTRYPOINT_HVIGOR_EXIT="23")
        self.assertEqual(result.returncode, 17, output)
        self.assertRegex(output, r"(?im)^server\s*:\s*FAIL\s*\(exit code 17\)")
        self.assertRegex(output, r"(?im)^harmony\s*:\s*FAIL\s*\(exit code 23\)")
        self.assertRegex(calls, r"(?m)^hvigorw assembleHap ")

    def test_build_retains_action_failure_even_if_other_preflight_is_blocked(self):
        self.remove_tool("mvn")
        result, output, _ = self.run_entry("build.ps1", ENTRYPOINT_HVIGOR_EXIT="23")
        self.assertEqual(result.returncode, 23, output)
        self.assert_status(output, "server", "BLOCKED")
        self.assert_status(output, "harmony", "FAIL")

    def test_test_runs_harmony_when_java_tests_fail(self):
        result, output, calls = self.run_entry("test.ps1", ENTRYPOINT_MAVEN_EXIT="17")
        self.assertEqual(result.returncode, 17, output)
        self.assert_status(output, "server", "FAIL")
        self.assert_status(output, "harmony", "PASS")
        self.assertRegex(calls, r"(?m)^node .*--test ")

    def test_test_reports_harmony_failure_after_java_passes(self):
        result, output, calls = self.run_entry("test.ps1", ENTRYPOINT_NODE_EXIT="23")
        self.assertEqual(result.returncode, 23, output)
        self.assert_status(output, "server", "PASS")
        self.assert_status(output, "harmony", "FAIL")
        self.assertRegex(calls, r"(?m)^mvn .* test$")

    def test_test_reports_both_modules_when_both_tests_fail(self):
        result, output, calls = self.run_entry("test.ps1", ENTRYPOINT_MAVEN_EXIT="17", ENTRYPOINT_NODE_EXIT="23")
        self.assertEqual(result.returncode, 17, output)
        self.assertRegex(output, r"(?im)^server\s*:\s*FAIL\s*\(exit code 17\)")
        self.assertRegex(output, r"(?im)^harmony\s*:\s*FAIL\s*\(exit code 23\)")
        self.assertRegex(calls, r"(?m)^node .*--test ")

    def test_test_runs_harmony_when_java_preflight_is_blocked(self):
        self.remove_tool("mvn")
        result, output, calls = self.run_entry("test.ps1")
        self.assertNotEqual(result.returncode, 0, output)
        self.assert_status(output, "server", "BLOCKED")
        self.assert_status(output, "harmony", "PASS")
        self.assertRegex(calls, r"(?m)^node .*--test ")

    def test_test_reports_missing_node_after_java_runs(self):
        self.remove_tool("node")
        result, output, calls = self.run_entry("test.ps1")
        self.assertNotEqual(result.returncode, 0, output)
        self.assert_status(output, "server", "PASS")
        self.assert_status(output, "harmony", "BLOCKED")
        self.assertRegex(calls, r"(?m)^mvn .* test$")

    def test_test_reports_unsupported_node_without_running_client_tests(self):
        result, output, calls = self.run_entry("test.ps1", ENTRYPOINT_NODE_CHECK_EXIT="1")
        self.assertNotEqual(result.returncode, 0, output)
        self.assert_status(output, "server", "PASS")
        self.assert_status(output, "harmony", "BLOCKED")
        self.assertNotIn("--test", calls)

    def test_single_module_marks_other_not_run(self):
        result, output, calls = self.run_entry("build.ps1", "server")
        self.assertEqual(result.returncode, 0, output)
        self.assert_status(output, "server", "PASS")
        self.assert_status(output, "harmony", "NOT_RUN")
        self.assertNotIn("hvigorw ", calls)

    def test_single_harmony_test_does_not_require_java(self):
        self.remove_tool("mvn")
        result, output, calls = self.run_entry("test.ps1", "harmony")
        self.assertEqual(result.returncode, 0, output)
        self.assert_status(output, "server", "NOT_RUN")
        self.assert_status(output, "harmony", "PASS")
        self.assertNotIn("mvn ", calls)

    def test_preflight_all_reports_each_module_independently(self):
        self.remove_tool("hvigorw")
        result, output, calls = self.run_entry("check-env.ps1")
        self.assertNotEqual(result.returncode, 0, output)
        self.assert_status(output, "server", "PASS")
        self.assert_status(output, "harmony", "BLOCKED")
        self.assertIn("mvn --version", calls)


if __name__ == "__main__":
    unittest.main()
