package dev.mako.vita.code.settings

import android.content.res.Resources
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin

/** A computer the numbers on the page do without, or whose numbers are older than the others. */
internal data class Unheard(val machine: Machine, val why: Why) {
    enum class Why { Away, SwitchedOff, Unread }
}

/** One that is still connecting has not failed yet, so it is not among them. */
internal fun unheard(machines: List<Machine>, unread: Set<String>): List<Unheard> = machines.mapNotNull { machine ->
    when {
        machine.pending -> null
        machine.link == Link.Off -> Unheard(machine, Unheard.Why.SwitchedOff)
        !machine.ready -> Unheard(machine, Unheard.Why.Away)
        machine.id in unread -> Unheard(machine, Unheard.Why.Unread)
        else -> null
    }
}

/** Says how many computers the sentence about all accounts rests on, and claims nothing about the rest. */
internal fun UsageHead.coveredBy(answered: Int, of: Int, resources: Resources): UsageHead {
    if (answered >= of) return this
    val room = title == resources.getString(R.string.usage_room_all)
    val counted = resources.getQuantityString(R.plurals.setup_usage_answered, of, answered, of)
    return UsageHead(if (room) resources.getString(R.string.setup_usage_room_partial) else title, listOf(counted, line).filter(String::isNotEmpty).joinToString(". "))
}

/** Each computer that is missing, with a new try for that one alone. */
@Composable
internal fun MissingComputers(missing: List<Unheard>, retrying: Set<String>, retry: (Machine) -> Unit) {
    if (missing.isEmpty()) return
    val resources = LocalResources.current
    Rows(Modifier.padding(top = 12.dp), stringResource(R.string.setup_usage_missing)) {
        missing.forEach { (machine, why) ->
            val busy = machine.id in retrying
            val reason = when (why) {
                Unheard.Why.Unread -> stringResource(R.string.setup_usage_unread)
                Unheard.Why.Away, Unheard.Why.SwitchedOff -> machine.statusText(resources)
            }
            // One that was switched off here comes back on its own page, not by another try.
            val act = if (why == Unheard.Why.SwitchedOff) null else stringResource(if (busy) R.string.settings_checking else R.string.settings_pair_retry)
            ValueRow(machine.label, act, enabled = !busy, note = reason, onClick = if (act == null) null else ({ retry(machine) }))
        }
    }
}

/** What is counted, as a word whose menu has the other one. */
@Composable
internal fun UsageUnit(measure: UsageMeasure, onPick: (UsageMeasure) -> Unit) {
    val menus = LocalMenus.current
    val origin = rememberOrigin(14.dp, 0.dp)
    val head = stringResource(R.string.usage_count_by)
    val words = listOf(UsageMeasure.Tokens to stringResource(R.string.usage_by_tokens), UsageMeasure.Worth to stringResource(R.string.usage_by_worth))
    UsageWord(words.first { it.first == measure }.second, head, Modifier.menuOrigin(origin)) {
        menus.open(Menu(MenuHead(head), groups = listOf(words.map { (one, word) -> Act(word, chosen = one == measure) { onPick(one) } })), origin)
    }
}
