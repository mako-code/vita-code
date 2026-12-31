package dev.mako.vita.code.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import dev.mako.vita.code.data.IssueAddress

/**
 * What other features draw inside Home's cards. The app fills it in, since features do not know each
 * other. Each draws only its content: the card, its title row and the lines between are Home's.
 */
@Immutable
class HomeSlots(
    /** What a thread asks, in full, and the way to answer it. */
    val requestAnswer: @Composable (environmentId: String, threadId: String, modifier: Modifier, onOpen: () -> Unit) -> Unit = { _, _, _, _ -> },
    /** One quiet row under the headline that the app has something to say in. Nothing is there most of the time. */
    val note: @Composable (modifier: Modifier) -> Unit = {},
    /** The last pictures of a thread, small and in one line. Takes no room when there are none. */
    val pictures: @Composable (environmentId: String, threadId: String, modifier: Modifier) -> Unit = { _, _, _ -> },
    /** These editors open over Home. No draft contents enter the navigation stack. */
    val issueDraft: @Composable (IssueAddress, close: () -> Unit) -> Unit = { _, _ -> },
    val workflowDraft: @Composable (pairing: String, draftId: String, close: () -> Unit) -> Unit = { _, _, _ -> },
)

val LocalHomeSlots = staticCompositionLocalOf { HomeSlots() }

/**
 * True for the copy of a card that rises above a menu. It says what the card says, without anything to
 * touch, and starts no work of its own.
 */
val LocalLifted = staticCompositionLocalOf { false }
