package dev.mako.vita.code.links

import dev.mako.vita.code.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal fun Graph.launch(block: suspend () -> Unit) {
    scope.launch(Dispatchers.Main) { block() }
}

@Composable
internal fun MissingRepository(name: String, notice: String?, onWithout: () -> Unit, onAdd: () -> Unit, onCancel: () -> Unit) = SheetBody(stringResource(R.string.app_missing_title, name), scrolls = true) {
    Text(stringResource(R.string.app_missing_about), Vita.type.body, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp), color = Vita.colors.muted)
    // Adding the repository leads to a draft that can't say this itself.
    if (notice != null) Text(notice, Vita.type.small, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 20.dp), color = Vita.colors.muted)
    Button(stringResource(R.string.app_missing_add), Modifier.fillMaxWidth(), onClick = onAdd)
    Button(stringResource(R.string.app_missing_without), Modifier.fillMaxWidth().padding(top = 8.dp), tone = Tone.Quiet, onClick = onWithout)
    Button(stringResource(R.string.app_cancel), Modifier.fillMaxWidth().padding(top = 8.dp), tone = Tone.Quiet, onClick = onCancel)
}
