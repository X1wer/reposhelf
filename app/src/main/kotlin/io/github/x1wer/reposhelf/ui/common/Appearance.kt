// SPDX-FileCopyrightText: 2026 RepoShelf contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.x1wer.reposhelf.ui.common

import android.annotation.SuppressLint
import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** A felület témája (C. 22.2.): a rendszert követi, vagy mindig világos / sötét. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** A felület nyelve (C. 22.2.): a rendszeré, angol vagy magyar. */
enum class AppLanguage(val tag: String?) { SYSTEM(null), ENGLISH("en"), HUNGARIAN("hu") }

/**
 * Az alkalmazás saját szövegmérete (D-153), a rendszer betűméretére szorzóként: gyengénlátóknak a rendszerbeállítás
 * mellett az appban külön is nagyítható.
 */
enum class TextSize(val factor: Float) { NORMAL(1.0f), LARGE(1.15f), LARGER(1.3f), LARGEST(1.5f), HUGE(1.75f), MAXIMUM(2.0f) }

/** A szöveg vastagsága (D-153): a normál szöveg is félkövér vagy vastag lehet. */
enum class TextWeight { NORMAL, SEMIBOLD, BOLD }

/**
 * Megjelenési beállítások (D-132). Szinkron módon olvasható tárolóban (SharedPreferences) vannak, mert a téma az első
 * képkocka előtt, a nyelv pedig már az `attachBaseContext`-ben kell; a mentés (D-122) ezeket sem viszi más eszközre.
 */
class AppearanceSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _theme = MutableStateFlow(parse(prefs.getString(KEY_THEME, null), ThemeMode.SYSTEM))
    private val _dynamicColor = MutableStateFlow(prefs.getBoolean(KEY_DYNAMIC, true))
    private val _textSize = MutableStateFlow(parse(prefs.getString(KEY_TEXT_SIZE, null), TextSize.NORMAL))
    private val _textWeight = MutableStateFlow(parse(prefs.getString(KEY_TEXT_WEIGHT, null), TextWeight.NORMAL))
    private val _developerView = MutableStateFlow(prefs.getBoolean(KEY_DEVELOPER_VIEW, false))

    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()
    val dynamicColor: StateFlow<Boolean> = _dynamicColor.asStateFlow()
    val textSize: StateFlow<TextSize> = _textSize.asStateFlow()
    val textWeight: StateFlow<TextWeight> = _textWeight.asStateFlow()

    /** Fejlesztői nézet (D-153): az adatlap részletei alapból nyitva, a listákban a repó útvonala is látszik. Alapból ki. */
    val developerView: StateFlow<Boolean> = _developerView.asStateFlow()

    fun setTheme(mode: ThemeMode) {
        prefs.edit { putString(KEY_THEME, mode.name) }
        _theme.value = mode
    }

    fun setDynamicColor(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_DYNAMIC, enabled) }
        _dynamicColor.value = enabled
    }

    fun setTextSize(size: TextSize) {
        prefs.edit { putString(KEY_TEXT_SIZE, size.name) }
        _textSize.value = size
    }

    fun setTextWeight(weight: TextWeight) {
        prefs.edit { putString(KEY_TEXT_WEIGHT, weight.name) }
        _textWeight.value = weight
    }

    fun setDeveloperView(expanded: Boolean) {
        prefs.edit { putBoolean(KEY_DEVELOPER_VIEW, expanded) }
        _developerView.value = expanded
    }

    companion object {
        internal const val PREFS = "appearance"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_DYNAMIC = "dynamic_color"
        private const val KEY_TEXT_SIZE = "text_size"
        private const val KEY_TEXT_WEIGHT = "text_weight"
        private const val KEY_DEVELOPER_VIEW = "developer_view"

        private inline fun <reified T : Enum<T>> parse(value: String?, default: T): T =
            enumValues<T>().firstOrNull { it.name == value } ?: default
    }
}

/**
 * Az alkalmazás saját nyelve (D-132). Android 13-tól a rendszer alkalmazásonkénti nyelvbeállítását használja
 * (`LocaleManager`; a rendszer Beállításokban is megjelenik, a `locales_config.xml` alapján). Alatta (Android 9–12) a
 * választás helyben tárolódik, és az activity, valamint az alkalmazás kontextusa ezzel a nyelvvel jön létre, így a
 * háttérben készülő értesítések is ezen a nyelven szólnak.
 */
object AppLocales {
    private const val KEY_LANGUAGE = "language"

    fun current(context: Context): AppLanguage =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales
            fromTag(if (locales == null || locales.isEmpty) null else locales[0].language)
        } else {
            stored(context)
        }

    /** Alkalmazza a választott nyelvet; az activity újra létrejön. */
    // A `commit()` szándékos: az activity rögtön újra létrejön, és az `attachBaseContext` már az új értéket olvassa.
    @SuppressLint("ApplySharedPref")
    fun apply(activity: Activity, language: AppLanguage) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // A rendszer tárolja, és maga hozza létre újra az activityket.
            activity.getSystemService(LocaleManager::class.java)?.applicationLocales =
                language.tag?.let { LocaleList.forLanguageTags(it) } ?: LocaleList.getEmptyLocaleList()
            return
        }
        prefs(activity).edit(commit = true) { putString(KEY_LANGUAGE, language.name) }
        // Az alkalmazás kontextusának erőforrásai is az új nyelvet használják (háttér-értesítések), újraindítás nélkül.
        val app = activity.applicationContext
        @Suppress("DEPRECATION")
        app.resources.updateConfiguration(configurationFor(app, language), app.resources.displayMetrics)
        activity.recreate()
    }

    /** Android 9–12: a kontextus a tárolt nyelvvel (`attachBaseContext`). Android 13-tól és „rendszer” választásnál változatlan. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val language = stored(base)
        if (language.tag == null) return base
        return base.createConfigurationContext(configurationFor(base, language))
    }

    internal fun fromTag(language: String?): AppLanguage =
        AppLanguage.entries.firstOrNull { it.tag != null && it.tag == language } ?: AppLanguage.SYSTEM

    private fun stored(context: Context): AppLanguage =
        AppLanguage.entries.firstOrNull { it.name == prefs(context).getString(KEY_LANGUAGE, null) } ?: AppLanguage.SYSTEM

    private fun configurationFor(context: Context, language: AppLanguage): Configuration {
        val config = Configuration(context.resources.configuration)
        // „Rendszer”: a készülék nyelve (a Locale alapértéke a korábbi választás miatt már eltérhet tőle).
        val locales = language.tag?.let { LocaleList.forLanguageTags(it) } ?: Resources.getSystem().configuration.locales
        config.setLocales(locales)
        Locale.setDefault(locales[0])
        return config
    }

    private fun prefs(context: Context) = context.getSharedPreferences(AppearanceSettings.PREFS, Context.MODE_PRIVATE)
}
