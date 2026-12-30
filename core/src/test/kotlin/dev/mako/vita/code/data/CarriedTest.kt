package dev.mako.vita.code.data

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Prompts and settings in a file: what goes in, what stays on the phone, and what a file may change. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CarriedTest {
    private fun prefs() = Prefs(File.createTempFile("carried", ".json"), CoroutineScope(Dispatchers.Default))
    private val size = pref("codeFontSize", 13)
    private val quiet = pref("quietHours", false)

    @Test
    fun `another phone gets the prompts and settings`() {
        val old = prefs()
        SavedPrompts.save(old, "Run the tests")
        old[size] = 17
        old[quiet] = true
        val next = prefs()
        CarriedFile.take(next, CarriedFile.read(CarriedFile.write(old))!!)
        assertEquals(listOf("Run the tests"), next[SavedPrompts.all].map { it.text })
        assertEquals(17 to true, next[size] to next[quiet])
    }

    @Test
    fun `nothing leaves the phone that is not on the list`() {
        val prefs = prefs()
        prefs[pref("somethingNew", "")] = "a-secret-token"
        prefs[pref("agentAlerts", false)] = true
        prefs[pref("writingHelp", JsonObject(emptyMap()))] = dev.mako.vita.protocol.WireJson.parseToJsonElement("""{"environmentId":"mac9"}""") as JsonObject
        val file = CarriedFile.write(prefs)
        assertFalse(file, "a-secret-token" in file || "somethingNew" in file || "\"agentAlerts\"" in file || "mac9" in file)
        for (name in CarriedFile.Names) assertFalse(name, Regex("token|secret|credential|password|account|push|url", RegexOption.IGNORE_CASE).containsMatchIn(name))
    }

    @Test
    fun `a file changes nothing it may not`() {
        val prefs = prefs()
        val alerts = pref("agentAlerts", false)
        val file = CarriedFile.read("""{"kind":"vita-code-settings","version":1,"prompts":[{"id":"1","name":" ","text":" "}],"settings":{"agentAlerts":true,"codeFontSize":"huge","writingHelp":{"environmentId":"mac9"}}}""")!!
        CarriedFile.take(prefs, file)
        assertFalse("alerts are asked for on each phone", prefs[alerts])
        assertEquals("a value nobody can read counts as the default", 13, prefs[size])
        assertTrue("an empty prompt is none", prefs[SavedPrompts.all].isEmpty())
        assertFalse("mac9" in prefs.named(CarriedFile.Names).toString())
    }

    @Test
    fun `prompts are added once and none is lost`() {
        val prefs = prefs()
        SavedPrompts.save(prefs, "Mine")
        val mine = prefs[SavedPrompts.all].single()
        val file = CarriedFile.read("""{"kind":"vita-code-settings","version":1,"prompts":[{"id":"${mine.id}","name":"Other","text":"Another one"},{"id":"9","name":"Mine","text":"Mine"}],"settings":{}}""")!!
        repeat(2) { CarriedFile.take(prefs, file) }
        assertEquals(listOf("Mine", "Another one"), prefs[SavedPrompts.all].map { it.text })
        assertEquals("each has an id of its own", 2, prefs[SavedPrompts.all].map { it.id }.toSet().size)
    }

    @Test
    fun `any other file is refused`() {
        for (text in listOf("", "no", "[]", "{}", """{"kind":"other","version":1}""", """{"kind":"vita-code-settings"}""", """{"kind":"vita-code-settings","version":2,"settings":{}}""")) assertNull(text, CarriedFile.read(text))
        assertTrue(CarriedFile.read("""{"kind":"vita-code-settings","version":1}""")!!.empty)
    }
}
