package dev.mako.vita.code.ui.theme

import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tukaani.xz.LZMAInputStream

/** One typeface shared by Compose and the terminal. Other font choices never open the asset. */
internal object Meslo {
    @Volatile var loaded: Typeface? = null
        private set

    @Synchronized fun load(resources: Resources): Typeface {
        loaded?.let { return it }
        val bytes = resources.assets.open("fonts/meslo_nerd.ttf.lzma").use { asset ->
            val input = asset.buffered()
            input.mark(13)
            val header = ByteArray(13)
            java.io.DataInputStream(input).readFully(header)
            input.reset()
            val length = ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong(5)
            require(length in 1..4L * 1024 * 1024)
            val font = ByteBuffer.allocateDirect(length.toInt())
            LZMAInputStream(input, 1280).use { decoded ->
                val buffer = ByteArray(16384)
                while (true) {
                    val count = decoded.read(buffer)
                    if (count == -1) break
                    font.put(buffer, 0, count)
                }
            }
            check(!font.hasRemaining())
            font.flip()
            font
        }
        val face = Font.Builder(bytes).build()
        return Typeface.CustomFallbackBuilder(FontFamily.Builder(face).build())
            .setSystemFallback("monospace").build().also { loaded = it }
    }
}

@Composable
internal fun rememberMeslo(): Typeface? {
    val resources = LocalContext.current.resources
    return produceState(Meslo.loaded, resources) {
        value = withContext(Dispatchers.IO) { Meslo.load(resources) }
    }.value
}
