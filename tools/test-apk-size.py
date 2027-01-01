#!/usr/bin/env python3
"""Check the size limit and compare the three APKs built by :app:assembleRelease."""

import lzma
import runpy
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile, ZipInfo

GUARD = Path(__file__).with_name("check-apk-size.py")
CONFIG = runpy.run_path(str(GUARD))
PACK = runpy.run_path(str(GUARD.with_name("prepare-apk.py")))


def resource_fixture(folder, minimum, language="fr"):
    """Build a dense resource table with just one translated string."""
    tools = CONFIG["build_tools"]()
    aapt2 = tools / "aapt2"
    platform = tools.parents[1] / "platforms/android-37.2/android.jar"
    manifest = folder / "AndroidManifest.xml"
    manifest.write_text('<manifest package="dev.example.test"><application/></manifest>')
    for locale, count in (("values", 128), (f"values-{language}", 1)):
        values = folder / "res" / locale
        values.mkdir(parents=True)
        strings = "".join(f'<string name="id{i}">{locale} {i}</string>' for i in range(count))
        (values / "strings.xml").write_text(f"<resources>{strings}</resources>")
    compiled = folder / "compiled.zip"
    source = folder / "source.apk"
    subprocess.run([aapt2, "compile", "--dir", folder / "res", "-o", compiled], check=True)
    subprocess.run([aapt2, "link", "-I", platform, "--manifest", manifest, "--min-sdk-version",
                    str(minimum), "-o", source, compiled], check=True)
    return source


class ReleaseTest(unittest.TestCase):
    def test_preparation_rejects_ambiguous_entries_and_compressed_libraries(self):
        notice = ZipInfo("assets/notice.txt")
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            PACK["layout"]([notice, notice])
        library = ZipInfo("lib/arm64-v8a/test.so")
        library.compress_type = ZIP_DEFLATED
        with self.assertRaisesRegex(ValueError, "uncompressed"):
            PACK["layout"]([library])

    def test_published_names_select_the_same_size_limits(self):
        with tempfile.TemporaryDirectory() as folder:
            for suffix, build in [("", "app-release"), ("-arm64", "app-arm64-v8a-release"),
                                  ("-armeabi-v7a", "app-armeabi-v7a-release")]:
                apk = Path(folder) / f"Vita-Code-0.27.0{suffix}.apk"
                with ZipFile(apk, "w") as archive:
                    archive.writestr("classes.dex", b"test")
                output = subprocess.check_output([sys.executable, "-I", GUARD, apk], text=True)
                self.assertIn(f"limit {CONFIG['BASELINES'][build + '.apk'] * 102 // 100:,}", output)

    def test_sparse_resources_require_android_8(self):
        with tempfile.TemporaryDirectory() as folder:
            source = resource_fixture(Path(folder), 25)
            result = Path(folder) / "result.apk"
            with self.assertRaisesRegex(ValueError, "API 26"):
                PACK["prepare"](CONFIG["build_tools"]() / "zipalign", source, result)
            self.assertFalse(result.exists())

    def test_preparation_rejects_missing_or_compressed_resource_table(self):
        with tempfile.TemporaryDirectory() as folder:
            source, result = Path(folder) / "source.apk", Path(folder) / "result.apk"
            for missing in (True, False):
                with self.subTest(missing=missing):
                    with ZipFile(source, "w") as archive:
                        if not missing:
                            archive.writestr("resources.arsc", b"table", ZIP_DEFLATED)
                    with self.assertRaisesRegex(ValueError, "uncompressed resource table"):
                        PACK["prepare"](CONFIG["build_tools"]() / "zipalign", source, result)
                    self.assertFalse(result.exists())

    def test_preparation_rejects_changed_translation(self):
        with tempfile.TemporaryDirectory() as folder, tempfile.TemporaryDirectory() as other:
            source = resource_fixture(Path(folder), 31)
            wrong_locale = resource_fixture(Path(other), 31, language="es")
            result = Path(folder) / "result.apk"
            run = subprocess.run

            def change_optimizer_input(command, **kwargs):
                if command[1] == "optimize":
                    command = [*command[:-1], wrong_locale]
                return run(command, **kwargs)

            with patch.object(subprocess, "run", change_optimizer_input):
                with self.assertRaisesRegex(ValueError, "resources changed"):
                    PACK["prepare"](CONFIG["build_tools"]() / "zipalign", source, result)
            self.assertFalse(result.exists())

    def test_sparse_resources_and_notices_between_page_aligned_libraries(self):
        align = CONFIG["build_tools"]() / "zipalign"
        with tempfile.TemporaryDirectory() as folder:
            source = resource_fixture(Path(folder), 31)
            result, before = Path(folder) / "result.apk", Path(folder) / "before.apk"
            with ZipFile(source, "a") as archive:
                archive.writestr("classes.dex", b"dex")
                archive.writestr("lib/armeabi-v7a/first.so", bytes(4500))
                archive.writestr("lib/armeabi-v7a/second.so", bytes(1024))
                archive.writestr("assets/notice.txt", bytes(range(256)) * 30, ZIP_DEFLATED)
            subprocess.run([align, "-P", "16", "-z", "4", source, before], check=True)
            PACK["prepare"](align, source, result)
            self.assertLess(result.stat().st_size, before.stat().st_size)
            with ZipFile(result) as apk, ZipFile(source) as original:
                self.assertEqual(apk.namelist()[-3:], ["lib/armeabi-v7a/first.so", "assets/notice.txt",
                                                     "lib/armeabi-v7a/second.so"])
                self.assertEqual(apk.read("assets/notice.txt"), bytes(range(256)) * 30)
                self.assertEqual(apk.getinfo("resources.arsc").compress_type, ZIP_STORED)
                self.assertLess(apk.getinfo("resources.arsc").file_size, original.getinfo("resources.arsc").file_size)
            dump = [align.with_name("aapt2"), "dump", "resources"]
            self.assertEqual(subprocess.check_output([*dump, source]), subprocess.check_output([*dump, result]))
            with self.assertRaises(FileExistsError):
                PACK["prepare"](align, source, result)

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

    def test_packaged_meslo_matches_the_prepared_font(self):
        source = GUARD.parents[1] / "core/src/main/fonts/meslo_nerd.ttf"
        with ZipFile(CONFIG["RELEASE"] / "app-release.apk") as apk:
            entry = apk.getinfo("assets/fonts/meslo_nerd.ttf.lzma")
            self.assertEqual(entry.compress_type, ZIP_STORED)
            self.assertEqual(lzma.decompress(apk.read(entry), format=lzma.FORMAT_ALONE), source.read_bytes())
            self.assertFalse(any(f.filename.endswith(".ttf") and f.file_size == source.stat().st_size for f in apk.infolist()))

    def test_packaged_diagram_script_matches_the_vendored_source(self):
        source = GUARD.parents[1] / "core/src/main/markdown/mermaid.min.js"
        with ZipFile(CONFIG["RELEASE"] / "app-release.apk") as apk:
            self.assertNotIn("assets/markdown/mermaid.min.js", apk.namelist())
            entry = apk.getinfo("assets/markdown/mermaid.min.js.lzma")
            self.assertEqual(entry.compress_type, ZIP_STORED)
            self.assertTrue(lzma.decompress(apk.read(entry), format=lzma.FORMAT_ALONE) == source.read_bytes())

    def test_each_phone_gets_the_same_app_and_its_native_libraries(self):
        def contents(name):
            with ZipFile(CONFIG["RELEASE"] / name) as apk:
                order = PACK["layout"](apk.infolist())
                self.assertCountEqual([entry.filename for entry in order], apk.namelist())
                self.assertNotEqual(order, apk.infolist())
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
