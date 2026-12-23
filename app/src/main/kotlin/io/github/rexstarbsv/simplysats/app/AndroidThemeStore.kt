// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import io.github.rexstarbsv.simplysats.core.model.ThemeMode
import io.github.rexstarbsv.simplysats.core.model.ThemeStore

/** The theme choice kept in the app's preferences (a file of its own); Dark until the user chooses another. */
class AndroidThemeStore(context: Context) : ThemeStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(): ThemeMode =
        runCatching { prefs.getString(KEY, null)?.let { ThemeMode.valueOf(it) } }.getOrNull() ?: ThemeMode.DARK

    override fun save(mode: ThemeMode) {
        prefs.edit().putString(KEY, mode.name).apply()
    }

    private companion object {
        const val FILE = "simplysats_theme"
        const val KEY = "mode"
    }
}
