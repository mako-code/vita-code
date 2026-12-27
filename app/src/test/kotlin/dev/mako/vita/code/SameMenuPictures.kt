package dev.mako.vita.code

import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The menu of a busy thread on Home and in its chat, to look at when VITA_PICTURES names a folder. */
private fun menus(name: String, light: Boolean = false, font: Float = 1f) {
    assumeTrue(System.getenv("VITA_PICTURES") != null)
    RuntimeEnvironment.setFontScale(font)
    try {
        StandInMac("""{"threadSettlement":true,"threadSnooze":true,"threadWorkspaceMoves":true,"threadTitleRegeneration":true,"threadAutoSettleOptOut":true,"peerLinks":true}""").use { mac ->
            mac.config = json("""{"settings":{"threadGroupsEnabled":true,"guestSharingEnabled":true},"providers":[${StandInMac.provider("codex", "codex", "Codex")}]}""")
            mac.answers["threadHandoff.options"] = { json("""{"options":[{"environmentId":"studio","label":"Studio","projectId":"p"},{"environmentId":"mini","label":"Mini","projectId":null,"reason":"Update it first."}]}""") }
            Talk(mac, "t").apply { turn("Question 1", "Answer 1."); starts(); said("Make it smooth"); answers("I look for the cause."); ran("rg stutter", "running"); tell() }
            with(Phone()) {
                fun word(id: Int) = Language.resources.getString(id)
                val host = join(mac); graph.prefs[AppearancePrefs.mode] = if (light) ThemeMode.Light else ThemeMode.Dark
                until("Home") { sees("Smooth chats list") }; turn(900)
                hold("Smooth chats list"); turn(700); shot("$name-list")
                tap(word(R.string.core_menu_more)); turn(500); shot("$name-list-more"); back(); back(); turn(400)
                follow("vitacode://threads/${host.id}/t"); until("the conversation", 12_000) { sees("I look for the cause.") }; turn(1_200)
                tap("Smooth chats list"); turn(700); shot("$name-chat")
                tap(word(R.string.core_menu_organize)); turn(500); shot("$name-organize"); back()
                tap(word(R.string.core_menu_share)); turn(500); shot("$name-share"); back()
                tap(word(R.string.core_menu_delete)); turn(500); shot("$name-delete")
                end()
            }
        }
    } finally {
        RuntimeEnvironment.setFontScale(1f)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SameMenuDarkPictures {
    @Test fun dark() = menus("busy")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SameMenuLightPictures {
    @Test fun light() = menus("busy-light", light = true)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SameMenuLargePictures {
    @Test fun large() = menus("busy-large", font = 2f)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-w320dp-h640dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SameMenuGermanPictures {
    @Test fun small() = menus("busy-de320")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SameMenuGermanWidePictures {
    @Test fun german() = menus("busy-de")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ja-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SameMenuJapanesePictures {
    @Test fun japanese() = menus("busy-ja")
}
