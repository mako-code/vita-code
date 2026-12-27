package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectLinkTest {
    private val url = "https://relay.example.test"
    private val address = "https://host.example.test:7344/t3".toHttpUrl()
    private val config = ServerConfig(
        settings = read("""{"requireConnectDeviceApproval":true}"""),
        capabilities = read("""{"previewTunnelSetting":true}"""),
    )
    private val all = Scope.entries.mapTo(mutableSetOf()) { it.wire } + "relay:configure"
    private val linked = ConnectLink(true, "me", url, true, true, false)
    private fun read(text: String) = WireJson.parseToJsonElement(text).obj()!!
    private fun rights(
        link: ConnectLink? = linked,
        scopes: Set<String> = all,
        kind: String? = "cloudflare_tunnel",
        deviceList: Boolean = true,
        privateRoute: Boolean = true,
        remote: Boolean = false,
        settings: ServerConfig = config,
        owner: String? = "me",
    ) = SharingRights(settings, scopes, deviceList, link, owner, url, kind, remote, privateRoute)

    @Test fun `preview can be saved on its own and unreported controls are absent`() {
        val noLink = rights(link = null, scopes = setOf(Scope.SettingsWrite.wire))
        assertEquals(ShareChoice(true, null, null), noLink.choice(SharingOption.Preview))
        assertNull(noLink.choice(SharingOption.Tunnel))
        assertNull(rights(settings = ServerConfig()).choice(SharingOption.Preview))
        assertNull(rights(linked.copy(holdWebhooksWhileOffline = null)).choice(SharingOption.Webhooks))
        assertNull(rights(deviceList = false).choice(SharingOption.Approval))
        assertNull(rights(settings = ServerConfig()).choice(SharingOption.Approval))
    }

    @Test fun `the state seen on the relay prevents a stale local tunnel from being offered for approvals`() {
        assertTrue(linked.copy(managedTunnelActive = null).tunnel(null))
        assertFalse(linked.tunnel("manual"))
        assertNull(rights(kind = "manual").choice(SharingOption.Approval))
        assertFalse(rights(linked.copy(linkRevoked = true)).choice(SharingOption.Tunnel)!!.enabled)
        assertNull(rights(linked.copy(linkRevoked = true)).choice(SharingOption.Webhooks))
    }

    @Test fun `rights to read, change preferences, and replace a link are separate`() {
        val granted = all - "relay:configure"
        val ordinary = rights(scopes = granted)
        assertTrue(ordinary.choice(SharingOption.Approval)!!.enabled)
        assertEquals(ShareBlock.StopActivity, ordinary.choice(SharingOption.Tunnel)!!.off)
        assertNull(ordinary.choice(SharingOption.Webhooks)!!.on)
        assertNull(ordinary.choice(SharingOption.Activity)!!.off)
        val off = rights(linked.copy(managedTunnelActive = false), scopes = granted, kind = "manual")
        assertEquals(ShareBlock.ConfigureAtComputer, off.choice(SharingOption.Tunnel)!!.on)
        assertEquals(ShareBlock.ProtectedRoute, rights(linked.copy(managedTunnelActive = false), privateRoute = false).choice(SharingOption.Tunnel)!!.on)
        assertEquals(ShareBlock.StopActivity, rights(remote = true).choice(SharingOption.Tunnel)!!.off)
        assertEquals(ShareBlock.Permission, rights(scopes = all - Scope.SettingsWrite.wire).choice(SharingOption.Approval)!!.off)
        assertEquals(ShareBlock.Permission, rights(scopes = all - Scope.RelayWrite.wire).choice(SharingOption.Activity)!!.on)
        assertNull(rights(scopes = all - Scope.RelayRead.wire).choice(SharingOption.Tunnel))
        assertEquals(ShareBlock.SignIn, rights(owner = null).choice(SharingOption.Activity)!!.off)
    }

    @Test fun `the owner, relay, settings locks and individual capability denials are honored`() {
        val managed = config.copy(policy = ServerPolicy("Team", null, listOf("requireConnectDeviceApproval"), read("""{"connect":false,"previewTunnel":false}""")))
        val limited = rights(settings = managed)
        for (option in SharingOption.entries) assertEquals(option.name, ShareBlock.Policy, limited.choice(option)?.on)
        assertEquals(ShareBlock.OtherAccount, rights(owner = "someone else").choice(SharingOption.Tunnel)!!.off)
        assertEquals(ShareBlock.OtherAccount, rights(linked.copy(relayUrl = "https://elsewhere.test")).choice(SharingOption.Activity)!!.on)
        assertEquals(ShareBlock.ConfigureAtComputer, rights(linked.copy(linkableHere = false, managedTunnelActive = false)).choice(SharingOption.Tunnel)!!.on)
        assertFalse(linked.sameLink(linked.copy(publishAgentActivity = false)))
        assertTrue(linked.sameLink(linked.copy(reachability = read("""{"status":"reachable"}"""))))
    }

    @Test fun `activity and webhook changes do not replace a tunnel or overwrite unrelated options`() {
        val webhooks = linked.change(SharingOption.Webhooks, true, null)
        assertEquals(LinkAction.Preferences, webhooks.action)
        assertEquals(read("""{"publishAgentActivity":true,"holdWebhooksWhileOffline":true}"""), webhooks.preferences())
        val quiet = linked.change(SharingOption.Activity, false, null)
        assertEquals(read("""{"publishAgentActivity":false}"""), quiet.preferences())
        assertEquals(LinkAction.Configure, linked.change(SharingOption.Tunnel, false, null).action)
        assertEquals(LinkAction.Disconnect, linked.copy(publishAgentActivity = false).change(SharingOption.Tunnel, false, null).action)
        assertThrows(IllegalArgumentException::class.java) { linked.change(SharingOption.Approval, true, null) }
    }

    private fun response() = read("""{"ok":true,"cloudUserId":"me","environmentId":"host","endpoint":{"providerKind":"cloudflare_tunnel"},
      "endpointRuntime":{"providerKind":"cloudflare_tunnel","connectorToken":"connector","tunnelId":"named","ignored":"unknown"},
      "relayIssuer":"issuer","environmentCredential":"credential","cloudMintPublicKey":"public","unexpected":"extra"}""")

    @Test fun `a challenge and answer are bound to the exact computer, account and provider`() {
        val request = LinkRegistration("host", "me", address, url, true)
        val challenge = request.challenge("one-use")
        assertEquals("wss://host.example.test:7344/t3", challenge["endpoint"].obj()?.get("wsBaseUrl").str())
        assertEquals("127.0.0.1", challenge["origin"].obj()?.get("localHttpHost").str())
        assertEquals(7344L, challenge["origin"].obj()?.get("localHttpPort").long())
        assertEquals("one-use", challenge["challenge"].str())
        assertEquals("env-proof", request.request("env-proof")["proof"].str())
        assertNull(request.request()["proof"])
        val response = response()
        val config = request.configuration(response)
        assertEquals(url, config["relayUrl"].str())
        assertNull(config["unexpected"])
        assertNull(config["endpointRuntime"].obj()?.get("ignored"))
        assertEquals("named", config["endpointRuntime"].obj()?.get("tunnelId").str())
        assertNull(config["endpoint"])
        assertFalse(request.toString().contains("credential"))
        for ((key, value) in listOf(
            "environmentId" to JsonPrimitive("someone"), "cloudUserId" to JsonPrimitive("elsewhere"),
            "ok" to JsonPrimitive(false), "endpoint" to read("""{"providerKind":"manual"}"""),
            "endpointRuntime" to JsonNull, "environmentCredential" to JsonPrimitive(""),
        )) {
            assertThrows(key, IllegalArgumentException::class.java) { request.configuration(JsonObject(response + (key to value))) }
        }
        assertThrows(IllegalArgumentException::class.java) { LinkRegistration("host", "me", "http://192.168.1.1".toHttpUrl(), url, false) }
    }

    @Test fun `publish only mode does not request or accept new tunnel credentials`() {
        val request = LinkRegistration("host", "me", address, url, false)
        val manual = read("""{"providerKind":"manual"}""")
        val response = JsonObject(response() + ("endpoint" to manual))
        assertEquals("manual", request.challenge("one-use")["endpoint"].obj()?.get("providerKind").str())
        assertEquals(false, request.request()["managedTunnelsEnabled"].bool())
        assertThrows(IllegalArgumentException::class.java) { request.configuration(response) }
        assertEquals(JsonNull, request.configuration(JsonObject(response + ("endpointRuntime" to JsonNull)))["endpointRuntime"])
    }
}
