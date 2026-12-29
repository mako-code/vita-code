#!/usr/bin/env python3
"""Check the size limit and compare the three APKs built by :app:assembleRelease."""

import runpy
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from zipfile import ZIP_STORED, ZipFile

GUARD = Path(__file__).with_name("check-apk-size.py")
CONFIG = runpy.run_path(str(GUARD))


class ReleaseTest(unittest.TestCase):
    def test_limit_includes_zip_overhead(self):
        with tempfile.TemporaryDirectory() as folder:
            for name, baseline in CONFIG["BASELINES"].items():
                apk = Path(folder) / name
                for extra in (0, 1):
                    with self.subTest(name=name, extra=extra):
                        with ZipFile(apk, "w") as archive:
                            archive.writestr("classes.dex", b"")
                        padding = baseline * 102 // 100 + extra - apk.stat().st_size
                        with ZipFile(apk, "w") as archive:
                            archive.writestr("classes.dex", bytes(padding))
                        result = subprocess.run([sys.executable, "-I", GUARD, apk], capture_output=True)
                        self.assertEqual(extra, result.returncode, result.stderr)
                        self.assertIn(b"classes.dex", result.stdout)

    def test_packaged_diagram_script_matches_the_vendored_source(self):
        source = GUARD.parents[1] / "core/src/main/assets/markdown/mermaid.min.js"
        with ZipFile(CONFIG["RELEASE"] / "app-release.apk") as apk:
            self.assertTrue(apk.read("assets/markdown/mermaid.min.js") == source.read_bytes())

    def test_each_phone_gets_the_same_app_and_its_native_libraries(self):
        def contents(name):
            with ZipFile(CONFIG["RELEASE"] / name) as apk:
                return {entry.filename: (entry.CRC, entry.file_size, entry.compress_type) for entry in apk.infolist()}

        universal = contents("app-release.apk")
        abis = {"arm64-v8a", "armeabi-v7a"}
        self.assertEqual(abis, {name.split("/")[1] for name in universal if name.startswith("lib/")})
        for abi in sorted(abis):
            with self.subTest(abi=abi):
                prefix = f"lib/{abi}/"
                split = contents(f"app-{abi}-release.apk")
                expected = {k: v for k, v in universal.items() if not k.startswith("lib/") or k.startswith(prefix)}
                self.assertEqual(expected, split)
                for lib in ("libratex_ffi.so", "libghostty-vt.so", "libvita-live.so"):
                    self.assertEqual(ZIP_STORED, split[prefix + lib][2])


if __name__ == "__main__":
    unittest.main()
