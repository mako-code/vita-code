package dev.mako.vita.code.ui.motion

import android.util.Log

/**
 * Why pages go: one line in Android's log for each time, so that one look tells afterwards what has closed a chat. It
 * names the kinds of pages and never what is on them. For the main thread, which alone moves pages.
 */
object PageTrail {
    private var cause: String? = null
    private var at = 0L
    private var deep = 0

    /** Whatever goes within [act] goes because of [why]. The first to say so knows best. */
    fun <T> because(why: String, act: () -> T): T {
        if (deep == 0) { cause = why; at = System.nanoTime() }
        deep++
        try { return act() } finally { deep-- }
    }

    /** The pages were [before] and are [after]. That one only came is not worth a line. */
    fun tell(before: List<Any>, after: List<Any>) {
        // Told a picture later at most. What nobody has given a reason for says that.
        val why = cause?.takeIf { System.nanoTime() - at < Fresh } ?: "no reason given"
        if (before.any { it !in after }) say("${names(before)} -> ${names(after)}: $why")
    }

    fun say(what: String) = out("Pages $what")

    /** Where the lines go. A test reads them here. */
    var out: (String) -> Unit = { Log.i("Vita", it) }

    fun names(pages: List<Any>): String = pages.joinToString(" > ") { it.javaClass.name.substringAfterLast('$').substringAfterLast('.') }.ifEmpty { "none" }

    private const val Fresh = 1_000_000_000L
}
