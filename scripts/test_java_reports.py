import importlib.util
import pathlib
import unittest

spec = importlib.util.spec_from_file_location("java_reports", pathlib.Path(__file__).with_name("check-java-reports.py"))
reports = importlib.util.module_from_spec(spec)
spec.loader.exec_module(reports)


class JavaReportTests(unittest.TestCase):
    def test_requires_at_least_one_executed_test(self):
        with self.assertRaises(ValueError):
            reports.executed_tests([])
        with self.assertRaises(ValueError):
            reports.executed_tests([b'<testsuite tests="1" skipped="1" failures="0" errors="0"><testcase><skipped/></testcase></testsuite>'])
        self.assertEqual(reports.executed_tests([b'<testsuite tests="1" skipped="0" failures="0" errors="0"><testcase/></testsuite>']), 1)

    def test_rejects_failures_and_inconsistent_surefire_counts(self):
        with self.assertRaises(ValueError):
            reports.executed_tests([b'<testsuite tests="1" skipped="0" failures="1" errors="0"><testcase><failure/></testcase></testsuite>'])
        with self.assertRaises(ValueError):
            reports.executed_tests([b'<testsuite tests="3" skipped="0" failures="0" errors="0"><testcase/></testsuite>'])

    def test_coverage_requires_measured_lines(self):
        with self.assertRaises(ValueError):
            reports.measured_lines(b'<report/>')
        with self.assertRaises(ValueError):
            reports.measured_lines(b'<report><counter type="LINE" missed="0" covered="0"/></report>')
        self.assertEqual(reports.measured_lines(b'<report><counter type="LINE" missed="3" covered="7"/></report>'), (7, 3))


if __name__ == "__main__":
    unittest.main()
