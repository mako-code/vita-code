package dev.mako.vita.code.data

import java.util.concurrent.atomic.AtomicLong
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Lets nothing go out over a line that has rested for long. The [pool] would keep one for five minutes, but its clock
 * stands still while the phone sleeps. After an hour on the table it still holds lines the network has long forgotten, and
 * whatever is asked over one of them gets no answer and no error until its time is up. By then a phone that was woken by a
 * push has gone back to sleep. [now] has to go on while the phone sleeps.
 */
internal class FreshLines(private val pool: ConnectionPool, private val now: () -> Long) : Interceptor {
    private val asked = AtomicLong(now())

    override fun intercept(chain: Interceptor.Chain): Response {
        val at = now()
        // Lines in use are none of these. A new one costs a tenth of a second.
        if (at - asked.getAndSet(at) > RestsMs) pool.evictAll()
        return chain.proceed(chain.request())
    }

    private companion object {
        const val RestsMs = 60_000L
    }
}
