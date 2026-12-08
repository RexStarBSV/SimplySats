// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Secp256k1
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.Collected
import io.github.rexstarbsv.simplysats.core.signer.FrameCollector
import io.github.rexstarbsv.simplysats.core.signer.KeyCheckProof
import io.github.rexstarbsv.simplysats.core.signer.PairPart
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment
import io.github.rexstarbsv.simplysats.core.signer.SignerExport
import io.github.rexstarbsv.simplysats.core.signer.SignerInvite
import io.github.rexstarbsv.simplysats.core.signer.SignerProblem
import io.github.rexstarbsv.simplysats.core.signer.SignerWire
import io.github.rexstarbsv.simplysats.core.signer.SignerWireException
import java.math.BigInteger
import java.security.SecureRandom

/**
 * Pairing an offline signer, level 3 (new, or restored with an existing signer: the steps are the same), in two exchanges
 * of the camera and three steps on the phone: the phone shows an invite that already carries the key check challenge, the
 * signer shows one code with its export and the signed key check, the owner compares the device seal and the wallet seal on
 * both screens. Only after the seals are confirmed is the wallet made (an xpub, nothing else).
 */
enum class EnrolStep {
    /** Step 1: the invite is shown as an animated QR; the wallet's name is the label it carries. */
    INVITE,

    /** Step 2: the signer's code (export and key check together) is scanned; it moves to the seals by itself when it reads. */
    SCAN,

    /** Step 3: the device seal and the wallet seal, to compare on both screens. */
    COMPARE,

    /** The key check failed: the two unlocks did not open the same seed. The wallet was NOT created. */
    FAILED,
}

data class EnrolState(
    val step: EnrolStep = EnrolStep.INVITE,
    val label: String = "",
    val frames: List<String> = emptyList(),
    val frame: Int = 0,
    val scanHave: Int = 0,
    val scanTotal: Int = 0,
    /** Why a scanned frame, or a whole payload, was refused (the step stays; the owner scans again). */
    val frameProblem: AnimatedQr.Problem? = null,
    val problem: SignerProblem? = null,
    /** Which part of the signer's code the [problem] is in. */
    val part: PairPart? = null,
    val deviceName: String = "",
    val deviceSeal: Seal? = null,
    val walletSeal: Seal? = null,
    val deviceSealMatches: Boolean = false,
    val walletSealMatches: Boolean = false,
    val saveFailed: Boolean = false,
    /** Pairing an existing wallet: the signer holds another seed (its wallet seal is not this wallet's). The step stays. */
    val wrongWallet: Boolean = false,
    /** This app is a cloner copy: nothing is paired. */
    val copyRefused: Boolean = false,
) {
    val frameLabel: String get() = if (frames.isEmpty()) "" else "${frame + 1}/${frames.size}"

    /** 1, 2 or 3: the step the phone's own progress line shows. */
    val stepNumber: Int get() = when (step) {
        EnrolStep.INVITE -> 1
        EnrolStep.SCAN -> 2
        EnrolStep.COMPARE, EnrolStep.FAILED -> 3
    }
}

/** "Change cold level" to 3 with the same words: the seal this wallet has, and what takes the paired xpub and enrolment instead of a new wallet. */
class Pairing(val walletSeal: Seal, val onPaired: (xpub: String, signer: SignerEnrolment, proof: KeyCheckProof) -> Unit)

class SignerEnrolViewModel(
    private val s: Services,
    private val random: java.util.Random = SecureRandom(),
    private val onCreated: (WalletInfo) -> Unit = {},
    private val pairing: Pairing? = null,
): Store<EnrolState>(EnrolState()), Wipeable {
    private var invite: SignerInvite? = null
    private var export: SignerExport? = null
    private var nonce: String = ""
    private var issued: Long = 0
    private val collector = FrameCollector()

    /** Starts (or starts again) with a fresh instance key, a fresh account reference and a fresh key check challenge. */
    fun begin(label: String = DEFAULT) {
        collector.reset()
        if (s.copyGate.refuses) {
            invite = null
            export = null
            state = EnrolState(copyRefused = true)
            return
        }
        export = null
        val name = clean(label)
        val instance = Hex.encode(Secp256k1.pubKey(randomScalar()))
        invite = SignerInvite(instance, "std-" + Hex.encode(ByteArray(4).also { random.nextBytes(it) }), name, name)
        freshChallenge()
        state = EnrolState(step = EnrolStep.INVITE, label = name, frames = inviteFrames())
    }

    /** A new nonce, issued now: the challenge of the invite is never reused for a second showing. */
    private fun freshChallenge() {
        nonce = Hex.encode(ByteArray(16).also { random.nextBytes(it) })
        issued = s.clock() / 1000
    }

    private fun challenge(): String {
        val inv = invite!!
        return SignerWire.challengeText(inv.accountLabel, nonce, issued, issued + SignerWire.KEYCHECK_WINDOW_SECONDS)
    }

    /** The label is ASCII text of at most 40 characters: it is part of what the signer signs, and must read the same on both sides. */
    fun setLabel(text: String) {
        val old = invite ?: return
        if (state.step != EnrolStep.INVITE) return
        val name = clean(text, allowEmpty = true)
        invite = SignerInvite(old.instance, old.accountRef, name.ifEmpty { DEFAULT }, name.ifEmpty { DEFAULT })
        update { it.copy(label = name, frames = inviteFrames(), frame = 0) }
    }

    private fun clean(text: String, allowEmpty: Boolean = false): String =
        text.filter { it.code in 0x20..0x7e }.trim().take(40).let { if (it.isEmpty() && !allowEmpty) DEFAULT else it }

    private fun inviteFrames(): List<String> = AnimatedQr.frames(SignerWire.inviteText(invite!!, challenge()).toByteArray(Charsets.UTF_8))

    private fun randomScalar(): BigInteger {
        while (true) {
            val k = BigInteger(1, ByteArray(32).also { random.nextBytes(it) })
            if (k.signum() > 0 && k < Secp256k1.N) return k
        }
    }

    fun tickFrame() {
        if (state.frames.size > 1) update { it.copy(frame = (it.frame + 1) % it.frames.size) }
    }

    /** Back to the invite (the signer did not read it): the same instance key, a new key check challenge. */
    fun showInviteAgain() {
        if (invite == null || state.step != EnrolStep.SCAN) return
        collector.reset()
        freshChallenge()
        update {
            it.copy(
                step = EnrolStep.INVITE, frames = inviteFrames(), frame = 0, scanHave = 0, scanTotal = 0,
                problem = null, part = null, frameProblem = null,
            )
        }
    }

    /** The invite was shown to the signer: now its code is scanned. */
    fun inviteShown() {
        if (state.step != EnrolStep.INVITE) return
        collector.reset()
        update {
            it.copy(step = EnrolStep.SCAN, scanHave = 0, scanTotal = 0, frames = emptyList(), frame = 0, frameProblem = null, problem = null, part = null, wrongWallet = false)
        }
    }

    /** The camera read one QR text: a frame of the signer's code. When the last one is in, the code is checked and the step moves on. */
    @Synchronized
    fun scanned(text: String) {
        if (state.step != EnrolStep.SCAN || s.copyGate.refuses) return
        when (val r = collector.add(text)) {
            is Collected.Progress -> update { it.copy(scanHave = r.have, scanTotal = r.total, frameProblem = null, problem = null, part = null) }
            is Collected.Rejected -> {
                if (r.problem == AnimatedQr.Problem.NOT_A_FRAME) return
                update { it.copy(scanHave = 0, scanTotal = 0, frameProblem = r.problem, problem = null, part = null) }
            }
            is Collected.Complete -> pairingScanned(r.payload)
        }
    }

    private fun pairingScanned(bytes: ByteArray) {
        val inv = invite ?: return
        val read = try {
            SignerWire.readPairing(bytes, inv, challenge())
        } catch (e: SignerWireException) {
            if (e.part == PairPart.KEY_CHECK && e.problem != SignerProblem.BAD_MEMBERS && e.problem != SignerProblem.BAD_VALUE) {
                // The two unlocks did not open the same seed. No wallet is made.
                export = null
                return update {
                    it.copy(step = EnrolStep.FAILED, scanHave = 0, scanTotal = 0, problem = e.problem, part = e.part, frames = emptyList(), frameProblem = null)
                }
            }
            return update { it.copy(scanHave = 0, scanTotal = 0, problem = e.problem, part = e.part, frameProblem = null) }
        }
        if (pairing != null && s.seals.wallet(read.accountPub) != pairing.walletSeal) {
            return update { it.copy(scanHave = 0, scanTotal = 0, problem = null, frameProblem = null, wrongWallet = true) }
        }
        export = read
        update {
            it.copy(
                step = EnrolStep.COMPARE, scanHave = 0, scanTotal = 0, problem = null, part = null, frameProblem = null, deviceName = read.name,
                deviceSeal = s.seals.signer(read.deviceHex), walletSeal = s.seals.wallet(read.accountPub),
                deviceSealMatches = false, walletSealMatches = false, saveFailed = false,
            )
        }
    }

    fun setSealsMatch(device: Boolean, wallet: Boolean) {
        if (state.step == EnrolStep.COMPARE) update { it.copy(deviceSealMatches = device, walletSealMatches = wallet) }
    }

    /** Both seals were compared on both screens and match: only now is the wallet made. */
    fun confirmSeals() {
        val st = state
        val ex = export
        val inv = invite
        if (s.copyGate.refuses || st.step != EnrolStep.COMPARE || !st.deviceSealMatches || !st.walletSealMatches || ex == null || inv == null) return
        val enrolment = SignerEnrolment(inv.instance, inv.accountRef, ex.deviceHex, inv.accountLabel, ex.name)
        if (pairing != null) {
            val keyCheck = ex.keyCheck ?: return update { it.copy(saveFailed = true) }
            return pairing.onPaired(ex.xpub, enrolment, KeyCheckProof(challenge(), keyCheck))
        }
        val wallet = s.wallets.addSigner(ex.xpub, enrolment, inv.accountLabel)
        if (wallet == null) return update { it.copy(saveFailed = true) }
        update { it.copy(saveFailed = false) }
        onCreated(wallet)
    }

    /** Throws away everything: nothing was saved before the seals were confirmed. */
    fun reset() {
        collector.reset()
        invite = null
        export = null
        nonce = ""
        state = EnrolState()
    }

    override fun wipe() = reset()

    private companion object {
        const val DEFAULT = "Level 3 wallet"
    }
}
