package dev.mako.vita.code.trial

import android.net.Uri
import dev.mako.vita.code.data.ExampleWorld
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.first.FirstPrefs
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.care.CarePrefs
import dev.mako.vita.code.ui.play.care.Treats
import dev.mako.vita.code.ui.play.care.told
import dev.mako.vita.code.ui.play.grow.SeenForms
import dev.mako.vita.code.ui.play.grow.SeenTotals
import dev.mako.vita.code.ui.play.grow.key
import dev.mako.vita.code.ui.play.grow.petOf
import dev.mako.vita.protocol.LinkTarget
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.play.FindId
import dev.mako.vita.protocol.play.Finds
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.Kept
import dev.mako.vita.protocol.play.LastLevel
import dev.mako.vita.protocol.play.News
import dev.mako.vita.protocol.play.experienceOf
import dev.mako.vita.protocol.play.stageOf
import java.io.File
import java.time.LocalDate

/**
 * A pet that somebody wants to look at: `vitatrial://chat?pet=soot&level=10`. It has just reached its [level], so what
 * comes with that is still to be seen. With `short` one stroke is missing to it, and with `find` it brings that home.
 */
internal class Trial(val room: Boolean, val pet: Pet, val level: Int, val short: Boolean, val find: FindId?) {
    val target: LinkTarget get() = if (room) LinkTarget.Settings("play") else LinkTarget.Thread(ExampleWorld.Id, Chat)

    /** Has to come before anybody asks [graph] for its growth. */
    fun prepare(graph: Graph, today: Long = LocalDate.now().toEpochDay()) {
        val total = experienceOf(level) - if (short) 1 else 0
        val growth = Growth(
            pets = mapOf(pet.key to Kept(total, today - Days, Days)),
            finds = find?.let { mapOf(it to today) }.orEmpty(),
        )
        File(graph.context.filesDir, "growth.json").writeText(WireJson.encodeToString(Growth.serializer(), growth))
        val before = (level - 1).coerceAtLeast(1)
        val prefs = graph.prefs
        prefs[CarePrefs.told] = told(emptyMap(), listOf(News.Level(pet.key, before), News.Form(pet.key, stageOf(before))))
        prefs[CarePrefs.forms] = mapOf(pet.key to stageOf(before))
        prefs[SeenForms] = mapOf(pet.key to stageOf(before))
        prefs[SeenTotals] = mapOf(pet.key to if (short) total else (total - Gained).coerceAtLeast(0))
        prefs[CarePrefs.treats] = Treats(left = 3)
        prefs[FirstPrefs.tourGone] = true
        prefs[PlayPrefs.pet] = pet
    }

    companion object {
        /** One of the examples in which no agent works, so that nothing keeps the pet from playing. */
        const val Chat = "search"
        private const val Days = 30

        /** What it has gained since its room was seen last. */
        private const val Gained = 40L

        /** Null for an address that leads nowhere. */
        fun of(address: Uri): Trial? {
            val room = when (address.host) { "room" -> true; "chat" -> false; else -> return null }
            val pet = petOf(address.getQueryParameter("pet") ?: "soot") ?: return null
            val level = (address.getQueryParameter("level") ?: "10").toIntOrNull()?.takeIf { it in 1..LastLevel } ?: return null
            val find = address.getQueryParameter("find")?.let { FindId(it.ifEmpty { "seaglass" }) }
            if (find != null && Finds.of(find) == null) return null
            return Trial(room, pet, level, "short" in address.queryParameterNames && level > 1, find)
        }
    }
}
