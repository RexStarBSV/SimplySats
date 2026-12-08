// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * What the app asks of a phone's Keystore, apart from Android so a JVM test can pin every case
 * (DevicePolicyTest). The fingerprint copy of the seed bypasses Argon2id entirely, so fingerprint
 * unlock is offered only where the keystore says its key is in secure hardware
 * ([mayOfferFingerprint], [mayKeepFingerprintKey]), at every API level.
 */
object DevicePolicy {
    /** Whether Setup may offer fingerprint unlock, from what KeyInfo said about a throwaway probe
     *  key ([probeInSecureHardware], null when the keystore could not be asked): only a positive
     *  "secure hardware", at every API level. */
    fun mayOfferFingerprint(probeInSecureHardware: Boolean?): Boolean = probeInSecureHardware == true

    /** Whether the fingerprint key itself may be kept, from its own KeyInfo: it must be inside
     *  secure hardware AND have its fingerprint requirement enforced there, at every API level;
     *  otherwise it is deleted and the passphrase alone opens the seed. */
    fun mayKeepFingerprintKey(inSecureHardware: Boolean?, authEnforcedInHardware: Boolean?): Boolean =
        inSecureHardware == true && authEnforcedInHardware == true
}
