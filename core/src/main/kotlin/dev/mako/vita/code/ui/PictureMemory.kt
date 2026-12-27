package dev.mako.vita.code.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.AtomicFile
import dev.mako.vita.code.data.keptBytes
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What is remembered of a picture that was once on screen: its size, and a few of its colors, row by row. */
class PictureLook(val width: Int, val height: Int, internal val colors: IntArray) {
    /** The colors as a tiny picture. Drawn large, it is the picture itself, out of focus. */
    val blur: Bitmap by lazy(LazyThreadSafetyMode.PUBLICATION) { Bitmap.createBitmap(colors, Columns, Rows, Bitmap.Config.ARGB_8888) }

    /** Whether both show nearly the same. Two pages of one app differ by more than this. */
    fun near(other: PictureLook): Boolean = colors.indices.all { at -> apart(colors[at], other.colors[at]) <= 6 }

    /** Whether its outline is hard to see on [ground], an ARGB color: along half of its edge or more both are nearly the same. */
    fun melts(ground: Int): Boolean {
        val edge = colors.indices.filter { it / Columns == 0 || it / Columns == Rows - 1 || it % Columns == 0 || it % Columns == Columns - 1 }
        return edge.count { apart(colors[it], ground) <= 34 } * 2 >= edge.size
    }

    internal companion object {
        private fun apart(one: Int, other: Int): Int = maxOf(abs((one shr 16 and 0xFF) - (other shr 16 and 0xFF)), abs((one shr 8 and 0xFF) - (other shr 8 and 0xFF)), abs((one and 0xFF) - (other and 0xFF)))

        const val Columns = 4
        const val Rows = 6

        fun of(picture: Bitmap, width: Int, height: Int): PictureLook? = runCatching {
            // Colors can't be read from a bitmap that lives on the graphics chip.
            val readable = if (picture.config == Bitmap.Config.HARDWARE) picture.copy(Bitmap.Config.ARGB_8888, false) ?: return null else picture
            // In two steps, since a single one would look at only a few points of a large picture.
            val small = Bitmap.createScaledBitmap(readable, 32, 48, true)
            val tiny = Bitmap.createScaledBitmap(small, Columns, Rows, true)
            val colors = IntArray(Columns * Rows).also { tiny.getPixels(it, 0, Columns, 0, 0, Columns, Rows) }
            PictureLook(width, height, colors)
        }.getOrNull()
    }
}

/**
 * Remembers pictures between visits, so that a conversation opens with every picture in its final place
 * and already in its colors. Losing it costs nothing but that.
 */
class PictureMemory internal constructor(private val file: File, private val scope: CoroutineScope) {
    private val looks: LinkedHashMap<Long, PictureLook> by lazy { read() }
    private var saving: Job? = null

    private fun id(key: String): Long = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(8).fold(0L) { all, byte -> all shl 8 or (byte.toLong() and 0xFF) }

    @Synchronized
    fun look(key: String): PictureLook? = looks[id(key)]

    /** Looks at [picture], away from the main thread, unless it is known already. */
    fun learn(key: String, picture: Bitmap, width: Int, height: Int) {
        if (width <= 0 || height <= 0 || look(key)?.let { it.width == width && it.height == height } == true) return
        scope.launch { PictureLook.of(picture, width, height)?.let { keep(key, it) } }
    }

    @Synchronized
    internal fun keep(key: String, look: PictureLook) {
        looks[id(key)] = look
        while (looks.size > Most) looks.remove(looks.keys.first())
        if (saving?.isActive == true) return
        saving = scope.launch {
            delay(1_500)
            write()
        }
    }

    internal fun write() {
        val bytes = ByteArrayOutputStream()
        synchronized(this) {
            saving = null
            DataOutputStream(bytes).run {
                writeInt(Version)
                writeInt(looks.size)
                looks.forEach { (id, look) -> writeLong(id); writeInt(look.width); writeInt(look.height); look.colors.forEach(::writeInt) }
            }
        }
        val target = AtomicFile(file)
        runCatching { target.startWrite().let { stream -> runCatching { stream.write(bytes.toByteArray()) }.onSuccess { target.finishWrite(stream) }.onFailure { target.failWrite(stream) } } }
    }

    private fun read(): LinkedHashMap<Long, PictureLook> {
        // The ones used last stay when there are too many.
        val all = LinkedHashMap<Long, PictureLook>(256, 0.75f, true)
        runCatching {
            DataInputStream(AtomicFile(file).keptBytes().inputStream()).run {
                if (readInt() == Version) repeat(readInt()) { all[readLong()] = PictureLook(readInt(), readInt(), IntArray(PictureLook.Columns * PictureLook.Rows) { readInt() }) }
            }
        }
        return all
    }

    companion object {
        private const val Version = 1
        private const val Most = 1_500
        @Volatile private var shared: PictureMemory? = null

        fun of(context: Context): PictureMemory = shared ?: synchronized(this) {
            shared ?: PictureMemory(File(context.applicationContext.cacheDir, "pictures"), CoroutineScope(SupervisorJob() + Dispatchers.Default)).also { shared = it }
        }
    }
}
