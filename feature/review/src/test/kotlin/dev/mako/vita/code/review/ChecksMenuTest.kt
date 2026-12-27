package dev.mako.vita.code.review

import dev.mako.vita.code.review.pull.PullModel
import dev.mako.vita.code.review.pull.PullTarget
import dev.mako.vita.code.review.pull.checksMenu
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.PullRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChecksMenuTest {
    @Test
    fun `a check without a page cannot be touched and says why`() = OnePage().use { page ->
        val pull = WireJson.decodeFromString(
            PullDetail.serializer(),
            """{"provider":"github","projectId":"p","repository":"org/repo","number":1,"title":"One","url":"https://github.com/org/repo/pull/1","state":"open","headBranch":"a","baseBranch":"main","createdAt":"2026-12-01T09:00:00.000Z","updatedAt":"2026-12-01T09:00:00.000Z",
            "checks":[{"name":"lint","status":"failure"},{"name":"build","status":"failure","url":"https://example.org/build"}]}""",
        )
        val model = PullModel(
            PullTarget("a", PullRef("p", null, "org/repo", 1)), null, false, false, false,
            Answer(), Answer(), Answer(), Answer(), pull, null, false, false, mutableListOf(), page.graph, page, page.graph.scope,
        )
        lateinit var menu: Menu
        page.show { menu = checksMenu(model, pull, Vita.colors, page, page.app) }
        val checks = menu.groups.first().associateBy { it.name }
        assertEquals(false to say(R.string.review_check_no_page), checks.getValue("lint").let { it.enabled to it.note })
        assertTrue(checks.getValue("build").enabled)
    }
}
