package dev.mako.vita.code.data

import android.content.res.Resources
import dev.mako.vita.code.core.R
import dev.mako.vita.protocol.HomeWords

/** [HomeWords] in the chosen language. [resources] is asked every time, so a change of language counts at once. */
class HomeWordsResources(private val resources: () -> Resources) : HomeWords {
    override fun noProject(): String = resources().getString(R.string.core_home_no_project)
    override fun untilWoken(): String = resources().getString(R.string.core_home_until_woken)
    override fun thisMorning(): String = resources().getString(R.string.core_home_this_morning)
    override fun thisAfternoon(): String = resources().getString(R.string.core_home_this_afternoon)
    override fun thisEvening(): String = resources().getString(R.string.core_home_this_evening)
    override fun tomorrow(): String = resources().getString(R.string.core_home_tomorrow)
    override fun nextWeek(): String = resources().getString(R.string.core_home_next_week)
    override fun nextWeekday(day: String): String = resources().getString(R.string.core_home_next_weekday, day)
    override fun dayAndTime(day: String, time: String): String = resources().getString(R.string.core_home_day_and_time, day, time)
    override fun inMinutes(count: Int): String = resources().getQuantityString(R.plurals.core_home_in_minutes, count, count)
    override fun inHours(count: Int): String = resources().getQuantityString(R.plurals.core_home_in_hours, count, count)
    override fun inDays(count: Int): String = resources().getQuantityString(R.plurals.core_home_in_days, count, count)
    override fun wakesNow(): String = resources().getString(R.string.core_home_wakes_now)
    override fun wakesInMinutes(count: Int): String = resources().getString(R.string.core_home_wakes_in_minutes, count)
    override fun wakesInHours(count: Int): String = resources().getString(R.string.core_home_wakes_in_hours, count)
    override fun wakesInDays(count: Int): String = resources().getString(R.string.core_home_wakes_in_days, count)
    override fun snoozeWaitsOnUser(): String = resources().getString(R.string.core_home_snooze_waits_on_user)
    override fun snoozeGuest(): String = resources().getString(R.string.core_home_snooze_guest)
    override fun snoozeStarting(): String = resources().getString(R.string.core_home_snooze_starting)
}
