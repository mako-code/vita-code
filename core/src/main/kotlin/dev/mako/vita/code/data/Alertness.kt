package dev.mako.vita.code.data

/** How awake the connection to a computer is. [alertness] alone decides it. */
enum class Alertness {
    /** No connection at all. The phone sleeps, and nobody waits for anything this connection could bring. */
    Asleep,

    /** Connected for what agents ask and finish. What only a screen would show comes late or not at all. */
    Listening,

    /** Somebody looks at the app, so everything comes at once. */
    Awake,
}

/** What there is to know before [alertness] can say how awake a connection has to be. */
data class Around(
    val inFront: Boolean,
    /** The user wants to be told about agents, and Android lets the app tell. */
    val alerts: Boolean,
    /** An agent works there, or did until a moment ago. */
    val working: Boolean,
    /** The user chose to stay connected whatever the agents do. */
    val always: Boolean = false,
    /** Something the user began still needs the computer, such as a message on its way. */
    val owed: Boolean = false,
    /** Another way brings the word that there is news, and wakes the app for it. */
    val pushed: Boolean = false,
)

fun alertness(around: Around): Alertness = when {
    around.inFront -> Alertness.Awake
    // Nothing else would bring it to its end.
    around.owed -> Alertness.Listening
    !around.alerts || around.pushed -> Alertness.Asleep
    around.working || around.always -> Alertness.Listening
    else -> Alertness.Asleep
}
