// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import io.github.rexstarbsv.simplysats.core.model.HapticsStore

/** The Vibration setting kept in the app's preferences (a file of its own); on until the user turns it off. */
class AndroidHapticsStore(context: Context) : HapticsStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(): Boolean = prefs.getBoolean(KEY, true)

    override fun save(on: Boolean) {
        prefs.edit().putBoolean(KEY, on).apply()
    }

    private companion object {
        const val FILE = "simplysats_haptics"
        const val KEY = "on"
    }
}
