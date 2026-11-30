package com.pik.app.domain

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/** When the daily reminder should first run. Pure, so it is unit tested. */
object ReminderTime {
    const val DEFAULT_HOUR = 9

    /** Minutes from [now] until the next [hour]:00 (tomorrow when that time is not in the future), at least 1. */
    fun initialDelayMinutes(now: LocalDateTime, hour: Int): Long {
        var target = LocalDateTime(now.date, LocalTime(hour.coerceIn(0, 23), 0))
        if (target <= now) target = LocalDateTime(now.date.plusDays(1), target.time)
        // Wall-clock difference (both read as UTC), like java.time.Duration.between on LocalDateTime.
        val minutes = (target.toInstant(TimeZone.UTC) - now.toInstant(TimeZone.UTC)).inWholeMinutes
        return minutes.coerceAtLeast(1L)
    }
}
