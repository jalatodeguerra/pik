package com.pik.app.domain

import java.util.Locale

actual fun defaultDateLanguage(): DateLanguage = DateLanguage.fromTag(Locale.getDefault().language)
