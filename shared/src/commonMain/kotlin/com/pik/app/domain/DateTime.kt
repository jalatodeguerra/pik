package com.pik.app.domain

import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.monthsUntil
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn

/**
 * A calendar month (kotlinx-datetime has no such type). Same names as the java.time class it
 * replaces, so date code reads the same on every platform. Prints as "2026-11".
 */
data class YearMonth(val year: Int, val monthValue: Int) : Comparable<YearMonth> {
    init {
        require(monthValue in 1..12) { "Month must be 1..12 but was $monthValue" }
    }

    val month: Month get() = Month(monthValue)

    fun lengthOfMonth(): Int = atDay(1).plusMonths(1).minusDays(1).dayOfMonth

    fun atDay(day: Int): LocalDate = LocalDate(year, monthValue, day)

    fun atEndOfMonth(): LocalDate = atDay(lengthOfMonth())

    fun plusMonths(months: Long): YearMonth {
        val total = year.toLong() * 12 + (monthValue - 1) + months
        return YearMonth(total.floorDiv(12L).toInt(), total.mod(12L).toInt() + 1)
    }

    fun minusMonths(months: Long): YearMonth = plusMonths(-months)

    fun plusYears(years: Long): YearMonth = plusMonths(years * 12)

    fun minusYears(years: Long): YearMonth = plusMonths(-years * 12)

    fun isBefore(other: YearMonth): Boolean = this < other

    fun isAfter(other: YearMonth): Boolean = this > other

    override fun compareTo(other: YearMonth): Int =
        if (year != other.year) year.compareTo(other.year) else monthValue.compareTo(other.monthValue)

    override fun toString(): String =
        year.toString().padStart(4, '0') + "-" + monthValue.toString().padStart(2, '0')

    companion object {
        fun of(year: Int, month: Int): YearMonth = YearMonth(year, month)

        fun from(date: LocalDate): YearMonth = YearMonth(date.year, date.monthNumber)

        /** The current month in the device's time zone. */
        fun now(): YearMonth = from(LocalDate.now())

        /** Parses "yyyy-MM". Throws IllegalArgumentException when the text is not in that form. */
        fun parse(text: String): YearMonth {
            val match = Regex("(\\d{4})-(\\d{2})").matchEntire(text)
                ?: throw IllegalArgumentException("Not a year-month: $text")
            return YearMonth(match.groupValues[1].toInt(), match.groupValues[2].toInt())
        }
    }
}

// ---- LocalDate helpers: the java.time names the domain code was written with ----

fun LocalDate.plusDays(days: Long): LocalDate = plus(days, DateTimeUnit.DAY)

fun LocalDate.minusDays(days: Long): LocalDate = plus(-days, DateTimeUnit.DAY)

fun LocalDate.plusWeeks(weeks: Long): LocalDate = plus(weeks, DateTimeUnit.WEEK)

fun LocalDate.minusWeeks(weeks: Long): LocalDate = plus(-weeks, DateTimeUnit.WEEK)

/** Like java.time: a day that does not exist in the target month moves to its last day. */
fun LocalDate.plusMonths(months: Long): LocalDate = plus(months, DateTimeUnit.MONTH)

fun LocalDate.minusMonths(months: Long): LocalDate = plus(-months, DateTimeUnit.MONTH)

fun LocalDate.plusYears(years: Long): LocalDate = plus(years, DateTimeUnit.YEAR)

fun LocalDate.minusYears(years: Long): LocalDate = plus(-years, DateTimeUnit.YEAR)

fun LocalDate.withDayOfMonth(day: Int): LocalDate = LocalDate(year, monthNumber, day)

fun LocalDate.isBefore(other: LocalDate): Boolean = this < other

fun LocalDate.isAfter(other: LocalDate): Boolean = this > other

fun LocalDate.toEpochDay(): Long = toEpochDays().toLong()

val LocalDate.monthValue: Int get() = monthNumber

/** Days from this date to [other] (negative when [other] is earlier). */
fun LocalDate.daysBetween(other: LocalDate): Long = daysUntil(other).toLong()

/** Whole months from this date to [other], like java.time.temporal.ChronoUnit.MONTHS.between. */
fun LocalDate.monthsBetween(other: LocalDate): Long = monthsUntil(other).toLong()

fun LocalDate.Companion.of(year: Int, month: Int, day: Int): LocalDate = LocalDate(year, month, day)

fun LocalDate.Companion.ofEpochDay(epochDay: Long): LocalDate = fromEpochDays(epochDay.toInt())

/** Today in the device's time zone. */
fun LocalDate.Companion.now(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())
