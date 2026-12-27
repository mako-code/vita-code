package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.idleCompactionMode
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProviderActivityTest {
    @Test fun `a status change keeps the chosen power profile and even unknown overrides`() {
        val settings = json("""{"backgroundActivity":{"schemaVersion":1,"profile":"custom","baseProfile":"battery-saver",
            "overrides":{"automaticGitFetchInterval":120000,"future":"kept","pauseWhenHostLocked":false}}}""")
        val activity = ProviderActivitySettings(settings)
        assertEquals(900000L, activity.interval)
        assertEquals(true, activity.pauseOnBattery)
        val changed = activity.intervalPatch(60000)
        assertEquals(json("""{"backgroundActivity":{"schemaVersion":1,"profile":"custom","baseProfile":"battery-saver",
            "overrides":{"automaticGitFetchInterval":120000,"future":"kept","pauseWhenHostLocked":false,"providerHealthRefreshInterval":60000}}}"""), changed)
    }

    @Test fun `profile migration preserves custom fetch times including zero`() {
        val settings = json("""{"backgroundActivity":{"schemaVersion":1,"profile":"balanced","overrides":{}},
            "backgroundActivityProfile":"performance","providerHealthRefreshInterval":80000,"automaticGitFetchInterval":0}""")
        val activity = ProviderActivitySettings(settings)
        assertEquals(80000L, activity.interval)
        val migrated = activity.pausePatch(true)!!["backgroundActivity"].obj()!!
        assertEquals(JsonPrimitive("performance"), migrated["baseProfile"])
        assertEquals(json("""{"providerHealthRefreshInterval":80000,"automaticGitFetchInterval":0,"pauseWhenOnBattery":true}"""), migrated["overrides"])
        assertEquals(false, activity.pauseOnBattery)
    }

    @Test fun `new profiles and new schema versions are left alone and old PCs receive just their supported field`() {
        for (contents in listOf("""{"profile":"future"}""", """{"profile":"balanced","schemaVersion":2}""")) {
            val unknown = ProviderActivitySettings(json("""{"backgroundActivity":$contents}"""))
            assertNull(unknown.intervalPatch(60000))
            assertNull(unknown.pausePatch(true))
        }
        val old = ProviderActivitySettings(json("""{"providerHealthRefreshInterval":90000}"""))
        assertNull(old.pauseOnBattery)
        assertEquals(json("""{"providerHealthRefreshInterval":0}"""), old.intervalPatch(0))
    }

    @Test fun `idle compaction uses the field and value type already on each computer`() {
        val old = ProviderActivitySettings(json("""{"compactIdleThreads":false}"""))
        assertNull(old.compactPatch("off"))
        assertEquals("onReturn", old.compaction)
        assertEquals(json("""{"compactIdleThreads":true}"""), old.compactPatch("beforeCacheExpires"))
        val middle = ProviderActivitySettings(json("""{"compactIdleThreads":"onReturn"}"""))
        assertEquals(json("""{"compactIdleThreads":"off"}"""), middle.compactPatch("off"))
        val modern = json("""{"compactIdleThreads":true,"idleCompaction":"off"}""")
        assertEquals("off", modern.idleCompactionMode())
        assertEquals(json("""{"idleCompaction":"onReturn"}"""), ProviderActivitySettings(modern).compactPatch("onReturn"))
    }
}
