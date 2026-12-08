// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.model.ColdLevel

/**
 * A wallet that holds spendable keys (level 1) is created or restored only on Android 11 (API 30) and newer.
 * On API 24 to 29 the app refuses and offers a watch-only wallet. Levels 2 and 3 keep no key on the phone
 * and are open on every supported version.
 */
object LevelGate {
    const val MIN_SDK_FOR_KEYS = 30

    fun mayHoldKeys(sdk: Int): Boolean = sdk >= MIN_SDK_FOR_KEYS

    fun allows(level: ColdLevel, sdk: Int): Boolean = level != ColdLevel.ONE || mayHoldKeys(sdk)
}
