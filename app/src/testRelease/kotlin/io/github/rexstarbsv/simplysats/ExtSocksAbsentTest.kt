// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.app.TorService
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ExtSocksAbsentTest {
    @Test
    fun theReleaseBuildHasNoExternalProxyCodeAndNothingInstallsOne() {
        for (name in listOf("ExtSocks", "ExtSocksProvider")) {
            assertFailsWith<ClassNotFoundException> { Class.forName("io.github.rexstarbsv.simplysats.app.$name") }
        }
        assertNull(TorService.externalProxy)
    }
}
