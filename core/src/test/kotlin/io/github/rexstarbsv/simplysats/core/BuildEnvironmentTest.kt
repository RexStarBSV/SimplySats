// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertTrue

/** Signing values and build-changing variables of the shell that started Gradle never reach the unit tests. */
class BuildEnvironmentTest {
    private val received = setOf("SIMPLYSATS_REGTEST", "SIMPLYSATS_REGTEST_RPC", "SIMPLYSATS_WRITE_GOLD", "SIMPLYSATS_GRADLE_TESTS")

    @Test
    fun noSigningValueOrOtherSimplysatsVariableIsInTheTestEnvironment() {
        val leaked = System.getenv().keys.filter { it.startsWith("SIMPLYSATS_") && it !in received }
        assertTrue(leaked.isEmpty(), "the test process sees $leaked")
    }

    @Test
    fun noVariableThatChangesTheNativeBuildIsInTheTestEnvironment() {
        val leaked = System.getenv().keys.filter { it == "RUSTFLAGS" || it == "RUSTC_WRAPPER" || it == "CARGO_ENCODED_RUSTFLAGS" }
        assertTrue(leaked.isEmpty(), "the test process sees $leaked")
    }
}
