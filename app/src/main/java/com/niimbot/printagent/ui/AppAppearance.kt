package com.niimbot.printagent.ui

import android.content.Context
import android.content.res.Configuration
import com.niimbot.printagent.util.AppLanguage
import java.util.Locale

/**
 * Text size and language chosen in Settings. Both are applied by wrapping each activity's (and the
 * print service's) base context, so the choice works on every Android version and never follows
 * the phone's language: the app stays Indonesian until English is picked here.
 */
object AppAppearance {
    private const val PREFS = "app_appearance"
    private const val KEY_LANGUAGE = "language"
    private const val KEY_TEXT_SCALE = "text_scale"

    /** Multipliers on top of the phone's own font size: Kecil, Normal, Besar, Sangat besar. */
    val TEXT_SCALES = listOf(0.85f, 1.0f, 1.15f, 1.3f)
    const val DEFAULT_TEXT_SCALE = 1.0f

    fun language(context: Context): String =
        prefs(context).getString(KEY_LANGUAGE, AppLanguage.INDONESIAN)
            ?.takeIf { it in AppLanguage.SUPPORTED } ?: AppLanguage.INDONESIAN

    fun textScale(context: Context): Float =
        prefs(context).getFloat(KEY_TEXT_SCALE, DEFAULT_TEXT_SCALE)
            .takeIf { it in TEXT_SCALES } ?: DEFAULT_TEXT_SCALE

    fun setLanguage(context: Context, code: String) {
        prefs(context).edit().putString(KEY_LANGUAGE, code).commit()
        AppLanguage.code = code
    }

    fun setTextScale(context: Context, scale: Float) {
        prefs(context).edit().putFloat(KEY_TEXT_SCALE, scale).commit()
    }

    /** Loads the saved language for code that has no context; call once at app start. */
    fun init(context: Context) {
        AppLanguage.code = language(context)
    }

    /**
     * Context for an activity: chosen language and text size. Only those two values are overridden;
     * a full copy would also freeze the orientation and screen size of the moment it was made.
     */
    fun wrap(base: Context): Context {
        val config = Configuration()
        config.setLocale(Locale(language(base)))
        config.fontScale = base.resources.configuration.fontScale * textScale(base)
        return base.createConfigurationContext(config)
    }

    /** Context whose strings follow the chosen language; for services and notifications. */
    fun localized(base: Context): Context {
        val config = Configuration(base.resources.configuration)
        val locale = Locale(language(base))
        if (config.locales.get(0)?.language == locale.language) return base
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
