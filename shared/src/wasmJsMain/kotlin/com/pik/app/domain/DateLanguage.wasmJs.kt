package com.pik.app.domain

private fun browserLanguage(): String? = js("navigator.language")

actual fun defaultDateLanguage(): DateLanguage = DateLanguage.fromTag(browserLanguage())
