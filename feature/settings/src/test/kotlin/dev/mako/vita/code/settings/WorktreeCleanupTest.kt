package dev.mako.vita.code.settings

import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is sent about worktrees, and what it would delete. */
class WorktreeCleanupTest {
    private val storage = """"storageCleanup":{"worktreeKeepWhen":"any-local-files","worktreeAfterDays":3,"worktreeSettledAfterDays":null,"worktreeOnMerge":false,"worktreeOnDelete":true,"worktreeUnchanged":false,"logsAfterDays":9}"""
    private val custom = """"worktreeCleanup":{"mode":"custom","rules":{"worktreeKeepWhen":"tracked-changes","worktreeAfterDays":30,"worktreeSettledAfterDays":0,"worktreeOnMerge":true,"worktreeOnDelete":false,"worktreeUnchanged":false}}"""

    private fun target(settings: String, project: String? = null, id: String = "one", policy: ManagedPolicy? = null) = SettingsTarget(id, id, project, json(settings), policy)
    private fun overrides(one: SettingsWrite) = one.patch["projectSettingsOverrides"].obj()!!
    private val merging = CleanupChange.Rule(CleanupRule.OnMerge, JsonPrimitive(true))

    @Test fun `nothing is deleted where nothing was set`() {
        val rules = target("{}").cleanupRules
        assertFalse(rules.deletes)
        assertEquals("uncommitted-changes", rules.keep)
        assertEquals(CleanupMode.Inherit, target("{}", "p").cleanupMode)
    }

    @Test fun `a project's rules win over the computer's, and those over the older ones`() {
        val all = """{$storage,$custom,"projectSettingsOverrides":{"off":{"worktreeCleanup":{"mode":"off"}},"plain":{"defaultAutoPull":true}}}"""
        assertEquals(3, target("{$storage}").cleanupRules.inactiveDays)
        assertEquals(CleanupRules(false, true, false, 30, 0, "tracked-changes"), target(all).cleanupRules)
        assertEquals("inherits", target(all).cleanupRules, target(all, "plain").cleanupRules)
        val off = target(all, "off")
        assertEquals(CleanupMode.Off, off.cleanupMode)
        assertFalse(off.cleanupRules.deletes)
        assertEquals("any-local-files", off.cleanupRules.keep)
    }

    @Test fun `a computer is told only what changed`() {
        assertEquals(json("""{"storageCleanup":{"worktreeOnMerge":true}}"""), planCleanup(listOf(target("{$storage}")), merging).single().patch)
        val days = CleanupChange.Rule(CleanupRule.Inactive, JsonNull)
        assertEquals(
            json("""{"storageCleanup":{"worktreeAfterDays":null},"worktreeCleanup":{"mode":"custom","rules":{"worktreeAfterDays":null}}}"""),
            planCleanup(listOf(target("{$storage,$custom}")), days).single().patch,
        )
    }

    @Test fun `an edit to cleanup that is off does not bring the old rules back`() {
        val off = target("""{$storage,"worktreeCleanup":{"mode":"off"}}""")
        val after = rulesAfter(listOf(off), merging).single()
        assertEquals(CleanupRules(false, true, false, null, null, "any-local-files"), after)
        val sent = planCleanup(listOf(off), merging).single().patch["worktreeCleanup"].obj()!!["rules"].obj()!!
        assertEquals(JsonPrimitive(false), sent["worktreeOnDelete"])
        assertEquals(JsonNull, sent["worktreeAfterDays"])
    }

    @Test fun `a project keeps everything else it has, also what this app does not know`() {
        val one = """{$storage,"projectSettingsOverrides":{"p":{"defaultAutoPull":false,"later":{"a":1},"providerInstances":{"codex":{"enabled":false}}},"q":{"defaultAutoPull":true}}}"""
        val write = planCleanup(listOf(target(one, "p"), target("{}", "p", "two")), merging)
        assertEquals(listOf("one", "two"), write.map { it.environmentId })
        assertEquals("other projects are not sent", setOf("p"), overrides(write[0]).keys)
        val entry = overrides(write[0])["p"].obj()!!
        assertEquals(json(one)["projectSettingsOverrides"].obj()!!["p"], JsonObject(entry - "worktreeCleanup"))
        val rules = entry["worktreeCleanup"].obj()!!["rules"].obj()!!
        assertEquals(json("""{"worktreeKeepWhen":"any-local-files","worktreeAfterDays":3,"worktreeSettledAfterDays":null,"worktreeOnMerge":true,"worktreeOnDelete":true,"worktreeUnchanged":false}"""), rules)
        assertEquals("a computer that never named the later rules is not told of them", setOf("worktreeAfterDays", "worktreeOnMerge", "worktreeOnDelete", "worktreeUnchanged"), overrides(write[1])["p"].obj()!!["worktreeCleanup"].obj()!!["rules"].obj()!!.keys)
    }

    @Test fun `two checkouts on one computer go out together`() {
        val write = planCleanup(listOf(target("{$storage}", "p"), target("{$storage}", "q")), CleanupChange.Off).single()
        assertEquals(json("""{"p":{"worktreeCleanup":{"mode":"off"}},"q":{"worktreeCleanup":{"mode":"off"}}}"""), overrides(write))
    }

    @Test fun `inheriting removes the rules instead of storing a null`() {
        val own = target("""{$storage,"projectSettingsOverrides":{"p":{"defaultAutoPull":false,$custom},"q":{$custom}}}""", "p")
        assertEquals(json("""{"p":{"defaultAutoPull":false}}"""), overrides(planCleanup(listOf(own), CleanupChange.Inherit).single()))
        assertEquals(JsonNull, overrides(planCleanup(listOf(own.copy(projectId = "q")), CleanupChange.Inherit).single())["q"])
        assertEquals(target("{$storage}").cleanupRules, rulesAfter(listOf(own), CleanupChange.Inherit).single())
    }

    @Test fun `project choices never reach a whole computer`() {
        for (change in listOf(CleanupChange.Inherit, CleanupChange.Off, CleanupChange.Custom)) assertTrue(planCleanup(listOf(target("{$storage}")), change).isEmpty())
    }

    @Test fun `own rules begin as those in effect`() {
        val plain = target("{$storage}", "p")
        assertEquals(plain.cleanupRules, rulesAfter(listOf(plain), CleanupChange.Custom).single())
    }

    @Test fun `only what could delete more is a danger`() {
        val none = CleanupRules(false, false, false, null, null, "uncommitted-changes")
        assertTrue(none.copy(onDelete = true).deletesMoreThan(none))
        assertTrue(none.copy(unchanged = true).deletesMoreThan(none))
        assertTrue(none.copy(settledDays = 0).deletesMoreThan(none))
        val week = none.copy(inactiveDays = 7)
        assertTrue("sooner", week.copy(inactiveDays = 3).deletesMoreThan(week))
        assertFalse("later", week.copy(inactiveDays = 30).deletesMoreThan(week))
        assertFalse("off", none.deletesMoreThan(week))
        assertTrue("keeps less", week.copy(keep = "tracked-changes").deletesMoreThan(week))
        assertFalse("keeps more", week.copy(keep = "any-local-files").deletesMoreThan(week))
        assertFalse("nothing is deleted anyway", none.copy(keep = "tracked-changes").deletesMoreThan(none))
        assertTrue("an unknown way counts as careful", week.deletesMoreThan(week.copy(keep = "later")))
        assertFalse(week.deletesMoreThan(week))
    }

    @Test fun `going back to the computer's rules can turn deletion on again`() {
        val off = target("""{$storage,"projectSettingsOverrides":{"p":{"worktreeCleanup":{"mode":"off"}}}}""", "p")
        assertTrue(rulesAfter(listOf(off), CleanupChange.Inherit).single().deletesMoreThan(off.cleanupRules))
    }

    @Test fun `the page shows what the computer will store`() {
        val before = json("{$storage,$custom}")
        val patch = planCleanup(listOf(target("{$storage,$custom}")), CleanupChange.Rule(CleanupRule.Inactive, JsonPrimitive(7))).single().patch
        val after = applySettings(before, patch)
        assertEquals(7, SettingsTarget("one", "one", null, after).cleanupRules.inactiveDays)
        assertTrue("the others stay", SettingsTarget("one", "one", null, after).cleanupRules.onMerge)
        assertEquals(JsonPrimitive(9), after["storageCleanup"].obj()!!["logsAfterDays"])
        assertEquals("it is recognised once it comes back", after, applySettings(after, patch))
    }

    @Test fun `rules of a later version are not edited`() {
        assertTrue(target("""{"worktreeCleanup":null}""").cleanupReadable && target("{$custom}").cleanupReadable)
        assertFalse(target("""{"worktreeCleanup":{"mode":"smart"}}""").cleanupReadable)
        assertFalse(target("""{"worktreeCleanup":{"mode":"custom"}}""").cleanupReadable)
    }

    @Test fun `a lock on one rule leaves the others of a computer, and none of a project`() {
        val one = ManagedPolicy("Acme", null, listOf("storageCleanup.worktreeOnMerge"), json("{}"))
        val computer = listOf(target("{}", policy = one))
        assertEquals("Acme", computer.cleanupLock(CleanupRule.OnMerge))
        assertNull(computer.cleanupLock(CleanupRule.OnDelete))
        val whole = ManagedPolicy("Acme", null, listOf("worktreeCleanup"), json("{}"))
        assertEquals("Acme", listOf(target("{}", policy = whole)).cleanupLock(CleanupRule.OnDelete))
        assertEquals("Acme", listOf(target("{}", "p", policy = whole)).cleanupLock(null))
    }

    @Test fun `days stay within what a computer takes`() {
        assertEquals(1..3650, CleanupRule.Inactive.days())
        assertEquals(0..3650, CleanupRule.Settled.days())
        assertEquals(listOf(3, 5, 7, 14, 30, 90), CleanupRule.Inactive.usualDays(5))
        assertEquals(listOf(0, 3, 7, 14, 30), CleanupRule.Settled.usualDays(7))
    }
}
