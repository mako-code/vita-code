#!/usr/bin/env python3
"""Writes licenses/libraries.json: every library in the release app, with its license.

  tools/licenses.py          from the release classpath of :app, plus tools/licenses.json
                             for what no classpath knows: fonts, native code and scripts
  tools/licenses.py --parts  also collects again the texts of what Mermaid and RaTeX contain
                             (needs npm and the network), after either was updated

Run it after changing a dependency. It stops at a license it does not know.
"""
import collections, glob, io, json, os, re, subprocess, sys, tarfile, tempfile, tomllib, urllib.request
import xml.etree.ElementTree as xml

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LICENSES = os.path.join(ROOT, "licenses")
CACHE = os.path.join(os.environ.get("GRADLE_USER_HOME", os.path.expanduser("~/.gradle")), "caches/modules-2/files-2.1")
APACHE = ("Apache License 2.0", "Apache-2.0.txt")

# Only licenses that let the app be passed on without conditions on its own code.
KNOWN = {
    "apache 2.0": APACHE, "apache-2.0": APACHE, "apache license, version 2.0": APACHE,
    "the apache license, version 2.0": APACHE, "the apache software license, version 2.0": APACHE,
}
# Texts that carry the author's name belong to one group each.
OWN_TEXT = {
    "io.github.erweixin": ("MIT License", "RaTeX-MIT.txt"),
    "org.checkerframework": ("MIT License", "CheckerFramework-MIT.txt"),
    "org.tukaani": ("BSD Zero Clause License", "XZ-0BSD.txt"),
    "protobuf": ("BSD 3-Clause License", "Protobuf-BSD.txt"),
    # Not free software, but Google lets any app pass these parts on.
    "com.google.android.gms": ("Android Software Development Kit License", "Google-Play-services.txt"),
}
ANDROIDX = "Copyright The Android Open Source Project"
JETBRAINS = "Copyright JetBrains s.r.o. and contributors"
# Words that Maven writes as one.
WORDS = {"appcompat": "AppCompat", "cursoradapter": "CursorAdapter", "customview": "CustomView", "datastore": "DataStore", "drawerlayout": "DrawerLayout", "exifinterface": "ExifInterface", "navigationevent": "NavigationEvent", "profileinstaller": "ProfileInstaller", "resourceinspection": "Resource Inspection", "savedstate": "SavedState", "sqlite": "SQLite", "vectordrawable": "VectorDrawable", "versionedparcelable": "VersionedParcelable", "viewpager": "ViewPager", "webkit": "WebKit", "work": "WorkManager"}
# Group: name, address, copyright.
NAMES = {
    "com.caverock": ("AndroidSVG", "https://github.com/BigBadaboom/androidsvg", "Copyright Paul LeBeau, Cave Rock Software Ltd."),
    "com.google.accompanist": ("Accompanist", "https://github.com/google/accompanist", ANDROIDX),
    "com.google.android.datatransport": ("Google DataTransport", "https://github.com/firebase/firebase-android-sdk", "Copyright Google LLC. Part of Firebase Cloud Messaging."),
    "com.google.android.gms": ("Google Play services", "https://developers.google.com/android", "Copyright Google LLC. Only what Firebase Cloud Messaging needs."),
    "com.google.auto.value": ("AutoValue", "https://github.com/google/auto", "Copyright Google LLC"),
    "com.google.code.findbugs": ("JSR 305 annotations", "https://github.com/amaembo/jsr-305", None),
    "com.google.dagger": ("Dagger", "https://github.com/google/dagger", "Copyright The Dagger Authors"),
    "com.google.errorprone": ("Error Prone annotations", "https://github.com/google/error-prone", "Copyright The Error Prone Authors"),
    "com.google.firebase": ("Firebase Cloud Messaging", "https://github.com/firebase/firebase-android-sdk", "Copyright Google LLC"),
    "com.google.guava": ("Guava", "https://github.com/google/guava", "Copyright The Guava Authors"),
    "com.google.j2objc": ("J2ObjC annotations", "https://github.com/google/j2objc", "Copyright Google Inc."),
    "com.google.zxing": ("ZXing", "https://github.com/zxing/zxing", "Copyright ZXing authors"),
    "com.squareup.okhttp3": ("OkHttp", "https://github.com/square/okhttp", "Copyright Square, Inc."),
    "com.squareup.okio": ("Okio", "https://github.com/square/okio", "Copyright Square, Inc."),
    "io.coil-kt.coil3": ("Coil", "https://github.com/coil-kt/coil", "Copyright Coil Contributors"),
    "io.github.erweixin": ("RaTeX", "https://github.com/erweixin/RaTeX", None),
    "jakarta.inject": ("Jakarta Inject", "https://github.com/jakartaee/inject", "Copyright the Eclipse Foundation and contributors"),
    "javax.inject": ("javax.inject", "https://github.com/javax-inject/javax-inject", "Copyright The JSR-330 Expert Group"),
    "net.lingala.zip4j": ("Zip4j", "https://github.com/srikanth-lingala/zip4j", "Copyright Srikanth Reddy Lingala"),
    "org.checkerframework": ("Checker Framework qualifiers", "https://github.com/typetools/checker-framework", None),
    "org.jetbrains": ("JetBrains annotations", "https://github.com/JetBrains/java-annotations", JETBRAINS),
    "org.jetbrains.compose": ("Compose Multiplatform", "https://github.com/JetBrains/compose-multiplatform", JETBRAINS),
    "org.jetbrains.kotlin": ("Kotlin", "https://github.com/JetBrains/kotlin", JETBRAINS),
    "org.jetbrains.kotlinx": ("Kotlin libraries", "https://github.com/Kotlin", JETBRAINS),
    "org.jspecify": ("JSpecify", "https://github.com/jspecify/jspecify", "Copyright The JSpecify Authors"),
    "org.tukaani": ("XZ for Java", "https://tukaani.org/xz/java.html", "Copyright The XZ for Java authors and contributors"),
    "protobuf": ("Protocol Buffers", "https://github.com/protocolbuffers/protobuf", "Part of AndroidX DataStore and Glance."),
}


def classpath():
    """Every module the release app is linked with, and the version Gradle settled on."""
    out = subprocess.run([os.path.join(ROOT, "tools/gw"), ":app:dependencies", "--configuration", "releaseRuntimeClasspath"], capture_output=True, text=True)
    if out.returncode:
        sys.exit(out.stdout + out.stderr)
    found = {}
    for line in out.stdout.splitlines():
        match = re.search(r"--- ([\w.\-]+):([\w.\-]+)(.*)$", line)
        if not match or "(c)" in match[3]:
            continue
        chosen = re.search(r"-> (?:[\w.\-]+:[\w.\-]+:)?([\w.\-]+)", match[3]) or re.search(r":(?:\{strictly )?([\w.\-]+)", match[3])
        # A bill of materials only names versions, and one Guava module is an empty stand-in.
        if chosen and not match[2].endswith("-bom") and not chosen[1].startswith("9999.0-empty"):
            found[match[1], match[2]] = chosen[1]
    return found


def cached_pom(coordinate):
    return next(glob.iglob(os.path.join(CACHE, *coordinate, "*", "*.pom")), None)


def resolve_poms(coordinates):
    """A restored Gradle cache can contain compiled code and module metadata without the POMs."""
    paths, missing = {}, {}
    for coordinate in coordinates:
        key = ":".join(coordinate)
        if not all(re.fullmatch(r"[\w-][\w.-]*", part) for part in coordinate):
            sys.exit(f"Invalid Maven coordinate: {key}")
        path = cached_pom(coordinate)
        if path:
            paths[coordinate] = path
        else:
            missing[key] = coordinate
    if missing:
        # Use the app's repositories, resolving only absent descriptors in one Gradle invocation.
        result = subprocess.run([
            os.path.join(ROOT, "tools/gw"), "--no-configuration-cache",
            "-I", os.path.join(ROOT, "tools/license-poms.gradle"),
            "-PlicensePoms=" + ",".join(sorted(missing)), ":app:resolveLicensePoms",
        ], text=True, stdout=subprocess.PIPE, check=True)
        for line in result.stdout.splitlines():
            if line.startswith("POM\t"):
                _, key, path = line.split("\t", 2)
                if key in missing and os.path.isfile(path):
                    paths[missing.pop(key)] = path
        if missing:
            sys.exit("No published description of " + ", ".join(sorted(missing)))
    return paths


def pom_licenses(paths, coordinate, depth=0):
    if coordinate not in paths:
        # A parent can own the license without being part of the runtime classpath.
        paths.update(resolve_poms([coordinate]))
    root = xml.parse(paths[coordinate]).getroot()
    space = root.tag[: root.tag.index("}") + 1] if "}" in root.tag else ""
    names = [(one.findtext(space + "name") or "").strip() for one in root.iter(space + "license")]
    parent = root.find(space + "parent")
    if names or parent is None or depth > 4:
        return names
    parent_id = tuple(parent.findtext(space + key, "") for key in ("groupId", "artifactId", "version"))
    return pom_licenses(paths, parent_id, depth + 1)


def family(group, artifact):
    if "protobuf" in artifact:
        return "protobuf"
    if artifact in ("firebase-iid-interop", "firebase-measurement-connector"):
        return "com.google.android.gms"
    if group.startswith(("org.jetbrains.compose", "org.jetbrains.androidx")):
        return "org.jetbrains.compose"
    return ".".join(group.split(".")[:2]) if group.startswith("androidx.") else group


def libraries():
    families = collections.defaultdict(dict)
    descriptions = []
    for (group, artifact), version in classpath().items():
        key = family(group, artifact)
        families[key][f"{group}:{artifact}"] = version
        if key not in OWN_TEXT:
            descriptions.append((group, artifact, version))
    paths = resolve_poms(descriptions)
    entries = []
    for key, modules in families.items():
        if key in OWN_TEXT:
            license, file = OWN_TEXT[key]
        else:
            for module, version in modules.items():
                names = pom_licenses(paths, (*module.split(":"), version))
                # CameraX names the license of libyuv too, which has an entry of its own.
                strange = [name for name in names if name.lower() not in KNOWN and not (module == "androidx.camera:camera-core" and name == "BSD-3-Clause")]
                if strange or not names:
                    sys.exit(f"{module}:{version} has a license this script does not know: {names}")
            license, file = APACHE
        if key.startswith("androidx."):
            part = key.split(".")[1]
            name, source, notice = f"AndroidX {WORDS.get(part, part.title())}", f"https://developer.android.com/jetpack/androidx/releases/{part}", ANDROIDX
        elif key in NAMES:
            name, source, notice = NAMES[key]
        else:
            sys.exit(f"Give {key} a name in tools/licenses.py")
        versions = set(modules.values())
        entries.append(dict(name=name, version=versions.pop() if len(versions) == 1 else None, license=license, file=file, source=source, notice=notice, modules=[f"{module}:{version}" for module, version in sorted(modules.items())]))
    return entries


def fetch(url):
    # crates.io turns away clients without a name.
    return urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "license-list"}), timeout=60).read()


def write_parts(file, parts):
    """Same texts are written once, below everything they cover."""
    texts = collections.defaultdict(list)
    for name, text in parts:
        texts["\n".join(line.rstrip() for line in text.strip().splitlines())].append(name)
    with open(os.path.join(LICENSES, file), "w") as out:
        out.write("\n\n".join(f"{', '.join(sorted(set(names)))}\n\n{text}\n\n{'-' * 40}" for text, names in sorted(texts.items(), key=lambda one: one[1])) + "\n")


def license_text(folder, names):
    wanted = [name for name in sorted(names) if re.match(r"(licen[cs]e|copying|copyright|unlicense|notice)", name, re.I)]
    # Of two offered licenses the MIT one is taken, and the long Apache text is in the list already.
    wanted = [name for name in wanted if "apache" not in name.lower()] if len(wanted) > 1 else wanted
    return "\n\n".join(folder(name) for name in wanted)


def mermaid_parts(version):
    # What only the command line tools of these packages use is not in the script.
    unused = {"mermaid", "elkjs", "commander", "iconv-lite", "safer-buffer", "rw", "@antfu/install-pkg", "package-manager-detector", "tinyexec", "import-meta-resolve"}
    parts = []
    with tempfile.TemporaryDirectory() as work:
        subprocess.run(["npm", "install", "--ignore-scripts", "--no-audit", "--no-fund", "--prefix", work, f"mermaid@{version}"], check=True, stdout=subprocess.DEVNULL)
        bundled = open(os.path.join(ROOT, "core/src/main/markdown/mermaid.min.js"), "rb").read()
        if open(os.path.join(work, "node_modules/mermaid/dist/mermaid.min.js"), "rb").read() != bundled:
            sys.exit(f"The bundled mermaid.min.js is not version {version}. Correct tools/licenses.json")
        for path in glob.glob(work + "/node_modules/**/package.json", recursive=True):
            folder = os.path.dirname(path)
            if not re.search(r"node_modules/(@[^/]+/)?[^/]+$", folder):
                continue
            about = json.load(open(path))
            name = about.get("name", "")
            if name in unused or name.startswith("@types/") or not about.get("version"):
                continue
            if name == "dompurify":
                parts.append((name, "Copyright Cure53 and other contributors\nLicensed under the Apache License 2.0, whose text is in this list."))
                continue
            text = license_text(lambda file: open(os.path.join(folder, file), errors="replace").read(), os.listdir(folder))
            parts.append((name, text or f"License: {about.get('license')}. Author: {(about.get('author') or {}).get('name') if isinstance(about.get('author'), dict) else about.get('author')}"))
        with open(os.path.join(LICENSES, "ELK-EPL.txt"), "w") as out:
            out.write(license_text(lambda file: open(os.path.join(work, "node_modules/elkjs", file)).read(), os.listdir(os.path.join(work, "node_modules/elkjs"))).strip() + "\n")
    write_parts("Mermaid-parts.txt", parts)


def ratex_parts(version):
    lock = collections.defaultdict(list)
    for one in tomllib.loads(fetch(f"https://raw.githubusercontent.com/erweixin/RaTeX/v{version}/Cargo.lock").decode())["package"]:
        lock[one["name"]].append(one)
    # These run while RaTeX is built, or only on Windows.
    building = re.compile(r"windows|winapi|proc-macro2$|quote$|syn$|unicode-ident$|.*_derive$|.*_macros$|.*-macros$|.*-impl$|phf_generator$|fastrand$")
    needed = {}

    def visit(name):
        for one in lock[name]:
            if not building.match(name) and (name, one["version"]) not in needed:
                needed[name, one["version"]] = one
                for other in one.get("dependencies", []):
                    visit(other.split()[0])

    visit("ratex-ffi")
    parts = []
    for name, number in needed:
        if name.startswith("ratex"):
            continue
        with tarfile.open(fileobj=io.BytesIO(fetch(f"https://static.crates.io/crates/{name}/{name}-{number}.crate"))) as crate:
            files = {member.name.split("/", 1)[1]: member for member in crate.getmembers() if member.isfile() and member.name.count("/") == 1}
            text = license_text(lambda file: crate.extractfile(files[file]).read().decode(errors="replace"), files)
            about = tomllib.loads(crate.extractfile(files["Cargo.toml"]).read().decode())["package"]
        parts.append((name, text or f"License: {about.get('license')}. Authors: {', '.join(about.get('authors', [])) or name + ' contributors'}"))
    write_parts("RaTeX-parts.txt", parts)


def main():
    extra = json.load(open(os.path.join(ROOT, "tools/licenses.json")))
    entries = libraries()
    if "--parts" in sys.argv:
        mermaid_parts(next(one["version"] for one in extra if one["name"] == "Mermaid"))
        ratex_parts(next(one["version"] for one in entries if one["name"] == "RaTeX"))
    entries = sorted(entries + extra, key=lambda one: one["name"].lower())
    for one in entries:
        if not os.path.exists(os.path.join(LICENSES, one["file"])):
            sys.exit(f"licenses/{one['file']} is missing")
    with open(os.path.join(LICENSES, "libraries.json"), "w") as out:
        json.dump([{key: value for key, value in one.items() if value is not None} for one in entries], out, ensure_ascii=False, indent=1)
        out.write("\n")
    print(f"{len(entries)} entries, {sum(len(one.get('modules', [])) for one in entries)} modules")


if __name__ == "__main__":
    main()
