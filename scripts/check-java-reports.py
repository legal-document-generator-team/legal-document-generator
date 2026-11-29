#!/usr/bin/env python3
"""Verify that Surefire ran tests and JaCoCo produced a nonempty report."""

from pathlib import Path
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent.parent


def executed_tests(documents: list[bytes]) -> int:
    executed = 0
    if not documents:
        raise ValueError("No Surefire XML reports found")
    for data in documents:
        root = ET.fromstring(data)
        if root.tag != "testsuite":
            raise ValueError("Unexpected Surefire report format")
        try:
            total = int(root.attrib["tests"])
            skipped = int(root.attrib["skipped"])
            failures = int(root.attrib["failures"])
            errors = int(root.attrib["errors"])
        except (KeyError, ValueError) as exc:
            raise ValueError("Invalid Surefire counts") from exc
        cases = root.findall("testcase")
        if min(total, skipped, failures, errors) < 0 or len(cases) != total or skipped > total:
            raise ValueError("Inconsistent Surefire counts")
        if failures or errors or any(case.find("failure") is not None or case.find("error") is not None for case in cases):
            raise ValueError("Surefire contains a failed test")
        if sum(case.find("skipped") is not None for case in cases) != skipped:
            raise ValueError("Inconsistent Surefire skipped count")
        executed += total - skipped
    if executed == 0:
        raise ValueError("No tests were executed")
    return executed


def measured_lines(document: bytes) -> tuple[int, int]:
    root = ET.fromstring(document)
    if root.tag != "report":
        raise ValueError("Unexpected JaCoCo report format")
    counter = root.find("./counter[@type='LINE']")
    if counter is None:
        raise ValueError("JaCoCo line counter is missing")
    try:
        covered, missed = int(counter.attrib["covered"]), int(counter.attrib["missed"])
    except (KeyError, ValueError) as exc:
        raise ValueError("Invalid JaCoCo line counter") from exc
    if min(covered, missed) < 0 or covered + missed == 0:
        raise ValueError("JaCoCo contains no measured lines")
    return covered, missed


def main() -> int:
    try:
        report_dir = ROOT / "server" / "target"
        surefire = sorted((report_dir / "surefire-reports").glob("TEST-*.xml"))
        executed = executed_tests([path.read_bytes() for path in surefire])
        coverage = report_dir / "site" / "jacoco"
        if not (coverage / "index.html").is_file() or (coverage / "index.html").stat().st_size == 0:
            raise ValueError("JaCoCo HTML report is missing or empty")
        covered, missed = measured_lines((coverage / "jacoco.xml").read_bytes())
    except (OSError, ET.ParseError, ValueError) as exc:
        print("Java report validation failed: " + str(exc), file=sys.stderr)
        return 1
    print(f"Surefire executed {executed} tests; JaCoCo measured {covered + missed} lines ({covered} covered).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
