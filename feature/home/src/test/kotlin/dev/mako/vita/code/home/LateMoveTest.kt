package dev.mako.vita.code.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.HomePart
import dev.mako.vita.protocol.Move
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A menu stays as it was when it opened, while the agents go on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class LateMoveTest {
    @Test
    fun `a step up or down that is no longer there moves nobody`() = Shop().use { shop ->
        listOf("one", "two", "three").forEach { shop.works(it, "Errand $it") }
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            val said = ArrayList<String>()
            val navigator = object : Navigator {
                override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
                override fun back() = Unit
                override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
                override fun toast(message: String, action: String?, onAction: () -> Unit) { said += message }
            }
            val store = HomeStore.of(stage.graph)
            val actions = HomeActions(store, HomeUi(), navigator, HomeFrame(), stage.root, CoroutineScope(Dispatchers.Main))
            val gone = "${shop.mac.id}:two"
            stage.until("all who work") { listOf("one", "two", "three").all { "${shop.mac.id}:$it" in store.atWork() } }
            stage.watch(500)

            shop.rests("two", "Errand two", Instant.now())
            stage.until("one has ended") { gone !in store.atWork() }
            val before = store.atWork()
            actions.move(gone, HomePart.Now, Move.Up)
            actions.move(gone, HomePart.Now, Move.Down)
            actions.move(before.first(), HomePart.Now, Move.Up)
            actions.move(before.last(), HomePart.Now, Move.Down)
            assertEquals(before, store.atWork())
            assertEquals("each time it says so", 4, said.size)

            actions.move(before.last(), HomePart.Now, Move.Up)
            assertEquals(before.dropLast(2) + before.takeLast(2).reversed(), store.atWork())
        }
    }
}
