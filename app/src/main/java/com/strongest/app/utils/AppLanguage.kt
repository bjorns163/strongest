package com.strongest.app.utils

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import java.util.Locale

/**
 * The languages the app is translated into, as offered in Settings; [SYSTEM] follows the phone.
 * Add an entry with each new values-xx folder (and its code in localeFilters in build.gradle.kts).
 */
enum class AppLanguage(val tag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    DUTCH("nl"),
    GERMAN("de"),
    FRENCH("fr"),
    SPANISH("es"),
    PORTUGUESE("pt")
}

/**
 * Applies the language picked in Settings.
 *
 * Android 13+ has per-app languages built in: [LocaleManager] stores the choice, applies it to every
 * context (notifications, the application context ViewModels format with) and is the same setting
 * as Settings → Apps → Strongest → Language. Before that the app keeps the choice itself and puts it
 * on each context that loads strings: the activity through [wrap], the application and the workout
 * service through [resources].
 */
object AppLanguageManager {

    private const val PREFS = "app_language"
    private const val KEY_TAG = "tag"

    // Pre-13 only: the stored tag, read once, and the resources built for it.
    @Volatile private var loaded = false
    @Volatile private var storedTag: String? = null
    @Volatile private var cached: Pair<String, Resources>? = null

    fun current(context: Context): AppLanguage {
        val tag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales
                .takeIf { !it.isEmpty }?.get(0)?.language
        } else {
            storedTag(context)
        }
        return AppLanguage.entries.firstOrNull { it.tag == tag } ?: AppLanguage.SYSTEM
    }

    fun set(activity: Activity, language: AppLanguage) {
        if (language == current(activity)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // The system recreates the activity itself.
            activity.getSystemService(LocaleManager::class.java).applicationLocales =
                language.tag?.let { LocaleList.forLanguageTags(it) } ?: LocaleList.getEmptyLocaleList()
        } else {
            activity.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
                if (language.tag == null) remove(KEY_TAG) else putString(KEY_TAG, language.tag)
            }
            storedTag = language.tag
            cached = null
            applyDefaultLocale()
            activity.recreate()
        }
    }

    /** For an activity's attachBaseContext: [base] in the chosen language (pre-13). */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = storedTag(base) ?: return base
        return base.createConfigurationContext(configFor(base.resources.configuration, tag))
    }

    /**
     * For a non-activity context's getResources() override: [own] in the chosen language (pre-13).
     * [context] must not route its createConfigurationContext through that override.
     */
    fun resources(context: Context, own: Resources): Resources {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return own
        val tag = storedTag(context) ?: return own
        cached?.let { (cachedTag, res) -> if (cachedTag == tag) return res }
        val res = context.createConfigurationContext(configFor(own.configuration, tag)).resources
        cached = tag to res
        return res
    }

    @VisibleForTesting
    internal fun resetForTest() {
        loaded = false
        storedTag = null
        cached = null
    }

    private fun storedTag(context: Context): String? {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    // The application context is still null while the Application itself attaches.
                    storedTag = (context.applicationContext ?: context)
                        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .getString(KEY_TAG, null)
                    loaded = true
                    applyDefaultLocale()
                }
            }
        }
        return storedTag
    }

    // Date and number formatting that reads Locale.getDefault() follows the choice too.
    private fun applyDefaultLocale() {
        Locale.setDefault(
            storedTag?.let { Locale.forLanguageTag(it) } ?: Resources.getSystem().configuration.locales[0]
        )
    }

    private fun configFor(base: Configuration, tag: String) = Configuration(base).apply {
        setLocales(LocaleList(Locale.forLanguageTag(tag)))
    }
}
