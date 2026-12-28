package dev.mako.vita.code.watch

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link

/** Ends the pause before the next attempt, which grows to minutes while nobody looks. A line that is up stays as it is. */
internal fun EnvironmentConnection.hurry() { if (link.value != Link.Online) rouse() }
