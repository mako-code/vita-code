package dev.mako.vita.code.review

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.review.start.StartBody
import dev.mako.vita.code.review.start.rememberServing
import dev.mako.vita.code.ui.ForgeParts
import dev.mako.vita.code.ui.StartKind
import dev.mako.vita.code.ui.StartPoint
import dev.mako.vita.protocol.review.placeOf

/** What the New thread page can start from. */
object ReviewParts : ForgeParts {
    @Composable
    override fun canStart(kind: StartKind, environmentId: String?, projectId: String?): Boolean = rememberServing(kind).any { connection ->
        val shell by connection.shell.collectAsStateWithLifecycle()
        val possible = remember(shell.projects) {
            // Issues can also come from a tracker of its own, which only its computer knows about.
            shell.projects.values.any { it.archivedAt == null && !it.isScratch && (kind == StartKind.Issue || placeOf(connection.id, it) != null) }
        }
        // Saved pull requests can be picked without a connection. Issues are only ever read live.
        val online = connection.online()
        possible && (kind == StartKind.PullRequest || online)
    }

    @Composable
    override fun StartSheet(kind: StartKind, environmentId: String?, projectId: String?, onPick: (StartPoint) -> Unit, close: () -> Unit) = StartBody(kind, environmentId, projectId, onPick, close)
}
