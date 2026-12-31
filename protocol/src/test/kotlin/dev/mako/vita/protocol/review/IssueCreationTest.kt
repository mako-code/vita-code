package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.WireJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IssueCreationTest {
    private val place = IssueScope("p", "github", "github.com", "sam/shop")
    private val rights = IssueCapabilities(create = true, labels = true, assignees = true, templates = true)
    private val destination = IssueDestination(place, rights)
    private val bug = IssueTemplate("bug", "Bug report", title = "  [Bug] Add tax  ", body = "    sample\n", labels = listOf("Tax", "tax"), assignees = listOf("42"))
    private val required = IssueTemplates(false, listOf(bug))

    @Test fun onlyWritableBoundScopesAreOfferedEvenWithAnEmptyList() {
        val tracker = IssueTrackerInfo("github", "GitHub.com", capabilities = rights)
        val listed = IssueListResult(trackers = listOf(tracker), scopes = listOf(place, place))
        assertEquals(listOf(destination), listed.destinations())
        assertTrue(listed.copy(scopes = null).destinations().isEmpty())
        assertTrue(listed.copy(errors = listOf(ListProjectError("p", "Shop", "No access"))).destinations().isEmpty())
        for (blocked in listOf(tracker.copy(configured = false), tracker.copy(capabilities = null), tracker.copy(capabilities = rights.copy(create = false)), tracker.copy(host = "elsewhere"))) {
            assertTrue(listed.copy(trackers = listOf(blocked)).destinations().isEmpty())
        }
    }

    @Test fun waitsForTemplateRulesAndHonorsChangesSinceADraftWasSaved() {
        val draft = bug.draft()
        assertNull(draft.request(destination, null))
        assertNull(draft.request(destination, IssueTemplates(false)))
        assertNull(IssueDraft("Title").request(destination, required))
        assertNotNull(IssueDraft("Title").request(destination, IssueTemplates(true)))
        assertNotNull(IssueDraft("Title").request(destination.copy(capabilities = IssueCapabilities(create = true)), null))
        assertNull(draft.request(destination.copy(capabilities = rights.copy(labels = false)), required))
        assertNull(draft.request(destination.copy(capabilities = rights.copy(assignees = false)), required))
        assertNull(draft.request(destination.copy(capabilities = rights.copy(create = false)), required))
        assertNull(draft.copy(unconfirmed = true).request(destination, required))
    }

    @Test fun sendsOnlyTheReviewedFieldsAndKeepsMarkdownWhitespace() {
        val actual = bug.draft().request(destination, required)
        assertEquals(WireJson.parseToJsonElement("""{"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop","title":"[Bug] Add tax","body":"    sample\n","labels":["Tax"],"assignees":["42"]}"""), actual)
        val large = bug.draft().copy(title = "a".repeat(1024), body = "b".repeat(65536))
        assertNotNull(large.request(destination, required))
        assertNull(large.copy(title = "  ").request(destination, required))
        assertNull(large.copy(title = large.title + "a").request(destination, required))
        assertNull(large.copy(body = large.body + "b").request(destination, required))
        assertNull(large.copy(labels = List(51) { "$it" }).request(destination, required))
        assertNull(large.copy(assignees = List(26) { "$it" }).request(destination, required))
    }

    @Test fun duplicateTemplatesOnlyAppearOnce() {
        val choices = WireJson.decodeFromString<IssueTemplates>("""{"blankIssuesEnabled":false,"templates":[{"key":"a","name":"One"},{"key":"a","name":"Two"}],"externalTemplates":[{"name":"Three","url":"https://example.com/three"},{"name":"Four","url":"https://example.com/three"}]}""")
        assertEquals("One", choices.templates.single().name)
        assertEquals("Three", choices.externalTemplates.single().name)
        assertNull(IssueDraft("Title", template = "Three").request(destination, choices))
    }

    @Test fun matchingTitlesStayInOneDestinationAndPreferTheExactTitleEvenIfClosed() {
        val row = IssueEntry("p", "Shop", "github", "github.com", "sam/shop", "1", "#1", "Café    checkout", "url",
            state = IssueState("closed", "Closed"), createdAt = 1, updatedAt = 2)
        val newer = row.copy(key = "2", title = "cafe checkout", createdAt = 3)
        val tagged = row.copy(key = "3", title = "[bug] cafe checkout", createdAt = 4)
        val page = IssueListResult(trackers = listOf(IssueTrackerInfo("github", "github.com")), entries = listOf(
            row, tagged, newer, row.copy(projectId = "q"), row.copy(tracker = "gitlab"),
            row.copy(host = "elsewhere"), row.copy(scope = "sam/other"), row.copy(title = "Unrelated"),
        ))
        val expected = listOf(newer, row, tagged)
        assertEquals(expected, page.possibleIssues(place.copy(host = "GitHub.com"), "  Cafe checkout "))
        assertEquals(expected, page.possibleIssues(place.copy(host = null), "Cafe checkout"))
        val ambiguous = page.copy(trackers = page.trackers + IssueTrackerInfo("github", "other"))
        assertTrue(ambiguous.possibleIssues(place.copy(host = null), "Cafe checkout").isEmpty())
        assertTrue(page.possibleIssues(place, " ").isEmpty())
        assertTrue(page.possibleIssues(place, "caf").isEmpty())
    }
}
