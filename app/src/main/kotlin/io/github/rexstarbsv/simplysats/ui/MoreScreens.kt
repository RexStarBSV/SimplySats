// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Create
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.net.NetworkMode
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.rexstarbsv.simplysats.core.release.AboutRelease
import io.github.rexstarbsv.simplysats.core.release.RELEASES_URL
import io.github.rexstarbsv.simplysats.core.release.ReleaseAction
import io.github.rexstarbsv.simplysats.core.release.ReleaseChannel
import io.github.rexstarbsv.simplysats.core.release.ReleaseChoice
import io.github.rexstarbsv.simplysats.core.release.ReleaseLink
import io.github.rexstarbsv.simplysats.ApkIdentity
import io.github.rexstarbsv.simplysats.BuildConfig
import io.github.rexstarbsv.simplysats.app.readCopyFacts
import io.github.rexstarbsv.simplysats.core.guard.CopyVerdict
import io.github.rexstarbsv.simplysats.core.guard.CopyWhy
import io.github.rexstarbsv.simplysats.readApkIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.vm.BackupViewModel
import io.github.rexstarbsv.simplysats.core.vm.EraseError
import io.github.rexstarbsv.simplysats.core.vm.EraseViewModel
import io.github.rexstarbsv.simplysats.core.vm.MoreRow
import io.github.rexstarbsv.simplysats.core.vm.MoreViewModel
import io.github.rexstarbsv.simplysats.core.vm.UnlockError

@Composable
fun MoreScreen(vm: MoreViewModel, version: String, onBack: () -> Unit, onOpen: (MoreRow) -> Unit) {
    val st = vm.observe()
    var draft by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    val offMain = rememberOffMain()
    ScreenScaffold(
        title = st.title,
        onBack = onBack,
        actions = {
            IconButton(onClick = { draft = st.title; secret = ""; vm.startRename() }) {
                Icon(Icons.Default.Create, contentDescription = stringResource(R.string.rename))
            }
        },
    ) {
        // Two to a line, so the whole list is in view; Erase stays alone on its own line.
        val all = vm.rows()
        val groups = mutableListOf<MutableList<MoreRow>>()
        for (row in all) {
            if (row == MoreRow.ERASE) continue
            if (groups.isEmpty() || row == MoreRow.BACKUP || row == MoreRow.GUIDE || row == MoreRow.ABOUT) groups.add(mutableListOf())
            groups.last().add(row)
        }
        Column {
            groups.forEachIndexed { g, group ->
                if (g == 0) Muted(stringResource(R.string.more_group_wallet)) else Divider()
                group.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (row in pair) ListRow(stringResource(moreRowLabel(row)), Modifier.weight(1f)) { onOpen(row) }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            if (MoreRow.ERASE in all) {
                Divider()
                ListRow(stringResource(moreRowLabel(MoreRow.ERASE))) { onOpen(MoreRow.ERASE) }
            }
        }
        Muted(stringResource(R.string.version_line, version))
    }
    if (st.renaming) {
        AlertDialog(
            onDismissRequest = { vm.cancelRename() },
            title = { Text(stringResource(R.string.rename)) },
            text = {
                DialogColumn {
                    AppField(draft, { draft = it }, stringResource(R.string.wallet_name))
                    AppField(secret, { secret = it }, stringResource(R.string.pin_or_password), password = true, kind = FieldKind.PASSWORD)
                    ErrorText(
                        when (st.renameError) {
                            UnlockError.WRONG -> stringResource(R.string.error_password_wrong)
                            UnlockError.THROTTLED -> pluralText(R.plurals.error_throttled, st.renameWait)
                            UnlockError.UNAVAILABLE -> stringResource(R.string.error_backup_unavailable)
                            UnlockError.STORAGE -> storageProblemText(st.renameProblem)
                            null -> null
                        },
                    )
                }
            },
            confirmButton = { QuietButton(stringResource(R.string.save), { val typed = secret; secret = ""; offMain { vm.rename(draft, typed) } }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { vm.cancelRename() }) },
        )
    }
}

private fun moreRowLabel(row: MoreRow): Int = when (row) {
    MoreRow.BACKUP -> R.string.more_backup
    MoreRow.PRINT -> R.string.more_print
    MoreRow.BACKUP_FILE -> R.string.more_backup_file
    MoreRow.TEST_BACKUP -> R.string.more_test_backup
    MoreRow.ADDRESSES -> R.string.more_addresses
    MoreRow.ADDRESS_BOOK -> R.string.more_address_book
    MoreRow.COINS -> R.string.more_coins
    MoreRow.XPUB -> R.string.more_xpub
    MoreRow.SWEEP -> R.string.more_sweep
    MoreRow.SWITCH_WALLET -> R.string.more_switch_wallet
    MoreRow.ADD_WALLET -> R.string.add_wallet
    MoreRow.IMPORT -> R.string.more_import
    MoreRow.INKAN_CHECKER -> R.string.more_inkan_checker
    MoreRow.GUIDE -> R.string.more_guide
    MoreRow.HELP -> R.string.more_help
    MoreRow.DISCLAIMER -> R.string.more_disclaimer
    MoreRow.NETWORK -> R.string.more_network
    MoreRow.SIGNER -> R.string.more_signer
    MoreRow.CHANGE_LEVEL -> R.string.more_change_level
    MoreRow.ABOUT -> R.string.more_about
    MoreRow.ERASE -> R.string.more_erase
}

@Composable
fun BackupScreen(vm: BackupViewModel, onBack: () -> Unit, onPrint: () -> Unit, savePdf: @Composable () -> Unit = {}) {
    val st = vm.observe()
    DisposableEffect(vm) { onDispose { vm.hide() } }
    if (st.words != null) KeepScreenOn()
    var password by remember { mutableStateOf("") }
    val offMain = rememberOffMain()
    val w = vm.wallet
    ScreenScaffold(stringResource(R.string.more_backup), onBack) {
        if (!st.unlocked) {
            Body(stringResource(R.string.backup_unlock_intro))
            WarningCard(stringResource(R.string.data_wipe_notice))
            AppField(password, { password = it }, stringResource(R.string.pin_or_password), password = true)
            ErrorText(
                when (st.error) {
                    UnlockError.WRONG -> stringResource(R.string.error_password_wrong)
                    UnlockError.THROTTLED -> pluralText(R.plurals.error_throttled, st.waitSeconds)
                    UnlockError.UNAVAILABLE -> stringResource(R.string.error_backup_unavailable)
                    UnlockError.STORAGE -> storageProblemText(st.problem)
                    null -> null
                },
            )
            PinnedBottom { AppButton(stringResource(R.string.unlock), { val typed = password; password = ""; offMain { vm.unlock(typed) } }, Modifier.fillMaxWidth(), password.isNotEmpty()) }
            return@ScreenScaffold
        }
        // the wipe warning was shown at the unlock step; a wallet that starts unlocked (level 2, watch-only) never saw it, so it shows here
        if (vm.wordsAreElsewhere) WarningCard(stringResource(R.string.data_wipe_notice))
        InfoCard {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Fact(stringResource(R.string.backup_path), vm.pathLine, mono = true)
                    Fact(stringResource(R.string.backup_seal), w.seal.code, mono = true, copyText = w.seal.fullCode, copyLabel = stringResource(R.string.copy_seal_label), copyKind = CopyKind.PRIVATE)
                }
                SealView(w.seal, 64.dp)
            }
        }
        PinnedBottom { AppButton(stringResource(R.string.backup_print), onPrint, Modifier.fillMaxWidth()) }
        savePdf()
        if (vm.wordsAreElsewhere) {
            Body(
                stringResource(
                    when {
                        w.level.number == 2 -> R.string.backup_words_paper
                        LocalLevel3.current -> R.string.backup_words_signer
                        else -> R.string.backup_words_none
                    },
                ),
            )
        } else {
            Muted(stringResource(R.string.backup_word_count, vm.wordCount))
            st.words?.let { NumberedWords(it) }
            if (w.hasPassphrase) WarningCard(stringResource(R.string.backup_passphrase_note))
            Muted(stringResource(R.string.backup_no_copy))
        }
    }
}

/**
 * Shows the words. Compose text needs Strings, so the words are Strings for as long as this is on screen and until
 * the garbage collector frees them; they cannot be zeroed. What is wiped is the char array copy the print path
 * holds ([io.github.rexstarbsv.simplysats.core.data.OpenedSecrets]) and the stored-seed plaintext, not these.
 */
@Composable
fun NumberedWords(words: List<String>) {
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            words.chunked(2).forEachIndexed { r, pair ->
                Row(Modifier.fillMaxWidth()) {
                    pair.forEachIndexed { c, word ->
                        Row(Modifier.weight(1f)) {
                            Text(
                                "${r * 2 + c + 1}.".padStart(4),
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(" $word", fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EraseScreen(vm: EraseViewModel, wallet: WalletInfo?, onBack: () -> Unit) {
    val st = vm.observe()
    val offMain = rememberOffMain()
    val phraseFocus = rememberFieldFocus(true)
    ScreenScaffold(stringResource(R.string.more_erase), if (st.keysLeft.isNotEmpty()) ({ vm.finish() }) else onBack) {
        if (st.keysLeft.isNotEmpty()) {
            val words = stringResource(R.string.erase_key_words)
            val record = stringResource(R.string.erase_key_record)
            val names = st.keysLeft.joinToString(", ") {
                when (it) {
                    Vault.KeyRole.WORDS -> words
                    Vault.KeyRole.RECORD -> record
                }
            }
            WarningCard(stringResource(R.string.erase_keys_left, names))
            PinnedBottom {
                AppButton(stringResource(R.string.erase_keys_retry), { offMain { vm.retryKeys() } }, Modifier.fillMaxWidth())
                QuietButton(stringResource(R.string.erase_keys_leave), { vm.finish() }, Modifier.fillMaxWidth())
            }
            return@ScreenScaffold
        }
        WarningCard(stringResource(R.string.erase_warning, wallet?.title.orEmpty()))
        Body(stringResource(R.string.erase_type, vm.expectedPhrase))
        AppField(st.phrase, { vm.setPhrase(it) }, stringResource(R.string.erase_phrase_label), focus = phraseFocus)
        if (vm.needsPassword) AppField(st.password, { vm.setPassword(it) }, stringResource(R.string.pin_or_password), password = true)
        ErrorText(
            when (st.error) {
                EraseError.PHRASE -> stringResource(R.string.error_phrase)
                EraseError.PASSWORD -> stringResource(R.string.error_password_wrong)
                EraseError.THROTTLED -> pluralText(R.plurals.error_throttled, st.waitSeconds)
                EraseError.STORAGE -> storageProblemText(st.problem)
                null -> null
            },
        )
        PinnedBottom { DangerButton(stringResource(R.string.erase_button), { offMain { vm.confirm() } }, Modifier.fillMaxWidth(), st.phrase.isNotEmpty()) }
    }
}

@Composable
fun TextPage(title: String, paragraphs: List<Int>, onBack: () -> Unit, extra: @Composable () -> Unit = {}) {
    ScreenScaffold(title, onBack) {
        for (p in paragraphs) Body(stringResource(p))
        extra()
    }
}

@Composable
fun GuideScreen(onBack: () -> Unit) = TextPage(
    stringResource(R.string.more_guide),
    if (LocalLevel3.current) {
        listOf(R.string.guide_intro, R.string.guide_level_one, R.string.guide_level_two, R.string.guide_level_three, R.string.guide_outro)
    } else {
        listOf(R.string.guide_intro_two, R.string.guide_level_one, R.string.guide_level_two, R.string.guide_outro)
    },
    onBack,
)

@Composable
fun DisclaimerScreen(onBack: () -> Unit) = TextPage(
    stringResource(R.string.more_disclaimer),
    listOf(R.string.disclaimer_1, R.string.disclaimer_2, R.string.disclaimer_3),
    onBack,
)

/** The licence files the build packs as assets (legal/LICENSE, legal/NOTICE, legal/THIRD-PARTY-NOTICES), cut into pieces a screen can lay out. */
private fun legalPieces(context: Context, name: String): List<String> {
    val text = runCatching { context.assets.open("legal/$name").use { String(it.readBytes(), Charsets.UTF_8) } }
        .getOrElse { return listOf("legal/$name is missing from this app file") }
    val pieces = ArrayList<String>()
    val cur = StringBuilder()
    for (line in text.lineSequence()) {
        if (cur.length + line.length > 3000 && line.isBlank()) { pieces += cur.toString(); cur.setLength(0) }
        cur.append(line).append('\n')
    }
    if (cur.isNotEmpty()) pieces += cur.toString()
    return pieces
}

/** One of the About lines that names a licence file: tapping it opens the text of the file or files in a scrolling window, laid out a piece at a time. */
@Composable
private fun LegalRow(label: Int, files: List<String>) {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Text(
        stringResource(label),
        style = MaterialTheme.typography.bodyLarge.copy(textDecoration = TextDecoration.Underline),
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.clickable { open = !open },
    )
    if (open) {
        val pieces by produceState<List<String>?>(null) { value = withContext(Dispatchers.IO) { files.flatMap { legalPieces(context, it) } } }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(label)) },
            text = {
                androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth()) {
                    items(pieces.orEmpty()) { piece ->
                        Text(piece, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            },
            confirmButton = { QuietButton(stringResource(R.string.close), { open = false }) },
        )
    }
}

/** The button and its confirmation. Nothing here contacts anything: Open hands the fixed address to the browser, Copy link puts only that address on the clipboard. */
@Composable
private fun CheckNewerVersion() {
    var ask by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var openFailed by remember { mutableStateOf<Int?>(null) }
    val context = LocalContext.current
    val label = stringResource(R.string.check_newer)
    QuietButton(label, { copied = false; ask = true }, Modifier.fillMaxWidth().semantics { contentDescription = label })
    // Standing, not only inside the dialog: someone who never taps the button still reads it here, beside the
    // version. Uninstalling to "install fresh" is the one upgrade mistake that cannot be undone.
    WarningCard(stringResource(R.string.check_newer_keep))
    if (copied) Muted(stringResource(R.string.check_newer_copied))
    openFailed?.let { why ->
        // Open found nothing to open the link with, or there is no connection: say so, and offer the link to copy
        ErrorText(stringResource(why))
        QuietButton(stringResource(R.string.check_newer_copy), { AddressClipboard.copy(context, RELEASES_URL, CopyKind.LINK); copied = true }, Modifier.fillMaxWidth())
    }
    if (ask) {
        fun run(choice: ReleaseChoice) {
            ask = false
            when (val a = ReleaseLink.actionFor(choice)) {
                is ReleaseAction.View -> {
                    val online = runCatching {
                        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
                        cm?.activeNetworkInfo?.isConnected == true
                    }.getOrDefault(true)
                    if (!online) {
                        openFailed = R.string.check_newer_offline
                    } else try {
                        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(a.url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        openFailed = null
                    } catch (_: Exception) {
                        openFailed = R.string.check_newer_no_app
                    }
                }
                is ReleaseAction.CopyText -> { AddressClipboard.copy(context, a.text, CopyKind.LINK); copied = true }
                ReleaseAction.None -> {}
            }
        }
        AlertDialog(
            onDismissRequest = { run(ReleaseChoice.CANCEL) },
            title = { Text(label) },
            text = {
                androidx.compose.foundation.layout.Column(
                    Modifier.verticalScroll(rememberProbedScroll("MoreScreens1")),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // First in the dialog, and never below the fold: the one mistake that loses wallets is
                    // uninstalling or clearing data before installing the new file over this one.
                    Text(
                        stringResource(R.string.check_newer_keep),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    )
                    Text(stringResource(R.string.check_newer_body), style = MaterialTheme.typography.bodyMedium)
                    Muted(RELEASES_URL)
                }
            },
            confirmButton = {
                androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.End) {
                    QuietButton(stringResource(R.string.check_newer_open), { run(ReleaseChoice.OPEN) })
                    QuietButton(stringResource(R.string.check_newer_copy), { run(ReleaseChoice.COPY_LINK) })
                    QuietButton(stringResource(R.string.cancel), { run(ReleaseChoice.CANCEL) })
                }
            },
        )
    }
}

@Composable
fun AboutScreen(version: String, onBack: () -> Unit, copy: CopyVerdict = CopyVerdict.CLEAR, onHelp: (() -> Unit)? = null) = TextPage(
    stringResource(R.string.more_about),
    listOf(R.string.about_body, R.string.about_credit, R.string.about_independent),
    onBack,
) {
    if (onHelp != null) QuietButton(stringResource(R.string.more_help), onHelp, Modifier.fillMaxWidth())
    LegalRow(R.string.about_licence, listOf("LICENSE"))
    LegalRow(R.string.about_libraries, listOf("NOTICE", "THIRD-PARTY-NOTICES"))
    Muted(stringResource(R.string.version_line, version))
    val release = remember(version) { AboutRelease.of(version) }
    Muted(stringResource(R.string.channel_line, stringResource(if (release.channel == ReleaseChannel.BETA) R.string.channel_beta else R.string.channel_stable)))
    CheckNewerVersion()
    val context = LocalContext.current
    val identity by produceState<Result<ApkIdentity>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { readApkIdentity(context) } }
    }
    val why = CopyWhy.values().filter { it in copy.reasons }.map { copyWhyText(it) }
    FoldSection(
        stringResource(R.string.about_apk_details),
        if (!copy.clear) why.joinToString(" ") else stringResource(R.string.about_copy_clear),
        startOpen = !copy.clear, alert = !copy.clear,
    ) {
        InfoCard {
            val id = identity?.getOrNull()
            if (identity == null) {
                Muted(stringResource(R.string.about_apk_reading))
            } else if (id == null) {
                Muted(stringResource(R.string.about_apk_failed))
            } else {
                Fact(stringResource(R.string.about_apk_package), id.packageName, mono = true)
                Fact(stringResource(R.string.about_apk_version), id.versionName, mono = true)
                Fact(stringResource(R.string.about_apk_version_code), id.versionCode.toString(), mono = true)
                Fact(stringResource(R.string.about_apk_cert), id.certDigest ?: stringResource(R.string.about_apk_unsigned), mono = true)
                Fact(stringResource(R.string.about_apk_sha), id.sha256, mono = true)
                Fact(stringResource(R.string.about_apk_code), id.seal.fullCode, mono = true)
                SealLine(id.seal, 64.dp)
            }
            Fact(stringResource(R.string.about_apk_commit), stringResource(R.string.source_commit), mono = true)
            Fact(stringResource(R.string.about_copy_check), if (!copy.clear) why.joinToString(" ") else stringResource(R.string.about_copy_clear))
        }
        Muted(stringResource(R.string.about_apk_limit))
        Muted(stringResource(R.string.about_copy_limit))
        if (BuildConfig.DEBUG && !ScrollProbe.on) {
            // debug builds only, never logged: the raw values the copy check judged, to diagnose a false positive on a phone
            val f = remember { readCopyFacts(context, BuildConfig.APPLICATION_ID) }
            Muted("copy facts: user ${f.userId} system ${f.isSystemUser} ctx ${f.contextPackage} info ${f.infoPackage} files ${f.filesDir} data ${f.dataDir} apk ${f.sourceDir} process ${f.processName} uid ${f.infoUid}/${f.processUid}")
        }
    }
}

@Composable
fun NetworkScreen(
    route: String,
    mode: NetworkMode,
    withoutTor: Boolean,
    onGoOnline: () -> Unit,
    onGoOffline: () -> Unit,
    onSetWithoutTor: (Boolean) -> Unit,
    onBack: () -> Unit,
    askFirst: Boolean = false,
    onRetry: () -> Unit = {},
    bridge: @Composable () -> Unit = {},
    servers: @Composable () -> Unit = {},
    choicesReset: Boolean = false,
    onKeepChoices: () -> Unit = {},
    bridgeFirst: Boolean = false,
    /** A section has a problem, a question or a typed value: it opens, and the explanations move under it so it is near the top. */
    attention: Boolean = false,
) = TextPage(
    stringResource(R.string.more_network),
    if (attention) emptyList() else listOf(R.string.network_body, R.string.network_sources),
    onBack,
) {
    if (choicesReset) {
        ErrorText(stringResource(R.string.error_network_reset))
        QuietButton(stringResource(R.string.keep_choices), onKeepChoices, Modifier.fillMaxWidth())
    }
    NetworkModeSection(mode, withoutTor, onGoOnline, onGoOffline, onSetWithoutTor, askFirst, onRetry)
    InfoCard { Fact(stringResource(R.string.network_route), route) }
    if (bridgeFirst) { bridge(); servers() } else { servers(); bridge() }
    if (attention) {
        Body(stringResource(R.string.network_body))
        Body(stringResource(R.string.network_sources))
    }
}

@Composable
fun SignerScreen(onBack: () -> Unit) = TextPage(
    stringResource(R.string.more_signer),
    listOf(R.string.signer_body, R.string.signer_steps),
    onBack,
)
