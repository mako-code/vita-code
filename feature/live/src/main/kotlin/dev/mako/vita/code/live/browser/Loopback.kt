package dev.mako.vita.code.live.browser

/** Tells our own loopback connections from those of other apps on this phone. */
internal object Loopback {
    init {
        val testing = System.getProperty("vita.terminal.library")
        if (testing != null) {
            System.load(testing)
        } else {
            System.loadLibrary("ghostty-vt")
            System.loadLibrary("vita-live")
        }
    }

    /** Whether this process holds the socket at [peerPort] that is connected to [listenerPort]. */
    @JvmStatic external fun ownsPeer(peerPort: Int, listenerPort: Int): Boolean
}
