package dev.mako.vita.code.ui.play

import androidx.compose.runtime.Immutable
import dev.mako.vita.code.ui.play.grow.key
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.WearId
import dev.mako.vita.protocol.play.of

/** How far a pet has grown, 0 to 3, and what it wears. */
@Immutable
data class Look(val stage: Int = 0, val wear: Set<WearId> = emptySet()) {
    companion object { val Young = Look() }
}

fun Growth.look(pet: Pet): Look = of(pet.key).let { Look(it.stage, it.wear) }
