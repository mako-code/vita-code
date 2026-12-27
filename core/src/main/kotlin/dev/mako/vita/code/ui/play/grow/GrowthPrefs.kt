package dev.mako.vita.code.ui.play.grow

import dev.mako.vita.code.data.pref
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.PetGrowth
import dev.mako.vita.protocol.play.of

/** The form in which each pet was last seen in its room, so that it grows there once. */
val SeenForms = pref("playSeenForms", emptyMap<String, Int>())

/** All the experience each pet had when its room was last seen, so that what came since is shown there once. */
val SeenTotals = pref("playSeenTotals", emptyMap<String, Long>())

/** The name under which a pet is saved, "nook". It is what the rules in `protocol` know of it. */
val Pet.key: String get() = Pet.serializer().descriptor.getElementName(ordinal)

fun petOf(key: String): Pet? = Pet.entries.find { it.key == key }

fun Growth.of(pet: Pet): PetGrowth = of(pet.key)

/** The name the user gave it, or its own. */
fun Growth.nameOf(pet: Pet): String = pets[pet.key]?.name ?: pet.title
