package com.pik.app.domain

import kotlinx.datetime.LocalDate
import kotlin.math.floor
import kotlin.math.pow

/**
 * Standard French amortisation (ammortamento alla francese): constant monthly rata, monthly rate = TAN / 12.
 * Amounts are Long cents; the rate math uses Double and is rounded half-up to cents at the end.
 */
object Amortization {

    private fun monthlyRate(tanBasisPoints: Int): Double = tanBasisPoints / 10_000.0 / 12.0

    private fun roundCents(value: Double): Long = floor(value + 0.5).toLong()

    /** R = P * r / (1 - (1 + r)^-n); r = 0 gives P / n. Returns 0 for nonsense input. */
    fun monthlyPayment(principalCents: Long, tanBasisPoints: Int, totalInstallments: Int): Long {
        if (principalCents <= 0L || totalInstallments <= 0) return 0L
        val r = monthlyRate(tanBasisPoints)
        if (r <= 0.0) return roundCents(principalCents.toDouble() / totalInstallments)
        return roundCents(principalCents * r / (1.0 - (1.0 + r).pow(-totalInstallments)))
    }

    /**
     * Residual debt after [paidInstallments] payments of the annuity:
     * B_k = P(1+r)^k - R((1+r)^k - 1) / r  (r = 0: P - k*P/n). Clamped to 0..P; k >= n gives 0.
     */
    fun remainingPrincipal(
        principalCents: Long,
        tanBasisPoints: Int,
        totalInstallments: Int,
        paidInstallments: Int,
    ): Long {
        if (principalCents <= 0L || totalInstallments <= 0) return 0L
        if (paidInstallments >= totalInstallments) return 0L
        if (paidInstallments <= 0) return principalCents
        val p = principalCents.toDouble()
        val r = monthlyRate(tanBasisPoints)
        val balance = if (r <= 0.0) {
            p - paidInstallments * p / totalInstallments
        } else {
            val rata = p * r / (1.0 - (1.0 + r).pow(-totalInstallments))
            val growth = (1.0 + r).pow(paidInstallments)
            p * growth - rata * (growth - 1.0) / r
        }
        return roundCents(balance).coerceIn(0L, principalCents)
    }

    /**
     * Rate already due up to [now]: one per month from [firstInstallmentMonth]; the current month counts only
     * when today's day is on or after [dueDay]. Clamped to 0..[total].
     */
    fun installmentsPaidSince(firstInstallmentMonth: YearMonth, now: LocalDate, dueDay: Int, total: Int): Int {
        if (total <= 0) return 0
        val nowIndex = now.year * 12 + (now.monthNumber - 1)
        val firstIndex = firstInstallmentMonth.year * 12 + (firstInstallmentMonth.monthValue - 1)
        var count = nowIndex - firstIndex + (if (now.dayOfMonth >= dueDay) 1 else 0)
        if (count < 0) count = 0
        return count.coerceIn(0, total)
    }

    /** What the debt form can suggest from the loan details, or null for any missing / unusable detail. */
    fun suggestedBalance(originalCents: Long?, tanBasisPoints: Int?, total: Int?, paidBefore: Int?): Long? {
        if (originalCents == null || originalCents <= 0L || tanBasisPoints == null || total == null || total <= 0 || paidBefore == null) {
            return null
        }
        return remainingPrincipal(originalCents, tanBasisPoints, total, paidBefore)
    }

    fun suggestedPayment(originalCents: Long?, tanBasisPoints: Int?, total: Int?): Long? {
        if (originalCents == null || originalCents <= 0L || tanBasisPoints == null || total == null || total <= 0) return null
        return monthlyPayment(originalCents, tanBasisPoints, total)
    }
}
