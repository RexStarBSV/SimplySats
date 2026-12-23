// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import io.github.rexstarbsv.simplysats.core.model.IdleTimeout
import io.github.rexstarbsv.simplysats.core.model.IdleTimeoutStore

/** The idle lock time kept in the app's preferences (a file of its own); 5 minutes until the user changes it. */
class AndroidIdleTimeoutStore(context: Context) : IdleTimeoutStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(): IdleTimeout =
        runCatching { prefs.getString(KEY, null)?.let { IdleTimeout.valueOf(it) } }.getOrNull() ?: IdleTimeout.DEFAULT

    override fun save(timeout: IdleTimeout) {
        prefs.edit().putString(KEY, timeout.name).apply()
    }

    private companion object {
        const val FILE = "simplysats_idle_lock"
        const val KEY = "timeout"
    }
}
