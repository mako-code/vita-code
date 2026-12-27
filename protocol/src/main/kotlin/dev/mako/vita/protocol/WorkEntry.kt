package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Where a step stands, for the row that shows it. */
enum class WorkStatus { InProgress, Idle, Completed, Failed, Declined, Stopped }

enum class WorkTone { Thinking, Tool, Info, Error }

/** Which steps the user wants to see. The names are the preference's wire values. */
@Suppress("EnumEntryName")
enum class ToolCallVisibility {
    showAll, hideSuccessful, hideAll, zen;

    companion object {
        fun from(wire: String?): ToolCallVisibility = entries.find { it.name == wire } ?: showAll
    }
}

/**
 * One row of the work log. Compared by identity: rows are rebuilt on every update, but an entry is
 * reused while its item is unchanged, and the checks below are worked out once per entry.
 */
class WorkEntry(
    val id: String,
    val createdAt: Long,
    val label: String,
    val detail: String? = null,
    val tone: WorkTone,
    /** The item's own type, such as `command_execution`. */
    val itemType: String,
    val toolLifecycleStatus: WorkStatus? = null,
    val command: String? = null,
    val rawCommand: String? = null,
    val toolTitle: String? = null,
    val toolData: JsonElement? = null,
    val changedFiles: List<String>? = null,
    val requestKind: String? = null,
    val questionAnswer: JsonObject? = null,
    /** `browser` or `computer`. */
    val toolSurface: String? = null,
    val toolIcon: JsonObject? = null,
    val toolSource: JsonObject? = null,
    val viewedImagePath: String? = null,
    val item: TurnItem,
) {
    internal val failure: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) { indicatesToolFailure(this, includeCommand = true) }
    internal val displayFailure: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) { indicatesToolFailure(this, includeCommand = false) }
    internal val action: ToolGroupAction by lazy(LazyThreadSafetyMode.PUBLICATION) { computeToolGroupAction(this) }

    fun copy(
        id: String = this.id,
        createdAt: Long = this.createdAt,
        label: String = this.label,
        detail: String? = this.detail,
        tone: WorkTone = this.tone,
        itemType: String = this.itemType,
        toolLifecycleStatus: WorkStatus? = this.toolLifecycleStatus,
        command: String? = this.command,
        rawCommand: String? = this.rawCommand,
        toolTitle: String? = this.toolTitle,
        toolData: JsonElement? = this.toolData,
        changedFiles: List<String>? = this.changedFiles,
        requestKind: String? = this.requestKind,
        questionAnswer: JsonObject? = this.questionAnswer,
        toolSurface: String? = this.toolSurface,
        toolIcon: JsonObject? = this.toolIcon,
        toolSource: JsonObject? = this.toolSource,
        viewedImagePath: String? = this.viewedImagePath,
        item: TurnItem = this.item,
    ) = WorkEntry(
        id, createdAt, label, detail, tone, itemType, toolLifecycleStatus, command, rawCommand, toolTitle, toolData,
        changedFiles, requestKind, questionAnswer, toolSurface, toolIcon, toolSource, viewedImagePath, item,
    )
}

/** An image the agent opened. [pending] means only a running read opened it, so the file may not exist yet. */
data class ViewedImage(val path: String, val pending: Boolean)

/** A page the agent rendered for the user, stored as an attachment. */
data class HtmlRenderReference(
    val attachmentId: String,
    val title: String,
    val height: Int,
    val heights: List<MeasuredHeight>? = null,
) {
    data class MeasuredHeight(val width: Int, val height: Int)
}

/** The interactive view an MCP tool returned, stored as an attachment. */
data class McpAppReference(
    val attachmentId: String,
    val server: String,
    val tool: String,
    val resourceUri: String,
    val csp: Csp? = null,
    val permissions: Permissions? = null,
    val prefersBorder: Boolean? = null,
) {
    data class Csp(
        val connectDomains: List<String>? = null,
        val resourceDomains: List<String>? = null,
        val frameDomains: List<String>? = null,
        val baseUriDomains: List<String>? = null,
    )

    data class Permissions(
        val camera: Boolean = false,
        val microphone: Boolean = false,
        val geolocation: Boolean = false,
        val clipboardWrite: Boolean = false,
    )
}
