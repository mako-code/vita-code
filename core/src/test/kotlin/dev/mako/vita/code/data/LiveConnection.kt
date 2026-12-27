package dev.mako.vita.code.data

/** Plain JVM integration tests have no Android SystemClock. The supervisor needs a monotonic clock. */
internal fun EnvironmentConnection.startOnJvm() {
    sinceBoot = { System.nanoTime() / 1_000_000 }
    start()
}
