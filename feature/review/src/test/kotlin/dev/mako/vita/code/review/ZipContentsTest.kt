package dev.mako.vita.code.review

import dev.mako.vita.code.review.file.TooLargeException
import dev.mako.vita.code.review.file.ZipContents
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZipContentsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun zip(vararg files: Pair<String, ByteArray>): File = File(folder.root, "a.zip").also { target ->
        ZipOutputStream(target.outputStream()).use { out ->
            for ((name, data) in files) {
                out.putNextEntry(ZipEntry(name))
                out.write(data)
                out.closeEntry()
            }
        }
    }

    @Test
    fun namesThatLeaveTheArchiveAreNotShown() {
        val contents = ZipContents.open(zip("src/a.txt" to "a".toByteArray(), "../b.txt" to "b".toByteArray(), "/etc/c" to "c".toByteArray(), "x/../../d" to "d".toByteArray()))
        assertEquals(listOf("src/a.txt"), contents.entries.keys.toList())
        assertEquals("a", contents.read("src/a.txt", null, 10).decodeToString())
    }

    @Test
    fun readingStopsAtTheLimit() {
        val contents = ZipContents.open(zip("zeros" to ByteArray(5_000_000)))
        assertThrows(TooLargeException::class.java) { contents.read("zeros", null, 1_000_000) }
    }

    @Test
    fun savingAnEntryNeverHoldsAllOfIt() {
        val contents = ZipContents.open(zip("zeros" to ByteArray(40_000_000), "a.txt" to "words".toByteArray()))
        var largest = 0
        var total = 0L
        val out = object : java.io.OutputStream() {
            override fun write(byte: Int) { total++ }
            override fun write(bytes: ByteArray, from: Int, count: Int) { largest = maxOf(largest, count); total += count }
        }
        assertEquals(40_000_000L, contents.copy("zeros", null, out))
        assertEquals(40_000_000L, total)
        assertTrue("An archive can state any size, so it goes through in pieces: $largest", largest <= 64 * 1024)
        assertThrows(TooLargeException::class.java) { contents.copy("zeros", null, out, 1_000_000) }
        assertEquals("words", java.io.ByteArrayOutputStream().also { contents.copy("a.txt", null, it) }.toString())
    }

    @Test
    fun aLockedArchiveOpensOnlyWithItsPassword() {
        val target = File(folder.root, "locked.zip")
        for (method in listOf(EncryptionMethod.AES, EncryptionMethod.ZIP_STANDARD)) {
            target.delete()
            ZipFile(target, "secret".toCharArray()).use { zip ->
                zip.addStream("words".byteInputStream(), ZipParameters().apply { isEncryptFiles = true; encryptionMethod = method; fileNameInZip = "a.txt" })
            }
            val contents = ZipContents.open(target)
            assertTrue(contents.locked)
            assertThrows(Exception::class.java) { contents.read("a.txt", "wrong", 100) }
            assertEquals("words", contents.read("a.txt", "secret", 100).decodeToString())
        }
    }

    @Test
    fun aDamagedArchiveSaysSo() {
        val target = File(folder.root, "bad.zip").apply { writeText("not a zip at all") }
        assertThrows(ZipException::class.java) { ZipContents.open(target) }
    }
}
