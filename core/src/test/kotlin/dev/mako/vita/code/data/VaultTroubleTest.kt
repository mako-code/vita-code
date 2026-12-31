package dev.mako.vita.code.data

import android.app.Application
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.ProviderException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.serializer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A file that cannot be read is not an empty one, and a write that fails is not thrown away. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VaultTroubleTest {
    private val folder: File = Files.createTempDirectory("vault").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val text = String.serializer()

    @Before
    fun keys() { PhoneKeys.install() }

    @After
    fun mend() {
        PhoneKeys.trouble = null
        PhoneKeys.replaced = false
        folder.setWritable(true)
        scope.cancel()
        folder.deleteRecursively()
    }

    /** The key store does not answer the next [times] it is asked. */
    private fun keyStoreFails(times: Int) {
        val left = AtomicInteger(times)
        PhoneKeys.trouble = { if (left.getAndDecrement() > 0) throw ProviderException("Keystore operation failed") }
    }

    /** One start of the app, which tries again every few milliseconds. */
    private fun start() = Vault(folder, scope) { 20 }
    private fun sealed(name: String = "a") = File(folder, name).readBytes()
    private fun until(what: String, check: () -> Boolean) = runBlocking { assertNotNull("not in time: $what", withTimeoutOrNull(10_000) { while (!check()) delay(10) }) }

    @Test
    fun `a computer removed while drafts are locked stays removed when they unlock`() = runBlocking {
        val files = AttachmentFiles(File(folder, "files"))
        val first = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val gone = Drafts.thread("mac", "t")
        val kept = Drafts.thread("other-mac", "t")
        try {
            val drafts = Drafts(Vault(folder), files, first)
            drafts.awaitLoaded()
            drafts.open(gone).setText("Remove this")
            drafts.open(kept).setText("Keep this")
            assertTrue(drafts.saveBeforeUpdate())
        } finally {
            first.cancel()
        }
        PhoneKeys.trouble = { throw ProviderException("Keystore operation failed") }
        val reopened = Drafts(start(), files, scope)
        reopened.awaitLoaded()
        assertFalse(reopened.whole)
        val old = reopened.open(gone)
        reopened.forget("mac")
        PhoneKeys.trouble = null
        until("the drafts can be read") { reopened.whole }
        assertTrue("the old screen stays clear", old.blank)
        assertTrue("a new screen stays clear", reopened.open(gone).blank)
        assertEquals("Keep this", reopened.open(kept).string)
    }

    @Test
    fun `a key store that fails once leaves the file alone, and it is read at the next try`() {
        start().write("a", text, "one")
        val before = sealed()
        keyStoreFails(1)
        val vault = start()
        assertTrue("it is there and not readable, which is not nothing", vault.look("a", text) is Kept.Unread)
        assertEquals(setOf("a"), vault.trouble.value.waiting)
        assertTrue(vault.tell(VaultNews.Waiting))
        assertFalse("said once", vault.tell(VaultNews.Waiting))
        // The key store answers again by now. Whoever looked has gone on without the file all the same.
        assertThrows(NotReadYet::class.java) { vault.write("a", text, "two") }
        assertFalse(vault.save("a", text) { "two" })
        assertEquals("no room is not the reason", emptySet<String>(), vault.trouble.value.unsaved)
        assertArrayEquals(before, sealed())
        assertEquals(Kept.Some("one"), runBlocking { vault.await("a", text) })
        // With it read, what was to be saved is written at the next try.
        until("written") { start().read("a", text) == "two" }
        // The file is there a moment before the vault says so.
        until("nothing waits any more") { vault.trouble.value == VaultTrouble() }
    }

    @Test
    fun `a key store that fails for a while is asked until it answers`() {
        start().write("a", text, "one")
        val before = sealed()
        keyStoreFails(6)
        val vault = start()
        assertEquals(Kept.Some("one"), runBlocking { vault.await("a", text) })
        assertArrayEquals(before, sealed())
        assertEquals(emptySet<String>(), vault.trouble.value.waiting)
    }

    @Test
    fun `a file that was never looked at is not written over while it cannot be read`() {
        start().write("a", text, "one")
        val before = sealed()
        keyStoreFails(Int.MAX_VALUE)
        val vault = start()
        assertThrows(NotReadYet::class.java) { vault.write("a", text, "two") }
        assertArrayEquals(before, sealed())
        // The user's own decision to begin anew goes over it.
        PhoneKeys.trouble = null
        vault.write("a", text, "three", over = true)
        assertEquals("three", start().read("a", text))
    }

    @Test
    fun `what Android can no longer unseal is put aside, not deleted, and said once`() {
        start().write("environments", text, "one")
        val before = sealed("environments")
        PhoneKeys.replaced = true
        val vault = start()
        assertTrue(vault.look("environments", text) is Kept.Lost)
        assertFalse("out of the way", File(folder, "environments").exists())
        assertArrayEquals("and all of it still there", before, folder.listFiles { file -> file.name.startsWith("environments.aside.") }!!.single().readBytes())
        assertEquals(Kept.None, vault.look("environments", text))
        // Found while nobody looked at the app: it is still to be said at the next start.
        val next = start()
        assertEquals(setOf("environments"), next.trouble.value.lost)
        assertTrue(next.trouble.value.signIns(next.trouble.value.lost))
        assertTrue(next.tell(VaultNews.Lost))
        assertFalse(next.tell(VaultNews.Lost))
        assertEquals("and never again", emptySet<String>(), start().trouble.value.lost)
        // The phone works on with its new key.
        next.write("environments", text, "two")
        assertEquals("two", start().read("environments", text))
        next.deleteOld()
        assertEquals(listOf("environments"), folder.list()!!.sorted())
    }

    @Test
    fun `a damaged file and one of another shape are put aside too`() {
        val vault = start()
        vault.write("a", text, "one")
        File(folder, "a").run { writeBytes(readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }) }
        assertTrue(start().look("a", text) is Kept.Lost)
        vault.write("b", text, "one")
        assertTrue(start().look("b", Int.serializer()) is Kept.Lost)
        File(folder, "c").writeBytes(ByteArray(5))
        assertTrue(start().look("c", text) is Kept.Lost)
        assertEquals(3, folder.list()!!.count { ".aside." in it })
    }

    @Test
    fun `a phone that is full keeps what was to be saved and writes it once there is room`() {
        val vault = start()
        var value = "one"
        folder.setWritable(false)
        assertThrows(IOException::class.java) { vault.write("a", text, value) }
        assertFalse("nothing is thrown at whoever saves", vault.save("a", text) { value })
        assertEquals(setOf("a"), vault.trouble.value.unsaved)
        assertTrue(vault.tell(VaultNews.Unsaved))
        assertFalse("said once", vault.tell(VaultNews.Unsaved))
        // What is written at last is what there is by then.
        value = "two"
        runBlocking { delay(100) }
        assertFalse(File(folder, "a").exists())
        folder.setWritable(true)
        until("written") { vault.trouble.value.unsaved.isEmpty() }
        assertEquals("two", start().read("a", text))
        // The next time it is news again.
        folder.setWritable(false)
        assertFalse(vault.save("a", text) { "three" })
        assertTrue(vault.tell(VaultNews.Unsaved))
    }

    @Test
    fun `after ten minutes of trying only somebody coming back tries again`() {
        val waits = generateSequence(0) { it + 1 }.map { Vault.pause(it) }.takeWhile { it != null }.filterNotNull().toList()
        assertEquals(listOf(1L, 2, 4, 8, 16, 32), waits.take(6).map { it / 1_000 })
        assertTrue(waits.drop(6).all { it == 60_000L })
        assertEquals(603_000L, waits.sum())
        // Nothing tries by itself now.
        start().write("a", text, "one")
        PhoneKeys.trouble = { throw ProviderException("Keystore operation failed") }
        val vault = Vault(folder, scope) { null }
        val late = scope.async { vault.await("a", text) }
        runBlocking { delay(200) }
        PhoneKeys.trouble = null
        runBlocking { delay(200) }
        assertTrue(late.isActive)
        vault.retry()
        assertEquals(Kept.Some("one"), runBlocking { late.await() })
    }
}
