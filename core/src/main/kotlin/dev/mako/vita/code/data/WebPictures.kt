package dev.mako.vita.code.data

import android.content.Context
import android.util.AtomicFile
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Web hosts whose pictures and films this phone fetches without asking again. It needs nothing of the
 * app but a place for its file, since a text with a picture can stand where nothing else of the app does.
 */
class PictureHosts internal constructor(file: File) {
    private val file = AtomicFile(file)
    private val _shown = MutableStateFlow(runCatching { String(this.file.keptBytes()).lines().filter { it.isNotBlank() }.toSet() }.getOrDefault(emptySet()))
    val shown: StateFlow<Set<String>> = _shown.asStateFlow()

    fun show(host: String) = change { it + host }

    fun askAgain(host: String) = change { it - host }

    @Synchronized
    private fun change(next: (Set<String>) -> Set<String>) {
        val hosts = next(_shown.value)
        if (hosts == _shown.value) return
        _shown.value = hosts
        file.keep(hosts.joinToString("\n").toByteArray())
    }

    companion object {
        @Volatile private var shared: PictureHosts? = null

        fun of(context: Context): PictureHosts = shared ?: synchronized(this) {
            shared ?: PictureHosts(File(context.applicationContext.filesDir, "picture-hosts")).also { shared = it }
        }
    }
}
