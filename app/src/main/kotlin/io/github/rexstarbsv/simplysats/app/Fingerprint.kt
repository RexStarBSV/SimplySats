// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.DevicePolicy
import io.github.rexstarbsv.simplysats.core.data.AppLock
import io.github.rexstarbsv.simplysats.core.vault.Refusal
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

/**
 * The fingerprint add-on, kept apart from the vault on purpose: the prompt proves a finger touched the sensor
 * (a hardware key that needs a fresh fingerprint for each use must encrypt once) and the answer reaches the screens
 * through core's SessionLock and nothing else. No key of the vault, and no part of one, is ever under it.
 *
 * Offered only where the keystore reports secure hardware for a throwaway probe key (DevicePolicy) and a strong
 * fingerprint is enrolled (androidx.biometric).
 */
class FingerprintGate(private val context: Context) {

    /** Secure hardware for keys, and a strong biometric set up on the phone. */
    fun available(): Boolean =
        DevicePolicy.mayOfferFingerprint(keystoreInSecureHardware()) &&
            BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS

    /** Makes the key that must be unlocked by a fingerprint for every use. False when it cannot be made safely. */
    fun ensureKey(): Boolean {
        if (keyExists()) {
            if (keyKept()) return true
            deleteKey()
        }
        return try {
            val b = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                b.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            } else {
                @Suppress("DEPRECATION")
                b.setUserAuthenticationValidityDurationSeconds(-1)
            }
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).apply { init(b.build()) }.generateKey()
            if (keyKept()) true else { deleteKey(); false }
        } catch (e: Exception) {
            WalletLog.warn("Fingerprint", "the fingerprint key could not be made", e)
            false
        }
    }

    fun hasKey(): Boolean = keyExists()

    fun deleteKey() {
        runCatching { KeystoreEntry.delete(KEY_ALIAS) }.onFailure { WalletLog.warn("Fingerprint", "the fingerprint key could not be removed", it) }
    }

    sealed interface Outcome {
        data object Passed : Outcome
        /** A finger that did not match; the prompt stays open for another try. */
        data object Rejected : Outcome
        /** The prompt was closed, or the sensor is locked out. Nothing is counted. */
        data object Dismissed : Outcome
        /** The key is gone (a new fingerprint was enrolled): the fingerprint cannot be used until it is turned on again. */
        data object KeyLost : Outcome
    }

    fun authenticate(activity: FragmentActivity, onOutcome: (Outcome) -> Unit) {
        val cipher = try {
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key() ?: throw IllegalStateException("no key")) }
        } catch (e: Exception) {
            deleteKey()
            onOutcome(Outcome.KeyLost)
            return
        }
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val c = result.cryptoObject?.cipher
                val ok = c != null && runCatching { c.doFinal(ByteArray(1)) }.isSuccess
                onOutcome(if (ok) Outcome.Passed else Outcome.Rejected)
            }

            override fun onAuthenticationFailed() = onOutcome(Outcome.Rejected)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onOutcome(Outcome.Dismissed)
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(activity.getString(R.string.fingerprint_prompt_title))
            .setNegativeButtonText(activity.getString(R.string.fingerprint_prompt_cancel))
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setConfirmationRequired(false)
            .build()
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
            .authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    // ── keys ────────────────────────────────────────────────────────────────────────────────────

    private fun store(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    private fun keyExists(): Boolean = store().containsAlias(KEY_ALIAS)
    private fun key(): SecretKey? = store().getKey(KEY_ALIAS, null) as? SecretKey

    private fun keyInfo(key: SecretKey): KeyInfo =
        SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE).getKeySpec(key, KeyInfo::class.java) as KeyInfo

    /** The key's own KeyInfo: inside secure hardware, with the fingerprint requirement enforced there. */
    private fun keyKept(): Boolean {
        val k = key() ?: return false
        return try {
            val info = keyInfo(k)
            @Suppress("DEPRECATION")   // getSecurityLevel replaces it from API 31; this answers on all
            DevicePolicy.mayKeepFingerprintKey(info.isInsideSecureHardware, info.isUserAuthenticationRequirementEnforcedBySecureHardware)
        } catch (e: Exception) {
            false
        }
    }

    /** KeyInfo for a throwaway probe key made the way the vault's keys are: true, false, or null when it cannot be asked. */
    private fun keystoreInSecureHardware(): Boolean? = try {
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        kg.init(
            KeyGenParameterSpec.Builder(PROBE_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        @Suppress("DEPRECATION")
        keyInfo(kg.generateKey()).isInsideSecureHardware
    } catch (e: Exception) {
        WalletLog.warn("Fingerprint", "the keystore could not be asked about secure hardware", e)
        null
    } finally {
        runCatching { store().let { if (it.containsAlias(PROBE_ALIAS)) it.deleteEntry(PROBE_ALIAS) } }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "simplysats.fingerprint.gate"
        const val PROBE_ALIAS = "simplysats.keystore.probe"
    }
}

/** The app lock with the fingerprint key made and removed alongside the switch. */
class AndroidAppLock(private val inner: AppLock, private val gate: FingerprintGate) : AppLock by inner {
    override fun setFingerprint(secret: String, on: Boolean): VaultOutcome<Unit> {
        val had = gate.hasKey()
        if (on && !gate.ensureKey()) return VaultOutcome.Refused(Refusal.KEY_UNAVAILABLE)
        val r = inner.setFingerprint(secret, on)
        val done = r is VaultOutcome.Done
        if ((on && !done && !had) || (!on && done)) gate.deleteKey()
        return r
    }
}
