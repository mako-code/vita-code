package dev.mako.vita.code

import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.first.FirstPrefs
import dev.mako.vita.code.first.Step
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.str
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.ListSerializer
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
            val host = join(mac)
            // join() injects a connection in memory. A real paired computer survives a restart,
            // and Home removes drafts for unpaired computers as soon as the vault opens.
            graph.vault.write("environments", ListSerializer(SavedEnvironment.serializer()), listOf(host.saved))
            go("Issues")
            tap("New issue")
            write("Title", "Missing receipt")
            tap("Create issue")
            until("the user is warned") { sees("Check the issue list") }
            back()
            app.onCreate()
            graph.prefs[FirstPrefs.step] = Step.Done
            kill()
            until("the original pairing was restored") { graph.environments.find(host.id)?.saved == host.saved }
            join(mac)
            follow("vitacode://issues")
            tap("Resume issue draft")
            until("the draft is back") { sees("Missing receipt") && sees("I checked the list") }
            assertFalse(sees("Create issue"))
            tap("Find matching issues")
            until("an empty recent list is inconclusive") { sees("No matching title among recent issues") }
            back()
            assertFalse(sees("Create issue"))
            tap("I checked the list")
            until("the choice is available") { sees("Create issue") }
            assertEquals(1, mac.asked("issues.create").size)
        }
    }

    @Test fun `checking the original submission opens a possible match and keeps edits without reposting`() = tracker().use { mac ->
        val list = mac.answers.getValue("issues.list")
        val candidate = mac.answers.getValue("issues.detail")(json("{}"))
        mac.answers["issues.create"] = { json("{}") }
        mac.answers["issues.list"] = { request ->
            if (request["sort"].str() == "created") json("""{"entries":[$candidate]}""") else list(request)
        }
        withTestPhone {
            join(mac)
            go("Issues")
            tap("New issue")
            write("Title", "Rounding")
            tap("Create issue")
            until("the user is warned") { sees("I checked the list") }
            write("Title", "An edit after submitting")
            tap("Find matching issues")
            until("the candidate") { sees("#91") }
            assertEquals(json("""{"projectId":"p","state":"all","involvement":"all","sort":"created","limit":50,"refresh":true}"""),
                mac.asked("issues.list").single { it["sort"].str() == "created" })
            tap("Rounding")
            until("the issue") { sees("Tax rounds twice.") }
            assertEquals("91", mac.asked("issues.detail").first()["key"].str())
            back()
            tap("Resume issue draft")
            until("edited draft") { sees("An edit after submitting") && sees("I checked the list") }
            assertFalse(sees("Create issue"))
            assertEquals(1, mac.asked("issues.create").size)
        }
    }

    @Test fun `asking about one public comment opens an unsent draft with the issue and that reply alone`() {
        val forge = StandInForge()
        forge.mac.use { mac ->
            mac.answers["issues.detail"] = {
                json("""{"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop","key":"90","displayKey":"#90","title":"Old endpoint goes away",
                    "url":"https://github.com/sam/shop/issues/90","state":{"category":"open","name":"Open"},"createdAt":${forge.ago(20)},"updatedAt":${forge.ago(5)},
                    "body":"The provider turns it off.","commentCount":2,"comments":[
                    {"id":"1","author":{"login":"kim"},"internal":true,"body":"An internal message.","createdAt":${forge.ago(15)}},
                    {"id":"2","author":{"login":"ivy"},"body":"Use the new refunds endpoint.","createdAt":${forge.ago(5)}}]}""")
            }
            withTestPhone {
                org.robolectric.Shadows.shadowOf(app.getSystemService(android.view.accessibility.AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
                join(mac)
                go("Issues")
                press("shop #90")
                until("both comments") { sees("An internal message.") && sees("Use the new refunds endpoint.") }
                assertEquals(1, words().count { it == "Ask about this comment" })
                tap("Ask about this comment")
                val task = wait { graph.drafts.tasks.first { it.isNotEmpty() } }.single().second
                assertEquals("p", task.place?.projectId)
                val record = task.records.single()
                assertEquals("#90 · @ivy", record["label"].str())
                val text = record["text"].str()!!
                assertTrue("The provider turns it off." in text && "Use the new refunds endpoint." in text)
                assertFalse("An internal message." in text)
                assertTrue(mac.asked("thread.create").isEmpty() && forge.sent.isEmpty())
            }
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
