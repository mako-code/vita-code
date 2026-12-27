package dev.mako.vita.code.data

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.icu.util.ULocale
import android.os.Build
import android.os.LocaleList
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The language the app speaks. From Android 13 on the system keeps it, so it can be changed in Android's
 * settings too. Before that the app lays its own choice over every context it uses.
 */
object Language {
    const val System = "system"

    /** The languages there are words for, as [DevicePrefs.language] stores them. */
    val Tags = listOf("en", "de", "es", "fr", "ja", "ko", "pl", "pt-BR", "ru", "sv", "zh")

    /** What was last handed to the system. A difference means that the user chose another language there. */
    private val told = pref("languageTold", "")
    private var app: Context? = null
    private var tag = System

    /** What the app lays over its contexts by itself. Null where Android does it. */
    private var laid: LocaleList? = null

    /** The same as [locales]. Whatever is on screen reads it with its words, so it is written again in a new language. */
    private var heard by mutableStateOf(LocaleList.getEmptyLocaleList())

    /** Words for code that has no composable or activity: notifications, widgets and messages of the core. */
    val resources: Resources get() = context.resources
    val context: Context get() = heard.let { checkNotNull(app) { "Language.start has not run" } }

    private val _locales = MutableStateFlow(LocaleList.getEmptyLocaleList())

    /** Changes with the language, for what has to be written again: widgets, shortcuts and names of channels. */
    val locales: StateFlow<LocaleList> = _locales.asStateFlow()

    /** Android's own languages may have changed. */
    fun refresh() {
        app?.let { speak(it, tag) }
        heard = resources.configuration.locales
        _locales.value = heard
    }

    /** Whether neither the app nor the phone knows of any language but English. */
    val onlyEnglish: Boolean get() {
        val phone = if (Build.VERSION.SDK_INT >= 33) context.getSystemService(LocaleManager::class.java).systemLocales else Resources.getSystem().configuration.locales
        return resources.configuration.locales[0].language == "en" && (0 until phone.size()).all { phone[it].language == "en" }
    }

    /** Set where a chosen language needs the screen to be made anew, because Android does not change it by itself. */
    var onChange: () -> Unit = {}

    fun start(context: Context, prefs: Prefs) {
        app = null
        if (Build.VERSION.SDK_INT >= 33) {
            val now = tagOf(context.getSystemService(LocaleManager::class.java).applicationLocales)
            // Changed in Android's settings since the app last spoke to it.
            if (prefs[told].isNotEmpty() && now != prefs[told]) {
                prefs[DevicePrefs.language] = now
                prefs[told] = now
            }
        }
        choose(context, prefs, prefs[DevicePrefs.language])
        refresh()
    }

    fun choose(context: Context, prefs: Prefs, tag: String) {
        if (Build.VERSION.SDK_INT >= 33) {
            val manager = context.getSystemService(LocaleManager::class.java)
            if (tagOf(manager.applicationLocales) != tag) manager.applicationLocales = localesOf(tag)
            prefs[told] = tag
        }
        if (speak(context, tag)) refresh()
    }

    /** True when every context has to be made anew for it. */
    private fun speak(context: Context, tag: String): Boolean {
        val next = own(context, tag)
        val changed = app != null && next != laid
        this.tag = tag
        laid = next
        if (app == null || changed) app = wrap(context.applicationContext, tag)
        // Android puts its own languages back with every change of its configuration.
        next?.let(LocaleList::setDefault)
        if (changed) onChange()
        return changed
    }

    /** A context that speaks [tag]. */
    fun wrap(base: Context, tag: String): Context {
        val locales = own(base, tag) ?: return base
        LocaleList.setDefault(locales)
        // Only the language is laid over it. Its size and light still follow the phone.
        return base.createConfigurationContext(Configuration().apply { setLocales(locales) })
    }

    /**
     * Before Android 13 the app has to do it all. Since then only where the phone speaks a language there are no
     * words for: the words are English then, and dates and numbers have to be as well.
     */
    private fun own(context: Context, tag: String): LocaleList? {
        if (Build.VERSION.SDK_INT < 33) return if (tag == System) spoken(Resources.getSystem().configuration.locales) else localesOf(tag)
        if (tag != System) return null
        val phone = context.getSystemService(LocaleManager::class.java).systemLocales
        return spoken(phone).takeIf { it != phone }
    }

    /** The phone's languages, or English as it is written in the phone's country when there are words for none of them. */
    internal fun spoken(phone: LocaleList): LocaleList {
        val known = (0 until phone.size()).any { hasWords(phone[it]) }
        return if (known || phone.isEmpty) phone else LocaleList(Locale("en", phone[0].country))
    }

    private fun hasWords(locale: Locale): Boolean =
        if (locale.language == "zh") ULocale.addLikelySubtags(ULocale.forLocale(locale)).script == "Hans" else Tags.any { it.substringBefore('-') == locale.language }

    /**
     * Chinese is asked for by its script. A phone set to Traditional Chinese then finds no match and gets
     * English, which is better than the wrong script.
     */
    internal fun localesOf(tag: String): LocaleList = when (tag) {
        System -> LocaleList.getEmptyLocaleList()
        "zh" -> LocaleList(Locale.forLanguageTag("zh-Hans"))
        else -> LocaleList.forLanguageTags(tag)
    }

    fun tagOf(locales: LocaleList): String {
        val first = if (locales.isEmpty) return System else locales[0]
        return Tags.find { it == first.toLanguageTag() } ?: Tags.find { it.substringBefore('-') == first.language } ?: "en"
    }
}
