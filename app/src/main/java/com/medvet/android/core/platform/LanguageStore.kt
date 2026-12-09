package com.medvet.android.core.platform

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

object LanguageStore {
    private const val PREFS = "medvet_language"
    private const val KEY = "language"
    const val SPANISH = "es-MX"
    const val PORTUGUESE = "pt-BR"

    val supported: List<String> = listOf(SPANISH, PORTUGUESE)

    fun read(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, SPANISH) ?: SPANISH

    fun write(context: Context, language: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, language)
            .apply()
    }
}

fun Context.withAppLanguage(): Context {
    val language = LanguageStore.read(this)
    val configuration = Configuration(resources.configuration)
    configuration.setLocale(Locale.forLanguageTag(language))
    return createConfigurationContext(configuration)
}
