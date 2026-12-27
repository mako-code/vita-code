package dev.mako.vita.code.data

import dev.mako.vita.code.ui.ago
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import java.io.File
import android.app.Application
import android.os.LocaleList
import dev.mako.vita.protocol.ConnectWords
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Says every sentence of [type] with sample values, by name. */
internal fun sentences(type: Class<*>, words: Any): Map<String, String> =
    type.methods.filter { it.returnType == String::class.java && !Modifier.isStatic(it.modifiers) }.associate { method: Method ->
        val samples = method.parameterTypes.mapIndexed<Class<*>, Any> { index, kind ->
            when (kind) {
                Int::class.javaPrimitiveType -> 1200 + index
                Long::class.javaPrimitiveType -> 1200L + index
                Boolean::class.javaPrimitiveType -> true
                else -> "value$index"
            }
        }
        method.name to method.invoke(words, *samples.toTypedArray()) as String
    }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ConnectWordsTest {
    @Test
    fun `the resources say in English what the defaults say`() {
        val resources = RuntimeEnvironment.getApplication().resources
        val defaults = sentences(ConnectWords::class.java, object : ConnectWords {})
        assertTrue(defaults.size > 50)
        assertEquals(defaults.toSortedMap(), sentences(ConnectWords::class.java, ConnectWordsResources { resources }).toSortedMap())
    }

    @Test
    fun `a problem kept through a change of language says itself anew`() {
        val before = ConnectWords.current
        val problem = LinkProblem({ closed() }, LinkPart.Phone, LinkTrouble.Other)
        try {
            ConnectWords.current = object : ConnectWords { override fun closed() = "Zu" }
            assertEquals("Zu", problem.message)
            assertEquals("Zu", LinkException(problem).message)
        } finally {
            ConnectWords.current = before
        }
        assertEquals(before.closed(), problem.message)
    }

    @Test @Config(sdk = [32], application = Application::class)
    fun `before Android 13 the app lays its language over the system's`() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = Prefs(File(app.filesDir, "language.json"), CoroutineScope(Dispatchers.Default))
        var remade = 0
        Language.start(app, prefs)
        Language.onChange = { remade++ }
        Language.choose(app, prefs, "de")
        assertEquals("12 Min.", ago(0, 12 * 60_000))
        assertEquals("de", Language.locales.value[0].language)
        Language.choose(app, prefs, "en")
        assertEquals("12m", ago(0, 12 * 60_000))
        assertEquals("the screen is made anew each time", 2, remade)
        Language.onChange = {}
    }

    @Test
    fun `a phone in a language without words gets English words and English dates`() {
        fun of(tags: String) = Language.spoken(LocaleList.forLanguageTags(tags)).toLanguageTags()
        for (known in listOf("de-AT", "ja-JP", "pt-PT", "zh-CN", "zh-SG", "nl-NL,de-DE", "en-GB")) assertEquals("Android finds the words by itself", known, of(known))
        assertEquals("en-NL", of("nl-NL"))
        assertEquals("en-TW", of("zh-TW"))
        assertEquals("en-IT", of("it-IT,nl-NL"))
    }

    @Test
    fun `a new phone speaks its own language, and one that was chosen stays`() {
        val app = RuntimeEnvironment.getApplication()
        val file = File(app.filesDir, "first.json").apply { delete() }
        val prefs = Prefs(file, CoroutineScope(Dispatchers.Default))
        assertEquals(Language.System, prefs[DevicePrefs.language])
        File(app.filesDir, "picked.json").let { picked ->
            picked.writeText("""{"language":"en"}""")
            assertEquals("en", Prefs(picked, CoroutineScope(Dispatchers.Default))[DevicePrefs.language])
        }
    }

    @Test
    fun `tags and system locales match both ways`() {
        for (tag in Language.Tags + Language.System) assertEquals(tag, Language.tagOf(Language.localesOf(tag)))
        assertEquals("pt-BR", Language.tagOf(LocaleList.forLanguageTags("pt-PT")))
        assertEquals("Hans", Language.localesOf("zh")[0].script)
    }
}
