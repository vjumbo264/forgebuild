package com.forgebuild.everbrowse.core

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object LastUsed {
    /** "Used today", "Used 3 days ago", or a date after a month. Days are calendar days. */
    fun label(time: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        if (time <= 0) return "Not used yet"
        fun day(t: Long): Long {
            val c = Calendar.getInstance(zone).apply { timeInMillis = t }
            return Math.floorDiv(t + c.get(Calendar.ZONE_OFFSET) + c.get(Calendar.DST_OFFSET), 86_400_000L)
        }
        val days = day(now) - day(time)
        return when {
            days <= 0 -> "Used today"
            days == 1L -> "Used yesterday"
            days <= 30 -> "Used $days days ago"
            else -> "Used " + SimpleDateFormat("d MMM yyyy", Locale.US).apply { timeZone = zone }.format(Date(time))
        }
    }
}
