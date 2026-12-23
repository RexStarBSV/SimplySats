// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.MemoryThemeStore
import io.github.rexstarbsv.simplysats.core.model.ThemeMode
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import kotlin.test.Test
import kotlin.test.assertEquals

class ThemeDefaultTest {
    @Test
    fun anUnsetThemeIsDarkAndAChosenOneIsKept() {
        val env = TestEnv(seeded = 1)
        val store = MemoryThemeStore()
        assertEquals(ThemeMode.DARK, SettingsViewModel(env.services, themeStore = store).state.theme)
        val vm = SettingsViewModel(env.services, themeStore = store)
        vm.setTheme(ThemeMode.LIGHT)
        assertEquals(ThemeMode.LIGHT, SettingsViewModel(env.services, themeStore = store).state.theme)
        vm.setTheme(ThemeMode.SYSTEM)
        assertEquals(ThemeMode.SYSTEM, SettingsViewModel(env.services, themeStore = store).state.theme)
    }

    @Test
    fun theThreeChoicesAreStillOffered() {
        assertEquals(listOf(ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK), ThemeMode.values().toList())
    }
}
