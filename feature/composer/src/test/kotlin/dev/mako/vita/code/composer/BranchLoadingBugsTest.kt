package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.TaskPlace
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test

internal class BranchLoadingBugsTest : WritingTest() {
    @Test
    fun `branch placeholders only appear during a long wait`() = with(stage) {
        until("the project") { host.shell.value.projects.isNotEmpty() }
        val project = host.shell.value.projects.values.first()
        val task = draft()
        task.place = TaskPlace(host.id, project.id, newWorktree = true)
        val reply = CountDownLatch(1)
        mac.answers["vcs.listRefs"] = { reply.await(20, TimeUnit.SECONDS); json("""{"refs":[{"name":"main"}]}""") }
        var initial = 0
        var height = 0
        try {
            show {
                Box(Modifier.onSizeChanged { height = it.height; if (initial == 0) initial = height }) {
                    WorkSheet(host, project, task, true, emptyList(), null, null) {}
                }
            }
            assertTrue(initial > 0)
            turn(400); shot("branches-waiting")
            assertTrue(height > initial + 140 * window().resources.displayMetrics.density)
        } finally {
            reply.countDown()
        }
        until("branches replace the placeholders") { sees("main") }
        assertTrue(canTap("main"))
    }
}
