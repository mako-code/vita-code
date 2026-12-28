package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject

/** A step's outcome, for the color of its row. */
enum class FeedStatus { Success, Failure, Neutral }

/** A step the agent took, ready to be shown. Equal activities look the same. */
class FeedActivity(
    val id: String,
    val createdAt: Long,
    val runId: String?,
    val attemptId: String?,
    val summary: String,
    val detail: String?,
    val canExpand: Boolean,
    /** Opening it asks the server for what the wire left out. */
    val fetchesDetail: Boolean,
    val toolLike: Boolean,
    /** Stands on its own and never folds. */
    val prominent: Boolean,
    val status: FeedStatus?,
    val lifecycle: WorkStatus,
    val entry: WorkEntry,
    val row: TimelineRow,
    /** One of several inside an opened group. */
    val grouped: Boolean = false,
    val live: Boolean = false,
    /** A lone call carries the header its group would have, until a second call joins. */
    val standIn: StandIn? = null,
) {
    data class StandIn(val groupId: String, val label: String, /** The user is asked something, so nothing goes on, whatever the call says. */ val waits: Boolean = false)

    val item: TurnItem get() = row.item

    fun with(
        lifecycle: WorkStatus = this.lifecycle,
        status: FeedStatus? = this.status,
        entry: WorkEntry = this.entry,
        grouped: Boolean = this.grouped,
        live: Boolean = this.live,
        standIn: StandIn? = this.standIn,
    ) = FeedActivity(
        id, createdAt, runId, attemptId, summary, detail, canExpand, fetchesDetail, toolLike, prominent, status, lifecycle, entry, row,
        grouped, live, standIn,
    )

    override fun equals(other: Any?) = this === other || other is FeedActivity && other.row === row && other.lifecycle == lifecycle &&
        other.status == status && other.grouped == grouped && other.live == live && other.standIn == standIn && other.attemptId == attemptId

    override fun hashCode() = id.hashCode()
}

/** What a conversation shows, in order. [id] stays the same while an entry grows. */
sealed interface FeedEntry {
    val id: String
    val createdAt: Long
    val runId: String?

    /** The highest position this entry stands for, which places gaps in the history. */
    val endOrdinal: Long?

    data class Message(
        override val id: String,
        override val createdAt: Long,
        override val runId: String?,
        override val role: String,
        override val text: String,
        val attachments: List<Attachment>,
        val streaming: Boolean,
        val updatedAt: Long,
        /** Null for a message only this phone knows about. */
        val row: TimelineRow?,
    ) : FeedEntry, UserMessageSource {
        val item: TurnItem? get() = row?.item
        override val endOrdinal get() = item?.ordinal
        override val createdBy get() = item?.createdBy ?: if (row == null) "user" else null
        override val creationSource get() = item?.creationSource
        override val scheduledTaskId get() = item?.scheduledTaskId
        override val context: JsonObject? get() = item?.context.obj()
        override val inputIntent get() = item?.inputIntent
        val fromUser: Boolean get() = role == "user"
        val steers: Boolean get() = fromUser && (inputIntent == "steer" || inputIntent == "promoted_queued_to_steer")

        /** Sent into a running turn, and not read yet. */
        val waitsToSteer: Boolean get() = steers && item?.status == "pending"
        val startsTurn: Boolean get() = fromUser && !steers
        val asksToCompact: Boolean get() = fromUser && attachments.isEmpty() && text.trim().equals(CompactCommand, ignoreCase = true)

        /** Why the server compacted by itself, or null when someone asked for it. */
        val idleCompaction: String?
            get() = if (!asksToCompact) null else item?.idleCompaction ?: "beforeCacheExpires".takeIf { createdBy == "agent" && creationSource == "server" }
    }

    /** Steps next to each other. After presentation it holds only what shows as rows. */
    data class Group(
        override val id: String,
        override val createdAt: Long,
        override val runId: String?,
        val activities: List<FeedActivity>,
        val agentToggle: AgentToggle? = null,
        /** The next row belongs to the same stretch of work. */
        val continues: Boolean = false,
    ) : FeedEntry {
        override val endOrdinal get() = activities.lastOrNull()?.item?.ordinal
        val first: FeedActivity get() = activities[0]
        val single: FeedActivity? get() = activities.singleOrNull()
        internal fun isOnly(type: String) = activities.size == 1 && first.item.type == type
        val isCompaction: Boolean get() = isOnly("compaction")
        val isHandoff: Boolean get() = isOnly("handoff")
        val isAgents: Boolean get() = first.item.type == "subagent"
    }

    data class AgentToggle(val groupId: String, val count: Int, val expanded: Boolean, val summary: String)

    /** A page the agent made for the user. */
    data class Html(override val id: String, override val createdAt: Long, override val runId: String?, override val endOrdinal: Long?, val render: HtmlRenderReference) : FeedEntry

    /** A home screen widget, which only the official app can show. */
    data class Widget(override val id: String, override val createdAt: Long, override val runId: String?, override val endOrdinal: Long?, val widgetId: String) : FeedEntry

    /** Words the agent sent on purpose, apart from its answer. */
    data class Sent(override val id: String, override val createdAt: Long, override val runId: String?, override val endOrdinal: Long?, val itemId: String, val text: String) : FeedEntry

    data class App(
        override val id: String,
        override val createdAt: Long,
        override val runId: String?,
        override val endOrdinal: Long?,
        val row: TimelineRow,
        val app: McpAppReference,
    ) : FeedEntry

    /** The line that stands for a group of steps and opens it. */
    data class Toggle(
        override val id: String,
        override val createdAt: Long,
        override val runId: String?,
        override val endOrdinal: Long?,
        val groupId: String,
        val count: Int,
        val expanded: Boolean,
        val summary: String,
        val kind: ToolGroupSummaryKind,
        val failed: Boolean,
        val live: Boolean,
        val shimmer: Boolean,
        /** The latest line of the thought behind the current call. */
        val thought: String? = null,
        val toolSurface: String? = null,
        val toolIcon: JsonObject? = null,
        val toolSourceKey: String? = null,
        val continues: Boolean = false,
        /** While the work goes on, its newest steps, each with its own words. */
        val tail: List<FeedActivity> = emptyList(),
        /** From the first step to the end of the last one. */
        val tookMs: Long? = null,
    ) : FeedEntry

    /** Pictures the agent opened in the group above. */
    data class Images(override val id: String, override val createdAt: Long, override val runId: String?, val images: List<ViewedImage>) : FeedEntry {
        override val endOrdinal get() = null
    }

    /** The line that stands for a whole turn's work. */
    data class Fold(
        override val id: String,
        override val createdAt: Long,
        override val runId: String,
        override val endOrdinal: Long?,
        val label: String,
        val expanded: Boolean,
        /** Set while the turn runs. Its time counts from here. */
        val workingSince: Long? = null,
        val agents: AgentCount? = null,
        /** There is no work to open, only agents to look at. */
        val agentsOnly: Boolean = false,
        /** Rows whose work the server left out until someone opens this. */
        val deferred: List<String> = emptyList(),
        /** How long the work behind it took, where that is known. */
        val tookMs: Long? = null,
    ) : FeedEntry

    /** A whole turn behind one row. */
    data class Turn(override val id: String, override val createdAt: Long, val turn: FeedTurn) : FeedEntry {
        override val runId get() = turn.id
        override val endOrdinal get() = turn.endOrdinal
    }

    data class AgentCount(val active: Int, val total: Int)

    /** The agent is at it and has nothing else to show for it yet. */
    data class Thinking(
        override val id: String,
        override val createdAt: Long,
        override val runId: String?,
        val label: String? = null,
        val waitsOnAgents: Boolean = false,
        val waitsForUser: Boolean = false,
        /** What to say while the agent program itself is still starting. */
        val starting: String? = null,
        val startingDriver: String? = null,
        val continues: Boolean = false,
    ) : FeedEntry {
        override val endOrdinal get() = null
    }
}

const val CompactCommand = "/compact"

/** The one row that shows what happens right now. It keeps its id while the work under it changes. */
const val LiveActivityRowId = "live-activity-row"

/** The run a conversation presents as its latest. */
data class FeedRun(
    val runId: String,
    val status: String,
    val startedAt: Long?,
    val completedAt: Long?,
    /** The agent has finished its turn while the run is still being wrapped up. */
    val turnEnded: Boolean = false,
    val starting: String? = null,
    val startingDriver: String? = null,
) {
    val unsettled: Boolean get() = status != "queued" && (completedAt == null || status == "preparing" || status == "starting" || status == "running" || status == "waiting")
}

data class FeedChild(val environmentId: String, val threadId: String)

/** How the user wants to see the conversation, and what they opened. */
data class FeedDisplay(
    val visibility: ToolCallVisibility = ToolCallVisibility.showAll,
    val openRuns: Set<String> = emptySet(),
    val openGroups: Set<String> = emptySet(),
    /** Steps whose details show. One that is being read stays in view, however far the work has gone on. */
    val openSteps: Set<String> = emptySet(),
    /** A message that shows whatever the settings say, because someone searched for it. */
    val revealed: String? = null,
    val windowsHost: Boolean = false,
    val hasAgents: Boolean = false,
    val environmentId: String? = null,
    /** Agents that wait for an approval or an answer. */
    val waitingChildren: Set<FeedChild> = emptySet(),
    /** An approval or a question is open. Its card says what it is about, so the live row does not repeat it. */
    val waitsForUser: Boolean = false,
    val workflowCounts: Map<String, FeedEntry.AgentCount> = emptyMap(),
)
