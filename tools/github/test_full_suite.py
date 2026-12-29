import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import full_suite as suite
from test_summary import summary


class FullSuiteTest(unittest.TestCase):
    def setUp(self):
        work = TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.directory = Path(work.name)

    def test_summary_separates_modules_and_leaves_test_output_private(self):
        for module in ["protocol", "feature/live"]:
            folder = self.directory / module / "build/test-results/test"
            folder.mkdir(parents=True)
            (folder / "TEST-example.xml").write_text(
                '<testsuite><testcase/><testcase><error/></testcase><testcase><failure/></testcase>'
                '<testcase classname="pkg.Run" name="a &lt; b"><skipped/></testcase>'
                '<system-out>private output</system-out></testsuite>'
            )
        text = "\n".join(summary(self.directory))
        self.assertIn("| protocol | 1 | 2 | 1 |", text)
        self.assertIn("| feature/live | 1 | 2 | 1 |", text)
        self.assertIn("Run · a &lt; b", text)
        self.assertNotIn("private output", text)

    def receipt(self, part, tree="current"):
        path = self.directory / ("suite-" + part.replace("/", "-") + ".json")
        path.write_text(json.dumps(dict(tree=tree, part=part, passed=2, skipped=["film"], expected=3, failed=0)))
        return path

    def test_requires_exactly_one_complete_run_for_the_same_tree(self):
        with self.assertRaises(ValueError):
            suite.verify(self.directory, "current")
        single = self.receipt("all")
        suite.verify(self.directory, "current")
        with self.assertRaises(ValueError):
            suite.verify(self.directory, "other")
        for part in suite.SHARDS:
            self.receipt(part)
        with self.assertRaises(ValueError):
            suite.verify(self.directory, "current")
        single.unlink()
        suite.verify(self.directory, "current")
        duplicate = self.directory / "suite-duplicate.json"
        last = self.receipt("12/12")
        duplicate.write_bytes(last.read_bytes())
        with self.assertRaises(ValueError):
            suite.verify(self.directory, "current")
        duplicate.unlink()
        last.unlink()
        with self.assertRaises(ValueError):
            suite.verify(self.directory, "current")

    def test_incomplete_or_failed_record_cannot_authorize_tagging(self):
        for changed in (dict(failed=1), dict(expected=4), dict(skipped=[]),
                        dict(passed=1), dict(skipped=["film", "film"], expected=4)):
            with self.subTest(changed=changed):
                path = self.receipt("all")
                path.write_text(json.dumps({**json.loads(path.read_text()), **changed}))
                with self.assertRaises(ValueError):
                    suite.verify(self.directory, "current")

    def test_failed_or_incomplete_reports_do_not_count(self):
        xml = self.directory / "TEST-App.xml"
        for state in ["<failure/>", "<error/>", ""]:
            xml.write_text(f'<testsuite tests="2"><testcase>{state}</testcase>'
                           '<testcase classname="Film" name="look"><skipped/></testcase></testsuite>')
            (self.directory / "verified-count").write_text("3" if not state else "2")
            with self.assertRaises(ValueError):
                suite.results(self.directory)
        (self.directory / "verified-count").write_text("2")
        self.assertEqual(suite.results(self.directory), (2, ["Film#look"]))
        xml.write_text('<testsuite failures="1" tests="2"><testcase/><testcase/></testsuite>')
        with self.assertRaises(ValueError):
            suite.results(self.directory)

    def test_failed_rerun_invalidates_previous_evidence(self):
        receipt = self.receipt("all")
        with (patch.object(suite, "revision", return_value=("commit", "current")),
              patch.object(suite, "REPORTS", self.directory),
              patch.object(suite.subprocess, "run", side_effect=OSError),
              self.assertRaises(OSError)):
            suite.record(self.directory, "all")
        self.assertFalse(receipt.exists())

    def test_no_tag_for_an_unverified_commit(self):
        with (patch.object(suite, "revision", return_value=("commit", "current")),
              patch.object(suite, "git") as git,
              patch("sys.argv", ["full_suite", "tag", str(self.directory), "1.2.3", "commit"]),
              self.assertRaises(ValueError)):
            suite.main()
        git.assert_not_called()


if __name__ == "__main__":
    unittest.main()
