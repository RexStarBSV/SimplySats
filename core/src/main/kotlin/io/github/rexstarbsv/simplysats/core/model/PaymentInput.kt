// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import io.github.rexstarbsv.simplysats.core.paymail.PayMailName

sealed interface PaymentInput {
    data class Address(val address: String) : PaymentInput
    data class Uri(val address: String, val sats: Long?) : PaymentInput
    data class PayMail(val handle: String) : PaymentInput
    data object Invalid : PaymentInput

    companion object {
        private const val B58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"

        /** Shape check only. The checksum check is done by the key code. */
        fun looksLikeAddress(s: String): Boolean =
            s.length in 26..35 && s[0] == '1' && s.all { it in B58 }

        fun parse(raw: String): PaymentInput {
            val text = raw.trim()
            if (text.isEmpty()) return Invalid
            if (text.startsWith("bitcoin:", ignoreCase = true)) {
                val body = text.substring(8)
                val addr = body.substringBefore('?')
                if (!looksLikeAddress(addr)) return Invalid
                var sats: Long? = null
                if (body.contains('?')) {
                    for (pair in body.substringAfter('?').split('&')) {
                        if (pair.substringBefore('=') == "amount") {
                            sats = Amounts.parse(pair.substringAfter('=', ""), AmountUnit.BSV) ?: return Invalid
                        }
                    }
                }
                return Uri(addr, sats)
            }
            if (looksLikeAddress(text)) return Address(text)
            val handle = raw.trim { it == ' ' || it == '\t' || it == '\r' || it == '\n' }
            if (isPayMail(handle)) return PayMail(handle.lowercase())
            return Invalid
        }

        private fun isPayMail(s: String): Boolean {
            val name = PayMailName.parse(s) ?: return false
            return name.domain.contains('.')
        }

        fun buildUri(address: String, sats: Long?): String =
            if (sats == null || sats <= 0) {
                "bitcoin:$address"
            } else {
                "bitcoin:$address?amount=" + Amounts.formatPlain(sats, AmountUnit.BSV).trimEnd('0').trimEnd('.')
            }
    }
}
