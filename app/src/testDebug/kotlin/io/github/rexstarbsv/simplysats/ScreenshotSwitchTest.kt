// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Release builds always set FLAG_SECURE: the debug-only switch has no path that lifts it there. */
class ScreenshotSwitchTest {
    private val main = File("src/main/kotlin/io/github/rexstarbsv/simplysats")

    @Test
    fun theActivityGuardsTheFlagWithBuildConfigDebugAndNothingElseTouchesIt() {
        val activity = File(main, "MainActivity.kt").readText()
        assertTrue(activity.contains("BuildConfig.DEBUG && runCatching { intent?.getBooleanExtra(ScreenshotSwitch.EXTRA, false) == true }.getOrDefault(false)"))
        assertTrue("the build flag is tested before the extra is read", activity.indexOf("BuildConfig.DEBUG &&") < activity.indexOf("getBooleanExtra(ScreenshotSwitch.EXTRA"))
        assertEquals(1, Regex("FLAG_SECURE, WindowManager").findAll(activity).count())
        val all = main.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        for (f in all) {
            val t = f.readText()
            assertFalse("${f.name} must not clear FLAG_SECURE", t.contains("clearFlags") && t.contains("FLAG_SECURE"))
            assertFalse("${f.name} must not use setFlags(0", Regex("setFlags\\(\\s*0").containsMatchIn(t))
            if (f.name != "ScreenshotSwitch.kt" && f.name != "MainActivity.kt") assertFalse("${f.name} must not read the switch", t.contains("ScreenshotSwitch"))
        }
    }

    @Test
    fun noReleaseSourceSetOverridesIt() {
        assertFalse(File("src/release").exists())
        assertFalse(File("src/releaseEmulator").exists())
    }
}
