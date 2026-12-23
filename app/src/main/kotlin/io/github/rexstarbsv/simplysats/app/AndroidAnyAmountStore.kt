// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import io.github.rexstarbsv.simplysats.core.model.AnyAmountStore

/** The "Receive any amount" choice kept in the app's preferences (a file of its own); off until the user ticks it. */
class AndroidAnyAmountStore(context: Context) : AnyAmountStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(): Boolean = prefs.getBoolean(KEY, false)

    override fun save(on: Boolean) {
        prefs.edit().putBoolean(KEY, on).apply()
    }

    private companion object {
        const val FILE = "simplysats_any_amount"
        const val KEY = "on"
    }
}
