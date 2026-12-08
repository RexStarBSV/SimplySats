// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.data

import inkan.Inkan
import inkan.SealV3
import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.Secp256k1
import io.github.rexstarbsv.simplysats.core.model.Seal

/** Real Inkan seals (BRC-145). Every input is public: a public key, an address, a file hash. */
class InkanSealProvider : SealProvider {

    override fun wallet(accountPubKey: ByteArray): Seal {
        require(accountPubKey.size == 33 && (accountPubKey[0].toInt() == 2 || accountPubKey[0].toInt() == 3)) {
            "the wallet seal takes the 33 byte compressed account public key, nothing else"
        }
        require(runCatching { Secp256k1.decodePoint(accountPubKey) }.isSuccess) { "the wallet seal takes a point on the curve" }
        return of(Hex.encode(accountPubKey), Inkan.KIND_ACCOUNT)
    }

    override fun address(address: String): Seal {
        require(Address.scriptForP2pkhAddress(address, Keygen.ADDRESS_VERSION) != null) { "the address seal takes a mainnet P2PKH address" }
        return of(address, Inkan.KIND_ADDRESS)
    }

    override fun signer(devicePubKeyHex: String): Seal {
        val hex = devicePubKeyHex.lowercase()
        require(hex.length == 66 && hex.all { it in '0'..'9' || it in 'a'..'f' } && (hex.startsWith("02") || hex.startsWith("03"))) {
            "the signer seal takes a 33 byte compressed public key as 66 hex characters"
        }
        return of(hex, Inkan.KIND_SIGNER)
    }

    override fun file(sha256Hex: String): Seal {
        require(sha256Hex.length == 64 && sha256Hex.all { it in '0'..'9' || it in 'a'..'f' }) { "lower-case hex SHA-256" }
        return of(sha256Hex, Inkan.KIND_CODE)
    }

    private fun of(data: String, kind: String): Seal = Seal(kind, Hex.encode(Inkan.digest(data, kind)), data)

    companion object {
        /** Flat RGB888 channels of [seal], row-major, exactly as the Inkan engine renders them. */
        fun rgb(seal: Seal): IntArray = SealV3.sealRgb(inkan.Hex.decode(seal.anchor), seal.kind)

        /** The same pixels as opaque ARGB ints, row-major, with no tint applied. */
        fun argb(seal: Seal): IntArray {
            val c = rgb(seal)
            return IntArray(c.size / 3) { (0xFF shl 24) or (c[it * 3] shl 16) or (c[it * 3 + 1] shl 8) or c[it * 3 + 2] }
        }

        val canvas: Int get() = SealV3.CANVAS
    }
}
