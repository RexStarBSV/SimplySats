// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Source check: Home shows the battery saver hint under the static receive code, and only when a code is shown. */
class HomeBatteryHintSourceTest {
    @Test
    fun homeShowsTheHintOnceWhenItHasAReceiveCode() {
        val home = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/HomeScreen.kt").readText()
        assertEquals(1, Regex("""if \(vm\.qrPayload != null\) BatterySaverHint\(\)""").findAll(home).count())
    }
}
