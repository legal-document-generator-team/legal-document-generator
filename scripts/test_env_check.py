import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
import uuid

ROOT = Path(__file__).resolve().parent.parent


class EnvironmentCheckTests(unittest.TestCase):
    @unittest.skipUnless(all(shutil.which(name) for name in ("pwsh", "mvn", "javac")), "PowerShell, Maven and javac are required")
    def test_invalid_java_home_is_rejected_even_if_javac_is_on_path(self):
        environment = os.environ.copy()
        environment["JAVA_HOME"] = str(Path(tempfile.gettempdir()) / ("nonexistent-jdk-" + uuid.uuid4().hex))
        result = subprocess.run(
            ["pwsh", "-NoProfile", "-File", str(ROOT / "scripts" / "check-env.ps1"), "-Module", "server"],
            cwd=ROOT, env=environment, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
            text=True, encoding="utf-8", errors="replace", timeout=30, check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Maven", result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
