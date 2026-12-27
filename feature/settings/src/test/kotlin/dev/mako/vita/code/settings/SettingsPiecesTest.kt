package dev.mako.vita.code.settings

import dev.mako.vita.code.data.MicrophoneEntry
import dev.mako.vita.code.data.MicrophoneKind
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsPiecesTest {
    @Test
    fun `versions sort as semantic versions`() {
        val sorted = listOf("0.9.9", "0.10.0-alpha", "0.10.0-alpha.1", "0.10.0-nightly.20261201.2", "0.10.0-nightly.20261201.10", "0.10.0", "0.10.1")
        assertEquals(sorted, sorted.shuffled(java.util.Random(4)).sortedWith(::compareVersions))
        assertEquals(0, compareVersions("1.2.0+a", "1.2.0+b"))
    }

    @Test
    fun `a computer is only offered its own release line`() {
        val feed = listOf("v0.2.0-nightly.20261220.1", "desktop-v9.0.0", "v0.1.9", "v0.2.0-preview.20261219.3").joinToString("") { "<id>tag:github.com,2008:Repository/12/$it</id>" }
        assertEquals("0.2.0-nightly.20261220.1", newestInFeed(feed, "nightly"))
        assertEquals("0.2.0-preview.20261219.3", newestInFeed(feed, "preview"))
        assertEquals("0.1.9", newestInFeed(feed, "stable"))
        assertEquals("stable", releaseChannel("0.2.0-nightly"))
    }

    @Test
    fun `every kind of microphone is in the order once`() {
        assertEquals(MicrophoneKind.entries, microphoneOrder(emptyList()).map { it.kind })
        val headset = MicrophoneEntry(MicrophoneKind.Bluetooth, "x", "Headset")
        val order = microphoneOrder(listOf(headset, MicrophoneEntry(MicrophoneKind.BuiltIn, "old", "Phone"), headset))
        assertEquals(1, order.count { it.uid == "x" })
        assertEquals(headset, order.first())
        assertEquals(MicrophoneKind.entries.toSet(), order.filter { it.uid == null }.map { it.kind }.toSet())
        assertEquals(order, microphoneOrder(order))
    }

    @Test
    fun `a tracker keeps the order of its scopes and none unbinds it`() {
        assertEquals(json("""{"tracker":"linear","accountId":"me","scope":"b","additionalScopes":["a","c"]}"""), trackerBinding("linear", "me", listOf("b", "gone", "a"), listOf("a", "b", "c")))
        assertEquals(json("""{"tracker":"github","scope":"a"}"""), trackerBinding("github", null, emptyList(), listOf("a")))
        assertEquals(JsonNull, trackerBinding("linear", null, listOf("a"), emptyList()))
    }

    @Test
    fun `editing a Claude account keeps what this app does not know`() {
        val stored = json("""{"driver":"claudeAgent","enabled":false,"displayName":"Old","config":{"homePath":"/a","other":1}}""")
        assertEquals(json("""{"driver":"claudeAgent","enabled":false,"displayName":"New","config":{"other":1}}"""), claudeInstance(stored, "New", "", adding = false))
        assertEquals("claudeAgent_work_2", claudeInstanceId(" Work! ", setOf("claudeAgent_work")))
        assertFalse(claudeInstanceId("", emptySet()) == "claudeAgent")
        assertTrue(claudeInstanceId("x".repeat(90), setOf("claudeAgent_" + "x".repeat(48))).length <= 64)
    }

    @Test
    fun `imported tools are recognised by name, address and variables`() {
        assertTrue(isImportedName("My Server!", "my-server"))
        assertTrue(isImportedName("My Server!", "my-server-2"))
        assertFalse(isImportedName("My Server!", "my-server-1"))
        val found = AgentTool(json("""{"name":"db","transport":{"type":"stdio","command":"run","args":["a b"],"env":[{"name":"KEY","value":"","sensitive":true}]}}"""))
        fun saved(args: String, env: String) = json("""{"db":{"transport":{"type":"stdio","command":"run","args":$args,"env":$env}}}""")
        assertTrue(found.isAdded(saved("""["a b"]""", """[{"name":"KEY","value":"***"}]""")))
        assertFalse(found.isAdded(saved("""["a","b"]""", """[{"name":"KEY","value":"***"}]""")))
        assertFalse(found.isAdded(saved("""["a b"]""", "[]")))
    }

    @Test
    fun `the gateway being off does not move a server to another group`() {
        val off = ToolServer("a", "", "labs-off", "signed-out", false)
        assertEquals(ToolGroup.NeedsSignIn, off.group)
        assertEquals(true to false, gatewayOffStops(false, listOf(off)))
        assertNull(gatewayOffStops(true, listOf(off)))
    }

    @Test
    fun `search finds words by their start and close letters, not anything`() {
        assertTrue(matches("text si", listOf("Text size")))
        assertTrue(matches("RÉSUMÉ", listOf("resume")))
        assertTrue(matches("wrktree", listOf("Worktrees")))
        assertFalse(matches("ize", listOf("Text sample")))
        assertFalse(matches("xyz", listOf("Text size")))
    }

    @Test
    fun `lists are searched without accents, and alike on a Turkish phone`() {
        val before = java.util.Locale.getDefault()
        try {
            for (phone in listOf("en", "tr")) {
                java.util.Locale.setDefault(java.util.Locale.forLanguageTag(phone))
                assertTrue(phone, has("whisper i", "WHISPER INDIA") && has("INDIA", "whisper india") && has("ırmak", "Irmak") && has("istanbul", "İstanbul"))
                assertTrue(phone, has("polaczenie", "Połączenie") && has("  resume ", null, "Résumé") && has("", "anything") && matches("polaczenia", listOf("Połączenia")))
                assertFalse(phone, has("xyz", "Whisper", null))
            }
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test
    fun `an agent whose first check is not done is not called missing`() {
        fun agent(more: String) = dev.mako.vita.protocol.ServerConfig.of(json("""{"providers":[{"instanceId":"claudeAgent","driver":"claudeAgent",$more}]}""")).providers.single()
        assertTrue(agent(""""installed":false,"status":"warning","auth":{"status":"unknown"}""").unchecked)
        assertFalse(agent(""""installed":false,"status":"error","auth":{"status":"unknown"}""").unchecked)
        assertFalse(agent(""""installed":true,"status":"warning","auth":{"status":"unknown"}""").unchecked)
    }

    @Test
    fun `a color is typed with or without its sign, and comes back the same from its hue, strength and brightness`() {
        assertEquals(listOf(0x4DFFB0, 0x4DFFB0, 0), listOf("4DFFB0", " #4dffb0 ", "000000").map(::hexColor))
        for (wrong in listOf("", "4DFF", "4DFFB", "4DFFB0A", "GGGGGG", "##4DFFB")) assertNull(wrong, hexColor(wrong))
        assertEquals("00000A", hexOf(10))
        assertEquals(170, Shade(170f, 0.5f, 1f).hue.toInt())
    }

    @Test
    fun `the words of a measure say what is true at both ends and in the middle`() {
        for (one in Shaping.entries) {
            val words = (0..20).map(one::word)
            assertEquals("$one", R.string.settings_wave_natural, words[10])
            assertEquals("$one goes through five words in order", 5, words.zipWithNext().count { (a, b) -> a != b } + 1)
            assertEquals("$one", listOf(one.words.first(), one.words.last()), listOf(words.first(), words.last()))
        }
        assertEquals("only none is none", listOf(0), (0..20).filter { Shaping.Particles.word(it) == R.string.settings_wave_particles_0 })
    }

    @Test
    fun `other words for a page lead to it`() {
        val words = java.io.File("src/main/res/values").listFiles().orEmpty().joinToString("") { it.readText() }
        fun pages(query: String) = Regex("""name="settings_terms_(\w+)">([^<]*)<""").findAll(words).filter { matches(query, it.groupValues[2].split(',')) }.map { it.groupValues[1] }.toList()
        for (query in listOf("voice", "speed", "background playback", "skip code blocks", "preview", "word timing", "speech provider")) assertEquals(query, listOf("aloud"), pages(query))
        assertEquals(listOf("appearance"), pages("color scheme"))
        assertEquals(listOf("appearance"), pages("themes"))
        assertEquals(listOf("wave"), pages("particles"))
        assertEquals(listOf("chat"), pages("opening threads"))
        assertEquals(listOf("source_control"), pages("branch prefix"))
        assertEquals(listOf("hosts"), pages("github"))
        assertEquals(listOf("trackers"), pages("linear"))
        assertEquals(listOf("tools"), pages("gateway"))
        assertEquals(listOf("thread_rows"), pages("auto-settle"))
        assertEquals(listOf("limits"), pages("usage bars"))
    }
}
