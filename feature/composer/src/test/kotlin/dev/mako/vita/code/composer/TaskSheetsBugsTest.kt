package dev.mako.vita.code.composer

import dev.mako.vita.protocol.TaskPlace
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w891dp-h411dp-land-420dpi")
internal class TaskSheetsBugsTest : WritingTest() {
    @Test
    fun `a long repository list leaves room to finish the worktree`() = with(stage) {
        until("the project") { host.shell.value.projects.isNotEmpty() }
        val project = host.shell.value.projects.values.first()
        val task = draft()
        task.place = TaskPlace(host.id, project.id, newWorktree = true)
        val repos = (1..16).map { Repository("repo-$it", "/repo-$it", true) }
        sheet { close -> WorkSheet(host, project, task, false, repos, null, null, close) }
        turn(800)
        assertTrue("Done is visible", whole("Done") && place("Done").height > 0)
        readCard()
        assertTrue("the last repository is reachable", whole("repo-16"))
        tap("repo-16"); tap("Done")
        until("closed") { !sheets.open }
        assertTrue("/repo-16" in task.place?.repositories.orEmpty())
    }
}
