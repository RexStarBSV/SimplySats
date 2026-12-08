// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import inkan.Inkan
import inkan.SealV3
import io.github.rexstarbsv.simplysats.core.check.CheckerPrefill

enum class SealRole { WALLET, ADDRESS, SIGNER, RELEASE }

/** What a seal was computed from. Only public data is ever the input of a seal. */
enum class SealOrigin { ACCOUNT_KEY, ADDRESS_TEXT, SIGNER_KEY, FILE_HASH }

/**
 * What the tap-to-enlarge sheet shows for a seal: its kind, the short code, the full 64-hex anchor, and what it
 * was computed from. [subject] is the public text behind an address seal (the address itself), when the screen has it.
 * [generic] is for a seal computed from typed text under any kind (the Inkan Checker), which is never named a wallet, address,
 * signer or release seal.
 */
class SealDetails(val seal: Seal, val subject: String? = null, private val generic: Boolean = false) {
    val role: SealRole? = if (generic) null else when (seal.kind) {
        Inkan.KIND_ACCOUNT -> SealRole.WALLET
        Inkan.KIND_ADDRESS -> SealRole.ADDRESS
        Inkan.KIND_SIGNER -> SealRole.SIGNER
        Inkan.KIND_CODE -> SealRole.RELEASE
        else -> null
    }

    val origin: SealOrigin? = when (role) {
        SealRole.WALLET -> SealOrigin.ACCOUNT_KEY
        SealRole.ADDRESS -> SealOrigin.ADDRESS_TEXT
        SealRole.SIGNER -> SealOrigin.SIGNER_KEY
        SealRole.RELEASE -> SealOrigin.FILE_HASH
        null -> null
    }

    val kind: String get() = seal.kind

    /** The cell count the kind draws with: 72, 48 or 24. */
    val cells: Int get() = SealV3.resolveKind(seal.kind).first

    /** The public text the seal was computed from, as the Inkan Checker takes it (typed as text, never as binary), when the app holds it. */
    val data: String? get() = seal.datum

    /** What the "Open in Inkan Checker" button fills in: nothing for a seal made in the checker, and nothing the app does not hold. */
    val checkerPrefill: CheckerPrefill? get() = if (generic) null else seal.datum?.let { CheckerPrefill(seal.kind, it) }

    val shortCode: String get() = seal.code
    val anchor: String get() = seal.anchor

    /** The anchor in groups of eight, to read and compare on paper. */
    val anchorGroups: String get() = seal.anchor.chunked(8).joinToString(" ")
}
