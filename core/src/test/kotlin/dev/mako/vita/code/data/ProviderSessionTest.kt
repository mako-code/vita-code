package dev.mako.vita.code.data

import dev.mako.vita.protocol.SavedRoute
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderSessionTest {
    @Test fun `account transfers never follow the phone onto a plain network route`() {
        fun route(address: String) = SavedRoute("paired", address)
        assertTrue(SavedRoute.Relay.protectsAccount())
        assertTrue(route("https://computer.test/").protectsAccount())
        assertTrue(route("http://127.0.0.1:4600/").protectsAccount())
        assertTrue(route("http://[::1]:4600/").protectsAccount())
        assertFalse(route("http://192.168.3.4:4600/").protectsAccount())
        assertFalse(route("http://127.0.0.1.remote.test/").protectsAccount())
        assertFalse(route("http://127.0.0.1@remote.test/").protectsAccount())
        assertFalse(route("http://remote.test/").copy(pairedOverConnect = true, tailscale = true).protectsAccount())
        assertFalse(SavedRoute("missing").protectsAccount())
    }
}
