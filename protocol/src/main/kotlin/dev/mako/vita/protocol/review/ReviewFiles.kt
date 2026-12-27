package dev.mako.vita.protocol.review

import java.text.Normalizer

enum class FileKind {
    Code, Tests, Mocks, Generated, Docs;

    val label: String
        get() = ReviewWords.current.let { words -> when (this) { Code -> words.code(); Tests -> words.tests(); Mocks -> words.mocks(); Generated -> words.generated(); Docs -> words.docs() } }
}

private val generatedFiles = (
    ".terraform.lock.hcl bun.lock bun.lockb cargo.lock composer.lock deno.lock flake.lock gemfile.lock go.sum go.work.sum gradle.lockfile mix.lock " +
        "module.bazel.lock npm-shrinkwrap.json package-lock.json package.resolved packages.lock.json pdm.lock pipfile.lock pixi.lock pnpm-lock.yaml " +
        "podfile.lock poetry.lock pubspec.lock uv.lock yarn.lock"
    ).split(' ').toHashSet()
private val generatedDirs = setOf("__generated__", "_generated", "generated")
private val mockDirs = setOf("__fixtures__", "__mocks__", "__snapshots__", "fakes", "fixture", "fixtures", "mock", "mocks", "stubs", "testdata", "testfixtures")
private val testDirs = setOf("__tests__", "__test__", "cypress", "e2e", "evals", "spec", "specs", "test", "tests")

private fun loose(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)
private val generatedName = loose(
    """(^zz_generated\.|\.generated\.|\.gen\.|\.(g|freezed)\.dart$|\.designer\.cs$|\.g(\.i)?\.cs$|\.pb\.(gw\.)?go$|\.(pb|grpc)\.swift$|\.pb(grpc|enum|json|server)?\.dart$|_pb2(_grpc)?\.pyi?$|_pb\.(js|ts|d\.ts)$|\.pb-c\.[ch]$|\.pb\.(cc|h)$|\.min\.(js|css)$|\.([cm]?js|jsx|d\.[cm]?ts|css)\.map$)""",
)
private val mockName = loose("""(\.snap$|\.(mocks?|fixtures?|stubs?|fakes?)\.[^.]+$)""")
private val mockPrefix = Regex("""^([Mm]ocks?|[Ff]ixtures?|[Ss]tubs?|[Ff]akes?)([-_.A-Z]|$)""")
private val testName = loose(
    """(\.(test|spec|e2e|eval|stories)\.[^.]+$|\.(test|spec)-d\.[cm]?[jt]sx?$|\.(cy|story)\.[cm]?[jt]sx?$|_(tests?|spec)\.[^.]+$|^test_.+\.py$|^tests\.(py|rs)$|\.tftest\.(hcl|json)$|^conftest\.py$|^(vitest|jest)\.setup\.[^.]+$|\.bats$|\.tests\.ps1$)""",
)
private val classTestName = Regex("""((Tests?|Spec)\.(java|kt|kts|scala|groovy|cs|php|swift|m)|Tests?\.mm)$""")

/** Pictures of an answer that .NET tests compare with. `Order.Approved.cs` is part of a class, so capitals matter. */
private val answerName = Regex("""\.(approved|verified)\.(cs|csv|html|json|md|sql|txt|xml|ya?ml)$""")

/** Source sets such as `src/androidTest/kotlin`. `src/speedTest/index.ts` may well be the product. */
private val gradleTestPath = Regex("""(^|/)src/[a-z]\w*Test/(assets|groovy|java|kotlin|res|resources|scala)/""")
private val cppFile = loose("""\.(cc|cpp|cxx|mm|h|hpp)$""")
private val cppUnitTest = loose("""_unittests?\.[^.]+$""")

/** `SVGTests.cpp` may be the product, so such a name counts only below a folder like `ut_host`. */
private val cppClassTest = Regex("""Tests?\.(cc|cpp|cxx)$""")
private val cppTestDir = Regex("""^(ut|ft|unittests|localtests)_""")
private val standaloneTest = loose("""^(test|spec)\.([cm]?[jt]s|[jt]sx)$""")
private val docsName = loose("""^(?:readme|changelog|contributing|authors|contributors|license|licence|copying|notice)$|\.(md|mdx|markdown|rst|adoc|txt)$""")

/** `LICENSE-MIT`, `LICENSE-APACHE-2.0`. `license-check` is a script, so capitals matter. */
private val licenseName = Regex("""^(?:LICEN[SC]E|Licen[sc]e|COPYING)[-_][\w-]+(?:\.\d+)*$""")
private val notDocsName = loose("""^(requirements.*|(dev|test)-requirements|constraints.*|CMakeLists|robots|llms)\.txt$""")
private val requirementsPath = loose("""(^|/)requirements/[^/]+\.txt$""")

/** Sorts a changed file by its path alone, using common naming habits. */
fun fileKind(path: String): FileKind {
    val segments = path.split('/')
    val name = segments.last()
    val dirs = segments.dropLast(1).map { it.lowercase() }
    fun inside(set: Set<String>) = dirs.any { it in set }
    return when {
        name.lowercase() in generatedFiles || generatedName.containsMatchIn(name) || inside(generatedDirs) -> FileKind.Generated
        mockName.containsMatchIn(name) || answerName.containsMatchIn(name) || mockPrefix.containsMatchIn(name) || inside(mockDirs) -> FileKind.Mocks
        testName.containsMatchIn(name) || classTestName.containsMatchIn(name) || standaloneTest.containsMatchIn(name) || inside(testDirs) ||
            gradleTestPath.containsMatchIn(path) || cppTest(name, dirs) -> FileKind.Tests
        (docsName.containsMatchIn(name) || licenseName.containsMatchIn(name)) && !notDocsName.containsMatchIn(name) && !requirementsPath.containsMatchIn(path) -> FileKind.Docs
        else -> FileKind.Code
    }
}

private fun cppTest(name: String, dirs: List<String>) = cppFile.containsMatchIn(name) &&
    (cppUnitTest.containsMatchIn(name) || "unittests" in dirs || cppClassTest.containsMatchIn(name) && dirs.any(cppTestDir::containsMatchIn))

fun isTestFile(path: String): Boolean = fileKind(path).let { it == FileKind.Tests || it == FileKind.Mocks }

private const val Marks = "_-,;:!?.'\"()[]{}@*/\\&#%`^+<=>|~$"

/** The order other clients sort names in: marks, then digits, then letters whatever their case. */
private object NameOrder : Comparator<String> {
    private fun weight(char: Char): Int = Marks.indexOf(char).let { if (it >= 0) it else 100 + char.lowercaseChar().code }
    private fun bare(text: String) = if (text.all { it.code < 128 }) text else Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    override fun compare(a: String, b: String): Int {
        val left = bare(a)
        val right = bare(b)
        for (at in 0 until minOf(left.length, right.length)) {
            val difference = weight(left[at]) - weight(right[at])
            if (difference != 0) return difference
        }
        if (left.length != right.length) return left.length - right.length
        // Equal but for case: small letters come first.
        return b.compareTo(a)
    }
}

private val order: Comparator<String> = NameOrder

private enum class Tier { Source, Test, Generated }

private val builtFolder = Regex("""(?:^|/)(?:__snapshots__|dist|build|vendor)/|\.snap$""")
private fun tier(path: String): Tier = when {
    builtFolder.containsMatchIn(path) -> Tier.Generated
    else -> when (fileKind(path)) { FileKind.Generated -> Tier.Generated; FileKind.Tests, FileKind.Mocks -> Tier.Test; else -> Tier.Source }
}

/** The reading order every client shares: source, then tests, then generated files, each by path, and every folder kept together. */
fun reviewOrder(files: List<DiffFile>): List<DiffFile> =
    byFolder(files.map { it to tier(it.path) }.sortedWith(compareBy<Pair<DiffFile, Tier>> { it.second }.thenBy(order) { it.first.path }).map { it.first })

/** What lies in one folder comes together, where the first of it stood. */
private fun byFolder(files: List<DiffFile>, depth: Int = 0): List<DiffFile> =
    files.groupBy { file -> file.path.split('/').let { it[depth] to (it.size > depth + 1) } }
        .flatMap { (entry, inside) -> if (entry.second) byFolder(inside, depth + 1) else inside }
