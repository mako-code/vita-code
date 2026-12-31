package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.first.FirstPrefs
import dev.mako.vita.code.first.Step
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.str
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NewIssueTest {
    private fun tracker(templates: Boolean = false): StandInMac {
        val forge = StandInForge()
        return forge.mac.apply {
            answers["issues.list"] = {
                json("""{"trackers":[{"tracker":"github","host":"github.com","configured":true,"capabilities":{"create":true,"templates":$templates,"labels":true,"assignees":true}}],"entries":[],"scopes":[{"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop"}]}""")
            }
            answers["issues.templates"] = { json("""{"blankIssuesEnabled":false,"templates":[{"key":"bug","name":"Bug report","title":"Bug","body":"Steps","labels":["bug"],"assignees":[]}]}""") }
            answers["issues.candidates"] = { json("""{"labels":[{"name":"bug"},{"name":"payments"}],"assignees":[{"id":"13","login":"sam"}]}""") }
            answers["issues.create"] = { json("""{"key":"91","displayKey":"#91","url":"https://github.com/sam/shop/issues/91"}""") }
            answers["issues.detail"] = {
                json("""{"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop","key":"91","displayKey":"#91","title":"Rounding","url":"https://github.com/sam/shop/issues/91","state":{"category":"open","name":"Open"},"createdAt":${forge.ago(5)},"updatedAt":${forge.ago(4)},"writable":true,"body":"Tax rounds twice."}""")
            }
        }
    }

    @Test fun `the first issue starts from a template and becomes an unsent task in its project`() = tracker(templates = true).use { mac ->
        withTestPhone {
            join(mac)
            go("Issues")
            tap("New issue")
            until("a template is required") { sees("Choose a template to create this issue.") }
            assertFalse(sees("Create issue"))
            tap("Template")
            tap("Bug report")
            until("the template filled in both fields") { sees("Steps") && sees("Bug") }
            write("Title", "Rounding")
            write("Description", "Tax rounds twice.")
            tap("Labels")
            tap("payments")
            tap("Done")
            tap("Assigned to")
            tap("sam")
            tap("Done")
            turn(500)
            shot("new-issue")
            assertTrue(mac.asked("issues.create").isEmpty())
            tap("Create issue")
            until("its page") { sees("Ask the agent") && mac.asked("issues.detail").isNotEmpty() }
            assertEquals(json("""{"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop","title":"Rounding","body":"Tax rounds twice.","labels":["bug","payments"],"assignees":["13"]}"""), mac.asked("issues.create").single())
            assertEquals("91", mac.asked("issues.detail").first()["key"].str())
            tap("Ask the agent")
            val task = wait { graph.drafts.tasks.first { it.isNotEmpty() } }.single().second
            assertEquals("p", task.place?.projectId)
            assertTrue("Tax rounds twice." in task.records.single()["text"].str().orEmpty())
            assertTrue(mac.asked("thread.create").isEmpty())
        }
    }

    @Test fun `switching repositories keeps each draft separate even on the same computer`() = tracker().use { mac ->
        mac.answers["issues.list"] = {
            json("""{"trackers":[{"tracker":"github","host":"github.com","configured":true,"capabilities":{"create":true}}],"entries":[],"scopes":[
                {"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop"},
                {"projectId":"p","tracker":"github","host":"github.com","scope":"sam/support"}]}""")
        }
        withTestPhone {
            join(mac)
            go("Issues")
            tap("New issue")
            tap("sam/shop")
            write("Title", "Cart tax")
            back()
            tap("New issue")
            tap("sam/support")
            until("new draft for support") { sees("Create issue") && !sees("Cart tax") }
            write("Title", "Support inbox")
            tap("Delete draft")
            tap("Delete")
            tap("New issue")
            tap("sam/shop")
            until("the original draft remains") { sees("Cart tax") && !sees("Support inbox") }
            assertTrue(mac.asked("issues.create").isEmpty())
        }
    }

    @Test fun `a missing receipt keeps the draft and reopening never posts it again`() = tracker().use { mac ->
        mac.answers["issues.create"] = { json("{}") }
        withTestPhone {
            join(mac)
            go("Issues")
            tap("New issue")
            write("Title", "Missing receipt")
            tap("Create issue")
            until("the user is warned") { sees("Check the issue list") }
            back()
            app.onCreate()
            graph.prefs[FirstPrefs.step] = Step.Done
            kill()
            join(mac)
            follow("vitacode://issues")
            tap("Resume issue draft")
            until("the draft is back") { sees("Missing receipt") && sees("I checked the list") }
            assertFalse(sees("Create issue"))
            tap("I checked the list")
            until("the choice is available") { sees("Create issue") }
            assertEquals(1, mac.asked("issues.create").size)
        }
    }

    @Test fun `an issue tracker that can create does not grant writes to a read only phone`() = tracker().use { mac ->
        mac.scopes = mac.scopes - Scope.SourceControlWrite.wire
        withTestPhone {
            join(mac)
            go("Issues")
            until("the empty list") { sees("Nothing open") }
            assertFalse(sees("New issue"))
            assertTrue(mac.asked("issues.create").isEmpty())
        }
    }
}
