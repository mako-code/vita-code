package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cards that ask for more than fits on the screen. Their buttons have to stay where a finger can reach them. */
internal abstract class LongCards : WritingTest() {
    protected fun asks(id: String, more: String) {
        val item = """{"id":"h1","threadId":"$id","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}",$more}"""
        mac.thread(id, parts = """{${StandInMac.Running},"visibleTurnItems":[{"visibility":"local","sourceThreadId":"$id","sourceItemId":"h1","item":$item}]}""")
        stage.thread(host, id)
    }
}

internal class LongMoveTest : LongCards() {
    @Test
    fun `a move with many projects keeps its buttons in sight`() = with(stage) {
        val projects = (1..14).joinToString { """{"id":"p$it","title":"project-$it"}""" }
        val none = "No project there has this repository. Add it there first."
        mac.answers["threadHandoff.options"] = { json("""{"options":[{"environmentId":"near","label":"Studio Mac","reason":"$none"},{"environmentId":"far","label":"Office Mac","reason":"$none","projectSelectionRequired":true,"projectChoices":[$projects]}]}""") }
        mac.answers["threadHandoff.start"] = { json("{}") }
        asks("v", """"type":"handoff_request","handoffStatus":"pending","environmentId":"far","reason":"${"You go on with this work on the other computer. ".repeat(20)}"""")
        until("the projects") { sees("project-14") }; turn(700); shot("long-move")
        assertTrue("both buttons: ${words()}", whole("Stay here") && whole("Move"))
        readCard(); shot("long-move-end")
        assertTrue("the last project can be reached", whole("project-14"))
        assertTrue("both buttons at the end too", whole("Stay here") && whole("Move"))
        tap("project-14"); assertTrue(canTap("Move")); shot("long-move-chosen")
        keyboard(true); assertTrue("above the keyboard", whole("Stay here") && whole("Move")); shot("long-move-keyboard"); keyboard(false)
        tap("Move"); until("it moves") { mac.asked("threadHandoff.start").size == 1 }
        assertEquals("p14", mac.asked("threadHandoff.start").single()["projectId"].str())
    }
}

internal class LongLinkTest : LongCards() {
    @Test
    fun `a link keeps its buttons in sight`() = with(stage) {
        asks("l", """"type":"link_request","linkStatus":"pending","url":"https://far.example.org","reason":"${"This needs the other computer. ".repeat(30)}"""")
        until("the link") { sees("Decline") }; turn(700); shot("long-link")
        assertTrue("${words()}", whole("Decline") && whole("Link"))
    }
}

internal class LongReportTest : LongCards() {
    @Test
    fun `a report keeps its buttons in sight`() = with(stage) {
        asks("f", """"type":"feedback_request","feedbackStatus":"pending","preview":{"subject":"${"A long subject. ".repeat(30)}","expected":"${"It works. ".repeat(200)}","actual":"${"It does not. ".repeat(200)}"}""")
        until("the report") { sees("Send report") }; turn(700); shot("long-report")
        assertTrue("${words()}", whole("Don’t send") && whole("Send report"))
    }
}

/** On its side a phone has hardly any height. */
@org.robolectric.annotation.Config(qualifiers = "w891dp-h411dp-land-420dpi")
internal class LongMoveAcrossTest : WritingTest() {
    @Test
    fun `the buttons are there in landscape`() = with(stage) {
        val projects = (1..14).joinToString { """{"id":"p$it","title":"project-$it"}""" }
        mac.answers["threadHandoff.options"] = { json("""{"options":[{"environmentId":"far","label":"Office Mac","projectSelectionRequired":true,"projectChoices":[$projects]}]}""") }
        val item = """{"id":"h1","type":"handoff_request","threadId":"v","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","handoffStatus":"pending","environmentId":"far","reason":"The other one has the simulator"}"""
        mac.thread("v", parts = """{${StandInMac.Running},"visibleTurnItems":[{"visibility":"local","sourceThreadId":"v","sourceItemId":"h1","item":$item}]}""")
        thread(host, "v"); until("the projects") { sees("project-14") }; turn(700); shot("long-move-across")
        assertTrue("${words()}", whole("Stay here") && whole("Move"))
    }
}
