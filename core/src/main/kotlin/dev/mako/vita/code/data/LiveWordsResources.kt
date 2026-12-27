package dev.mako.vita.code.data

import android.content.res.Resources
import dev.mako.vita.code.core.R
import dev.mako.vita.protocol.LiveWords

/** [LiveWords] in the chosen language. [resources] is asked every time, so a change of language counts at once. */
class LiveWordsResources(private val resources: () -> Resources) : LiveWords {
    override fun terminal(number: String): String = resources().getString(R.string.core_live_terminal_number, number)
    override fun taskRunning(): String = resources().getString(R.string.core_live_terminal_busy)
    override fun ready(): String = resources().getString(R.string.core_live_terminal_ready)
    override fun starting(): String = resources().getString(R.string.core_live_terminal_starting)
    override fun exited(): String = resources().getString(R.string.core_live_terminal_exited)
    override fun failed(): String = resources().getString(R.string.core_live_terminal_error)
    override fun notStarted(): String = resources().getString(R.string.core_live_terminal_none)
    override fun newTab(): String = resources().getString(R.string.core_live_new_tab)
    override fun connecting(): String = resources().getString(R.string.core_live_control_connecting)
    override fun readOnly(): String = resources().getString(R.string.core_live_control_read_only)
    override fun youControl(): String = resources().getString(R.string.core_live_control_you)
    override fun agentControls(): String = resources().getString(R.string.core_live_control_agent)
    override fun otherControls(): String = resources().getString(R.string.core_live_control_other)
    override fun watching(): String = resources().getString(R.string.core_live_control_watching)
    override fun missingLibraries(): String = resources().getString(R.string.core_live_setup_libraries)
    override fun blockedSandbox(): String = resources().getString(R.string.core_live_setup_sandbox)
    override fun answeredError(status: Int): String = resources().getString(R.string.core_live_answered_error, status)
    override fun filesRefused(): String = resources().getString(R.string.core_live_files_refused)
    override fun noRoom(): String = resources().getString(R.string.core_live_no_room)
    override fun cannotWrite(): String = resources().getString(R.string.core_live_cannot_write)
}
