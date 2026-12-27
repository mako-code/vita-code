package dev.mako.vita.code.thread

import dev.mako.vita.code.data.Language

/** A sentence in the chosen language. Works in composables too, because a new language makes the screen anew. */
internal fun say(id: Int, vararg values: Any): String = Language.resources.getString(id, *values)

/** A sentence about [count] things. The count is its first placeholder, [values] are the ones after it. */
internal fun many(id: Int, count: Int, vararg values: Any): String = Language.resources.getQuantityString(id, count, count, *values)
