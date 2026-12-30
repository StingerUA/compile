package com.stingerua.rttranslator

import com.google.mlkit.nl.translate.TranslateLanguage
import java.util.Locale

/** Всё, чем отличаются два приложения (кроме строк и цвета иконки). */
enum class Side(
    val code: String,
    val speechTag: String,
    val mlKitLanguage: String,
) {
    RUSSIAN("ru", "ru-RU", TranslateLanguage.RUSSIAN),
    TURKISH("tr", "tr-TR", TranslateLanguage.TURKISH);

    val locale: Locale get() = Locale.forLanguageTag(speechTag)
    val other: Side get() = if (this == RUSSIAN) TURKISH else RUSSIAN

    companion object {
        val current: Side = if (BuildConfig.IS_RUSSIAN) RUSSIAN else TURKISH
    }
}
