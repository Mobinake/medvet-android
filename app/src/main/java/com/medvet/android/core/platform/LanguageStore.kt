package com.medvet.android.core.platform

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import java.util.Locale

object LanguageStore {
    private const val PREFS = "medvet_language"
    private const val KEY = "language"
    const val SPANISH = "es-MX"
    const val PORTUGUESE = "pt-BR"

    val supported: List<String> = listOf(SPANISH, PORTUGUESE)

    fun displayName(tag: String): String = when (tag) {
        PORTUGUESE -> "Português (Brasil)"
        SPANISH -> "Español"
        else -> tag
    }

    /** Resolves effective supported tag from explicit in-app choice or active system/per-app locales. */
    fun resolveLanguageTag(explicit: String?, systemLocaleTags: List<String>): String {
        if (explicit != null && explicit in supported) return explicit
        for (raw in systemLocaleTags) {
            val primary = raw.trim().lowercase(Locale.ROOT)
                .substringBefore('-')
                .substringBefore('_')
            when (primary) {
                "pt" -> return PORTUGUESE
                "es" -> return SPANISH
            }
        }
        return SPANISH
    }

    fun readExplicit(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
            ?.takeIf { it in supported }

    fun read(context: Context): String {
        val explicit = readExplicit(context)
        val systemLocales = context.resources.configuration.locales
        val tags = (0 until systemLocales.size()).map { systemLocales[it].toLanguageTag() }
        return resolveLanguageTag(explicit, tags)
    }

    fun write(context: Context, language: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, language)
            .apply()
    }
}

fun Context.withAppLanguage(): Context {
    val explicit = LanguageStore.readExplicit(this)
    // why: on Android 13+, avoid overriding system/per-app locale until the user chooses in Settings — #222
    if (explicit == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        return this
    }
    val language = explicit ?: LanguageStore.read(this)
    val configuration = Configuration(resources.configuration)
    configuration.setLocale(Locale.forLanguageTag(language))
    return createConfigurationContext(configuration)
}
