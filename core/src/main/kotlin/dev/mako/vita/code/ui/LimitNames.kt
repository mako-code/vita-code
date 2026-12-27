package dev.mako.vita.code.ui

import android.content.res.Resources
import dev.mako.vita.code.core.R
import dev.mako.vita.protocol.LimitPoolWindow
import dev.mako.vita.protocol.LimitWindow

private val Kinds = mapOf("session" to R.string.core_limit_session, "weekly" to R.string.core_limit_weekly, "monthly" to R.string.core_limit_monthly)

/**
 * What a limit is called. Computers name the known kinds in English, some of them behind the name of a model or a plan, as in
 * "Go weekly". Whatever else a limit is called, nobody here knows better.
 */
private fun limitName(kind: String, label: String, resources: Resources, word: (String) -> String): String {
    val known = Kinds[kind]?.let { resources.getString(it) } ?: return label
    val said = label.trim()
    if (!said.endsWith(kind, ignoreCase = true)) return label
    val before = said.dropLast(kind.length)
    val model = before.trimEnd(' ', '·')
    return when {
        before.isEmpty() -> word(known)
        model.isEmpty() || model == before -> label
        else -> "$model · $known"
    }
}

fun LimitWindow.name(resources: Resources): String = limitName(kind, label, resources) { it }
fun LimitPoolWindow.name(resources: Resources): String = limitName(kind, label, resources) { it }

/** The same inside a sentence. What names a model keeps its capitals. */
fun LimitPoolWindow.word(resources: Resources): String = limitName(kind, label, resources) { it.replaceFirstChar(Char::lowercase) }
