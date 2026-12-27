package dev.mako.vita.code.data

import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.EnvironmentDescriptor
import dev.mako.vita.protocol.LanMachine
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SoftwareDpopKey
import java.net.UnknownHostException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkTest {
    private fun seen(id: String, host: String) = LanMachine(EnvironmentDescriptor(id, id.uppercase()), "http://$host:3773/".toHttpUrl())

    @Test
    fun `computers keep their place, and go after two silent rounds`() = runBlocking {
        val rounds = listOf(
            listOf(seen("b", "10.0.0.2"), seen("a", "10.0.0.1")),
            listOf(seen("a", "10.0.0.1"), seen("c", "10.0.0.3")),
            listOf(seen("c", "10.0.0.3"), seen("a", "10.0.0.7")),
        )
        var turn = 0
        val states = searching(pauseMs = 1) { rounds.getOrElse(turn++) { emptyList() }.asFlow() }.take(9).toList()
        val names = states.map { state -> state.machines.joinToString("") { it.id } }
        assertEquals(listOf("", "b", "ba", "ba", "bac", "bac"), names.take(6))
        assertEquals("a pass is complete only at its end", listOf(false, false, false, true), states.take(4).map { it.complete })
        val last = states.first { it.machines.none { machine -> machine.id == "b" } && it.machines.isNotEmpty() }
        assertEquals(listOf("a", "c"), last.machines.map { it.id })
        assertEquals("one computer, two addresses", listOf("10.0.0.1", "10.0.0.7"), last.machines[0].addresses.map { it.host })
    }

    @Test
    fun `a page that comes back starts with what it knew`() = runBlocking {
        val before = NearbyMachine(EnvironmentDescriptor("a", "A"), listOf("http://10.0.0.1:3773/".toHttpUrl()))
        assertEquals(listOf(before), searching(known = listOf(before), pauseMs = 1) { emptyList<LanMachine>().asFlow() }.first().machines)
    }

    @Test
    fun `a silent local address is blamed on Android only when Android guards it`() = runBlocking {
        val folder = Files.createTempDirectory("vita").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val http = OkHttpClient.Builder().dns(object : Dns { override fun lookup(hostname: String) = throw UnknownHostException(hostname) }).build()
        val key = SoftwareDpopKey.generate()
        val client = ClientIdentity("Vita test", "0.0.1", false)
        val blocked = AtomicBoolean(true)
        val route = SavedRoute.paired("http://studio.lan:3773/".toHttpUrl(), Credential.Dpop("t", Long.MAX_VALUE))
        val connection = EnvironmentConnection(
            SavedEnvironment("e", "Studio Mac", listOf(route)), http, http, key, client, Connect(ConnectConfig(), Vault(folder), http, { key }, client, scope), { true }, ShellCache(folder, scope), scope,
        ) { }
        connection.localBlocked = blocked::get
        connection.sinceBoot = { System.nanoTime() / 1_000_000 }
        try {
            connection.start()
            suspend fun problem(trouble: LinkTrouble) = withTimeout(10_000) { connection.link.first { (it as? Link.Retrying)?.problem?.trouble == trouble } as Link.Retrying }
            assertTrue("Android" in problem(LinkTrouble.LocalNetwork).reason)
            blocked.set(false)
            connection.wake()
            assertFalse("Android" in problem(LinkTrouble.Network).reason)
        } finally {
            connection.stop()
            scope.cancel()
            folder.deleteRecursively()
        }
    }
}
