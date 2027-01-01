package dev.mako.vita.code.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.EnvironmentConnection
import kotlinx.serialization.json.JsonObject

/** The preview stays available if the pairing, access or project disappears while it's open. */
@Composable
fun ReviewSourceButton(machine: EnvironmentConnection?, project: String?, record: JsonObject?, close: () -> Unit, modifier: Modifier = Modifier) {
    if (machine == null || record == null) return
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val target = graph.reviewSources.find(machine, project, record) ?: return
    val unavailable = stringResource(R.string.review_source_unavailable)
    Button(stringResource(R.string.review_show_original), modifier.fillMaxWidth()) {
        if (target == graph.reviewSources.find(machine, project, record)) {
            close()
            navigator.open(target)
        } else navigator.toast(unavailable)
    }
}
