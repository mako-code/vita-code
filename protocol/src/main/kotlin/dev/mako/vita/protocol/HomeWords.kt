package dev.mako.vita.protocol

/**
 * What the thread list says about snoozing and projects. The English here is the default. The app
 * answers from its resources, in the language the user chose.
 */
interface HomeWords {
    fun noProject(): String = "No project"
    fun untilWoken(): String = "Until you wake it"
    fun thisMorning(): String = "This morning"
    fun thisAfternoon(): String = "This afternoon"
    fun thisEvening(): String = "This evening"
    fun tomorrow(): String = "Tomorrow"
    fun nextWeek(): String = "Next week"
    fun nextWeekday(day: String): String = "Next $day"
    fun dayAndTime(day: String, time: String): String = "$day $time"
    fun inMinutes(count: Int): String = "In $count ${if (count == 1) "minute" else "minutes"}"
    fun inHours(count: Int): String = "In $count ${if (count == 1) "hour" else "hours"}"
    fun inDays(count: Int): String = "In $count ${if (count == 1) "day" else "days"}"
    fun wakesNow(): String = "now"
    fun wakesInMinutes(count: Int): String = "${count}m"
    fun wakesInHours(count: Int): String = "${count}h"
    fun wakesInDays(count: Int): String = "${count}d"
    fun snoozeWaitsOnUser(): String = "This thread is waiting for you. Answer it before snoozing it."
    fun snoozeGuest(): String = "A guest sent this thread a message. Read it before snoozing the thread."
    fun snoozeStarting(): String = "This thread is still starting. Try again once it is running."

    companion object {
        /** Set once, when the app starts. */
        @Volatile var current: HomeWords = object : HomeWords {}
    }
}
