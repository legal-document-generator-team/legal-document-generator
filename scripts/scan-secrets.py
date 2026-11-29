#!/usr/bin/env python3
"""Report a few common credential patterns in the checkout and staged changes, without printing values.

This is a limited guard, not a complete secret scanner or a scan of Git history.
"""

import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
PATTERNS = {
    "private-key": re.compile(rb"-----BEGIN (?:RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----"),
    "github-token": re.compile(rb"gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{40,}"),
    "aws-access-key": re.compile(rb"(?:AKIA|ASIA)[A-Z0-9]{16}"),
    "slack-token": re.compile(rb"xox[baprs]-[A-Za-z0-9-]{20,}"),
}
SENSITIVE_SUFFIXES = {".jks", ".keystore", ".p12", ".pfx", ".p7b", ".cer", ".pem", ".key", ".p8", ".csr"}
PROJECT_SECRET_ASSIGNMENT = re.compile(
    rb"""(?im)^[ \t]*(?:export[ \t]+)?(?:\$env:)?["']?"""
    rb"""(?:LEGAL_DB_PASSWORD|DB_PASSWORD|DASHSCOPE_API_KEY|MODEL_API_KEY|spring\.datasource\.password)"""
    rb"""["']?[ \t]*[:=][ \t]*["']?([^\s"'\x60,;#]+)"""
)


def is_literal_secret(value: bytes) -> bool:
    value = value.strip()
    if not value or value.startswith((b"$", b"<")):
        return False
    lower = value.lower()
    if lower in {b"null", b"none", b"false"}:
        return False
    return not lower.startswith((b"process.env.", b"os.getenv(", b"os.environ[", b"system.getenv(", b"getenv("))


def findings(data: bytes) -> list[str]:
    if b"\0" in data:
        return []  # binary data is outside the scope of this text check
    results = [name for name, pattern in PATTERNS.items() if pattern.search(data)]
    if any(is_literal_secret(match.group(1)) for match in PROJECT_SECRET_ASSIGNMENT.finditer(data)):
        results.append("project-secret")
    return results


def sensitive_path(path: pathlib.Path) -> bool:
    name = path.name.lower()
    env_file = (name == ".env" or name.startswith(".env.")) and name not in {".env.example", ".env.sample"}
    return env_file or path.suffix.lower() in SENSITIVE_SUFFIXES


def main() -> int:
    try:
        output = subprocess.check_output(
            ["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard"], cwd=ROOT
        )
        staged = subprocess.check_output(
            ["git", "diff", "--cached", "--name-only", "--diff-filter=ACMRT", "-z"], cwd=ROOT
        )
    except (OSError, subprocess.CalledProcessError):
        print("Secret scan could not list Git files.", file=sys.stderr)
        return 2
    problems = 0
    for raw_path in output.split(b"\0"):
        if not raw_path:
            continue
        relative = pathlib.Path(raw_path.decode(sys.getfilesystemencoding(), errors="surrogateescape"))
        candidate = ROOT / relative
        # Do not follow links out of the checkout, or scan missing/deleted paths.
        if not candidate.is_file() or not candidate.resolve().is_relative_to(ROOT):
            continue
        if sensitive_path(candidate):
            print(f"Sensitive configuration or signing filename: {relative.as_posix()}")
            problems += 1
        try:
            for label in findings(candidate.read_bytes()):
                print(f"Possible {label}: {relative.as_posix()}")
                problems += 1
        except OSError:
            print(f"Could not read: {relative.as_posix()}", file=sys.stderr)
            return 2
    # The index may differ from the working file (or the latter may have been deleted).
    for raw_path in staged.split(b"\0"):
        if not raw_path:
            continue
        relative = pathlib.Path(raw_path.decode(sys.getfilesystemencoding(), errors="surrogateescape"))
        if sensitive_path(relative):
            print(f"Sensitive staged filename: {relative.as_posix()}")
            problems += 1
        try:
            contents = subprocess.check_output(
                ["git", "show", ":" + relative.as_posix()], cwd=ROOT, stderr=subprocess.DEVNULL
            )
        except (OSError, subprocess.CalledProcessError, UnicodeError):
            print(f"Could not inspect staged file: {relative.as_posix()}", file=sys.stderr)
            return 2
        for label in findings(contents):
            print(f"Possible staged {label}: {relative.as_posix()}")
            problems += 1
    if problems:
        print(f"Secret scan found {problems} possible issue(s); values were not printed.")
        return 1
    print("Limited checkout and staged-change scan passed; ignored files, binary content and Git history were not scanned.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
