package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.collectLimitAccounts
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun accountPage(label: String = "Weekly", plan: String = "Pro"): StrandPage {
    val provider = account("codex", "codex", "Codex", "/home/test", "test@example.com", plan, window("secondary", "weekly", label, 29, 10080, 7_200_000L))
    var key = ""
    return StrandPage(font = 2f, prepare = {
        val machine = only(provider)
        key = collectLimitAccounts(listOf(LimitSource(machine.id, "Desktop", machine.config.value!!.limits))).single().key
    }) { UsageAccountPage(key, null) }
}

private fun StrandPage.checkVisible(words: String) {
    try {
        ready()
        val node = semantics.semanticsOwner.getAllSemanticsNodes(false).first { it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == words }
        val results = ArrayList<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(results)
        assertFalse(words, results.single().hasVisualOverflow)
    } finally {
        end()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h1800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LimitBarsBugsTest {
    @Test fun `a long limit name remains readable beside the percentage`() {
        val label = "Advanced reasoning model requests"
        accountPage(label = label).checkVisible(label)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h1800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UsageBugsTest {
    @Test fun `the whole plan can be read with large text`() {
        val plan = "Enterprise subscription with extended usage for teams"
        accountPage(plan = plan).checkVisible(plan)
    }
}
