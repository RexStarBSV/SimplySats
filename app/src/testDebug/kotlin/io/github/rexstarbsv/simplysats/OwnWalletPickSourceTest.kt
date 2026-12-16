// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source check (there is no device here): picking an own wallet may run a network pass, so it never runs on the main thread. */
class OwnWalletPickSourceTest {
    private val send = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/SendScreens.kt").readText()

    @Test
    fun theOwnWalletPickAndItsConfirmRunOffTheMainThread() {
        assertTrue(send.contains("offMain { vm.chooseOwnWallet(it) }"))
        assertTrue(send.contains("offMain { vm.confirmOwnWallet() }"))
        assertFalse(send.contains("{ vm.chooseOwnWallet(it) } },\n"))
        assertFalse(Regex("""TextButton\(\{ vm\.confirmOwnWallet\(\) \}\)""").containsMatchIn(send))
    }
}
