// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

/** Where the theme choice is kept, so it survives a restart. Nothing chosen yet means Dark. */
interface ThemeStore {
    fun load(): ThemeMode
    fun save(mode: ThemeMode)
}

class MemoryThemeStore(var value: ThemeMode = ThemeMode.DARK) : ThemeStore {
    override fun load(): ThemeMode = value
    override fun save(mode: ThemeMode) { value = mode }
}
