package com.peaks.tracker.data.util

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Supported app languages. Default product language is English;
 * first launch picks the best match from the device locale.
 */
enum class AppLanguage(
    val tag: String,
    val englishName: String,
    val nativeName: String,
    val rtl: Boolean = false,
    /**
     * Translation covers only a small subset of strings (51 of ~737);
     * the rest falls back to English. Labeled "partial" in the language
     * picker so users are not misled, and never auto-picked on first run.
     */
    val partial: Boolean = false
) {
    ENGLISH("en", "English", "English"),
    PERSIAN("fa", "Persian", "فارسی", rtl = true),
    ARABIC("ar", "Arabic", "العربية", rtl = true, partial = true),
    HEBREW("he", "Hebrew", "עברית", rtl = true, partial = true),
    RUSSIAN("ru", "Russian", "Русский", partial = true),
    CHINESE("zh", "Chinese", "中文", partial = true),
    HINDI("hi", "Hindi", "हिन्दी", partial = true),
    URDU("ur", "Urdu", "اردو", rtl = true, partial = true);

    fun toLocale(): Locale = when (this) {
        CHINESE -> Locale.SIMPLIFIED_CHINESE
        else -> Locale.forLanguageTag(tag)
    }

    companion object {
        fun fromTag(tag: String?): AppLanguage {
            if (tag.isNullOrBlank()) return ENGLISH
            val base = tag.replace('_', '-').lowercase(Locale.ROOT).substringBefore('-')
            // Hebrew legacy "iw"
            val normalized = if (base == "iw") "he" else base
            return entries.firstOrNull { it.tag == normalized } ?: ENGLISH
        }

        /** Map device default to a supported language; fallback English. */
        fun fromDevice(): AppLanguage {
            val device = if (Build.VERSION.SDK_INT >= 24) {
                LocaleList.getDefault()[0]
            } else {
                @Suppress("DEPRECATION")
                Locale.getDefault()
            }
            val lang = device?.language ?: return ENGLISH
            val detected = fromTag(lang)
            // Do not silently land a first-run user in a mostly-English
            // partial translation; they can still pick it explicitly.
            return if (detected.partial) ENGLISH else detected
        }
    }
}

object LocaleHelper {

    fun apply(context: Context, language: AppLanguage): Context {
        val locale = language.toLocale()
        Locale.setDefault(locale)
        val config = Configuration(context.resources.configuration)
        if (Build.VERSION.SDK_INT >= 24) {
            config.setLocales(LocaleList(locale))
        } else {
            @Suppress("DEPRECATION")
            config.locale = locale
        }
        config.setLayoutDirection(locale)
        return context.createConfigurationContext(config)
    }

    fun wrapWithPrefs(context: Context): Context {
        val prefs = context.getSharedPreferences("peaks_prefs", Context.MODE_PRIVATE)
        val stored = prefs.getString("app_language", null)
        val language = if (stored.isNullOrBlank()) {
            // First run: match device, persist
            val detected = AppLanguage.fromDevice()
            prefs.edit()
                .putString("app_language", detected.tag)
                .putBoolean("language_initialized", true)
                .apply()
            detected
        } else {
            AppLanguage.fromTag(stored)
        }
        return apply(context, language)
    }
}
