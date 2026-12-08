// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import org.junit.Assume
import org.junit.Test

/** Runs [LivePayMailProof] when SIMPLYSATS_LIVE=1 is visible to the test process (Gradle hides it; use the proof's main), else skipped. */
class LivePayMailProofTest {
    @Test
    fun liveProof() {
        Assume.assumeTrue(System.getenv("SIMPLYSATS_LIVE") == "1")
        LivePayMailProof.run()
    }
}
