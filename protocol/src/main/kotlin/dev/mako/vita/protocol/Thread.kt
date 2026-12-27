package dev.mako.vita.protocol

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class Attachment(
    val type: String,
    val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long = 0,
    val source: JsonObject? = null,
    /** The real size when it is past the cap [sizeBytes] can state. */
    val fullSizeBytes: Long? = null,
)

/** A thread on another linked machine. */
@Serializable
data class LinkedSender(val environmentId: String, val threadId: String, val title: String = "")

/** A thread that something came from or is about. Without [environmentId] it is on the same machine. [title] is what it was called then. */
@Serializable
data class ThreadReference(val threadId: String, val environmentId: String? = null, val title: String? = null)

/** Where a delegated task runs when that is another machine. */
@Serializable
data class RemoteChild(
    val environmentId: String,
    val threadId: String,
    val label: String = "",
    val title: String? = null,
    val runId: String? = null,
    val stoppedThere: Boolean? = null,
)

@Serializable
data class MediaSize(val width: Int, val height: Int)

@Serializable
data class ModelSwitch(val from: ModelSelection, val to: ModelSelection)

@Serializable
data class McpSignIn(val server: String, val requested: Boolean = false)

@Serializable
data class FileTotals(val count: Int = 0, val additions: Int = 0, val deletions: Int = 0)

@Serializable
data class PlanStep(val id: String, val text: String, val status: String, val durationMs: Long? = null)

@Serializable
data class Question(
    val id: String,
    val header: String,
    val question: String,
    val options: List<Option> = emptyList(),
    val multiSelect: Boolean = false,
    val minSelections: Int? = null,
    val allowCustomAnswer: Boolean = true,
    val initialAnswer: String? = null,
    /** Absent and false differ: only an explicit false lets an open question stay empty. */
    val required: Boolean? = null,
) {
    @Serializable
    data class Option(val label: String, val description: String = "", val value: String? = null, val preview: String? = null)
}

@Serializable
data class ApprovalOption(val decision: String, val label: String, val warning: String? = null, val scope: String? = null)

@Serializable
data class FileChange(val operation: String, val path: String, val oldPath: String? = null)

@Serializable
data class CheckpointFile(val path: String, val kind: String? = null, val additions: Int = 0, val deletions: Int = 0)

internal object StepsOnce : OnceEach<PlanStep>(PlanStep.serializer(), "steps", { it.id })
internal object ChangedOnce : OnceEach<CheckpointFile>(CheckpointFile.serializer(), "changed files", { it.path })
internal object AttachmentsOnce : OnceEach<Attachment>(Attachment.serializer(), "attachments", { it.id })

@Serializable
data class DeferredWork(val cursor: String, val itemCount: Int, val lastOrdinal: Long, val deferredTurn: Boolean = false)

/**
 * What is known of the whole output of a command that arrives cut short: where the computer keeps it. [path] is null
 * when it was cut and nothing was kept. That differs from output nobody cut, which has no such field at all.
 */
@Serializable(SavedOutput.OrNull::class)
data class SavedOutput(val path: String?) {
    internal object OrNull : KSerializer<SavedOutput> {
        // Nullable, or a null on the wire would read as a field that is missing.
        override val descriptor = PrimitiveSerialDescriptor("SavedOutput", PrimitiveKind.STRING).nullable

        @OptIn(ExperimentalSerializationApi::class)
        override fun deserialize(decoder: Decoder) = SavedOutput(if (decoder.decodeNotNullMark()) decoder.decodeString() else decoder.decodeNull())

        @OptIn(ExperimentalSerializationApi::class)
        override fun serialize(encoder: Encoder, value: SavedOutput) = if (value.path == null) encoder.encodeNull() else encoder.encodeString(value.path)
    }
}

@Serializable
data class SecretField(
    val name: String,
    val label: String,
    val placeholder: String? = null,
    val secret: Boolean = true,
    val optional: Boolean = false,
)

/**
 * One entry of a conversation. The wire has 27 kinds that share most of their fields, so this is
 * one class told apart by [type], with the fields of the other kinds left null.
 */
@Serializable
data class TurnItem(
    val id: String,
    val type: String,
    val threadId: String,
    val runId: String? = null,
    val nodeId: String? = null,
    val parentItemId: String? = null,
    /** The provider's own name for this entry. Its `driver` says which agent wrote it. */
    val nativeItemRef: JsonObject? = null,
    val ordinal: Long,
    val status: String,
    val title: String? = null,
    val startedAt: Millis? = null,
    val completedAt: Millis? = null,
    val updatedAt: Millis,
    val deferredWork: DeferredWork? = null,
    val toolSurface: JsonElement? = null,
    val toolIcon: JsonElement? = null,
    val toolSource: JsonElement? = null,
    // Messages, reasoning and plans
    val messageId: String? = null,
    val planId: String? = null,
    val text: String? = null,
    val textOmitted: Boolean = false,
    val markdown: String? = null,
    val streaming: Boolean = false,
    val phase: String? = null,
    val inputIntent: String? = null,
    val createdBy: String? = null,
    val senderThreadId: String? = null,
    @Serializable(AttachmentsOnce::class) val attachments: List<Attachment> = emptyList(),
    val context: JsonElement? = null,
    @Serializable(StepsOnce::class) val steps: List<PlanStep> = emptyList(),
    val explanation: String? = null,
    // Tools and commands
    val input: JsonElement? = null,
    val output: JsonElement? = null,
    val outputOmitted: Boolean = false,
    val outputIndicatesFailure: Boolean = false,
    @SerialName("savedOutputPath") val savedOutput: SavedOutput? = null,
    /** What the tool returned was deleted to save space. Asking for it brings nothing. */
    val outputExpired: Boolean = false,
    val exitCode: Int? = null,
    val description: String? = null,
    val monitor: Boolean = false,
    val toolName: String? = null,
    val viewedImagePath: String? = null,
    val viewedImageDimensions: MediaSize? = null,
    val pattern: String? = null,
    val patterns: List<String> = emptyList(),
    val results: JsonArray? = null,
    // File changes and checkpoints
    val fileName: String? = null,
    val additions: Int? = null,
    val deletions: Int? = null,
    val diffStr: String? = null,
    val oldStr: String? = null,
    val newStr: String? = null,
    val operation: String? = null,
    val changes: List<FileChange> = emptyList(),
    @Serializable(ChangedOnce::class) val files: List<CheckpointFile> = emptyList(),
    val checkpointId: String? = null,
    val scopeId: String? = null,
    // Requests that wait for the user
    val requestId: String? = null,
    val requestKind: String? = null,
    val prompt: String? = null,
    val reason: String? = null,
    val appName: String? = null,
    val options: List<ApprovalOption> = emptyList(),
    val questions: List<Question> = emptyList(),
    val questionAnswer: JsonElement? = null,
    val label: String? = null,
    val url: String? = null,
    val placeholder: String? = null,
    val delivery: String? = null,
    val fields: List<SecretField> = emptyList(),
    val secretStatus: String? = null,
    val linkStatus: String? = null,
    val handoffStatus: String? = null,
    val feedbackStatus: String? = null,
    val preview: JsonElement? = null,
    // Notices and failures
    val message: String? = null,
    val level: String? = null,
    val failure: JsonElement? = null,
    val retry: JsonObject? = null,
    val summary: String? = null,
    val outcome: String? = null,
    /** The run that launched the work a notification reports on. */
    val sourceRunId: String? = null,
    val beforeTokenCount: Long? = null,
    val afterTokenCount: Long? = null,
    // Other agents and threads
    val subagentId: String? = null,
    val driver: String? = null,
    val providerInstanceId: String? = null,
    val childThreadId: String? = null,
    val progress: String? = null,
    val result: String? = null,
    val targetThreadId: String? = null,
    val targetModel: String? = null,
    val source: JsonElement? = null,
    val toModel: String? = null,
    // More about requests that wait for the user
    val responseMode: String? = null,
    val fullAccessOverride: String? = null,
    val pushHooks: JsonObject? = null,
    val environmentId: String? = null,
    val projectId: String? = null,
    val hint: String? = null,
    val requestedAccess: String? = null,
    val linkedLabel: String? = null,
    val acceptedLabel: String? = null,
    val continuationPrompt: String? = null,
    val unresponsiveAt: Millis? = null,
    // Where an entry comes from, and what the wire left out of it
    val providerThreadId: String? = null,
    val providerTurnId: String? = null,
    val toolNonExecutionKind: String? = null,
    val origin: String? = null,
    val remoteChild: RemoteChild? = null,
    val promptOmitted: Boolean = false,
    val resultOmitted: Boolean = false,
    val filesOmitted: Boolean = false,
    val filesTotal: FileTotals? = null,
    val detail: String? = null,
    val detailTruncated: Boolean = false,
    // Messages sent by something other than the user's own typing
    val creationSource: String? = null,
    val scheduledTaskId: String? = null,
    val linkedSender: LinkedSender? = null,
    val idleCompaction: String? = null,
    /** Absent and false differ: only an absent one is decided by reading the text. */
    val workflowScript: Boolean? = null,
    val freshContext: Boolean = false,
    val modelSwitch: ModelSwitch? = null,
    val mediaSizes: Map<String, MediaSize>? = null,
    val mcpSignIn: McpSignIn? = null,
    // Threads behind an entry, when their agents did what a person usually does
    val stoppedBy: ThreadReference? = null,
    val answeredBy: ThreadReference? = null,
    /** What a notice is about, when it is more than one thread or one elsewhere. */
    val threads: List<ThreadReference> = emptyList(),
    // How requests and handoffs ended
    val linkedEnvironmentId: String? = null,
    val linkedAccess: String? = null,
    val acceptedEnvironmentId: String? = null,
    val acceptedHandoffId: String? = null,
    val fromProviderInstanceIds: List<String> = emptyList(),
    val toProviderInstanceId: String? = null,
    val fromModelSelections: List<ModelSelection> = emptyList(),
)

@Serializable
data class Run(
    val id: String,
    val ordinal: Long,
    val status: String,
    val modelSelection: ModelSelection? = null,
    val userMessageId: String? = null,
    val queuePosition: Int? = null,
    val queueHeld: Boolean = false,
    val requestedAt: Millis,
    val startedAt: Millis? = null,
    val completedAt: Millis? = null,
    val checkpointId: String? = null,
    val providerInstanceId: String? = null,
    val providerThreadId: String? = null,
    val activeAttemptId: String? = null,
    val freshContext: Boolean = false,
    val outputSchema: JsonElement? = null,
    val rootNodeId: String? = null,
    val explicitQueue: Boolean = false,
    val steerWhenReadyRunId: String? = null,
    val workStartedAt: Millis? = null,
    val restartContinuationOfRunId: String? = null,
    val usageLimitContinuationOfRunId: String? = null,
    val delegatedTaskId: String? = null,
    val workspacePreparation: JsonObject? = null,
    val contextHandoffId: String? = null,
) {
    val active: Boolean get() = status == "preparing" || status == "starting" || status == "running" || status == "waiting"
    val unfinished: Boolean get() = active || status == "queued"

    /** Queued input the agent never received. A run that started did receive it, whatever came later. */
    val held: Boolean get() = status == "queued" || (status == "cancelled" && startedAt == null)
}

@Serializable
data class RunAttempt(
    val id: String,
    val runId: String,
    val rootNodeId: String? = null,
    val status: String,
    val providerThreadId: String? = null,
    val providerTurnId: String? = null,
    val attemptOrdinal: Int = 1,
    val startedAt: Millis? = null,
    val completedAt: Millis? = null,
)

/** One step of the tree a run is made of. It ties an entry to the attempt that produced it. */
@Serializable
data class ExecutionNode(
    val id: String,
    val runId: String? = null,
    val parentNodeId: String? = null,
    val rootNodeId: String,
    val kind: String = "",
    val status: String = "",
    val startedAt: Millis? = null,
    val completedAt: Millis? = null,
)

/** A saved state of the workspace after a run. */
@Serializable
data class Checkpoint(
    val id: String,
    val scopeId: String,
    val runId: String? = null,
    val ordinalWithinScope: Int = 0,
    val appRunOrdinal: Int? = null,
    val conversationOnly: Boolean = false,
    val status: String,
    @Serializable(ChangedOnce::class) val files: List<CheckpointFile> = emptyList(),
    val filesTotal: FileTotals? = null,
    val capturedAt: Millis,
)

@Serializable
data class RuntimeRequest(
    val id: String,
    val kind: String,
    val status: String,
    val responseCapability: JsonObject? = null,
    val createdAt: Millis,
    val decision: String? = null,
    val answers: JsonObject? = null,
    val nodeId: String? = null,
    val providerTurnId: String? = null,
    val resolvedAt: Millis? = null,
)

/** Context on its way from one thread into another, such as what a fork gives back. */
@Serializable
data class ContextTransfer(
    val id: String,
    val type: String = "",
    val status: String = "",
    val sourceThreadId: String = "",
    val targetThreadId: String = "",
    val error: String? = null,
)

@Serializable
data class Subagent(
    val id: String,
    val status: String,
    val parked: Boolean = false,
    val title: String? = null,
    val prompt: String = "",
    val model: String? = null,
    val executedModel: String? = null,
    val progress: String? = null,
    val result: String? = null,
    val childThreadId: String? = null,
    val runId: String? = null,
    val startedAt: Millis? = null,
    val completedAt: Millis? = null,
    val updatedAt: Millis? = null,
    val threadId: String? = null,
    val parentNodeId: String? = null,
    val origin: String? = null,
    val driver: String? = null,
    val providerInstanceId: String? = null,
    val providerThreadId: String? = null,
    val modelSelection: ModelSelection? = null,
    val remoteChild: RemoteChild? = null,
    val workflow: SubagentWorkflow? = null,
    /** The provider's own handle on the task. Without one it cannot be stopped from here. */
    val nativeTaskRef: JsonObject? = null,
    val promptOmitted: Boolean = false,
    val resultOmitted: Boolean = false,
)

/** The phases and members of a workflow an agent runs by itself. */
@Serializable
data class SubagentWorkflow(
    val name: String? = null,
    val runHandles: Handles? = null,
    val phases: List<Phase> = emptyList(),
    val agents: List<Agent> = emptyList(),
    val totalTokens: Long? = null,
    val toolCalls: Int? = null,
    val durationMs: Long? = null,
) {
    @Serializable
    data class Handles(val runId: String? = null, val transcriptDir: String? = null, val scriptPath: String? = null)

    @Serializable
    data class Phase(val index: Int, val title: String)

    /** Times here are epoch milliseconds on the wire. */
    @Serializable
    data class Agent(
        val index: Int,
        val label: String,
        val agentId: String? = null,
        val childThreadId: String? = null,
        val state: String,
        val stopped: Boolean = false,
        val cached: Boolean = false,
        val phaseIndex: Int? = null,
        val phaseTitle: String? = null,
        val model: String? = null,
        val effort: String? = null,
        val speed: String? = null,
        val attempt: Int? = null,
        val totalTokens: Long? = null,
        val toolCalls: Int? = null,
        val durationMs: Long? = null,
        val queuedAt: Long? = null,
        val startedAt: Long? = null,
        val completedAt: Long? = null,
        val prompt: String? = null,
        val result: String? = null,
    )
}

@Serializable
data class Message(
    val id: String,
    val role: String,
    val text: String,
    val runId: String? = null,
    val streaming: Boolean = false,
    @Serializable(AttachmentsOnce::class) val attachments: List<Attachment> = emptyList(),
    val createdAt: Millis,
    val updatedAt: Millis,
    val context: JsonObject? = null,
    val createdBy: String? = null,
    val senderThreadId: String? = null,
    val scheduledTaskId: String? = null,
    val followsThreadSelection: Boolean = false,
    val notification: JsonElement? = null,
    val delegatedCompletion: JsonElement? = null,
    val workflowScript: Boolean? = null,
)

@Serializable
data class TimelineRow(
    val position: Long = 0,
    val visibility: String,
    val sourceThreadId: String,
    val sourceItemId: String,
    val item: TurnItem,
    /** The row whose deferred work brought this one in. It keeps owning the row once loaded. */
    val workAnchorId: String? = null,
)

/** The first row below a stretch of history this device has not loaded. */
@Serializable
data class HistorySeam(val itemId: String, val ordinal: Long)

/** Rows the server skipped, strictly between [afterOrdinal] and [ordinal]. They load newest first. */
@Serializable
data class HistoryGap(
    val seamItemId: String,
    val ordinal: Long,
    val afterOrdinal: Long,
    val cursor: String,
    /** Set when both ends lie in one run, so its closed fold stands for the gap. */
    val runId: String? = null,
)

/** A conversation as this device holds it, possibly only its recent part. */
@Serializable
data class ThreadState(
    val sequence: Long = -1,
    val thread: JsonObject = JsonObject(emptyMap()),
    val runs: List<Run> = emptyList(),
    val attempts: List<RunAttempt> = emptyList(),
    val requests: List<RuntimeRequest> = emptyList(),
    val subagents: List<Subagent> = emptyList(),
    val messages: List<Message> = emptyList(),
    val items: List<TurnItem> = emptyList(),
    val rows: List<TimelineRow> = emptyList(),
    val historyCursor: String? = null,
    /** Set while older entries are missing: the highest position this device has been told about. */
    val partial: Boolean = false,
    val latestLocalOrdinal: Long? = null,
    val live: Boolean = false,
    /** The agent side of the thread, kept as sent: sessions, conversations and turns. */
    val providerSessions: List<JsonObject> = emptyList(),
    val providerThreads: List<JsonObject> = emptyList(),
    val providerTurns: List<JsonObject> = emptyList(),
    val nodes: List<ExecutionNode> = emptyList(),
    val checkpoints: List<Checkpoint> = emptyList(),
    val checkpointScopes: List<JsonObject> = emptyList(),
    val plans: List<JsonObject> = emptyList(),
    val transfers: List<ContextTransfer> = emptyList(),
    val gaps: List<HistoryGap> = emptyList(),
    val topSeam: HistorySeam? = null,
    /** The computer's log that [sequence] counts in, see [LogPlace]. */
    val eventLogId: String? = null,
    /** False when what came after [sequence] would not fit on what is here, so the thread is read anew. It is shown until then. */
    val resumes: Boolean = true,
) {
    val activeRun: Run? get() = runs.lastOrNull { it.active }
}
