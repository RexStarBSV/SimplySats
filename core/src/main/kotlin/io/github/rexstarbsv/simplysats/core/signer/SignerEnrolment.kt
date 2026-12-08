// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.signer

/**
 * What a level 3 wallet remembers about the offline signer it was enrolled with: the phone instance key's public half
 * (it only names the entry), the account reference, the device identity key, the label the wallet carried in the invite
 * and the name the device gave itself. All public. Stored sealed beside the wallet record (`signer.json`, version 1).
 */
class SignerEnrolment(
    val instance: String,
    val accountRef: String,
    val device: String,
    val label: String,
    val name: String,
) {
    override fun toString(): String = "SignerEnrolment(hidden)"
}

/**
 * The key check of a pairing: this phone's challenge text and the signer's answer to it (`challenge_sha256`, `pubkey`,
 * `signature`). The vault verifies it against the wallet's own xpub before it lets a level 1 seed go for a signer.
 */
class KeyCheckProof(val challenge: String, val response: Map<String, Any?>) {
    override fun toString(): String = "KeyCheckProof(hidden)"
}
