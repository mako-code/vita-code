package dev.mako.vita.code.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** When one of these fails, run `tools/licenses.py`. */
class LicensesTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "gradle/libs.versions.toml").exists() }
    private val parts = BundledPart.read(File(root, "licenses/${BundledPart.ListFile}").readText())
    private val notShipped = listOf("androidx.benchmark", "androidx.test", "junit", "org.robolectric")

    @Test
    fun `every library the app asks for is listed with that version`() {
        val catalog = File(root, "gradle/libs.versions.toml").readText()
        val builds = root.walkTopDown().onEnter { it.name != "build" && it.name != ".gradle" }.maxDepth(3).filter { it.name == "build.gradle.kts" }.joinToString("\n") { it.readText() }
        val versions = Regex("""^([\w-]+) = "([^"]+)"$""", RegexOption.MULTILINE).findAll(catalog).associate { it.groupValues[1] to it.groupValues[2] }
        val listed = parts.flatMap { it.modules }.associate { it.substringBeforeLast(':') to it.substringAfterLast(':') }
        for (line in Regex("""^([\w-]+) = \{ module = "([^"]+)"(?:, version(?:\.ref)? = "([^"]+)")?""", RegexOption.MULTILINE).findAll(catalog)) {
            val (alias, module, version) = line.destructured
            val used = Regex("""\b(?:api|implementation)\(libs\.${Regex.escape(alias.replace('-', '.'))}\)""").containsMatchIn(builds)
            if (!used || module.endsWith("-bom") || notShipped.any(module::startsWith)) continue
            assertTrue("$module is not listed", module in listed)
            // Another library may ask for a newer one, never for an older one.
            if (version.isNotEmpty()) assertTrue("$module is listed as ${listed[module]}", compareVersions(listed.getValue(module), versions[version] ?: version) >= 0)
        }
    }

    @Test
    fun `every license text is there and none is left over`() {
        assertEquals(File(root, "licenses").list().orEmpty().toSet() - BundledPart.ListFile, parts.map { it.file }.toSet())
    }

    @Test
    fun `wrapped lines are joined, while lists, headings and copyrights keep their own`() {
        val text = "Copyright (c) 2026 Somebody With A Long Name And Company\nCopyright (c) 2025 Other\n\n   Permission is granted to any person who gets a copy of\n   this software.\n\n  1. First point that is long enough to be wrapped by itself\n  2. Second"
        assertEquals("Copyright (c) 2026 Somebody With A Long Name And Company\nCopyright (c) 2025 Other\n\nPermission is granted to any person who gets a copy of this software.\n\n1. First point that is long enough to be wrapped by itself\n2. Second", unwrapped(text))
    }
}
