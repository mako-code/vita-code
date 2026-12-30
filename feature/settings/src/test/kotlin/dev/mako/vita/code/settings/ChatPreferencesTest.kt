package dev.mako.vita.code.settings

import dev.mako.vita.code.data.dollars
import androidx.compose.ui.semantics.SemanticsActions
import dev.mako.vita.code.data.BubbleSource
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.HelpEffort
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.code.data.ToolCalls
import dev.mako.vita.code.data.VoiceDestination
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Scope
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val TextModel = """{"textGenerationModelSelection":{"instanceId":"codex","model":"gpt-6-luna"}}"""

/** The samples of a chat, a recording and writing help, and the way back to a default. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h3200dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatPreferencesTest {
    private val tool = ToolMac(more = TextModel)
    private lateinit var stage: ToolStage
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)

    @After fun end() {
        scope.coroutineContext[Job]!!.cancel()
        if (::stage.isInitialized) stage.end()
        tool.close()
    }

    private fun open(page: String, more: dev.mako.vita.code.data.Graph.() -> Unit = {}) = ToolStage("/$page", tool, more = more).also { stage = it }

    @Test fun `bubble choices stay below their label during a reversal and close with their switch`() = with(open(SettingsPages.Chat)) {
        fun press(name: String) = checkNotNull(row(name)).config[SemanticsActions.OnClick].action!!.invoke()
        fun checkFrames(label: String, frames: Int) = repeat(frames) { frame ->
            page.frame()
            val choices = row("Custom") ?: return@repeat
            val bottom = checkNotNull(row(label)).boundsInRoot.bottom
            val top = choices.positionInRoot.y
            val gap = (top - bottom) / page.root.resources.displayMetrics.density
            assertTrue("$label at frame $frame, gap $gap dp", gap >= 9.5f)
        }
        val mine = "Your bubble color"
        val reply = "Agent bubble color"
        touch("Chat bubbles")
        press(mine)
        checkFrames(mine, 6)
        press(mine)
        checkFrames(mine, 3)
        press(mine)
        checkFrames(mine, 40)
        assertNotNull(row("Match wave"))
        if (System.getenv("VITA_PICTURES") != null) {
            page.shot("settings-sent-palette", checkNotNull(row(reply)).boundsInRoot.bottom.toInt())
        }
        press(mine)
        checkFrames(mine, 40)
        assertNull(row("Custom"))
        touch("Chat bubbles")
        touch(reply)
        touch("Custom")
        press("Chat bubbles")
        checkFrames(reply, 45)
        assertNull(row("Custom"))
        touch("Chat bubbles")
        assertNull("turning replies back on keeps the editor closed", row("Custom"))
        assertEquals(BubbleSource.Custom, page.graph.prefs[DevicePrefs.bubbleColors].reply.source)
    }

    @Test fun `a custom hex color stays on its side when replies are switched off and back on`() = with(open(SettingsPages.Chat)) {
        fun choices() = page.graph.prefs[DevicePrefs.bubbleColors]
        assertEquals(Spot.ReplyColor, Spot.of("chat#QuietBubbles"))
        fun checkGap(label: String) {
            val bottom = checkNotNull(row(label)).boundsInRoot.bottom
            val top = checkNotNull(row("Custom")).boundsInRoot.top
            val gap = (top - bottom) / page.root.resources.displayMetrics.density
            assertTrue("$label has only $gap dp before its choices", gap >= 10f)
        }
        touch("Agent bubble color")
        checkGap("Agent bubble color")
        touch("Custom")
        touch("Adjust color")
        type("Hex code", "#C55588")
        assertEquals(0xC55588, choices().reply.rgb)
        type("Hex code", "D0")
        assertEquals("a partial edit keeps the last usable color", 0xC55588, choices().reply.rgb)
        type("Hex code", "4EC580")
        if (System.getenv("VITA_PICTURES") != null) page.shot("settings-reply-dial")
        touch("Chat bubbles")
        assertFalse(page.graph.prefs[DevicePrefs.chatBubbles])
        touch("Your bubble color")
        checkGap("Your bubble color")
        touch("Match wave")
        touch("Chat bubbles")
        assertEquals(BubbleSource.Wave, choices().sent.source)
        assertEquals(BubbleSource.Custom, choices().reply.source)
        assertEquals(0x4EC580, choices().reply.rgb)
    }

    @Test fun `the chat sample follows the visibility of steps`() = with(open(SettingsPages.Chat)) {
        assertTrue(says("Ran the tests"))
        assertFalse(says("The finished step is hidden."))
        for (hiding in ToolCalls.entries - ToolCalls.ShowAll) {
            page.graph.prefs[DevicePrefs.toolCalls] = hiding
            page.turn(60)
            assertTrue("$hiding", says("The finished step is hidden.") && !says("Ran the tests"))
        }
        assertTrue("the reply always shows", says("Yes, all 48 pass."))
    }

    @Test fun `a replayed reply arrives whole, in order and with a beat for each word`() {
        val text = "Yes, all 48 pass."
        val words = arrivingWords(text)
        assertEquals(4, words.size)
        assertEquals(text.length, words.last().end)
        assertTrue(words.zipWithNext().all { (one, next) -> one.end < next.end && one.at < next.at })
        assertEquals("writing without spaces ends as well", 11, arrivingWords("はい、すべて通ります。").last().end)
    }

    @Test fun `a test recording waits for the user at both ends`() {
        val test = VoiceTest(scope)
        var begun = 0
        var sent = 0
        val trial = VoiceTrial { done, listener -> begun++; listener.full(); done.await(); listener.writing(); sent++; " two words " }
        assertEquals("nothing is recorded before", 0, begun)
        test.start(trial)
        assertEquals(VoiceTest.State.Listening(full = true), test.state)
        assertEquals("a full recording is not sent by itself", 1 to 0, begun to sent)
        test.finish()
        assertEquals(VoiceTest.State.Heard("two words"), test.state)
        test.leave()
        assertEquals("words that are there stay", VoiceTest.State.Heard("two words"), test.state)
        test.discard()
        assertEquals(VoiceTest.State.Idle, test.state)
    }

    @Test fun `a discarded or left recording is sent nowhere and says nothing later`() {
        for (drop in listOf(VoiceTest::discard, VoiceTest::leave)) {
            val test = VoiceTest(scope)
            var sent = 0
            lateinit var late: TestListener
            test.start { done, listener -> late = listener; done.await(); sent++; "never" }
            drop(test)
            test.finish()
            late.level(1f); late.full(); late.writing()
            assertEquals(VoiceTest.State.Idle, test.state)
            assertEquals(0f, test.level.floatValue)
            assertEquals(0, sent)
        }
    }

    @Test fun `an unheard or failed recording can be told apart`() {
        val test = VoiceTest(scope)
        test.start { _, _ -> "  " }
        assertEquals(VoiceTest.State.Failed(R.string.settings_voice_test_nothing), test.state)
        test.start { _, _ -> throw VoiceTestException(R.string.settings_voice_test_microphone) }
        assertEquals(VoiceTest.State.Failed(R.string.settings_voice_test_microphone), test.state)
        test.start { _, _ -> awaitCancellation() }
        assertTrue(test.busy)
        test.discard()
    }

    @Test fun `sound goes to the chosen computer only once words are asked for`() {
        tool.mac.pages["/api/voice/cloud/openai/transcribe"] = { MockResponse.Builder().code(200).body("""{"text":"hello there"}""").build() }
        fun sent() = tool.mac.visits.count { it.url.encodedPath.endsWith("/transcribe") }
        with(open(SettingsPages.Voice)) {
            val test = VoiceTest(scope)
            val computer = page.graph.environments.connections.value!!.single()
            val trial = ComputerTrial(computer, VoiceDestination(StandInMac.Id, "openai")) { _, _ -> ByteArray(32_000) }
            test.start(trial)
            page.turn(20)
            assertEquals(0, sent())
            test.discard()
            page.turn(20)
            assertEquals(0, sent())
            test.start(trial)
            test.finish()
            until("the words") { test.state == VoiceTest.State.Heard("hello there") }
            assertEquals(1, sent())
        }
    }

    @Test fun `the chosen engine says where it works and what it needs`() = with(open(SettingsPages.Voice) { voice.choose(VoiceDestination(StandInMac.Id, "openai")) }) {
        until("the place") { says("Becomes text at OpenAI, through ${StandInMac.Label}. Doesn’t work offline.") }
        page.graph.voice.choose(VoiceDestination(StandInMac.Id))
        until("the computer itself") { says("Becomes text on ${StandInMac.Label}. Needs a connection to it.") }
        assertNotNull(row("Make a test recording"))
        assertTrue("opening the page sends nothing", tool.mac.visits.none { it.url.encodedPath.endsWith("/transcribe") })
    }

    @Test fun `writing help names its writer and polishes the sample only when asked`() {
        tool.mac.texts.writes = { "Fix the cut-off login button." }
        with(open(SettingsPages.Help)) {
            until("the writer") { says("Written by") }
            assertTrue(state("Written by").orEmpty(), nodes().any { "Luna · Codex" in it.config.toString() })
            assertTrue("opening the page asks nothing", tool.mac.texts.asked.isEmpty())
            touch("Polish a sample")
            until("the result") { says("Fix the cut-off login button.") }
            assertEquals(1, tool.mac.texts.asked.size)
            val usage = page.graph.prefs[DevicePrefs.helpUses].details(java.time.LocalDate.now().toEpochDay(), SmartFeature.Polish).single()
            assertTrue(usage.estimated && usage.tokens.total > 0)
        }
    }

    @Test fun `the price comes only from the computer that ran the helper`() {
        tool.mac.answers["server.getUsageSummary"] = {
            kotlinx.serialization.json.Json.parseToJsonElement("""
                {"contractVersion":6,"readAt":"${java.time.Instant.now()}",
                 "sources":[{"fingerprint":{"hostId":"h","provider":"codex","resolvedHomePath":"/c","volumeId":"1"},"status":"ok","distinctSessions":1}],
                 "buckets":[{"day":"${java.time.LocalDate.now()}","provider":"codex","model":"m","sourcePath":"/c",
                 "totals":{"outputTokens":100},"costUsd":1,"costSource":"modelPriced","records":1}]}
            """)
        }
        with(open(SettingsPages.Help) {
            val today = java.time.LocalDate.now().toEpochDay()
            val run = dev.mako.vita.code.data.HelperUsage(StandInMac.Id, "m", dev.mako.vita.protocol.TokenCounts(outputTokens = 20), false)
            prefs[DevicePrefs.helpUses] = dev.mako.vita.code.data.HelpUses()
                .plus(SmartFeature.Polish, today, run)
                .plus(SmartFeature.Reply, today, run.copy(machine = "offline"))
        }) {
            until("partial price") { says("Tokens 40") && says(dollars(0.20) + " (1/2)") }
            touch("Details")
            until("unpriced model") { says("API cost —") && says("Show less") }
            if (System.getenv("VITA_PICTURES") != null) page.shot("helper-usage")
        }
    }

    @Test fun `turning helpers off keeps their usage visible and preserves feature choices`() {
        with(open(SettingsPages.Help) {
            prefs[DevicePrefs.helpUses] = dev.mako.vita.code.data.HelpUses().plus(
                SmartFeature.Polish, java.time.LocalDate.now().toEpochDay(),
                dev.mako.vita.code.data.HelperUsage("offline", "model", dev.mako.vita.protocol.TokenCounts(12, outputTokens = 5), true),
            )
        }) {
            val prefs = page.graph.prefs
            val before = prefs[DevicePrefs.writingHelp]
            until("estimated usage") { says("≈17") && says("API cost —") }
            touch("Details")
            until("per-helper usage") { says("Show less") && says("Polish") }
            touch("Show less")
            touch("Enable helpers")
            until("disabled") { !prefs[DevicePrefs.writingHelp].on && row("Polish a sample") == null }
            assertTrue(says("≈17"))
            assertTrue(SmartFeature.entries.none { prefs[DevicePrefs.writingHelp].allows(it) })
            touch("Enable helpers")
            until("choices restored") { prefs[DevicePrefs.writingHelp] == before }
        }
    }

    @Test fun `a sample that failed leads to the providers`() {
        tool.mac.texts.refusals += 500 to "The model is not signed in."
        with(open(SettingsPages.Help)) {
            until("the sample") { row("Polish a sample") != null }
            assertNull(row("Check the providers"))
            touch("Polish a sample")
            until("the way on") { row("Check the providers") != null }
            touch("Check the providers")
            assertEquals(SettingsPages.Providers, (Nowhere.opened.last() as Route.Settings).page)
        }
    }

    @Test fun `without permission the way on is to pair again and not the providers`() {
        tool.mac.scopes = tool.mac.scopes - Scope.OrchestrationOperate.wire
        with(open(SettingsPages.Help)) {
            until("the reason") { says("This phone may not start work on ${StandInMac.Label}.") }
            touch("No computer can help now")
            assertEquals(Route.Pair(), Nowhere.opened.last())
        }
    }

    @Test fun `an override is marked and can be taken back by itself`() = with(open(SettingsPages.HelpEach) {
        prefs[DevicePrefs.writingHelp] = prefs[DevicePrefs.writingHelp].with(SmartFeature.CatchUp) { it.copy(model = "codex/gone", effort = HelpEffort.Thorough) }
    }) {
        fun own() = page.graph.prefs[DevicePrefs.writingHelp].features[SmartFeature.CatchUp.key]
        until("the mark") { says("Set only for this action") }
        assertTrue("the others say that they inherit", says("Uses the default"))
        touch("Reset model to default")
        assertEquals(null to HelpEffort.Thorough, own()?.model to own()?.effort)
        until("its reset is gone") { row("Reset model to default") == null }
        touch("Reset effort to default")
        assertNull("nothing of it is left", own()?.effort)
        until("nothing is set apart") { !says("Set only for this action") && row("Reset effort to default") == null }
    }

    @Test fun `every language has all words with the same places in them`() {
        fun words(folder: File) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(folder, "chat_preferences.xml")).getElementsByTagName("string")
            .let { all -> (0 until all.length).associate { all.item(it).attributes.getNamedItem("name").nodeValue to all.item(it).textContent } }
        val places = Regex("""%\d\$[sd]""")
        fun marks(text: String) = places.findAll(text).map { it.value }.sorted().toList()
        val folders = File("src/main/res").listFiles().orEmpty().filter { File(it, "strings.xml").exists() }
        val english = words(File("src/main/res/values"))
        assertEquals(Languages.size, folders.size)
        for (folder in folders) {
            val theirs = words(folder)
            assertEquals(folder.name, english.keys, theirs.keys)
            for ((name, text) in english) {
                assertTrue("${folder.name}/$name", theirs.getValue(name).isNotBlank())
                assertEquals("${folder.name}/$name", marks(text), marks(theirs.getValue(name)))
            }
        }
    }
}
