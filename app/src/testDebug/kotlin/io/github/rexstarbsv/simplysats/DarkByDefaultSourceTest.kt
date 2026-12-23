// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dark is the default, from the first frame, and the stored choice is read with Dark as the fallback. */
class DarkByDefaultSourceTest {
    private fun res(p: String) = File("src/main/res/$p").readText()

    @Test
    fun theFirstFrameIsDarkBeforeAnyPreferenceIsRead() {
        assertTrue(res("values/colors.xml").contains("name=\"window_ground\">#120d07"))
        for (f in listOf("values/themes.xml", "values-v27/themes.xml", "values-v31/themes.xml")) {
            val t = res(f)
            assertTrue(f, t.contains("android:Theme.Material.NoActionBar") && !t.contains("Material.Light"))
            assertTrue(f, t.contains("windowLightStatusBar\">false"))
        }
    }

    @Test
    fun theStoredThemeFallsBackToDark() {
        val s = File("src/main/kotlin/io/github/rexstarbsv/simplysats/app/AndroidThemeStore.kt").readText()
        assertTrue(s.contains("?: ThemeMode.DARK"))
        assertTrue(File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/theme/Theme.kt").readText().contains("mode: ThemeMode = ThemeMode.DARK"))
        assertTrue(File("src/main/kotlin/io/github/rexstarbsv/simplysats/AppHolder.kt").readText().contains("AndroidThemeStore(app)"))
        assertFalse(File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/theme/Theme.kt").readText().contains("mode: ThemeMode = ThemeMode.SYSTEM"))
    }
}
