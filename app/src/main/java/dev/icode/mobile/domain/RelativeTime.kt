package dev.icode.mobile.domain

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * How long ago something happened, in the words every page has: "just now", "5 min ago", "3 h ago", "yesterday",
 * "3 days ago", "2 weeks ago" — a month taken as 30 days, a year as 365. From a day on, the days of the calendar count.
 */
object RelativeTime {
    fun since(epochMillis: Long, nowMillis: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
        val elapsed = (nowMillis - epochMillis).coerceAtLeast(0)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(elapsed)
        val hours = TimeUnit.MILLISECONDS.toHours(elapsed)
        if (minutes < 1) return "just now"
        if (hours < 1) return "$minutes min ago"
        if (hours < DAY) return "$hours h ago"
        val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate(), Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate())
        return when {
            days <= 1 -> "yesterday"
            days < WEEK -> "$days days ago"
            days < MONTH -> ago(days / WEEK, "week")
            days < YEAR -> ago(days / MONTH, "month")
            else -> ago(days / YEAR, "year")
        }
    }

    private fun ago(count: Long, what: String) = if (count == 1L) "1 $what ago" else "$count ${what}s ago"

    /** The day it happened, as one says it: "yesterday", "Monday" within a week, "28 Dec", "28 Dec 2025"; null for today, which has a time. */
    fun day(epochMillis: Long, nowMillis: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String? {
        val day = Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(day, today)
        return when {
            days <= 0 -> null
            days == 1L -> "yesterday"
            days < WEEK -> DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH).format(day)
            else -> DateTimeFormatter.ofPattern(if (day.year == today.year) "d MMM" else "d MMM yyyy", Locale.ENGLISH).format(day)
        }
    }

    /** How long something has lasted: "12s", "4m", "1h 5m", "2d 3h" — two units at most. */
    fun span(elapsedMillis: Long): String {
        val seconds = TimeUnit.MILLISECONDS.toSeconds(elapsedMillis.coerceAtLeast(0))
        val minutes = seconds / 60
        val hours = minutes / 60
        val days = hours / 24
        return when {
            minutes < 1 -> "${seconds}s"
            hours < 1 -> "${minutes}m"
            days < 1 -> if (minutes % 60 == 0L) "${hours}h" else "${hours}h ${minutes % 60}m"
            else -> if (hours % 24 == 0L) "${days}d" else "${days}d ${hours % 24}h"
        }
    }

    private const val DAY = 24L
    private const val WEEK = 7L
    private const val MONTH = 30L
    private const val YEAR = 365L
}
