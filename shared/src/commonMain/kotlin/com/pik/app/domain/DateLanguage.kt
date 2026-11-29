package com.pik.app.domain

/** The languages the date names are written in. */
enum class DateLanguage {
    EN, IT;

    companion object {
        /** "it", "it-IT", "it_IT" give [IT]; anything else is [EN]. */
        fun fromTag(tag: String?): DateLanguage =
            if (tag != null && tag.lowercase().let { it == "it" || it.startsWith("it-") || it.startsWith("it_") }) IT else EN
    }
}

/**
 * The language of the running app or browser, read at call time so a language change shows up as
 * soon as a screen is drawn again.
 */
expect fun defaultDateLanguage(): DateLanguage
