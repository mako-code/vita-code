package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatGptSignInTest {
    private val callback = "http://127.0.0.1:49180/auth/callback"
    private val state = "a".repeat(32)
    private val url = "https://auth.openai.com/api/accounts/authorize?response_type=code&client_id=dynamic_agent_client" +
        "&redirect_uri=$callback&state=$state&code_challenge_method=S256&code_challenge=${"c".repeat(43)}" +
        "&nonce=nn&ext_agent_host_id=target&agent_name_hint=T3+Code&login_hint=hidden&id_token_hint=hidden&other=hidden"

    @Test fun `copying for another browser keeps the request but neither the login nor a token`() {
        val page = ChatGptPage.parse(url)!!
        assertEquals(49180, page.port)
        val public = page.forOtherBrowser()
        assertFalse("hidden" in public || "token" in public || "hidden" in page.toString())
        assertEquals("T3 Code", public.toHttpUrl().queryParameter("agent_name_hint"))
        assertEquals(callback, public.toHttpUrl().queryParameter("redirect_uri"))
        assertNotNull(ChatGptPage.parse(public))
    }

    @Test fun `only T3 requests for the expected identity provider with a unique loopback address work`() {
        for (bad in listOf(
            url.replace("openai.com", "openai.com.another.test"), url.replace("https:", "http:"),
            url.replace("49180", "65536"), url.replace("49180", "0"), url.replace("127.0.0.1", "localhost"),
            url.replace("127.0.0.1", "192.168.3.2"), url.replace(state, "short"), url.replace("S256", "plain"),
            url.replace("dynamic_agent_client", "bad"), url.replace("authorize", "authorize/"), url + "#fragment",
            url + "&st%61te=$state", url + "&redirect_uri=$callback", url + "&response_type=code",
        )) assertNull(ChatGptPage.parse(bad))
        assertTrue("chatgpt-change-account".isChatGptMethod())
        assertTrue("chatgpt-profile:oaiapp_Office".isChatGptMethod())
        assertFalse("chatgpt-profile:secret".isChatGptMethod())
    }

    @Test fun `callback must belong to this exact request, including state and port`() {
        val page = ChatGptPage.parse(url)!!
        val answer = "$callback?state=$state&code=ok"
        assertEquals(answer, page.callbackFrom(answer.removePrefix("http://")))
        assertNotNull(page.callbackFrom("$callback?state=$state&error=access_denied"))
        for (bad in listOf(answer + "&code=second", answer + "&state=$state", answer + "&error=error", answer + "#foo",
            answer + "&client_id=invalid", answer.replace(state, "unrelated"), answer.replace("49180", "49181"),
            answer.replace("127.", "foo@127."), answer.replace("/auth/", "/other/"), answer.replace("ok", ""))) {
            assertNull(page.callbackFrom(bad))
        }
    }

    private fun json(raw: String) = WireJson.parseToJsonElement(raw).obj()!!
    private val registration = json("""{"clientId":"oaiapp_sample","subject":"test","email":"a@example.test","idTokenHint":"exclude"}""")
    private val credentials = json("""{"clientId":"oaiapp_sample","subject":"test","email":"a@example.test","issuer":"https://auth.openai.com",
        "scopes":["chatgpt.tokens.use.direct"],"idToken":"fixture","accessToken":"fixture","refreshToken":null,
        "earliestRefreshAt":null,"expiresAt":100,"extra":"exclude"}""")
    private fun profile(changes: String = "{}", expected: JsonObject? = registration) = ChatGptProfile.read(
        JsonObject(mapOf("registration" to registration, "credentials" to JsonObject(credentials + json(changes)))), expected, 10,
    )

    @Test fun `credentials stay out of labels, unexpected fields are dropped, and the deadline is checked again on import`() {
        val reply = profile()!!
        assertEquals("a@example.test", reply.email)
        assertFalse("fixture" in reply.toString())
        assertFalse("exclude" in reply.forImport(99).toString())
        assertNull(reply.forImport(100))
        val reconnect = ChatGptProfile.reconnect(registration)!!
        assertFalse("idTokenHint" in reconnect)
        assertEquals(JsonPrimitive("oaiapp_sample"), reconnect["clientId"])
    }

    @Test fun `a different or expired identity never reaches the destination`() {
        for (bad in listOf("""{"issuer":"other"}""", """{"email":"b@example.test"}""", """{"clientId":"oaiapp_other"}""",
            """{"scopes":[]}""", """{"idToken":""}""", """{"accessToken":3}""", """{"subject":"other"}""",
            """{"expiresAt":"100"}""", """{"expiresAt":8}""", """{"idToken":"${"a".repeat(16385)}"}""",
        )) assertNull(profile(bad))
        assertNull(profile(expected = json("""{"clientId":"oaiapp_other"}""")))
        assertNull(profile(expected = json("""{"clientId":"oaiapp_sample","subject":"not-me"}""")))
        assertNotNull(profile(expected = null))
    }
}
