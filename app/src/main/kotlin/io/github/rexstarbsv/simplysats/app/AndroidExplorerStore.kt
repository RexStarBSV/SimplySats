// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import io.github.rexstarbsv.simplysats.core.explorer.ExplorerSettings
import io.github.rexstarbsv.simplysats.core.explorer.ExplorerStore

/** The block explorer setting kept in the app's preferences (a file of its own); off, with no address, until the user sets it. */
class AndroidExplorerStore(context: Context) : ExplorerStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun loadEnabled(): Boolean = prefs.getBoolean(KEY_ON, false)
    override fun loadTemplate(): String = prefs.getString(KEY_TEMPLATE, "").orEmpty()

    override fun save(enabled: Boolean, template: String) {
        prefs.edit().putBoolean(KEY_ON, enabled).putString(KEY_TEMPLATE, template).apply()
    }

    companion object {
        private const val FILE = "simplysats_explorer"
        private const val KEY_ON = "on"
        private const val KEY_TEMPLATE = "template"

        @Volatile private var shared: ExplorerSettings? = null

        /** The one settings object of the process, so the menu and the transaction details read the same choice. */
        fun settings(context: Context): ExplorerSettings =
            shared ?: synchronized(this) { shared ?: ExplorerSettings(AndroidExplorerStore(context)).also { shared = it } }
    }
}
