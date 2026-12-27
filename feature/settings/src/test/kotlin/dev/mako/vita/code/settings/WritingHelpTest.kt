package dev.mako.vita.code.settings

import dev.mako.vita.code.data.FeatureHelp
import dev.mako.vita.code.data.HelpEffort
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.code.data.WritingHelp
import dev.mako.vita.protocol.WireJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WritingHelpTest {
    @Test
    fun `everything but notification summaries starts switched on`() {
        assertEquals(SmartFeature.entries - SmartFeature.Summary, SmartFeature.entries.filter(WritingHelp()::allows))
        assertTrue(SmartFeature.entries.none(WritingHelp(on = false)::allows))
    }

    @Test
    fun `the main switch forgets no feature's own`() {
        val help = WritingHelp().with(SmartFeature.Polish) { it.copy(on = false) }.with(SmartFeature.Summary) { it.copy(on = true) }
        assertFalse(help.copy(on = false).allows(SmartFeature.Summary))
        assertTrue(help.allows(SmartFeature.Summary))
        assertFalse(help.allows(SmartFeature.Polish))
    }

    @Test
    fun `what runs often stays small and quick unless it has its own choice`() {
        val help = WritingHelp(model = "codex/gpt-6", effort = HelpEffort.Thorough)
        assertEquals("codex/gpt-6", help.model(SmartFeature.Polish))
        assertEquals("codex/gpt-6", help.model(SmartFeature.Recap))
        assertNull(help.model(SmartFeature.Progress))
        assertEquals(listOf(HelpEffort.Thorough, HelpEffort.Thorough, HelpEffort.Thorough, HelpEffort.Snappy, HelpEffort.Snappy, HelpEffort.Snappy), SmartFeature.entries.map(help::effort))
        val own = help.with(SmartFeature.Progress) { it.copy(model = "claude/opus", effort = HelpEffort.Balanced) }
        assertEquals("claude/opus" to HelpEffort.Balanced, own.model(SmartFeature.Progress) to own.effort(SmartFeature.Progress))
        assertEquals("a feature without choices leaves nothing behind", help, own.with(SmartFeature.Progress) { FeatureHelp() })
    }

    @Test
    fun `choices survive being saved`() {
        val help = WritingHelp(model = "codex/gpt-6", progressEvery = 60, environmentId = "mac").with(SmartFeature.CatchUp) { it.copy(effort = HelpEffort.Balanced) }
        assertEquals(help, WireJson.decodeFromString(WritingHelp.serializer(), WireJson.encodeToString(WritingHelp.serializer(), help)))
    }

    @Test
    fun aDraftedReplyBeginsAsCatchMeUpWasAndThenHasItsOwn() {
        val before = WritingHelp().with(SmartFeature.CatchUp) { it.copy(on = false) }.let { it.copy(features = it.features - SmartFeature.Reply.key) }
        assertFalse(before.allows(SmartFeature.Reply))
        val reply = before.with(SmartFeature.Reply) { it.copy(on = true) }
        assertTrue(reply.allows(SmartFeature.Reply))
        assertFalse(reply.allows(SmartFeature.CatchUp))
        val told = before.with(SmartFeature.CatchUp) { it.copy(on = true) }
        assertTrue(told.allows(SmartFeature.CatchUp))
        assertFalse("the other one stays as it was", told.allows(SmartFeature.Reply))
        assertTrue(WritingHelp().with(SmartFeature.CatchUp) { it.copy(on = false) }.allows(SmartFeature.Reply))
    }
}
