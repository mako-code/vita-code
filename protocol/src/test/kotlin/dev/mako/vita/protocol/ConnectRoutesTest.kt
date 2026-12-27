package dev.mako.vita.protocol

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectRoutesTest {
    private fun paired(address: String, overConnect: Boolean = false) =
        SavedRoute.paired(address.toHttpUrl(), Credential.Bearer("t"), overConnect)

    private val lan = paired("http://192.168.1.4:3773")
    private val web = paired("https://box.example.com")

    @Test
    fun `an address is sorted by the network it belongs to`() {
        val kinds = mapOf(
            "http://127.0.0.1:1" to RouteKind.Loopback, "http://localhost:1" to RouteKind.Loopback, "http://[::1]:1" to RouteKind.Loopback,
            "http://192.168.0.2" to RouteKind.Lan, "http://172.20.1.1" to RouteKind.Lan, "http://172.32.1.1" to RouteKind.Public,
            "http://box.lan" to RouteKind.Lan, "http://mac.local" to RouteKind.Lan, "http://[fd00::1]" to RouteKind.Lan,
            "https://box.tail1.ts.net" to RouteKind.Tailnet, "http://[fd7a:115c:a1e0::5]" to RouteKind.Tailnet,
            "http://100.90.1.2" to RouteKind.Vpn, "https://box.example.com" to RouteKind.Public,
        )
        kinds.forEach { (address, kind) -> assertEquals(address, kind, paired(address).kind) }
    }

    @Test
    fun `a code or a sign-in goes without a question only where it stays between phone and machine`() {
        val encrypted = listOf("https://box.example.com", "https://192.168.0.2:3773", "https://box.tail1.ts.net")
        val tailnet = listOf("http://box.tail1.ts.net:3773", "http://[fd7a:115c:a1e0::5]:3773", "http://100.90.1.2:3773")
        val open = listOf("http://192.168.0.2:3773", "http://mac.local:3773", "http://203.0.113.9:3773", "http://box.example.com", "http://127.0.0.1:3773", "http://[fd00::1]")
        for (vpn in listOf(true, false)) {
            encrypted.forEach { assertTrue(it, it.toHttpUrl().isPrivateWay(vpn)) }
            open.forEach { assertFalse(it, it.toHttpUrl().isPrivateWay(vpn)) }
        }
        tailnet.forEach { assertTrue(it, it.toHttpUrl().isPrivateWay(vpn = true)) }
        // With the VPN off, such a name or address is asked of whatever network the phone is in.
        tailnet.forEach { assertFalse(it, it.toHttpUrl().isPrivateWay(vpn = false)) }
    }

    @Test
    fun `a token that is no more than a password stays out of plain HTTP beyond the local network`() {
        val fine = listOf(
            "https://box.example.com", "https://203.0.113.9", "http://127.0.0.1:3773", "http://localhost:3773", "http://192.168.0.2:3773", "http://10.1.2.3", "http://172.20.1.1",
            "http://169.254.3.4", "http://mac.local:3773", "http://[fd00::1]:3773", "http://[fe80::1]:3773",
        )
        val tailnet = listOf("http://100.90.1.2:3773", "http://box.tail1.ts.net", "http://[fd7a:115c:a1e0::5]")
        val refused = listOf("http://203.0.113.9:3773", "http://box.example.com:3773", "http://172.32.1.1", "http://[2001:db8::1]:3773", "http://8.8.8.8")
        for (vpn in listOf(true, false)) {
            fine.forEach { assertTrue(it, it.toHttpUrl().keepsLastingToken(vpn)) }
            refused.forEach { assertFalse(it, it.toHttpUrl().keepsLastingToken(vpn)) }
        }
        tailnet.forEach { assertTrue(it, it.toHttpUrl().keepsLastingToken(vpn = true)) }
        tailnet.forEach { assertFalse(it, it.toHttpUrl().keepsLastingToken(vpn = false)) }
    }

    @Test
    fun `a touch on a computer found nearby never lends a sign-in to an address it was not paired at`() {
        val met = "http://192.168.1.9:3773/".toHttpUrl()
        val bound = SavedRoute.paired("http://192.168.1.4:3773/".toHttpUrl(), Credential.Dpop("t", Long.MAX_VALUE))
        assertEquals(NearbyTap.Pair, nearbyTap(null, met))
        // Whoever answers there only says it is that computer. A code from the computer itself settles it.
        assertEquals(NearbyTap.AddAddress, nearbyTap(listOf(bound), met))
        assertEquals(NearbyTap.AddAddress, nearbyTap(listOf(SavedRoute.Relay), met))
        assertEquals(NearbyTap.Open, nearbyTap(listOf(bound), "http://192.168.1.4:3773/x".toHttpUrl()))
    }

    @Test
    fun `a new route lands by kind and an order the user chose is kept`() {
        val routes = listOf(SavedRoute.Relay).inserting(web).inserting(lan)
        assertEquals(listOf(lan.id, web.id, "relay"), routes.map { it.id })
        assertEquals(listOf("relay", lan.id, web.id), routes.ordered(listOf("relay", lan.id)).map { it.id })
    }

    @Test
    fun `addresses reported over the relay are learned and leave with it`() {
        val reported = listOf(
            ReportedEndpoint("http://192.168.1.4:3773", "lan"), ReportedEndpoint("http://100.90.1.2:3773", "tailnet"),
            ReportedEndpoint("http://127.0.0.1:3773", "lan"),
        )
        val routes = listOf(SavedRoute.Relay).learning(SavedRoute.Relay, reported)!!
        assertEquals(listOf(RouteKind.Lan, RouteKind.Tailnet, RouteKind.Relay), routes.map { it.kind })
        assertTrue(routes.dropLast(1).all { it.isConnectLearned })
        assertNull("nothing changes the second time", routes.learning(SavedRoute.Relay, reported))
        assertEquals(1, routes.learning(SavedRoute.Relay, emptyList())!!.size)
        assertTrue(routes.withoutConnect().isEmpty())
    }

    @Test
    fun `a token paired over https is never sent over plain http`() {
        val lanReport = listOf(ReportedEndpoint("http://192.168.1.4:3773", "lan"))
        assertNull(listOf(web).learning(web, lanReport))
        val fromLan = listOf(lan).learning(lan, listOf(ReportedEndpoint("http://192.168.1.4:3773", "lan"), ReportedEndpoint("http://10.0.0.4:3773", "lan")))!!
        assertEquals(2, fromLan.usable().size)
        val stolen = SavedRoute("learned:x@${web.id}", "http://10.0.0.4:3773/", learned = true, borrows = web.id)
        assertTrue(listOf(web, stolen).sendsTokenInClear(stolen))
        assertFalse(listOf(web, stolen).sendsTokenInClear(stolen.copy(tailscale = true)))
    }

    @Test
    fun `removing a paired address takes its borrowers along`() {
        val borrower = SavedRoute("learned:http://10.0.0.4:3773@${lan.id}", "http://10.0.0.4:3773/", learned = true, borrows = lan.id)
        val routes = listOf(lan, borrower)
        assertFalse(routes.canRemove(lan))
        assertFalse(routes.canRemove(borrower))
        assertTrue((routes + SavedRoute.Relay).canRemove(lan))
        assertEquals(listOf("relay"), (routes + SavedRoute.Relay).removing(lan.id).map { it.id })
    }

    @Test
    fun `signing out keeps what was paired by hand`() {
        val direct = paired("http://192.168.1.9:3773", overConnect = true)
        assertEquals(listOf(lan.id), listOf(lan, direct, SavedRoute.Relay).withoutConnect().map { it.id })
    }

    @Test
    fun `pairing an address replaces the learned route to it`() {
        val learned = SavedRoute("learned:http://192.168.1.4:3773", "http://192.168.1.4:3773/", learned = true, connectSession = true)
        assertEquals(listOf(lan.id, "relay"), listOf(learned, SavedRoute.Relay).pairing(lan).map { it.id })
    }
}
