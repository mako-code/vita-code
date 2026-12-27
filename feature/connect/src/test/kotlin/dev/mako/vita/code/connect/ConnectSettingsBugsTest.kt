package dev.mako.vita.code.connect

import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.LinkPart
import dev.mako.vita.code.data.LinkProblem
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.protocol.ConnectAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectSettingsBugsTest {
    @Test fun `the approval code and status open the same computer as its name`() {
        val line = MachineLine("Waiting for approval on the computer", Mood.Waiting, "1234-5678")
        val machine = MachineState("one", "Computer", line, true, true)
        val state = AccountView(ConnectAccount("u", null, "Account"), listOf(machine))
        lateinit var root: RootForTest
        var opened: String? = null
        ConnectPictures().shoot("computer-status", verify = {
            val row = root.semanticsOwner.getAllSemanticsNodes(true).single {
                it.config.getOrNull(SemanticsProperties.Text)?.map { text -> text.text } == listOf(machine.name, line.text, line.code)
            }
            row.config[SemanticsActions.OnClick].action!!()
            assertEquals(machine.id, opened)
        }) {
            root = LocalView.current as RootForTest
            AccountScreen(state, null, onOpen = { id, _ -> opened = id })
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectFailureBugsTest {
    @Test fun `retry and copy stack at large text sizes`() {
        val problem = LinkProblem({ accountUnreachable() }, LinkPart.Relay, LinkTrouble.Network, traceId = "trace")
        val state = AccountView(ConnectAccount("u", name = "Account"), problem = problem)
        lateinit var root: RootForTest
        ConnectPictures().shoot("connect-failure", font = 2f, verify = {
            val nodes = root.semanticsOwner.getAllSemanticsNodes(true)
            fun button(label: String) = nodes.single {
                SemanticsActions.OnClick in it.config && it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.text == label }
            }.boundsInRoot
            val retry = button("Try again")
            val copy = button("Copy trace ID")
            assertTrue(retry.height > 0 && copy.height > 0 && retry.bottom < copy.top)
        }) {
            root = LocalView.current as RootForTest
            AccountScreen(state, null)
        }
    }
}
