package dev.mako.vita.code.composer

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Chip
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita

internal enum class TaskIdea(@StringRes val title: Int, @StringRes val text: Int) {
    Explain(R.string.composer_idea_explain, R.string.composer_idea_explain_text),
    Bug(R.string.composer_idea_bug, R.string.composer_idea_bug_text),
    Feature(R.string.composer_idea_feature, R.string.composer_idea_feature_text),
    Look(R.string.composer_idea_look, R.string.composer_idea_look_text),
}

/** Words that end with a colon wait for the rest, so the caret stands apart from them. */
internal fun ideaText(words: String): String = if (words.endsWith(':')) "$words " else words

/** A way to begin in a project nobody has worked in yet. An idea only fills the message, which is still to be read and sent. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskIdeas(onChoose: (String) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val words = LocalResources.current
    Text(stringResource(R.string.composer_ideas), Vita.type.small, color = Vita.colors.muted)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TaskIdea.entries.forEach { idea -> Chip(stringResource(idea.title)) { onChoose(ideaText(words.getString(idea.text))) } }
    }
}
