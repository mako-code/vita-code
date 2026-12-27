package dev.mako.vita.code.composer

import dev.mako.vita.code.data.ChatAccess
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerConfig
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only a reference goes to the computer. These scenarios never access a real credential manager. */
internal class ReferenceRequestTest : StandInTest() {
    private val answer = "secrets.answerRequest"
    private val paste = "secrets.storePasted"
    private val path = "op://Team/Deploy/token"
    private val reference = """{"provider":"team","reference":"$path"}"""

    private fun setup() {
        mac.config = JsonObject(mac.config + json("""{
            "featureFlags":{"secretProviders":true},"secretRequestReferences":true,"pastedSecretReferences":true,
            "settings":{"secretProviders":{"team":{"label":"Team vault","kind":"one_password","config":{"account":"office"}}}}
        }"""))
        mac.answers[answer] = { json("{}") }
        mac.answers[paste] = { json("""{"file":"/private/example"}""") }
        stage.thread(host, "t")
        stage.until("draft") { stage.sees("Reply") || stage.sees("Ask anything") }
    }

    private fun ask(fields: String = "") {
        mac.thread("t", parts = """{${StandInMac.Running},"visibleTurnItems":[{
            "visibility":"local","sourceThreadId":"t","sourceItemId":"secret","item":{"id":"secret","type":"secret_request",
            "threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}",
            "label":"Deploy token","reason":"To deploy","secretStatus":"pending"$fields}}]}""")
        stage.until("card") { stage.sees("Deploy token") }
    }

    @Test fun `the secret request accepts a reference without placing it in the message`() = with(stage) {
        setup()
        ask()
        until("configured manager", 3_000) { sees("Team vault") }
        tap("Team vault")
        type("wrong", into = "Reference")
        assertFalse(canTap("Save"))
        assertTrue(mac.asked(answer).isEmpty())
        type(path, into = "Reference")
        until("ready") { canTap("Save") }
        shot("reference-answer")
        tap("Save")
        until("answered") { mac.asked(answer).isNotEmpty() }
        assertEquals(json("""{"type":"reference","reference":$reference}"""), mac.asked(answer).single()["answer"])
        assertFalse(path in draft().string)
    }

    @Test fun `the composer reads reference support from server config even without the old descriptor bit`() = with(stage) {
        setup()
        type("/sec")
        until("command") { sees("/secret") }
        tap("/secret")
        until("configured manager", 3_000) { sees("Team vault") }
        tap("Team vault")
        type("wrong", into = "Reference")
        type("DEPLOY_TOKEN")
        assertFalse(canTap("Add to message"))
        type(path, into = "Reference")
        tap("Add to message")
        until("reference inserted") { "DEPLOY_TOKEN" in draft().string }
        assertEquals(json(reference), mac.asked(paste).single()["reference"])
        assertFalse(path in draft().string)
    }

    @Test fun `loss of access clears the selected source and its path instead of sending it as a typed key`() = with(stage) {
        setup()
        ask()
        until("configured manager", 3_000) { sees("Team vault") }
        tap("Team vault")
        type(path, into = "Reference")
        until("ready") { canTap("Save") }
        pretend<Set<String>>(host, "_scopes") { it - Scope.ProvidersManage.wire }
        until("no more reference") { !sees("Team vault") && !sees("Reference") }
        assertFalse(canTap("Save"))
        assertFalse(sees(path))
        assertTrue(mac.asked(answer).isEmpty())
    }

    @Test fun `a form with named fields stays typed even with a vault configured`() = with(stage) {
        setup()
        ask(""","fields":[{"name":"account","label":"Account","secret":false},{"name":"token","label":"Key"}]""")
        until("fields") { sees("Account") && sees("Key") }
        assertFalse(sees("Team vault"))
        type("k", into = "Key")
        assertFalse(canTap("Save"))
        type("work", into = "Account")
        tap("Save")
        until("answered") { mac.asked(answer).isNotEmpty() }
        assertEquals(json("""{"type":"save","values":{"account":"work","token":"k"}}"""), mac.asked(answer).single()["answer"])
    }

    @Test fun `a typed secret cannot resurface on switching sources or after the chat loses access`() = with(stage) {
        setup()
        ask()
        type("example", into = "Deploy token")
        until("typed") { canTap("Save") }
        tap("Team vault")
        tap("Value")
        assertFalse(canTap("Save"))
        type("a second value", into = "Deploy token")
        until("typed again") { canTap("Save") }
        val original = host.chatAccess.value
        pretend<ChatAccess?>(host, "_chatAccess") { null }
        pretend<ChatAccess?>(host, "_chatAccess") { original }
        until("empty") { sees("Deploy token") && !canTap("Save") }
        assertTrue(mac.asked(answer).isEmpty())
    }

    @Test fun `a changed vault account with the same label invalidates a prepared paste`() = with(stage) {
        setup()
        type("/sec")
        until("command") { sees("/secret") }
        tap("/secret")
        until("configured manager") { sees("Team vault") }
        tap("Team vault")
        type(path, into = "Reference")
        type("DEPLOY_TOKEN")
        assertTrue(canTap("Add to message"))
        val other = json(mac.config.toString().replace("office", "other"))
        pretend<ServerConfig?>(host, "_config") { ServerConfig.of(other) }
        until("different account") { sees("Paste the key or password") && !sees("Reference") }
        assertFalse(canTap("Add to message"))
        assertTrue(mac.asked(paste).isEmpty())
        assertFalse(path in draft().string)
    }

    @Test fun `a refused lookup keeps the path for retry and hides diagnostics from the computer`() = with(stage) {
        setup()
        ask()
        mac.answers[answer] = { throw Refusal("OrchestrationDispatchError", "private diagnostic") }
        tap("Team vault")
        type(path, into = "Reference")
        tap("Save")
        until("the safe error") { sees("Couldn’t read this reference") }
        assertFalse(sees("private diagnostic"))
        assertTrue(canTap("Save"))
        mac.answers[answer] = { json("{}") }
        tap("Save")
        until("sent again") { mac.asked(answer).size == 2 }
        assertEquals(mac.asked(answer).first(), mac.asked(answer).last())
    }
}
