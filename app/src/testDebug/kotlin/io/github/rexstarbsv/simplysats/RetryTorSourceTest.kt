// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every Retry after a failed Tor start reaches the code that starts Tor again (there is no device here). */
class RetryTorSourceTest {
    private val main = File("src/main/kotlin/io/github/rexstarbsv/simplysats")

    @Test
    fun theHomeRetryOfAScanStartsTorAgainBeforeThePass() {
        val holder = File(main, "AppHolder.kt").readText()
        val sync = holder.substringAfter("fun sync()").substringBefore("init {")
        assertTrue(sync.contains("services.wallets.retryRoute()"))
        assertTrue(sync.indexOf("retryRoute()") < sync.indexOf("hub.refresh(id)"))
        assertTrue(sync.contains("torControl.awaitStarted()"))
    }

    @Test
    fun theFooterRetryAndTheNetworkScreenRetryStartTorAgain() {
        val home = File(main, "ui/HomeScreen.kt").readText()
        assertTrue(home.contains("st.offline -> QuietButton(stringResource(R.string.retry), { vm.retry() })"))
        val root = File(main, "ui/AppRoot.kt").readText()
        assertTrue(root.contains("onRetry = { services.wallets.retryRoute() }"))
        val ui = File(main, "ui/NetworkUi.kt").readText()
        assertTrue(ui.contains("if (failed) AppButton(stringResource(R.string.retry), onRetry"))
    }
}
