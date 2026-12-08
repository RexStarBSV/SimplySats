// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import io.github.rexstarbsv.simplysats.core.model.LanguageChoice
import io.github.rexstarbsv.simplysats.core.model.LanguageStore

/**
 * The Language setting kept in the app's preferences. From Android 13 the per-app locale of the system is the truth (the
 * phone's own per-app language screen changes it too) and is set whenever the choice is saved; below that, the preferences
 * hold it and [AppLocale.wrap] applies it to the activity.
 */
class AndroidLanguageStore(context: Context) : LanguageStore {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(): LanguageChoice {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val locales = app.getSystemService(LocaleManager::class.java)?.applicationLocales
            if (locales != null) return if (locales.isEmpty) LanguageChoice.SYSTEM else LanguageChoice.fromLocale(locales[0])
        }
        return LanguageChoice.fromTag(prefs.getString(KEY, null))
    }

    override fun save(choice: LanguageChoice) {
        prefs.edit().putString(KEY, choice.tag).apply()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // the system applies it and recreates the running activity
            app.getSystemService(LocaleManager::class.java)?.applicationLocales =
                if (choice.tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(choice.tag)
        }
    }

    private companion object {
        const val FILE = "simplysats_settings"
        const val KEY = "language"
    }
}

object AppLocale {
    /** [base] with the locale of [choice] on its resources; [base] itself for "Follow the phone". Only the resources change, never the JVM default locale. */
    fun apply(base: Context, choice: LanguageChoice): Context {
        val locale = choice.locale ?: return base
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }

    /** Below Android 13 the activity applies the stored choice itself; from 13 the system has already applied it. */
    fun wrap(base: Context): Context =
        forceTextLocale(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) base else apply(base, AndroidLanguageStore(base).load()))

    /** A phone language outside the eight gets English, left to right, with Latin digits, whatever the phone's own locale is. */
    fun forceTextLocale(base: Context): Context {
        val first = base.resources.configuration.locales[0]
        val text = LanguageChoice.textLocale(first)
        if (text == first) return base
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(text))
        return base.createConfigurationContext(config)
    }
}
