package com.forgebuild.everbrowse.core

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object LastUsed {
    /** "Used 3 min ago", "Used at 4:12 PM", "Used 3 days ago", "Used 4 November". Days are calendar days. */
    fun label(time: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        if (time <= 0) return "Not used yet"
        fun calendar(t: Long) = Calendar.getInstance(zone).apply { timeInMillis = t }
        fun day(t: Long): Long {
            val c = calendar(t)
            return Math.floorDiv(t + c.get(Calendar.ZONE_OFFSET) + c.get(Calendar.DST_OFFSET), 86_400_000L)
        }
        fun format(pattern: String) = SimpleDateFormat(pattern, Locale.US).apply { timeZone = zone }.format(Date(time))
        val minutes = (now - time) / 60_000
        val days = day(now) - day(time)
        return when {
            minutes < 1 -> "Used just now"
            minutes < 60 -> "Used $minutes min ago"
            days <= 0 -> "Used at " + format("h:mm a")
            days == 1L -> "Used yesterday, " + format("h:mm a")
            days < 7 -> "Used $days days ago"
            calendar(time).get(Calendar.YEAR) == calendar(now).get(Calendar.YEAR) -> "Used " + format("d MMMM")
            else -> "Used " + format("d MMMM yyyy")
        }
    }
}
