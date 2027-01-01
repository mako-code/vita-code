package dev.mako.vita.code.live

import androidx.compose.runtime.Composable
import dev.mako.vita.code.ui.Route

@Composable
fun TerminalScreen(route: Route.Terminal) = dev.mako.vita.code.live.terminal.TerminalScreen(route)

@Composable
fun BrowserScreen(route: Route.Browser) = dev.mako.vita.code.live.browser.BrowserScreen(route)

@Composable
fun LocalPreviewScreen(route: Route.LocalPreview, chat: (@Composable (Route.Thread) -> Unit)? = null) = dev.mako.vita.code.live.browser.LocalPreviewScreen(route, chat)

@Composable
fun DeviceScreen(route: Route.Device) = dev.mako.vita.code.live.device.DeviceScreen(route)
