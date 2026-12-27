package dev.mako.vita.code.settings

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import dev.mako.vita.protocol.PairingTarget
import okhttp3.HttpUrl.Companion.toHttpUrl

/** What somebody has typed or scanned to connect a computer. */
@Stable
class PairWords {
    var typing by mutableStateOf(false)
    var address by mutableStateOf("")
    var code by mutableStateOf("")

    /** Read, and the user has yet to agree. */
    var found by mutableStateOf<PairingTarget?>(null)

    companion object {
        val Saver = listSaver<PairWords, String>({ words -> listOf(words.typing.toString(), words.address, words.code) + words.found?.let { listOf(it.httpBaseUrl.toString(), it.code) }.orEmpty() }) { kept ->
            PairWords().apply {
                typing = kept[0].toBoolean()
                address = kept[1]
                code = kept[2]
                if (kept.size == 5) found = PairingTarget(kept[3].toHttpUrl(), kept[4])
            }
        }
    }
}

/**
 * Where the words of the page in front lie for as long as it is there. A page that Android brings back is built in another
 * way than one that was opened, and would find nothing it had saved by itself. So the whole window keeps them.
 */
class PairShelf(private var back: PairWords? = null) {
    private var words: PairWords? = back

    /** What was on the page when Android ended the app, once. */
    internal fun take(): PairWords? = back.also { back = null }

    internal fun put(now: PairWords) { words = now }
    internal fun leave(old: PairWords) { if (words === old) words = null }

    companion object {
        val Saver = Saver<PairShelf, Any>({ shelf -> with(PairWords.Saver) { shelf.words?.let { save(it) } } ?: emptyList<String>() }) { kept ->
            @Suppress("UNCHECKED_CAST")
            PairShelf((kept as List<String>).takeIf { it.isNotEmpty() }?.let(PairWords.Saver::restore))
        }
    }
}

val LocalPairShelf = staticCompositionLocalOf<PairShelf?> { null }
