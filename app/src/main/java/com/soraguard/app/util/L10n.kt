package com.soraguard.app.util

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import java.util.Locale

/**
 * Lightweight system-language localization helper (German + English).
 * Follows the device's system language and Android 13+ per-app language automatically:
 * - German (`de`, `de-DE`, `de-AT`, `de-CH`) -> German strings & formatting
 * - All other locales -> English strings & formatting
 */
object L10n {
    fun isGerman(locale: Locale = Locale.getDefault()): Boolean =
        locale.language.equals("de", ignoreCase = true)

    fun isGerman(context: Context): Boolean {
        val loc = activeLocale(context)
        return loc.language.equals("de", ignoreCase = true)
    }

    fun activeLocale(context: Context? = null): Locale {
        if (context != null) {
            runCatching {
                val locales = context.resources.configuration.locales
                if (!locales.isEmpty) return locales.get(0)
            }
        }
        return Locale.getDefault()
    }
}

fun tr(de: String, en: String): String = if (L10n.isGerman()) de else en

fun tr(context: Context, de: String, en: String): String =
    if (L10n.isGerman(context)) de else en

@Composable
fun ctr(de: String, en: String): String {
    val locales = LocalConfiguration.current.locales
    val loc = if (!locales.isEmpty) locales.get(0) else Locale.getDefault()
    return if (loc.language.equals("de", ignoreCase = true)) de else en
}

@Composable
fun currentAppLocale(): Locale {
    val locales = LocalConfiguration.current.locales
    return if (!locales.isEmpty) locales.get(0) else Locale.getDefault()
}
