package dev.mako.vita.code.data

import android.app.Application
import android.util.AtomicFile
import java.io.File
import java.nio.file.Files
import java.security.Security
import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class KeptFileTest {
    @Test
    fun `whoever reads while something is written gets what was there, and nothing is lost`() {
        val folder = Files.createTempDirectory("kept").toFile()
        val file = File(folder, "a.json")
        fun write(text: String, between: () -> Unit = {}) = AtomicFile(file).run { startWrite().let { it.write(text.toByteArray()); between(); finishWrite(it) } }
        write("one")
        write("two") {
            assertEquals("one", AtomicFile(file).keptBytes().decodeToString())
            assertEquals("one", AtomicFile(file).kept().use { it.readBytes() }.decodeToString())
        }
        assertEquals("two", file.readText())
        folder.deleteRecursively()
    }

    /** A sign-in that was just renewed is such a write. */
    @Test
    fun `the vault is read while it is written to, and what was written stays`() {
        Security.addProvider(PhoneKeys)
        val folder = Files.createTempDirectory("vault").toFile()
        val vault = Vault(folder)
        vault.write("a", String.serializer(), "one")
        vault.write("b", String.serializer(), "two")
        val two = File(folder, "b").readBytes()
        AtomicFile(File(folder, "a")).run {
            val stream = startWrite()
            stream.write(two)
            assertEquals("one", vault.read("a", String.serializer()))
            finishWrite(stream)
        }
        assertEquals("two", vault.read("a", String.serializer()))
        folder.deleteRecursively()
    }

    @Test
    fun `nobody reads a file in the way that loses a write`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
        val found = listOf("app", "core", "feature").flatMap { File(root, it).walk().onEnter { folder -> folder.name != "build" }.filter { file -> file.extension == "kt" && "/src/main/" in file.path } }
            .filter { file -> file.readText().let { "AtomicFile" in it && Regex("""\.(openRead|readFully)\(\)""").containsMatchIn(it) } }.map { it.name }
        assertEquals(emptyList<String>(), found)
    }
}
