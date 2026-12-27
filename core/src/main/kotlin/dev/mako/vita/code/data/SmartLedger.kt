package dev.mako.vita.code.data

import android.util.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** A helper thread that was started, or was about to be, and is not known to be gone. */
@Serializable
internal data class SmartLeft(val environmentId: String, val threadId: String, val at: Long)

/** Written down before a helper starts, so that a lost connection or the end of the app leaves none running for long. */
internal class SmartLedger(private val vault: Vault) {
    private val serializer = ListSerializer(SmartLeft.serializer())
    private var all: List<SmartLeft>? = null

    private fun load(): List<SmartLeft> = all ?: vault.read(File, serializer).orEmpty().also { all = it }

    private fun save(next: List<SmartLeft>) {
        all = next
        try {
            vault.write(File, serializer, next)
        } catch (error: Exception) {
            // Without it the sweep still finds what is left, only later.
            Log.w("Vita", "Helper threads could not be written down", error)
        }
    }

    @Synchronized
    fun add(environmentId: String, threadId: String) = save(load() + SmartLeft(environmentId, threadId, System.currentTimeMillis()))

    @Synchronized
    fun remove(threadId: String) {
        if (load().any { it.threadId == threadId }) save(load().filter { it.threadId != threadId })
    }

    @Synchronized
    fun of(environmentId: String): List<SmartLeft> = load().filter { it.environmentId == environmentId }

    /** Computers that were removed take their threads with them. */
    @Synchronized
    fun keep(environmentIds: Set<String>) {
        if (load().any { it.environmentId !in environmentIds }) save(load().filter { it.environmentId in environmentIds })
    }

    private companion object {
        const val File = "smart-helpers"
    }
}
