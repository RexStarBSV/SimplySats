// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The fingerprint rules take no API level: at every one, only a KeyInfo that positively says "secure hardware" lets a fingerprint
 * copy exist.
 */
class DevicePolicyTest {
    @Test fun fingerprint_is_offered_only_when_the_probe_key_is_in_secure_hardware() {
        // The rule takes no API level, so it is the same on every version by construction.
        assertTrue(DevicePolicy.mayOfferFingerprint(true), "in hardware")
        assertFalse(DevicePolicy.mayOfferFingerprint(false), "in software")
        assertFalse(DevicePolicy.mayOfferFingerprint(null), "unreadable")
    }

    @Test fun the_fingerprint_key_is_kept_only_when_both_answers_say_hardware() {
        val answers = listOf(true, false, null)
        for (inside in answers) for (enforced in answers) {
            val kept = DevicePolicy.mayKeepFingerprintKey(inside, enforced)
            assertEquals(inside == true && enforced == true, kept, "inside=$inside, enforced=$enforced")
        }
    }
}
