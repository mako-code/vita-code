package dev.mako.vita.code.thread

import android.graphics.Bitmap
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.MediaSize
import java.lang.reflect.Proxy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.android.controller.ActivityController

/** A player without sound that knows whether it would be heard. */
internal class Heard(host: ThreadHost) {
    var sounds = false
    private val player = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ExoPlayer::class.java)) { self, method, given ->
        when (method.name) {
            "setPlayWhenReady" -> { sounds = given[0] as Boolean; null }
            "play" -> { sounds = true; null }
            "pause", "stop", "release" -> { sounds = false; null }
            "isPlaying" -> sounds
            "getPlaybackState" -> Player.STATE_READY
            "hashCode" -> 1
            "equals" -> given[0] === self
            "toString" -> "heard"
            else -> when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 1_000L
                Float::class.javaPrimitiveType -> 0f
                else -> null
            }
        }
    }

    init { Playback::class.java.getDeclaredField("made").apply { isAccessible = true }.set(host.mediaParts.playback, player) }
}

/** A film from the wall of pictures is heard only while it is seen. */
class WallFilmTest : GalleryScene() {
    @Suppress("UNCHECKED_CAST")
    private fun hosts() = (HostParts::class.java.getDeclaredField("open").apply { isAccessible = true }.get(null) as Map<ThreadHost, HostParts>).keys

    @Test
    fun `a film falls silent when it is closed or the app is left, and goes on when it is asked to`() = with(stage()) {
        val script = Script().apply { turn("Show me"); say("Here it runs.\n\n![The list runs](/tmp/run.mp4)"); done() }
        show(shells(), script.state()); photographed(script)
        // Nothing here reads a film, so its first picture is known already.
        val film = PictureShelf.of(graph).known.value!!.values.single().pictures.single().target(host.environmentId)
        Posters.kept.put(assetKey(film.asset!!, graph.assets.cached(film.asset)), Poster(Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888), MediaSize(1600, 900), 4_000))
        over = { PicturesScreen(Route.Pictures(host.environmentId, "t", "")) }
        until { all -> all.any { "run.mp4" in it && "The list runs" in it } }; turn(1_000)
        tap(words().last { "run.mp4" in it && "The list runs" in it })
        val player = Heard(hosts().single { it !== host })
        tap("Play")
        assertTrue("it plays: ${words()}", player.sounds)
        goBack()
        assertFalse("nothing on screen could stop it now", player.sounds)
        tap("Play")
        assertTrue("one touch lets it go on: ${words()}", player.sounds)
        val app = ThreadStage::class.java.getDeclaredField("controller").apply { isAccessible = true }.get(this) as ActivityController<*>
        app.pause(); turn(200)
        assertFalse("nobody is there", player.sounds)
        app.resume()
        Unit
    }
}

/** One from the viewer over a chat, which covers the place where the chat itself shows it. */
class ChatFilmTest : GalleryScene() {
    @Test
    fun `a film that plays in the chat goes on in the viewer over it, and falls silent there when it is closed`() = with(stage()) {
        val script = Script().apply { turn("Show me"); say("Here it runs.\n\n![The list runs](/tmp/run.mp4)"); done() }
        show(shells(), script.state()); photographed(script)
        val key = ThreadKey(host.environmentId, "t")
        val picture = PictureShelf.of(graph).known.value!!.getValue(key).pictures.single()
        val film = picture.target(host.environmentId)
        Posters.kept.put(assetKey(film.asset!!, graph.assets.cached(film.asset)), Poster(Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888), MediaSize(1600, 900), 4_000))
        val player = Heard(host)
        host.mediaParts.playback.toggle(Clip(film.key, film, video = true)); turn(300)
        assertTrue("it plays in the chat", player.sounds)
        host.openGallery(listOf(GalleryImage(film).also { it.note = PictureNote(host, "", PictureCopy(graph, key, picture), null) { } }), 0, null)
        until { "Play" in it }; turn(1_000)
        tap("Play")
        assertTrue("it goes on: ${words()}", player.sounds)
        goBack()
        assertFalse("the viewer hides what could stop it", player.sounds)
        tap("Play")
        assertTrue("and goes on once more: ${words()}", player.sounds)
    }
}
