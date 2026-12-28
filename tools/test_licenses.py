"""Exercise the release notice check with an incomplete Gradle cache."""
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import licenses


class Descriptors(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.cache = self.root / "cache"
        self.module = ("org.jetbrains.kotlin", "kotlin-stdlib", "2.5.0")
        self.enterContext(patch.object(licenses, "CACHE", str(self.cache)))
        self.gradle = self.enterContext(patch.object(licenses.subprocess, "run"))

    def test_complete_cache_needs_no_lookup(self):
        pom = self.cache.joinpath(*self.module, "cached", "library.pom")
        pom.parent.mkdir(parents=True)
        pom.write_text("<project/>")
        self.assertEqual(licenses.resolve_poms([self.module]), {self.module: str(pom)})
        self.gradle.assert_not_called()

    def test_missing_descriptions_are_batched_and_parent_licenses_still_checked(self):
        other = ("org.jetbrains.kotlin", "kotlin-reflect", "2.5.0")
        parent = ("org.jetbrains.kotlin", "parent", "2.5.0")
        child = self.root / "library.pom"
        child.write_text("<project><parent><groupId>org.jetbrains.kotlin</groupId>"
                         "<artifactId>parent</artifactId><version>2.5.0</version></parent></project>")
        source = self.root / "parent.pom"
        source.write_text("<project><licenses><license><name>Apache 2.0</name></license></licenses></project>")
        self.gradle.return_value.stdout = "".join(f"POM\t{':'.join(key)}\t{child}\n" for key in (self.module, other))
        paths = licenses.resolve_poms([self.module, other])
        self.assertEqual(self.gradle.call_count, 1)
        self.assertIn("-PlicensePoms=" + ",".join(sorted(map(":".join, (self.module, other)))), self.gradle.call_args.args[0])
        self.gradle.return_value.stdout = f"POM\t{':'.join(parent)}\t{source}\n"
        for key in (self.module, other):
            self.assertEqual(licenses.pom_licenses(paths, key), ["Apache 2.0"])
        self.assertEqual(self.gradle.call_count, 2)

    def test_a_missing_version_or_unknown_license_still_stops_the_build(self):
        pom = self.root / "unknown.pom"
        pom.write_text("<project><licenses><license><name>Unknown</name></license></licenses></project>")
        self.gradle.return_value.stdout = f"POM\torg.jetbrains.kotlin:kotlin-stdlib:1.0\t{pom}\n"
        with self.assertRaisesRegex(SystemExit, "No published description"):
            licenses.resolve_poms([self.module])
        self.gradle.return_value.stdout = f"POM\t{':'.join(self.module)}\t{pom}\n"
        with patch.object(licenses, "classpath", return_value={self.module[:2]: self.module[2]}):
            with self.assertRaisesRegex(SystemExit, "license this script does not know"):
                licenses.libraries()


if __name__ == "__main__":
    unittest.main()
