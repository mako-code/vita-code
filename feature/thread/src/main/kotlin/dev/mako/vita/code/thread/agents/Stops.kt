package dev.mako.vita.code.thread

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.protocol.AgentStop
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Work that was stopped can't pick up where it was, so this asks first. */
internal fun ThreadHost.askToStop(stop: AgentStop, title: String) {
    val workflow = stop is AgentStop.Workflow
    navigator.confirm(
        if (workflow) say(R.string.thread_stop_this_workflow) else say(R.string.thread_stop_this_agent),
        if (workflow) say(R.string.thread_every_running_agent_in_stops, title) else say(R.string.thread_stops_where_it_is, title),
        if (workflow) say(R.string.thread_stop_workflow) else say(R.string.thread_stop_agent),
    ) { act { connection.stopAgent(stop) } }
}

internal suspend fun EnvironmentConnection.stopAgent(stop: AgentStop) {
    when (stop) {
        is AgentStop.Workflow -> try {
            call("orchestration.stopWorkflow", buildJsonObject { put("threadId", stop.threadId); put("subagentId", stop.subagentId) })
        } catch (error: RpcException) {
            // One that is over is as good as stopped.
            if (error.error.obj()?.get("reason").str() != "not-running") throw error
        }
        is AgentStop.Thread -> stopThread(stop.threadId)
        is AgentStop.Task -> {
            suspend fun endTask() {
                val run = stop.runId ?: return
                dispatch("subagent.stop") { put("threadId", stop.threadId); put("runId", run); put("subagentId", stop.subagentId) }
            }
            val child = stop.childThreadId ?: return endTask()
            // The parent ends the task even when its child lost track of it. Older servers refuse that and need only the second step.
            try {
                endTask()
            } catch (_: RpcException) {
            }
            stopThread(child)
        }
    }
}

private suspend fun EnvironmentConnection.stopThread(threadId: String) {
    if (descriptor.value?.has("threadStop") == true) {
        dispatch("thread.stop") { put("threadId", threadId) }
        return
    }
    val run = shell.value.threads[threadId]?.activeRunId ?: return
    dispatch("run.interrupt") { put("threadId", threadId); put("runId", run) }
}
