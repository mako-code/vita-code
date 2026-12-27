package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.PairingTarget
import dev.mako.vita.protocol.RouteKind
import dev.mako.vita.protocol.SignInStep
import dev.mako.vita.protocol.kind
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Somebody who paired a computer with a code at home, and signed in to T3 Connect as well, goes out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AwayFromHomeTest {
    private suspend fun until(what: String, withinMs: Long = 15_000, check: () -> Boolean) =
        assertNotNull("not in $withinMs ms: $what", withTimeoutOrNull(withinMs) { while (!check()) delay(10) })

    @Test
    fun `a computer paired at home is reached over T3 Connect from anywhere`() = Roads().use { roads ->
        runBlocking(Dispatchers.Default) {
            with(roads) {
                tunnelHost = "127.0.0.1"; listed = true
                lan.open(); tunnel.open()
                val app = RuntimeEnvironment.getApplication()
                val phone = Environments(app, Vault(File(folder, "phone")), scope, config)
                until("the list is read") { phone.connections.value != null }

                val home = "http://127.0.0.1:${lan.port}/".toHttpUrl()
                val computer = phone.pair(PairingTarget(home, "code"))
                fun ways() = computer.saved.routes.map { it.kind }
                suspend fun over(kind: RouteKind, withinMs: Long = 15_000) = until("over $kind, now ${computer.route.value?.kind} and ${computer.link.value}", withinMs) { computer.link.value == Link.Online && computer.route.value?.kind == kind }
                over(RouteKind.Loopback)
                assertEquals("without an account there is only the paired address", listOf(RouteKind.Loopback), ways())

                val step = phone.connect.begin("sam@example.com") as SignInStep.EmailCode
                phone.connect.confirm(step, "424242")
                until("the way over T3 Connect") { ways() == listOf(RouteKind.Loopback, RouteKind.Relay) }
                assertEquals("one computer, not two", 1, phone.connections.value!!.size)
                over(RouteKind.Loopback)
                assertEquals("what was paired is kept", home.toString(), computer.saved.routes.first().address)

                // Out of the house.
                lan.disconnect()
                over(RouteKind.Relay)

                // Whoever takes the way off does not get it back with the next look at the account.
                lan.open()
                phone.removeRoute(computer.id, "relay")
                over(RouteKind.Loopback)
                phone.connect.refresh(); delay(500)
                assertEquals(listOf(RouteKind.Loopback), ways())
                phone.addFromConnect(computer.id)
                assertEquals("and back by hand", listOf(RouteKind.Loopback, RouteKind.Relay), ways())

                phone.connect.signOut()
                until("the account's way goes with it") { ways() == listOf(RouteKind.Loopback) }
                over(RouteKind.Loopback)

                // One that is removed while signed in stays away.
                val again = phone.connect.begin("sam@example.com") as SignInStep.EmailCode
                phone.connect.confirm(again, "424242")
                until("signed in again") { ways().size == 2 }
                phone.remove(computer.id)
                phone.connect.refresh(); delay(500)
                assertEquals(0, phone.connections.value!!.size)
            }
        }
    }
}
