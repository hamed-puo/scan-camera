package com.scancamera.app.data

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * In-app language: "" = follow system, "en", "fa".
 * Android 13+: the platform per-app language (also shown in system Settings).
 * Older: stored in prefs and applied by wrapping the activity context.
 */
object AppLocale {
    private const val PREFS = "settings"
    private const val KEY = "lang"

    fun current(ctx: Context): String =
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.getSystemService(LocaleManager::class.java).applicationLocales.get(0)?.language ?: ""
        } else ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""

    fun set(activity: Activity, tag: String) {
        if (Build.VERSION.SDK_INT >= 33) {
            // Recreates the activity by itself.
            activity.getSystemService(LocaleManager::class.java).applicationLocales =
                if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        } else {
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, tag).apply()
            applyToApp(activity.applicationContext, tag)
            activity.recreate()
        }
    }

    /** Pre-13 only: wrap the activity's base context with the chosen locale. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return base
        val tag = base.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        if (tag.isEmpty()) return base
        applyToApp(base.applicationContext ?: base, tag)
        val cfg = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
        return base.createConfigurationContext(cfg)
    }

    /** Keep application-context strings (ViewModel messages) in the same language. */
    @Suppress("DEPRECATION")
    private fun applyToApp(app: Context, tag: String) {
        val locale = if (tag.isEmpty()) Locale.getDefault() else Locale.forLanguageTag(tag)
        val cfg = Configuration(app.resources.configuration).apply { setLocale(locale) }
        app.resources.updateConfiguration(cfg, app.resources.displayMetrics)
    }
}
