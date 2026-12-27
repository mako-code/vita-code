package dev.mako.vita.protocol

/**
 * What terminals, browser tabs and saved files say. The English here is the default. The app answers
 * from its resources, in the language the user chose.
 */
interface LiveWords {
    fun terminal(number: String): String = "Terminal $number"
    fun taskRunning(): String = "Task running"
    fun ready(): String = "Ready"
    fun starting(): String = "Starting"
    fun exited(): String = "Exited"
    fun failed(): String = "Error"
    fun notStarted(): String = "Not started"
    fun newTab(): String = "New tab"
    fun connecting(): String = "Connecting…"
    fun readOnly(): String = "Read-only"
    fun youControl(): String = "You have control"
    fun agentControls(): String = "Agent has control"
    fun otherControls(): String = "Another viewer has control"
    fun watching(): String = "Watching"
    fun missingLibraries(): String = "This computer is missing libraries its browser needs. Run this on it once, then try again."
    fun blockedSandbox(): String = "This computer blocks the sandbox its browser runs in. Run this on it once, then try again."
    fun answeredError(status: Int): String = "The computer answered with an error ($status)."
    fun filesRefused(): String = "The computer turned the files down."
    fun noRoom(): String = "This phone has no room for the file."
    fun cannotWrite(): String = "This phone can’t write the file."

    companion object {
        /** What servers and agents are told, whatever language the phone speaks. */
        val English: LiveWords = object : LiveWords {}

        /** Set once, when the app starts. */
        @Volatile var current: LiveWords = English
    }
}
