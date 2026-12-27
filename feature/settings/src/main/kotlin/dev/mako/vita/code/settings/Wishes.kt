package dev.mako.vita.code.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.play.grow.growthInk
import dev.mako.vita.code.ui.play.grow.title
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.Wishes
import dev.mako.vita.protocol.play.wish
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.delay

@Composable
internal fun day(): Long {
    var day by remember { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    WhileSeen {
        while (true) {
            val now = ZonedDateTime.now()
            day = now.toLocalDate().toEpochDay()
            delay(Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(now.zone)).toMillis().coerceAtLeast(1))
        }
    }
    return day
}

internal fun LazyListScope.today(growth: Growth) {
    item("today", contentType = "today") {
        val today = day()
        Section(stringResource(R.string.room_wishes)) {
            for (wish in Wishes.of(today, growth)) {
                val state = growth.wish(wish, today)
                val done = stringResource(R.string.room_done)
                ValueRow(
                    stringResource(wish.title), if (state.granted || wish.times == 1) null else fraction(state.have, wish.times),
                    trailing = if (state.granted) ({ Icon(Icons.Check, Modifier.semantics { contentDescription = done }, color = growthInk) }) else null,
                )
            }
        }
    }
}
