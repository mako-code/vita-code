package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.PairingTarget
import dev.mako.vita.protocol.SignInStep
import java.io.File
import java.security.ProviderException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import mockwebserver3.MockResponse
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A phone whose key store does not answer at a start, or which is full, keeps every computer it is paired with. Every
 * sign-in here is made up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SignInsKeptTest {
    /** What reached the app's scope, which has no handler: any of it would have ended the app. */
    private val ended = CopyOnWriteArrayList<Throwable>()
    private val starts = ArrayList<Start>()

    private class Start(val phone: Environments, val vault: Vault, val scope: CoroutineScope) {
        suspend fun signIn() {
            val step = phone.connect.begin("sam@example.com") as SignInStep.EmailCode
            phone.connect.confirm(step, "424242")
        }

        suspend fun end() {
            val job = scope.coroutineContext.job
            if (job.isCompleted) return
            phone.connections.value.orEmpty().forEach { it.stop() }
            // Do not change the key or start another phone while an old writer can still finish.
            job.cancelAndJoin()
        }
    }

    @After
    fun mend() = runBlocking {
        try {
            starts.forEach { it.end() }
        } finally {
            PhoneKeys.trouble = null
            PhoneKeys.replaced = false
        }
    }

    private suspend fun until(what: String, withinMs: Long = 15_000, check: () -> Boolean) =
        assertNotNull("not in $withinMs ms: $what", withTimeoutOrNull(withinMs) { while (!check()) delay(10) })

    private val Roads.files get() = File(folder, "phone")
    private val Roads.home get() = "http://127.0.0.1:${lan.port}/".toHttpUrl()

    /** The app starts on the same phone. It tries again every few milliseconds. */
    private suspend fun Roads.start(read: Boolean = true): Start {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> ended += error })
        val vault = Vault(files, scope) { 20 }
        val start = Start(Environments(RuntimeEnvironment.getApplication(), vault, scope, config), vault, scope).also { starts += it }
        until("the list is there") { start.phone.connections.value != null && (!read || start.phone.whole.value) }
        return start
    }

    /** What the vault holds under [name], unsealed by somebody who reads it for the first time. */
    private fun Roads.saved(name: String): String = Vault(files).read(name, JsonElement.serializer()).toString()

    /** With where it came from, since such a thing is found once in many runs. */
    private fun nothingEnded() = assertEquals("nothing reached the app's scope", emptyList<String>(), ended.map { it.stackTraceToString().lines().take(14).joinToString("\n") })

    private fun keyStoreFails(times: Int) {
        val left = AtomicInteger(times)
        PhoneKeys.trouble = { if (left.getAndDecrement() > 0) throw ProviderException("Keystore operation failed") }
    }

    private fun ids(start: Start) = start.phone.connections.value.orEmpty().map { it.id }

    @Test
    fun `starting and refreshing without a change leave the computers file alone`() = Roads().use { roads ->
        runBlocking(Dispatchers.Default) {
            with(roads) {
                val empty = start()
                until("signed out") { empty.phone.connect.account.value == AccountState.SignedOut }
                assertFalse("a new phone has nothing to save", empty.vault.exists("environments"))
                empty.end()

                // A disabled manual pairing cannot change its route in the background.
                val manual = SavedEnvironment(mac.id, "Studio", listOf(overLan), enabled = false)
                Vault(files).write("environments", ListSerializer(SavedEnvironment.serializer()), listOf(manual))
                val file = File(files, "environments")
                val before = file.readBytes()
                val next = start()
                until("account checked") { next.phone.connect.account.value == AccountState.SignedOut }
                assertArrayEquals("manual pairing left alone", before, file.readBytes())
                next.signIn()
                next.phone.connect.refresh()
                assertTrue("the account replied", next.phone.connect.machines.value.listed)
                assertArrayEquals("no new computers", before, file.readBytes())
                next.end()
                nothingEnded()
            }
        }
    }

    @Test
    fun `a key store that fails once at a start costs no pairing`() = Roads().use { roads ->
        runBlocking(Dispatchers.Default) {
            with(roads) {
                lan.open()
                start().run { phone.pair(PairingTarget(home, "code")); end() }

                keyStoreFails(1)
                val second = start(read = false)
                until("the computer is back") { ids(second) == listOf(mac.id) && second.phone.whole.value }
                assertTrue("nothing was written over it", mac.id in saved("environments"))
                until("nothing left to say") { second.vault.trouble.value == VaultTrouble() }
                second.end()

                assertEquals("and it is there at the start after", listOf(mac.id), ids(start()))
                nothingEnded()
            }
        }
    }

    @Test
    fun `while the key store fails for a while nothing is lost, and what is paired meanwhile is kept too`() = Roads().use { roads ->
        StandInMac(Roads.Capabilities, id = "mini", label = "Mini").use { mini ->
            runBlocking(Dispatchers.Default) {
                with(roads) {
                    mini.pages["/oauth/token"] = { MockResponse(body = """{"access_token":"made-up","token_type":"DPoP","expires_in":3600}""") }
                    lan.open()
                    start().run { phone.pair(PairingTarget(home, "code")); phone.setPinned(mac.id, true); until("saved") { "\"pinned\":true" in saved("environments") }; end() }
                    val before = File(files, "environments").readBytes()

                    PhoneKeys.trouble = { throw ProviderException("Keystore operation failed") }
                    val second = start(read = false)
                    until("unread pairings") { "environments" in second.vault.trouble.value.waiting }
                    assertEquals("the app goes on without them", emptyList<String>(), ids(second))
                    assertFalse("and knows that some are missing", second.phone.whole.value)
                    assertTrue("which is what the user is told", "environments" in second.vault.trouble.value.waiting)
                    assertTrue(second.vault.trouble.value.signIns(second.vault.trouble.value.waiting))

                    second.phone.pair(PairingTarget(mini.url.toHttpUrl(), "code"))
                    // The same computer once more, as somebody would who thinks it is gone.
                    second.phone.pair(PairingTarget(home, "code"))
                    delay(300)
                    assertArrayEquals("nothing is written over what could not be read", before, File(files, "environments").readBytes())
                    assertEquals(emptySet<String>(), second.vault.trouble.value.unsaved)

                    PhoneKeys.trouble = null
                    until("all of them") { ids(second).toSet() == setOf(mac.id, "mini") && second.phone.whole.value }
                    assertEquals("one computer, not two", 2, ids(second).size)
                    assertTrue("with what was saved for it", second.phone.find(mac.id)!!.saved.pinned)
                    until("and saved") { "mini" in saved("environments") && second.vault.trouble.value == VaultTrouble() }
                    second.end()

                    assertEquals(setOf(mac.id, "mini"), ids(start()).toSet())
                    nothingEnded()
                }
            }
        }
    }

    @Test
    fun `a key that Android gave up for good is said once, and the list is put aside`() = Roads().use { roads ->
        runBlocking(Dispatchers.Default) {
            with(roads) {
                lan.open()
                // Pairing alone does not guarantee that an account file has ever been saved.
                val first = start()
                first.phone.pair(PairingTarget(home, "code"))
                first.signIn()
                until("the account is on disk") { "sam@example.com" in saved("connect") }
                first.end()
                val before = listOf("environments", "connect").associateWith { File(files, it).readBytes() }

                PhoneKeys.replaced = true
                val second = start()
                assertEquals(emptyList<String>(), ids(second))
                until("the account has been read") { second.phone.connect.account.value != AccountState.Loading }
                assertEquals(before.keys, second.vault.trouble.value.lost)
                for ((name, sealed) in before) {
                    val aside = files.listFiles { file -> file.name.startsWith("$name.aside.") }!!.single()
                    assertArrayEquals("$name was kept intact", sealed, aside.readBytes())
                }
                assertEquals("nobody is signed out for it, which would take computers along", AccountState.SignedOut, second.phone.connect.account.value)
                assertTrue(second.vault.tell(VaultNews.Lost))
                assertFalse(second.vault.tell(VaultNews.Lost))

                // The phone works on, and what is paired now is saved with the new key.
                second.phone.pair(PairingTarget(home, "code"))
                second.end()
                val third = start()
                assertEquals(listOf(mac.id), ids(third))
                assertEquals("nothing is said again", VaultTrouble(), third.vault.trouble.value)
                // Nobody can tell who is in what was put aside, so it goes when a computer is removed.
                third.phone.remove(mac.id)
                assertEquals(0, files.list()!!.count { ".aside." in it })
                nothingEnded()
            }
        }
    }

    @Test
    fun `a phone that is full ends nothing, and what was to be saved is written once there is room`() = Roads().use { roads ->
        runBlocking(Dispatchers.Default) {
            with(roads) {
                lan.open()
                val first = start()
                first.phone.pair(PairingTarget(home, "code"))
                try {
                    files.setWritable(false)
                    first.phone.setPinned(mac.id, true)
                    first.signIn()
                    until("it is known") { first.vault.trouble.value.unsaved == setOf("environments", "connect") }
                    delay(300)
                    nothingEnded()
                    assertTrue(first.vault.tell(VaultNews.Unsaved))
                    assertFalse("said once", first.vault.tell(VaultNews.Unsaved))
                    assertFalse("pinned" in saved("environments").replace("\"pinned\":false", ""))
                } finally {
                    files.setWritable(true)
                }
                until("written by itself") { first.vault.trouble.value == VaultTrouble() }
                first.end()

                val second = start()
                assertTrue(second.phone.find(mac.id)!!.saved.pinned)
                until("signed in") { second.phone.connect.account.value is AccountState.SignedIn }
                nothingEnded()
            }
        }
    }

    @Test
    fun `an account that cannot be read signs nobody out and takes no computer along`() = Roads().use { roads ->
        runBlocking(Dispatchers.Default) {
            with(roads) {
                tunnelHost = "127.0.0.1"; listed = true
                tunnel.open()
                start().run {
                    this.signIn()
                    until("the account's computer is saved") { mac.id in saved("environments") && "sam@example.com" in saved("connect") }
                    end()
                }

                val account = File(files, "connect")
                try {
                    account.setReadable(false)
                    val second = start()
                    until("unread account") { "connect" in second.vault.trouble.value.waiting }
                    assertEquals("nobody knows yet who is signed in", AccountState.Loading, second.phone.connect.account.value)
                    assertEquals("so the account's computer stays", listOf(mac.id), ids(second))
                    assertEquals(setOf("connect"), second.vault.trouble.value.waiting)
                    account.setReadable(true)
                    assertTrue("also in the file", mac.id in saved("environments"))
                    until("signed in as before") { second.phone.connect.account.value is AccountState.SignedIn }
                    assertEquals(listOf(mac.id), ids(second))
                    until("nothing left to say") { second.vault.trouble.value == VaultTrouble() }
                } finally {
                    account.setReadable(true)
                }
                nothingEnded()
            }
        }
    }

    @Test
    fun `the copy an earlier version kept goes, and a computer that is removed is in no file`() = Roads().use { roads ->
        runBlocking(Dispatchers.Default) {
            with(roads) {
                lan.open()
                start().run { phone.pair(PairingTarget(home, "code")); end() }
                // As on a phone that was updated long ago.
                val original = File(files, "environments.v1")
                File(files, "environments").copyTo(original)

                val second = start()
                until("the copy is gone") { !original.exists() }
                assertEquals("the list itself was read back first", listOf(mac.id), ids(second))
                assertTrue(mac.id in saved("environments"))
                second.end()
                val third = start()
                until("signed out") { third.phone.connect.account.value == AccountState.SignedOut }
                third.end()
                assertFalse("and nothing makes it again", original.exists())

                // One that is still there when a computer is removed goes with it.
                File(files, "environments").copyTo(original)
                File(files, "environments").copyTo(File(files, "environments.aside.1"))
                val fourth = start(read = false)
                fourth.phone.remove(mac.id)
                until("written") { mac.id !in saved("environments") }
                val left = files.listFiles()!!.filter { it.isFile }
                assertEquals(listOf("environments"), left.map { it.name }.filter { it.startsWith("environments") })
                for (file in left) assertFalse(file.name, mac.id in saved(file.name) || Roads.MachineToken in saved(file.name))
                nothingEnded()
            }
        }
    }
}
