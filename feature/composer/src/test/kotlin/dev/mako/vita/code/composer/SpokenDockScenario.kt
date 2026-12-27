package dev.mako.vita.code.composer

import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** What a screen reader is given by Android itself, and not only what the app has written down for it. */
internal class SpokenDockTest : WritingTest() {
    private fun nodes(): List<AccessibilityNodeInfo> {
        fun owners(view: View): List<View> = (if (view.accessibilityNodeProvider != null) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { owners(view.getChildAt(it)) } else emptyList()
        return owners(stage.window()).flatMap { owner ->
            val from = owner.accessibilityNodeProvider
            val all = ArrayList<AccessibilityNodeInfo>()
            fun walk(id: Int) {
                val node = from.createAccessibilityNodeInfo(id) ?: return
                all += node
                val children = AccessibilityNodeInfo::class.java.getDeclaredMethod("getChildId", Int::class.java)
                for (index in 0 until node.childCount) walk((children.invoke(node, index) as Long shr 32).toInt())
            }
            walk(-1)
            all
        }
    }

    @Test
    fun `every control of the message box is a button with a name`() = with(stage) {
        val manager = RuntimeEnvironment.getApplication().getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).run { setEnabled(true); setTouchExplorationEnabled(true) }
        mac.config = json("""{"settings":{},"providers":[${StandInMac.provider("claude", "claudeAgent", "Claude", """"models":[{"slug":"opus","name":"Claude Opus 5.6","isCustom":false,"capabilities":{"optionDescriptors":[{"id":"effort","label":"Effort","type":"select","options":[{"id":"low","label":"Low"},{"id":"high","label":"High","isDefault":true}]}]}}]""")}]}""")
        mac.thread("t", """{"modelSelection":{"instanceId":"claude","model":"opus"},"providerInstanceId":"claude"}""", "{${StandInMac.Running}}")
        thread(host, "t")
        until("the chip", 8_000) { words().any { "Claude Opus 5.6" in it } }; turn(600)
        val found = nodes().map { Triple(it.contentDescription?.toString() ?: it.text?.toString(), it.className?.toString(), it.isClickable) }
        println("android sees: ${found.filter { it.first != null }}")
        for (name in listOf("Model: Claude Opus 5.6, High", "Add photos or files", "Stop")) {
            val one = found.find { it.first == name }
            assertTrue("“$name” is there for TalkBack: $found", one != null)
            assertEquals("$name is a button", "android.widget.Button" to true, one!!.second to one.third)
        }
    }
}
