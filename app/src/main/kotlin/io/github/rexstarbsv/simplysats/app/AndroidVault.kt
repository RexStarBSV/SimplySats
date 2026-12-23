// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import io.github.rexstarbsv.simplysats.core.KeystoreFailure
import io.github.rexstarbsv.simplysats.core.vault.KeyAbsent
import io.github.rexstarbsv.simplysats.core.vault.VaultFiles
import io.github.rexstarbsv.simplysats.core.vault.VaultKeys
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.SecureRandom
import java.security.UnrecoverableKeyException
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/** The vault's files under one private folder. A path may not climb out of it. */
class FileVaultFiles(private val root: File) : VaultFiles {
    private fun at(path: String): File {
        require(path.isNotEmpty() && path.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "bad path" }
        return File(root, path)
    }

    override fun read(path: String): ByteArray? = at(path).takeIf { it.isFile }?.readBytes()

    override fun exists(path: String): Boolean = at(path).isFile

    /** Absent only when the system itself says there is no such file or folder; any other failure of the look is not an answer. */
    override fun provenAbsent(path: String): Boolean = try {
        Os.stat(at(path).path)
        false
    } catch (e: ErrnoException) {
        e.errno == OsConstants.ENOENT || e.errno == OsConstants.ENOTDIR
    }

    /** Every name that is not a proven folder: an entry whose look fails stays in the list, so a seed that cannot be looked at is never missing. Null when the folder cannot be listed. */
    override fun allNames(dir: String): List<String>? {
        val d = at(dir)
        return d.list()?.filter { !File(d, it).isDirectory }?.sorted()
    }

    /**
     * A temp file, synced, renamed over the old one, and then the folder synced too: without that, a power cut right after
     * the rename can bring the old file back (an old PIN that still works and a new one that does not).
     */
    override fun write(path: String, bytes: ByteArray) {
        val target = at(path)
        val parent = target.parentFile!!
        val newDirs = generateSequence(parent) { it.parentFile }.takeWhile { !it.exists() && it != root.parentFile }.toList()
        parent.mkdirs()
        val tmp = File(parent, target.name + TMP)
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        check(tmp.renameTo(target)) { "could not persist $path" }
        syncDir(parent)
        newDirs.forEach { dir -> dir.parentFile?.let { syncDir(it) } }
    }

    override fun names(dir: String): List<String> =
        at(dir).listFiles()?.filter { it.isFile && !it.name.endsWith(TMP) }?.map { it.name }?.sorted() ?: emptyList()

    override fun dirs(dir: String): List<String> =
        at(dir).listFiles()?.filter { it.isDirectory }?.map { it.name }?.sorted() ?: emptyList()

    /**
     * Overwrites what it can, then removes [dir] and everything in it. This does NOT reach the old blocks on flash (the
     * phone's wear levelling keeps them); the real erase is that the Keystore key is deleted, which the vault does at the
     * same time. The overwrite is a courtesy.
     */
    override fun deleteTree(dir: String) {
        val d = at(dir)
        d.walkBottomUp().forEach { f ->
            if (f.isFile) {
                val size = f.length().toInt().coerceAtMost(MAX_SHRED)
                runCatching {
                    FileOutputStream(f).use { out ->
                        out.write(ByteArray(size).also { SecureRandom().nextBytes(it) })
                        out.fd.sync()
                    }
                }
            }
            f.delete()
        }
        d.parentFile?.let { syncDir(it) }
    }

    override fun deleteFile(path: String) {
        val f = at(path)
        if (!f.isFile) return
        runCatching {
            FileOutputStream(f).use { out ->
                out.write(ByteArray(f.length().toInt().coerceAtMost(MAX_SHRED)).also { SecureRandom().nextBytes(it) })
                out.fd.sync()
            }
        }
        check(f.delete()) { "could not remove $path" }
        f.parentFile?.let { syncDir(it) }
    }

    /** fsync of a folder, so that a rename or a removal in it survives a power cut. A file system that refuses is not an error here. */
    private fun syncDir(dir: File) {
        try {
            val fd = Os.open(dir.path, OsConstants.O_RDONLY, 0)
            try {
                Os.fsync(fd)
            } finally {
                Os.close(fd)
            }
        } catch (e: ErrnoException) {
            // the rename or removal itself is done; only its durability could not be asked for
        }
    }

    private companion object {
        const val TMP = ".tmp"
        const val MAX_SHRED = 1 shl 20
    }
}

/**
 * Keys in the Android Keystore: non-exportable, in the secure hardware where the phone has it (StrongBox first, the TEE
 * otherwise), needing no screen lock and no fingerprint, so the app works on a phone that has neither. They are not bound to a
 * user authentication: the PIN or password is the root of the vault. AES-256-GCM keys wrap the wallets' files. One HMAC-SHA256
 * key is applied to every guess of the lock, so a guess cannot be checked without this phone's hardware.
 */
class AndroidKeystoreKeys(private val context: Context) : VaultKeys {
    private fun store(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    override fun get(alias: String): SecretKey? = store().getKey(alias, null) as? SecretKey

    override fun has(alias: String): Boolean = try {
        store().getKey(alias, null) != null
    } catch (e: UnrecoverableKeyException) {
        if (KeystoreFailure.keyErased(e)) false else throw e
    }

    override fun create(alias: String): SecretKey = generate(KeyProperties.KEY_ALGORITHM_AES, alias) { strongBox ->
        builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT, strongBox)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
    }

    override fun createMac(alias: String) {
        generate(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, alias) { strongBox ->
            builder(alias, KeyProperties.PURPOSE_SIGN, strongBox).setDigests(KeyProperties.DIGEST_SHA256).build()
        }
    }

    override fun mac(alias: String, data: ByteArray): ByteArray {
        val key = store().getKey(alias, null) ?: throw KeyAbsent("the lock key is gone")
        return Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal(data)
    }

    override fun delete(alias: String) {
        if (store().containsAlias(alias)) KeystoreEntry.delete(alias)
    }

    /**
     * StrongBox first, where the phone says it has one. Some phones fail StrongBox generation with a provider or keystore error
     * rather than StrongBoxUnavailableException, so any failure there falls back to the TEE.
     */
    private fun generate(algorithm: String, alias: String, spec: (strongBox: Boolean) -> KeyGenParameterSpec): SecretKey {
        val kg = KeyGenerator.getInstance(algorithm, ANDROID_KEYSTORE)
        if (hasStrongBox()) {
            try {
                kg.init(spec(true))
                return kg.generateKey()
            } catch (e: Exception) {
                runCatching { delete(alias) }
            }
        }
        kg.init(spec(false))
        return kg.generateKey()
    }

    private fun hasStrongBox(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)

    private fun builder(alias: String, purposes: Int, strongBox: Boolean): KeyGenParameterSpec.Builder {
        val b = KeyGenParameterSpec.Builder(alias, purposes)
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) b.setIsStrongBoxBacked(true)
        return b
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}
