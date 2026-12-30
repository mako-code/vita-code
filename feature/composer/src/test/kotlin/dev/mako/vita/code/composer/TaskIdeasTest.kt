package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun twoProjects() = StandInMac().also {
    it.projects += """{"id":"new","title":"Garden","workspaceRoot":"/Users/sam/garden","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}"""
}

/** Ways to begin, for a project in which nobody has begun anything. */
internal class TaskIdeasTest : WritingTest(::twoProjects) {
    @Test
    fun `an idea fills the message and sends nothing`() = with(stage) {
        show { NewThreadScreen(Route.NewThread(host.id, "new", draftId = "ideas")) }
        until("the ideas", 8_000) { sees("Fix a bug") }
        turn(400); shot("task-ideas")
        tap("Fix a bug")
        until("the words") { graph.drafts.open(Drafts.task("ideas")).string == ideaText(Language.resources.getString(R.string.composer_idea_bug_text)) }
        turn(400)
        assertFalse("they make room for what is written", sees("Fix a bug"))
        assertTrue(mac.asked("orchestration.launchThread").isEmpty())
    }

    @Test
    fun `a project with threads has none`() = with(stage) {
        show { NewThreadScreen(Route.NewThread(host.id, "p")) }
        until("the rows", 8_000) { sees("Project: ") && sees("Start: Now") }
        turn(600)
        assertFalse(sees("Fix a bug"))
    }

    @Test
    fun `words that wait for the rest leave a space`() {
        assertEquals("Fix this: ", ideaText("Fix this:"))
        assertEquals("Explain it.", ideaText("Explain it."))
    }
}
