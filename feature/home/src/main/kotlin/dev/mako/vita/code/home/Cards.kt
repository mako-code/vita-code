package dev.mako.vita.code.home

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.ListCards
import dev.mako.vita.code.ui.cardPart
import dev.mako.vita.code.ui.listCard

/** Where words on the ground begin, and where those in a card do. */
internal val Margin = 24.dp
internal val CardText = 32.dp
internal val CardRound = 26.dp

/** The picture in front of a name, and where the names beside it stand. */
internal val MarkSize = 36.dp
internal val TextInset = MarkSize + 12.dp

/** The ground of a row in a card. Lines between rows start where their names do. */
@Composable
internal fun Modifier.onCard(place: CardPlace?, tiled: Boolean = true): Modifier = listCard(place, if (tiled) CardText + TextInset else CardText, CardRound, CardText)

/** The same for a row of one of the [cards] of a list whose rows move. */
@Composable
internal fun Modifier.onCard(cards: ListCards, key: String, place: CardPlace?, tiled: Boolean = true, clear: Boolean = false): Modifier =
    if (place == null) this else cardPart(cards, key, if (tiled) CardText + TextInset else CardText, CardText, clear = clear)

/** The part of a card one row covers, as `listCard` draws it. */
internal data class CardShape(val place: CardPlace) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val round = CornerRadius(CardRound.toPx())
        val top = if (place.first) round else CornerRadius.Zero
        val bottom = if (place.last) round else CornerRadius.Zero
        Outline.Rounded(RoundRect(12.dp.toPx(), 0f, size.width - 12.dp.toPx(), size.height, top, top, bottom, bottom))
    }
}

/** Keeps what moves or lights up in a row inside its card. */
internal fun Modifier.inCard(place: CardPlace?): Modifier = if (place == null) this else clip(CardShape(place))

/** A little more room where a card begins and ends, because its corners are round. */
internal fun Modifier.cardEnds(place: CardPlace?): Modifier =
    if (place == null) this else padding(top = if (place.first) 4.dp else 0.dp, bottom = if (place.last) 4.dp else 0.dp)

internal val HomeItem.inCard: Boolean get() = when (this) {
    is HomeItem.Label, is HomeItem.Shelf, HomeItem.Search, HomeItem.Gap, HomeItem.Room, HomeItem.Empty, HomeItem.Next -> false
    else -> true
}

internal fun place(index: Int, count: Int) = CardPlace(first = index == 0, last = index == count - 1)
