package dev.mako.vita.protocol

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectedWordsTest {
    @Test
    fun `a computer says in plain words how it is connected`() {
        fun words(address: String, tailscale: Boolean = false) = SavedRoute.paired(address.toHttpUrl(), Credential.Bearer("t"), tailscale = tailscale).connectedWords
        assertEquals("Connected directly on this network", words("http://192.168.1.4:3773/"))
        assertEquals("Connected directly over Tailscale", words("https://studio.tail1.ts.net/"))
        assertEquals("Connected directly over Tailscale", words("http://100.101.1.2:3773/", tailscale = true))
        assertEquals("Connected directly over your VPN", words("http://100.101.1.2:3773/"))
        assertEquals("Through T3 Connect", SavedRoute.Relay.connectedWords)
        assertEquals("Connected at mac.example.com", words("https://mac.example.com/"))
    }

    @Test
    fun `an address of T3 Connect is called that, and stays the address it is`() {
        val route = SavedRoute.paired("https://prod-0a1b2c3d4e5f.t3coderelay.com/".toHttpUrl(), Credential.Bearer("t"))
        assertEquals("Through T3 Connect", route.connectedWords)
        assertEquals("T3 Connect", route.displayName)
        assertEquals("https://prod-0a1b2c3d4e5f.t3coderelay.com/", route.address)
        assertEquals("only its name is another", RouteKind.Public, route.kind)
        val other = SavedRoute.paired("https://not-t3coderelay.com/".toHttpUrl(), Credential.Bearer("t"))
        assertEquals("not-t3coderelay.com", other.displayName)
    }
}
