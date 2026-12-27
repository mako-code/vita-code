package dev.mako.vita.code.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.live.browser.Asked
import dev.mako.vita.code.live.browser.BrowserBar
import dev.mako.vita.code.live.browser.PageDialog
import dev.mako.vita.code.live.browser.TabActions
import dev.mako.vita.code.live.browser.tabMenu
import dev.mako.vita.code.live.device.DeviceTitle
import dev.mako.vita.code.live.device.Frame
import dev.mako.vita.code.live.terminal.Head
import dev.mako.vita.code.live.terminal.KeyBar
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.HostPlatform
import dev.mako.vita.protocol.PreviewControl
import dev.mako.vita.protocol.PreviewNav
import dev.mako.vita.protocol.PreviewTab
import dev.mako.vita.protocol.TerminalModifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The bar as terminal, browser and device have it, to look at when VITA_PICTURES names a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BarPictures {
    @Before fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    private object Nowhere : Navigator {
        override fun open(route: dev.mako.vita.code.ui.Route, origin: androidx.compose.ui.geometry.Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    /** Never asked anything in these pictures. */
    private val nobody: EnvironmentConnection by lazy {
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as sun.misc.Unsafe
        unsafe.allocateInstance(EnvironmentConnection::class.java) as EnvironmentConnection
    }

    @Composable
    private fun Shell(held: TerminalModifier?, typing: Boolean) {
        Head("Terminal 1", "Ready · Shop", rememberOrigin(), {}) {}
        Text("sam@studio shop % git status\nOn branch checkout-v2\nnothing to commit, working tree clean\nsam@studio shop %", Vita.type.code, Modifier.padding(start = 12.dp, top = 56.dp))
        PageDock { KeyBar(HostPlatform.Mac, held, typing, {}, {}, {}, {}, {}, {}) }
    }

    @Test fun terminal() {
        BarScene { Shell(TerminalModifier.Ctrl, true) }.run { shot("l-terminal"); end() }
        BarScene(dark = false, font = 2f) { Shell(null, false) }.run { shot("l-terminal-large"); end() }
    }

    @Composable
    private fun Web(open: Boolean, dialog: PreviewControl.Dialog?, origin: Origin) {
        Box(Modifier.fillMaxSize().background(Vita.colors.raised), contentAlignment = Alignment.Center) { Text("example.com", Vita.type.headline) }
        PageDock {
            Column(Modifier.menuOrigin(origin)) {
                Asked(dialog) { PageDialog(it, true) { _, _, _ -> } }
                BrowserBar("https://shop.example.com/checkout", open, {}, true, true, {}, {}, {}, {}) {
                    IconButton(LiveIcons.Tabs, "Tabs") {}
                    IconButton(Icons.More, "More") {}
                }
            }
        }
    }

    private fun browser(name: String, dark: Boolean = true, font: Float = 1f, rtl: Boolean = false) {
        var open by mutableStateOf(true)
        var dialog by mutableStateOf<PreviewControl.Dialog?>(null)
        lateinit var origin: Origin
        lateinit var menu: Menu
        val scene = BarScene(dark, font, rtl) {
            origin = rememberOrigin(30.dp, 0.dp)
            menu = tabMenu(
                TabActions(nobody, Nowhere, LocalContext.current.resources, CoroutineScope(Dispatchers.Default), "t", "1"),
                PreviewTab("t", "1", PreviewNav(_tag = "Success", url = "https://shop.example.com/checkout", title = "Checkout")), live = true, canOperate = true, onPaste = {}, onRelease = {},
            )
            Web(open, dialog, origin)
        }
        scene.shot("l-$name")
        open = false
        scene.turn(6)
        scene.shot("l-$name-half")
        scene.turn(40)
        scene.shot("l-$name-reading")
        open = true
        dialog = PreviewControl.Dialog("confirm", "Delete the last order?", "", "d")
        scene.turn(60)
        scene.shot("l-$name-asked")
        dialog = null
        scene.turn(60)
        scene.menus.open(menu, origin)
        scene.turn(60)
        scene.shot("l-$name-menu")
        scene.end()
    }

    @Test fun browser() = browser("browser")
    @Test fun browserLarge() = browser("browser-large", dark = false, font = 2f)

    @Composable
    private fun Phone(ios: Boolean) {
        Frame(null, Modifier, inset = { density -> with(density) { 12.dp.roundToPx() to 150.dp.roundToPx() } }) { Box(Modifier.fillMaxSize().background(Vita.colors.lifted)) }
        PageDock {
            Column {
                DeviceTitle(if (ios) "iPhone 17" else "Pixel 9", if (ios) "iOS 26.2" else "Android 16", {}) {}
                val res = LocalContext.current
                BarKeys(
                    listOfNotNull(
                        if (ios) null else BarKey(Icons.Back, res.getString(R.string.live_back)) {}, BarKey(LiveIcons.Home, res.getString(R.string.live_device_home)) {}, BarKey(LiveIcons.Switcher, res.getString(R.string.live_device_apps_word)) {},
                        if (ios) BarKey(LiveIcons.Rotate, res.getString(R.string.live_device_rotate_word)) {} else null, BarKey(LiveIcons.Keyboard, res.getString(R.string.live_device_keyboard)) {},
                    ),
                    Modifier.fillMaxWidth().padding(bottom = 4.dp),
                )
            }
        }
    }

    @Test fun device() {
        BarScene { Phone(false) }.run { shot("l-device"); end() }
        BarScene(dark = false, font = 2f) { Phone(true) }.run { shot("l-device-large"); end() }
    }

    @Test @Config(sdk = [35], qualifiers = "de-w360dp-h800dp-420dpi")
    fun german() {
        BarScene { Phone(true) }.run { shot("l-device-de"); end() }
        browser("browser-de")
    }

    @Test @Config(sdk = [35], qualifiers = "w1000dp-h700dp-land-mdpi")
    fun wide() {
        BarScene { Shell(null, false) }.run { shot("l-terminal-wide"); end() }
        BarScene { Phone(false) }.run { shot("l-device-wide"); end() }
    }
}
