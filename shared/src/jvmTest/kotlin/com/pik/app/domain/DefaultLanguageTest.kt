package com.pik.app.domain

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class DefaultLanguageTest {
    @Test fun defaultLocaleIsUsedAtCallTime() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ITALIAN)
            assertEquals("Marzo 2030", DateFormats.monthYear(YearMonth.of(2030, 3)))
            Locale.setDefault(Locale.ENGLISH)
            assertEquals("March 2030", DateFormats.monthYear(YearMonth.of(2030, 3)))
        } finally {
            Locale.setDefault(saved)
        }
    }
}
