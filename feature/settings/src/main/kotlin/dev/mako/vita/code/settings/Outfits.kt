package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.play.Look
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetPicture
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.WearPicture
import dev.mako.vita.code.ui.play.grow.of
import dev.mako.vita.code.ui.play.grow.title
import dev.mako.vita.code.ui.play.suits
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.Wear
import dev.mako.vita.protocol.play.Wears
import dev.mako.vita.protocol.play.wears

/** What [pet] can wear now, and what comes next for it. */
private class Wardrobe(growth: Growth, pet: Pet) {
    private val suits = Wears.all.filter { pet.suits(it.id) }
    val all = suits.size
    val there: List<Wear> = growth.wears().filter { it in suits }
    val worn: List<Wear> = growth.of(pet).wear.let { on -> there.filter { it.id in on } }
    val next: Wear? = suits.firstOrNull { it !in there }
}

@Composable
internal fun OutfitsRow(growth: Growth, pet: Pet) {
    val open = openSettings()
    val wardrobe = Wardrobe(growth, pet)
    val title = stringResource(R.string.room_outfits)
    val next = wardrobe.next
    if (wardrobe.there.isEmpty() && next != null) return ValueRow(title, note = stringResource(next.title) + " · " + stringResource(R.string.room_at_level, next.level))
    val worn = wardrobe.worn.map { stringResource(it.title) }
    OpenRow(title, fraction(wardrobe.there.size, wardrobe.all), note = worn.joinToString().ifEmpty { null }) { open(SettingsPages.Outfits, null, it) }
}

@Composable
internal fun Outfits(onBack: (() -> Unit)?) {
    val graph = LocalGraph.current
    val growth = petGrowth()
    val pet by graph.prefs.state(PlayPrefs.pet)
    val chosen = pet ?: return PlayPage(onBack)
    val level = growth.of(chosen)
    val room = rememberRoom(chosen, level)
    val ascent = rememberAscent(chosen, growth, growth.brought())
    val form = rememberForm(chosen, level.stage, ascent)
    val wardrobe = Wardrobe(growth, chosen)
    Page(stringResource(R.string.room_outfits), onBack, picture = { PetRoom(room, ascent = ascent, form = form) }) {
        if (wardrobe.there.isNotEmpty()) section("there") {
            ManyTiles(wardrobe.there, { it in wardrobe.worn }, { stringResource(it.title) }, { graph.growth.wear(chosen, it.id) }) { wear ->
                PetPicture(chosen, Modifier.fillMaxSize(), look = Look(level.stage, setOf(wear.id)))
            }
        }
        wardrobe.next?.let { next ->
            section("next") {
                ValueRow(stringResource(next.title), note = stringResource(R.string.room_at_level, next.level), lead = { WearPicture(next.id, Modifier.size(44.dp), there = false) })
            }
        }
    }
}
