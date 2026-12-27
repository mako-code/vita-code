package dev.mako.vita.code.settings

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.kit.NameAndValue
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.LimitNotice
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.collectUsageLinks
import dev.mako.vita.protocol.limitNotices
import dev.mako.vita.protocol.providerName
import dev.mako.vita.protocol.unreadLimitAccounts

/** Behind the name of the account page: all accounts of one agent. */
internal const val PoolKey = "all:"

/** A name with a quiet line below it, and at its end what it comes to. */
@Composable
internal fun EndRow(name: String, note: String?, end: String, color: Color = Vita.colors.ink, chosen: Boolean = false, modifier: Modifier = Modifier, onClick: (() -> Unit)?) = ValueRow(
    name, note = note?.ifEmpty { null }, modifier = modifier.semantics { stateDescription = end }, chosen = chosen, onClick = onClick,
    trailing = { Text(end, Vita.type.row.copy(fontWeight = FontWeight(500), fontFeatureSettings = "tnum"), Modifier.clearAndSetSemantics { }, color = color) },
)

/** The name, reset and amount of each limit are read together in that order. All of it stands here, so there is nothing to touch. */
@Composable
private fun AccountRow(one: AccountLimits, limit: UsageLimit?, saved: String?, showUsed: Boolean, now: Long) {
    val resources = LocalResources.current
    Column(
        Modifier.cardRow(20.dp).semantics(mergeDescendants = true) { }.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        NameAndValue(
            name = { Text(one.name, Vita.type.row) },
            value = saved?.let { { Text(it, Vita.type.small, color = Vita.colors.muted) } },
        )
        for (each in one.windows) {
            // When the headline has said when it will be empty, only the reset is left to say.
            val early = if (each === limit) null else each.emptyThenBack(now, resources)
            val note = if (early == null) each.about(now, resources) else "${each.name(resources)}. $early"
            val tightest = each === one.tightest
            val color = when {
                each.tight(now) -> Vita.colors.amber
                tightest -> Vita.colors.ink
                else -> Vita.colors.muted
            }
            NameAndValue(
                name = { Text(note, Vita.type.label, color = if (tightest) Vita.colors.ink else Vita.colors.muted) },
                value = { Text(leftOf(each.left, showUsed, resources), Vita.type.value.copy(fontWeight = if (tightest) FontWeight.SemiBold else FontWeight.Normal), color = color) },
            )
        }
    }
}

/** One limit of the only account there is. */
@Composable
private fun LimitRow(name: String, note: String?, each: UsageLimit, showUsed: Boolean, now: Long) {
    val value = leftOf(each.left, showUsed, LocalResources.current)
    // Let the amount move below the name when large type needs the width.
    if (LocalDensity.current.fontScale >= 1.45f) ValueRow(name, value, note = note)
    else EndRow(name, note, value, if (each.tight(now)) Vita.colors.amber else Vita.colors.ink, onClick = null)
}

/** Every limit of every account. A single account needs no name above its limits. */
@Composable
internal fun AccountsCard(accounts: List<AccountLimits>, limit: UsageLimit?, showUsed: Boolean, now: Long) {
    val resources = LocalResources.current
    Rows(Modifier.padding(top = 18.dp)) {
        accounts.forEach { one ->
            val count = one.account.limits?.limits?.resetCredits?.availableCount ?: 0
            val saved = if (count > 0) pluralStringResource(R.plurals.settings_credits, count, count) else null
            if (accounts.size > 1) AccountRow(one, limit, saved, showUsed, now)
            else {
                for (each in one.windows) {
                    val early = if (each === limit) null else each.emptyThenBack(now, resources)
                    LimitRow(each.name(resources), early ?: each.resetsShortly(now, resources) ?: resetText(each.resetsAt(now), now, resources), each, showUsed, now)
                }
                if (saved != null) ValueRow(saved)
            }
        }
    }
}

/** The accounts with what belongs to each: its plan, where it is signed in, and saved resets. Several of one agent are also there together. */
@Composable
internal fun AccountPages(scene: LimitScene, showUsed: Boolean) {
    val open = openSettings()
    val resources = LocalResources.current
    val own = scene.limits.mapNotNull { it.account.limits }.filter { it.driver.isNotEmpty() }
    if (own.isNotEmpty()) Rows(Modifier.padding(top = 12.dp), stringResource(R.string.usage_accounts)) {
        scene.limits.filter { it.account.limits?.driver?.isNotEmpty() == true }.forEach { one ->
            val saved = one.account.limits?.limits?.resetCredits?.availableCount ?: 0
            OpenRow(one.account.name, if (saved > 0) pluralStringResource(R.plurals.settings_credits, saved, saved) else one.account.limits?.plan) { open("${SettingsPages.UsageAccount}/${one.account.key}", null, it) }
        }
        scene.pools.forEach { pool ->
            val least = pool.shown.minBy { it.remainingPercent }
            OpenRow(stringResource(R.string.usage_together, providerName(pool.driver)), leftOf(least.remainingPercent, showUsed, resources), note = least.label) { open("${SettingsPages.UsageAccount}/$PoolKey${pool.driver}", null, it) }
        }
    }
}

/** Links to providers that show their own numbers. */
@Composable
internal fun UsageLinks(sources: List<LimitSource>) {
    val pages = collectUsageLinks(sources)
    val openPage = rememberOpenPage()
    if (pages.isNotEmpty()) Rows(Modifier.padding(top = 12.dp)) {
        pages.forEach { link ->
            LinkRow(link.label, detail = listOfNotNull(link.message, link.accounts.ifEmpty { null }?.let(::listed)).joinToString("\n")) { openPage(link.url) }
        }
    }
}

/** What could not be read of the limits. */
internal fun limitProblems(sources: List<LimitSource>, machines: List<Machine>, failed: Set<String>, known: Boolean, resources: Resources): List<String> =
    limitNotices(sources).map { it.text(resources) } + unreadLimitAccounts(sources).map { resources.getString(R.string.settings_limits_unread, masked(it)) } +
        listOfNotNull(machines.filter { it.id in failed }.map { it.label }.ifEmpty { null }?.let { resources.getString(if (known) R.string.settings_limits_stale else R.string.usage_limits_failed, listed(it)) })

internal fun LimitNotice.text(resources: Resources): String = when (reason) {
    LimitNotice.Reason.Said -> "$subject: $detail"
    LimitNotice.Reason.NeedsAccess -> resources.getString(R.string.settings_limits_access, subject)
    LimitNotice.Reason.Unread -> resources.getString(R.string.settings_limits_unread, subject)
    LimitNotice.Reason.NoLimits -> resources.getString(R.string.settings_limits_silent, subject)
    LimitNotice.Reason.NoAccounts -> resources.getString(R.string.settings_limits_no_accounts, subject)
    LimitNotice.Reason.Skipped -> resources.getString(R.string.settings_limits_skipped, subject, detail)
}

