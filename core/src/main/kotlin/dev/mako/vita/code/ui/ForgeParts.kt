package dev.mako.vita.code.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.serialization.json.JsonObject

enum class StartKind { PullRequest, Issue }

/** A pull request or an issue that a new thread starts from. */
@Immutable
data class StartPoint(
    val kind: StartKind,
    /** The computer and project it was found in. They can differ from the ones the sheet was opened with. */
    val environmentId: String,
    val projectId: String,
    /** "#218" or "TEAM-12". */
    val label: String,
    val title: String,
    val url: String,
    /** Title, link and text as context for the agent. It goes into the message with `Draft.mention`. */
    val record: JsonObject,
    /** What `TaskPlace.pullRequest` takes, to work in the pull request's own worktree. Null for issues and closed pull requests. */
    val pullRequest: String? = null,
)

/** What a new thread can start from, for :feature:composer, which can't depend on :feature:review. The app provides it. */
interface ForgeParts {
    /** Whether something of [kind] can be picked now, so that nothing impossible is offered. */
    @Composable
    fun canStart(kind: StartKind, environmentId: String?, projectId: String?): Boolean

    /**
     * The body of a sheet: `navigator.sheet { close -> forge.StartSheet(...) }`. It opens on the given
     * project, can be widened to all of them, and calls [onPick] once before it closes itself.
     */
    @Composable
    fun StartSheet(kind: StartKind, environmentId: String?, projectId: String?, onPick: (StartPoint) -> Unit, close: () -> Unit)
}

/** Offers nothing. For pictures and tests without the review screens. */
object NoForgeParts : ForgeParts {
    @Composable
    override fun canStart(kind: StartKind, environmentId: String?, projectId: String?) = false

    @Composable
    override fun StartSheet(kind: StartKind, environmentId: String?, projectId: String?, onPick: (StartPoint) -> Unit, close: () -> Unit) = Unit
}

val LocalForgeParts = staticCompositionLocalOf<ForgeParts> { NoForgeParts }
