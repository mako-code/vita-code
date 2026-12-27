package dev.mako.vita.code.data

import dev.mako.vita.protocol.LinkedThreadView
import dev.mako.vita.protocol.WorkflowRunDetail
import dev.mako.vita.protocol.WorkflowSnapshot
import dev.mako.vita.protocol.lately

/**
 * Data that may survive a temporary disconnect, but only for the same session with read access.
 * A late answer writes to the old object. A replacement pairing cannot read it, even with the same ids.
 */
class ChatAccess internal constructor(val sessionId: String? = null) {
    @Volatile var workflows: WorkflowSnapshot? = null
    val runs by lazy { lately<String, WorkflowRunDetail>(10) }

    class Names(val labels: Map<String, String>, val timeNanos: Long)

    @Volatile var linkedNames: Names? = null
    val linkedThreads by lazy { lately<Pair<String, String>, LinkedThreadView>(2) }
}
