// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.release

import inkan.Inkan
import inkan.SealV3
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.model.Seal
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** The release seal of a file (Inkan SPEC 7.1): the Inkan of the lower-case hex SHA-256 of its bytes, kind `code`. */
class ReleaseSeal(val fileName: String, val sha256: String, val seal: Seal) {

    fun sidecarJson(): String = buildString {
        append("{\n")
        append("  \"file\": ").append(quote(fileName)).append(",\n")
        append("  \"sha256\": \"").append(sha256).append("\",\n")
        append("  \"kind\": \"").append(Inkan.KIND_CODE).append("\",\n")
        append("  \"anchor\": \"").append(seal.anchor).append("\",\n")
        append("  \"code\": \"").append(seal.fullCode).append("\",\n")
        append("  \"short_code\": \"").append(seal.code).append("\",\n")
        append("  \"seal_version\": ").append(SealV3.SEAL_VERSION).append("\n")
        append("}\n")
    }

    /** The seal picture as a PNG with the code and kind embedded. */
    fun taggedPng(): ByteArray = SealV3.sealPng(Hex.decode(seal.anchor), seal.kind, tag = true)

    companion object {
        const val SIDECAR_SUFFIX = ".inkan.json"
        const val PNG_SUFFIX = ".inkan.png"

        fun hashHex(input: InputStream): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(65536)
            input.use { s ->
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return Hex.encode(md.digest())
        }

        fun of(fileName: String, input: InputStream): ReleaseSeal {
            val h = hashHex(input)
            return ReleaseSeal(fileName, h, InkanSealProvider().file(h))
        }

        fun of(file: File): ReleaseSeal = of(file.name, file.inputStream())

        /** Writes the sidecar and the tagged picture next to [apk]. */
        fun write(apk: File): ReleaseSeal {
            val r = of(apk)
            File(apk.path + SIDECAR_SUFFIX).writeText(r.sidecarJson())
            File(apk.path + PNG_SUFFIX).writeBytes(r.taggedPng())
            return r
        }

        /** Recomputes from [apk] and compares with the sidecar next to it, on the full anchor. Returns the problems. */
        fun check(apk: File): List<String> {
            val side = File(apk.path + SIDECAR_SUFFIX)
            val png = File(apk.path + PNG_SUFFIX)
            if (!side.isFile) return listOf("${apk.name}: sidecar missing")
            val r = of(apk)
            val problems = mutableListOf<String>()
            if (side.readText() != r.sidecarJson()) problems += "${apk.name}: sidecar does not match the file"
            if (!png.isFile || !png.readBytes().contentEquals(r.taggedPng())) problems += "${apk.name}: seal image does not match the file"
            return problems
        }

        private fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

        @JvmStatic
        fun main(args: Array<String>) {
            val apks = args.map { File(it) }
            require(apks.isNotEmpty()) { "usage: ReleaseSeal <apk>..." }
            val refused = apks.mapNotNull { ApkSigning.refusal(it) }
            if (refused.isNotEmpty()) throw IllegalStateException("Refusing to seal:\n" + refused.joinToString("\n"))
            val problems = mutableListOf<String>()
            for (apk in apks) {
                val r = write(apk)
                println("${apk.name}  sha256 ${r.sha256}  ${r.seal.fullCode}")
                problems += check(apk)
            }
            if (problems.isNotEmpty()) throw IllegalStateException(problems.joinToString("\n"))
        }
    }
}
