package dev.mako.vita.code.review.code

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Navigator

/**
 * What is being written about a line. It belongs to the page and not to the field, which comes and goes with the
 * code around it. The next line that is touched takes it over, also after the app was ended.
 */
@Stable
class Written(private val find: () -> Draft) {
    private val draft get() = find()

    var text: String
        get() = draft.string
        set(next) = draft.setText(next)
    var pictures: List<DraftFile>
        get() = draft.files
        set(next) {
            draft.files.filter { it !in next }.forEach { draft.detach(it.id) }
            draft.adopt(next)
        }

    fun clear() = draft.clear()

    /** Puts it away unsent. [again] brings its field back, for somebody who did not mean to. */
    fun drop(navigator: Navigator, again: () -> Unit) {
        val words = text
        val with = pictures
        clear()
        if (words.isBlank() && with.isEmpty()) return
        navigator.toast(say(R.string.review_draft_deleted), say(R.string.review_undo)) {
            again()
            text = words
            pictures = with
        }
    }
}

/** Where the words about lines of [what] are kept. */
internal fun lineDraft(environmentId: String, what: String) = "line:$environmentId/$what"

@Composable
fun rememberWritten(environmentId: String, what: String): Written {
    val drafts = LocalGraph.current.drafts
    return remember(environmentId, what) { drafts.open(lineDraft(environmentId, what)).let { draft -> Written { draft } } }
}
