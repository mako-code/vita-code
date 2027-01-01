package dev.mako.vita.code.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import kotlinx.serialization.Serializable

/** What of a pull request has a page of its own, besides its changes. */
enum class PullPart { Activity, Guide, Artifacts }

/** Every place in the app. Features open each other by route and never depend on one another. */
@Serializable
sealed interface Route {
    @Serializable data class Thread(val environmentId: String, val threadId: String, val title: String = "", val itemId: String? = null) : Route
    @Serializable data class NewThread(
        val environmentId: String? = null,
        val projectId: String? = null,
        val prompt: String? = null,
        val branch: String? = null,
        val worktreePath: String? = null,
        val draftId: String? = null,
        val group: dev.mako.vita.protocol.ThreadGroup? = null,
    ) : Route
    @Serializable data class AddProject(
        val environmentId: String? = null,
        /** Opens straight at cloning this repository, for links that name one. */
        val repository: String? = null,
        val prompt: String? = null,
        /** Moves this thread into the new project instead of opening a new task. */
        val move: dev.mako.vita.code.data.ThreadMove? = null,
    ) : Route
    /** [address] fills the form. [addTo] adds a route to a computer that is already saved. */
    @Serializable data class Pair(val link: String? = null, val address: String? = null, val addTo: String? = null) : Route
    @Serializable data class Environment(val environmentId: String) : Route
    @Serializable data class Settings(
        val page: String? = null,
        val environmentId: String? = null,
        /** Only the opaque key survives with this page. The scheduled task itself stays in the vault. */
        val taskDraftId: String? = null,
    ) : Route
    @Serializable data class Archive(val environmentId: String? = null, val query: String = "") : Route
    @Serializable data object Bookmarks : Route
    /** [url] is the link that was followed. Its anchor decides which part opens. */
    @Serializable data class PullRequest(
        val environmentId: String,
        val projectId: String,
        val repository: String,
        val number: Int,
        val title: String = "",
        val host: String? = null,
        val url: String? = null,
        /** Only this part of it, as a page of its own. */
        val part: PullPart? = null,
        /** Quoted comments have provider IDs even where there is no public link to a reply. */
        val commentId: String? = null,
        val discussionId: String? = null,
        val fromContext: Boolean = false,
    ) : Route
    @Serializable data class PullRequestDiff(
        val environmentId: String,
        val projectId: String,
        val repository: String,
        val number: Int,
        val path: String? = null,
        val host: String? = null,
        /** Shows only what this commit changed. */
        val commit: String? = null,
        val line: Int? = null,
        /** [line] counts in the old file. */
        val oldSide: Boolean = false,
    ) : Route
    @Serializable data class Issue(
        val environmentId: String,
        val projectId: String,
        val tracker: String,
        val scope: String,
        val key: String,
        val title: String = "",
        val host: String? = null,
        val commentId: String? = null,
    ) : Route

    /** Changes a thread made in its working copy. */
    @Serializable data class Review(val environmentId: String, val threadId: String, val path: String? = null, /** Opens at the changes of this turn. */ val runId: String? = null) : Route
    @Serializable data class Files(
        val environmentId: String,
        val cwd: String,
        val threadId: String? = null,
        /** When browsing from a new chat, put selected lines back in this exact draft. */
        val taskDraftKey: String? = null,
    ) : Route
    @Serializable data class File(val environmentId: String, val cwd: String, val path: String, val threadId: String? = null, val line: Int? = null) : Route
    @Serializable data class Attachment(
        val environmentId: String,
        val attachmentId: String,
        val name: String,
        val mimeType: String,
        val sizeBytes: Long? = null,
        val threadId: String? = null,
        /** The draft it is still part of, if it has not been sent. */
        val draftKey: String? = null,
    ) : Route
    @Serializable data class Terminal(val environmentId: String, val threadId: String, val terminalId: String? = null) : Route
    @Serializable data class Browser(val environmentId: String, val threadId: String, val tabId: String? = null) : Route
    @Serializable data class WebPdf(val url: String) : Route
    @Serializable data class LocalPreview(val environmentId: String, val url: String, /** The chat it was opened from. What is seen there can go into its message. */ val threadId: String? = null) : Route
    @Serializable data class Device(val environmentId: String, val threadId: String) : Route
    /** Runs on one computer, or on all of them. Offered only where the computer has workflows turned on. */
    @Serializable data class Workflows(val environmentId: String? = null) : Route
    @Serializable data class WorkflowRun(val environmentId: String, val runId: String) : Route

    /** What agents made, looked at and showed: in one thread, or in all of them when nothing is named. */
    @Serializable data class Pictures(val environmentId: String? = null, val threadId: String? = null, val title: String = "") : Route

    /** [tour] opens the tour directly. [replay] marks either the sample or the tour opened from Settings. */
    @Serializable data class Examples(val tour: Boolean = false, val replay: Boolean = false) : Route

    /** The film of the first start once more. */
    @Serializable data object Film : Route

    /** A voluntary replay from Settings, independent of first-run progress. */
    @Serializable data object Onboarding : Route
}

interface Navigator {
    /** Opens [route], growing it out of [origin] (in root coordinates) when there is one. */
    fun open(route: Route, origin: Rect? = null, originRadius: Float = 0f)
    fun back()

    /** Return to an agent’s parent when it is underneath, keeping the reader’s place. */
    fun openParent(parent: Route.Thread) = open(parent)

    /** Turns the screen in front into [route], in one movement. Back then leads where it led before. */
    fun replace(route: Route) {
        back()
        open(route)
    }

    /** Raises a sheet over the current screen. The content calls the lambda it receives to close it. */
    fun sheet(content: @Composable (close: () -> Unit) -> Unit)

    /** A short message at the bottom, with an optional way to take the action back. */
    fun toast(message: String, action: String? = null, onAction: () -> Unit = {})

    /** Takes back a toast that is no longer true, such as an Undo for something changed since. */
    fun withdraw(message: String) {}
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No navigator") }
val LocalGraph = staticCompositionLocalOf<dev.mako.vita.code.data.Graph> { error("No graph") }
