package dev.mako.vita.code.settings

import android.app.Application
import dev.mako.vita.code.data.Language
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LanguagesTest {
    @Test
    fun `every language the app speaks can be chosen`() = assertEquals(Language.Tags.toSet(), Languages.map { it.first }.toSet())
}
