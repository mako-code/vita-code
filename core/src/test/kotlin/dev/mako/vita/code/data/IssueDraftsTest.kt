package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.review.IssueDraft
import dev.mako.vita.protocol.review.IssueScope
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class IssueDraftsTest {
    @Test fun `only the previewed issue can be discarded and a missing receipt stays protected`() {
        PhoneKeys.install()
        val dir = Files.createTempDirectory("issues").toFile()
        val job = SupervisorJob()
        val address = IssueAddress("a/key", IssueScope("p", "github", "github.com", "sam/shop"))
        var paired = true
        val drafts = IssueDrafts(Vault(dir), CoroutineScope(job + Dispatchers.Default)) { paired }
        try {
            runBlocking {
                withTimeout(10_000) {
                    drafts.retain(setOf(address.pairing))
                    val old = LocalIssue(address, IssueDraft("Invoice", "First"))
                    drafts.keep(old)
                    val pending = old.copy(draft = old.draft.copy(unconfirmed = true, submittedTitle = "Invoice"))
                    drafts.keep(pending)
                    assertFalse(drafts.discardIfUnchanged(old))
                    assertFalse(drafts.discardIfUnchanged(pending))
                    val new = old.copy(draft = old.draft.copy(body = "Second"))
                    drafts.keep(new)
                    assertFalse(drafts.discardIfUnchanged(old))
                    paired = false
                    assertFalse(drafts.discardIfUnchanged(new))
                    paired = true
                    assertEquals(new.draft, drafts[address])
                    assertTrue(drafts.discardIfUnchanged(new))
                    assertTrue(drafts.all.value!!.isEmpty())
                }
            }
        } finally { runBlocking { job.cancelAndJoin() }; dir.deleteRecursively() }
    }

    @Test fun `a pre-upgrade issue and its missing receipt stay with the original pairing`() {
        PhoneKeys.install()
        val dir = Files.createTempDirectory("issues").toFile()
        val first = IssueAddress("a/key", IssueScope("p", "github", "github.com", "sam/shop"))
        val second = first.copy(pairing = "b/key")
        val old = IssueDraft("Edited", "Private notes", unconfirmed = true, submittedTitle = "Original")
        // Use the previous file's literal shape so a change to the new serializer cannot change the fixture.
        val record = Json.parseToJsonElement("""{"address":{"pairing":"a/key","scope":{"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop"}},
            "draft":{"title":"Edited","body":"Private notes","unconfirmed":true,"submittedTitle":"Original"}}""").jsonObject
        var paired = setOf(first.pairing, second.pairing)
        suspend fun restart(block: IssueDrafts.() -> Unit) {
            val job = SupervisorJob()
            try {
                val store = IssueDrafts(Vault(dir), CoroutineScope(job + Dispatchers.Default)) { it in paired }
                store.retain(paired)
                store.block()
                assertTrue(store.flush())
            } finally { job.cancelAndJoin() }
        }
        try {
            assertTrue(Vault(dir).save("issue-drafts", ListSerializer(JsonObject.serializer())) { listOf(record) })
            runBlocking {
                withTimeout(10_000) {
                    restart {
                        assertEquals(old, this[first])
                        keep(second, IssueDraft("Second"))
                        keep(first, old.copy(title = "Revised"))
                    }
                    restart {
                        assertEquals(old.copy(title = "Revised"), this[first])
                        assertEquals(IssueDraft("Second"), this[second])
                    }
                    assertFalse(dir.listFiles()!!.any { "Private notes" in it.readText() || "sam/shop" in it.readText() })
                    paired = setOf("a/replacement", second.pairing)
                    restart {
                        keep(first, old)
                        assertEquals(listOf(LocalIssue(second, IssueDraft("Second"))), all.value)
                        keep(second, IssueDraft())
                    }
                    restart { assertTrue(all.value!!.isEmpty()) }
                }
            }
        } finally { dir.deleteRecursively() }
    }
}
