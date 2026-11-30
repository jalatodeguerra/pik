package com.pik.app.domain

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AmortizationTest {
    @Test fun monthlyPaymentKnownValue() {
        // 10.000 EUR, TAN 6 %, 48 months -> 234,85 EUR
        assertEquals(23_485L, Amortization.monthlyPayment(1_000_000, 600, 48))
    }

    @Test fun monthlyPaymentWithoutInterest() {
        assertEquals(20_833L, Amortization.monthlyPayment(1_000_000, 0, 48))
    }

    @Test fun residualAfterTwelveAndTwentyFour() {
        // independent iterative computation: b = b*(1+r) - R, 12 and 24 times
        assertEquals(771_977L, Amortization.remainingPrincipal(1_000_000, 600, 48, 12))
        assertEquals(529_890L, Amortization.remainingPrincipal(1_000_000, 600, 48, 24))
    }

    @Test fun residualWithoutInterestIsLinear() {
        assertEquals(750_000L, Amortization.remainingPrincipal(1_000_000, 0, 48, 12))
    }

    @Test fun residualEdges() {
        assertEquals(1_000_000L, Amortization.remainingPrincipal(1_000_000, 600, 48, 0))
        assertEquals(1_000_000L, Amortization.remainingPrincipal(1_000_000, 600, 48, -3))
        assertEquals(0L, Amortization.remainingPrincipal(1_000_000, 600, 48, 48))
        assertEquals(0L, Amortization.remainingPrincipal(1_000_000, 600, 48, 99))
        assertEquals(0L, Amortization.remainingPrincipal(0, 600, 48, 5))
    }

    @Test fun paidSinceCountsCurrentMonthOnlyFromDueDay() {
        val first = YearMonth(2026, 1)
        assertEquals(10, Amortization.installmentsPaidSince(first, LocalDate(2026, 11, 14), 15, 60)) // Jan..Oct
        assertEquals(11, Amortization.installmentsPaidSince(first, LocalDate(2026, 11, 15), 15, 60))
        assertEquals(0, Amortization.installmentsPaidSince(YearMonth(2027, 1), LocalDate(2026, 11, 20), 15, 60))
        assertEquals(1, Amortization.installmentsPaidSince(YearMonth(2026, 11), LocalDate(2026, 11, 20), 15, 60))
        assertEquals(0, Amortization.installmentsPaidSince(YearMonth(2026, 11), LocalDate(2026, 11, 3), 15, 60))
        assertEquals(12, Amortization.installmentsPaidSince(YearMonth(2020, 1), LocalDate(2026, 11, 20), 15, 12))
    }

    @Test fun suggestionsNeedAllDetails() {
        assertNull(Amortization.suggestedBalance(1_000_000, null, 48, 12))
        assertNull(Amortization.suggestedBalance(1_000_000, 600, 48, null))
        assertNull(Amortization.suggestedPayment(null, 600, 48))
        assertEquals(771_977L, Amortization.suggestedBalance(1_000_000, 600, 48, 12))
        assertEquals(23_485L, Amortization.suggestedPayment(1_000_000, 600, 48))
    }
}
