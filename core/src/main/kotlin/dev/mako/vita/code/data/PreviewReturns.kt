package dev.mako.vita.code.data

import java.lang.ref.WeakReference
import java.util.UUID

/** Short-lived links to local pages the user opened. No URLs in intents or on disk. */
class PreviewReturns {
    class Page(val host: WeakReference<EnvironmentConnection>, val thread: String, val url: String, val token: String) {
        private val pairing = host.get()?.saved?.pairing
        fun valid(): Boolean = pairing != null && host.get()?.saved?.pairing == pairing
    }
    private val pages = ArrayDeque<Page>()

    @Synchronized fun remember(host: EnvironmentConnection, thread: String, url: String) {
        pages.removeAll { !it.valid() }
        if (pages.firstOrNull { it.host.get() === host && it.thread == thread }?.url == url) return
        pages.removeAll { it.host.get() === host && it.thread == thread }
        pages.addFirst(Page(WeakReference(host), thread, url, UUID.randomUUID().toString()))
        while (pages.size > 12) pages.removeLast()
    }

    @Synchronized fun token(host: EnvironmentConnection, thread: String): String? =
        pages.find { it.host.get() === host && it.thread == thread && it.valid() }?.token

    @Synchronized fun resolve(token: String): Page? = pages.find { it.token == token && it.valid() }
}
