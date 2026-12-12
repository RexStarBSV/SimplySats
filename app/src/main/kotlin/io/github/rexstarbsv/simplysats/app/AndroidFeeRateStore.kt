// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import io.github.rexstarbsv.simplysats.core.model.FeeRate
import io.github.rexstarbsv.simplysats.core.model.FeeRateStore

/** The app-wide default fee choice kept in the app's preferences (a file of its own); the standard rate until the user changes it. */
class AndroidFeeRateStore(context: Context) : FeeRateStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(): FeeRate =
        prefs.getString(KEY, null)?.let { name -> runCatching { FeeRate.valueOf(name) }.getOrNull() } ?: FeeRate.DEFAULT

    override fun save(rate: FeeRate) {
        prefs.edit().putString(KEY, rate.name).apply()
    }

    private companion object {
        const val FILE = "simplysats_fee"
        const val KEY = "rate"
    }
}
