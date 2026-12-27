package dev.mako.vita.code.ui

import dev.mako.vita.code.data.Language

/** A sentence in the chosen language. Works in composables too, because a new language makes the screen anew. */
internal fun say(id: Int, vararg values: Any): String = Language.resources.getString(id, *values)
