package dev.mako.vita.code

import org.junit.runners.model.FrameworkMethod
import org.robolectric.RobolectricTestRunner

/**
 * For classes that only draw pictures or films, or talk to a real server, when an environment variable asks for it.
 * Without it they are reported as ignored before Robolectric makes a sandbox and starts the app. An assumption in the
 * test comes only after both.
 */
abstract class OnRequest(type: Class<*>, private val variable: String) : RobolectricTestRunner(type) {
    override fun isIgnored(child: FrameworkMethod): Boolean = System.getenv(variable) == null || super.isIgnored(child)
}

class PicturesOnRequest(type: Class<*>) : OnRequest(type, "VITA_PICTURES")
class FilmsOnRequest(type: Class<*>) : OnRequest(type, "VITA_FILMS")
class FilmOnRequest(type: Class<*>) : OnRequest(type, "VITA_FILM")
class ServerOnRequest(type: Class<*>) : OnRequest(type, "VITA_TEST_URL")
