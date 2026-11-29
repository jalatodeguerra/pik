package com.pik.app.domain

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month

enum class RelativeDay { TODAY, YESTERDAY, OTHER }

/**
 * Date formatting with the names of a [DateLanguage] (default: the app's current language, read at
 * call time, so a language change shows up as soon as the screen is drawn again). The names are
 * written out here, so the result is the same on every platform. Month names that start a
 * heading ([monthName], [monthYear], [dayHeader]) are capitalised, because Italian writes months in
 * lower case ("novembre"). Inline dates ([shortDate], [dayMonth]) keep the language's own case ("3 nov 2026").
 */
object DateFormats {
    private val FULL_MONTHS_EN = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )
    private val FULL_MONTHS_IT = listOf(
        "gennaio", "febbraio", "marzo", "aprile", "maggio", "giugno",
        "luglio", "agosto", "settembre", "ottobre", "novembre", "dicembre",
    )
    private val SHORT_MONTHS_EN = listOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
    )
    private val SHORT_MONTHS_IT = listOf(
        "gen", "feb", "mar", "apr", "mag", "giu", "lug", "ago", "set", "ott", "nov", "dic",
    )

    /** Monday first, like [DayOfWeek]. */
    private val FULL_DAYS_EN = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    private val FULL_DAYS_IT = listOf(
        "lunedì", "martedì", "mercoledì", "giovedì", "venerdì", "sabato", "domenica",
    )
    private val SHORT_DAYS_EN = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val SHORT_DAYS_IT = listOf("lun", "mar", "mer", "gio", "ven", "sab", "dom")

    private fun capitalise(text: String): String =
        text.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

    private fun fullMonth(month: Month, language: DateLanguage): String =
        (if (language == DateLanguage.IT) FULL_MONTHS_IT else FULL_MONTHS_EN)[month.ordinal]

    private fun shortMonth(month: Month, language: DateLanguage): String =
        (if (language == DateLanguage.IT) SHORT_MONTHS_IT else SHORT_MONTHS_EN)[month.ordinal]

    private fun fullDay(day: DayOfWeek, language: DateLanguage): String =
        (if (language == DateLanguage.IT) FULL_DAYS_IT else FULL_DAYS_EN)[day.ordinal]

    private fun shortDay(day: DayOfWeek, language: DateLanguage): String =
        (if (language == DateLanguage.IT) SHORT_DAYS_IT else SHORT_DAYS_EN)[day.ordinal]

    /** "November" / "Novembre" */
    fun monthName(month: YearMonth, language: DateLanguage = defaultDateLanguage()): String =
        capitalise(fullMonth(month.month, language))

    /** "Nov" / "Nov": a short month name for a chart label (capitalised, no dot). */
    fun monthShort(month: YearMonth, language: DateLanguage = defaultDateLanguage()): String =
        capitalise(shortMonth(month.month, language))

    /** "November 2026" / "Novembre 2026" */
    fun monthYear(month: YearMonth, language: DateLanguage = defaultDateLanguage()): String =
        "${monthName(month, language)} ${month.year}"

    /** For the middle of a sentence: "November 2026" / "novembre 2026" (the language's own case). */
    fun monthYearInline(month: YearMonth, language: DateLanguage = defaultDateLanguage()): String =
        "${fullMonth(month.month, language)} ${month.year}"

    /** "3 Nov 2026" / "3 nov 2026" */
    fun shortDate(date: LocalDate, language: DateLanguage = defaultDateLanguage()): String =
        "${date.dayOfMonth} ${shortMonth(date.month, language)} ${date.year}"

    /** "27 Oct" / "27 ott" */
    fun dayMonth(date: LocalDate, language: DateLanguage = defaultDateLanguage()): String =
        "${date.dayOfMonth} ${shortMonth(date.month, language)}"

    /** "Tue 10 Nov" / "Mar 10 nov" */
    fun dayHeader(date: LocalDate, language: DateLanguage = defaultDateLanguage()): String =
        "${capitalise(shortDay(date.dayOfWeek, language))} ${date.dayOfMonth} ${shortMonth(date.month, language)}"

    /** The day of the month as a short ordinal: "1st", "2nd", "3rd", "5th", "11th" / "1°", "5". */
    fun ordinalDay(day: Int, language: DateLanguage = defaultDateLanguage()): String {
        if (language == DateLanguage.IT) return if (day == 1) "1°" else day.toString()
        val suffix = when {
            day % 100 in 11..13 -> "th"
            day % 10 == 1 -> "st"
            day % 10 == 2 -> "nd"
            day % 10 == 3 -> "rd"
            else -> "th"
        }
        return "$day$suffix"
    }

    /** "Mon" / "lun": a short weekday name for a week strip. */
    fun weekdayShort(day: DayOfWeek, language: DateLanguage = defaultDateLanguage()): String =
        capitalise(shortDay(day, language))

    /** "Monday" / "lunedì": the weekday name in the middle of a sentence (the language's own case). */
    fun weekdayName(day: DayOfWeek, language: DateLanguage = defaultDateLanguage()): String =
        fullDay(day, language)

    fun relativeDay(date: LocalDate, today: LocalDate): RelativeDay = when (date) {
        today -> RelativeDay.TODAY
        today.minusDays(1) -> RelativeDay.YESTERDAY
        else -> RelativeDay.OTHER
    }
}
