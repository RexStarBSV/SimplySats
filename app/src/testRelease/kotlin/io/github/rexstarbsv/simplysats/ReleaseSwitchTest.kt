// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import kotlin.test.Test
import kotlin.test.assertFalse

/** Runs against the release build's own generated BuildConfig, so the real switch is pinned, not a copy of it. */
class ReleaseSwitchTest {
    @Test
    fun `the release build has level 3 switched off`() {
        assertFalse(BuildConfig.LEVEL3_ENABLED, "level 3 stays off in release until the owner says otherwise")
        assertFalse(BuildConfig.DEBUG)
    }
}
