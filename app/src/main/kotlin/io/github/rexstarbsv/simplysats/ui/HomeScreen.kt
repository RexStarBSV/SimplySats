// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.vm.UnlockError
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.QrFit
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import io.github.rexstarbsv.simplysats.core.model.LanguageChoice
import io.github.rexstarbsv.simplysats.core.model.Protection
import io.github.rexstarbsv.simplysats.core.model.ThemeMode
import io.github.rexstarbsv.simplysats.core.model.FiatLine
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.ProtectionError
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.vm.ScanReject
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import io.github.rexstarbsv.simplysats.core.vm.WalletFigure
import io.github.rexstarbsv.simplysats.ui.theme.LocalSatsColors

private enum class Pick { UNIT, PROTECTION, THEME, LANGUAGE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: HomeViewModel,
    settingsVm: SettingsViewModel,
    onHistory: () -> Unit,
    onSend: () -> Unit,
    onMore: () -> Unit,
    onAddWallet: () -> Unit,
    onCopy: (String) -> Unit,
    onSync: () -> Unit = {},
    onReleaseHeld: (() -> Unit)? = null,
    onScanned: (String) -> ScanReject? = { ScanReject.NOT_RECOGNISED },
    onEraseMoved: () -> Unit = {},
    onFinishMove: (String) -> UnlockResult = { UnlockResult.Wrong },
    onCancelMove: (String) -> UnlockResult = { UnlockResult.Wrong },
) {
    val st = vm.observe()
    val settings = settingsVm.observe()
    settingsVm.fiat.observe()
    val locale = currentLocale()
    var pick by remember { mutableStateOf<Pick?>(null) }
    var protectionTarget by remember { mutableStateOf<Protection?>(null) }
    val offMain = rememberOffMain()
    var holding by remember { mutableStateOf(false) }
    val wallet = st.current

    if (st.scanOpen) {
        QrScanScreen(
            onResult = { text ->
                vm.closeScan()
                offMain { vm.showScanRejected(onScanned(text)) }
            },
            onCancel = { vm.closeScan() },
            title = R.string.scan_title_home,
        )
        return
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            TopAppBar(
                title = {
                    Row(
                        Modifier.clickable { vm.openPicker() },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        wallet?.let { SealView(it.seal, 28.dp) }
                        Column {
                            Text(wallet?.title.orEmpty(), maxLines = 1, style = MaterialTheme.typography.bodyLarge)
                            wallet?.let { Text(levelName(it.level), style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                },
                navigationIcon = {
                    if (st.syncing) {
                        CircularProgressIndicator(
                            Modifier.padding(start = 16.dp).size(24.dp),
                            color = LocalSatsColors.current.onBrand,
                            strokeWidth = 2.dp,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onHistory) {
                        Icon(Icons.Default.DateRange, contentDescription = stringResource(R.string.history))
                    }
                    Box {
                        IconButton(onClick = { vm.openMenu() }) {
                            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.menu))
                        }
                        DropdownMenu(expanded = st.menuOpen, onDismissRequest = { vm.closeMenu() }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.send)) }, onClick = { vm.closeMenu(); onSend() })
                            DropdownMenuItem(
                                text = { MenuValue(stringResource(R.string.setting_unit), unitName(settings.unit)) },
                                onClick = { vm.closeMenu(); pick = Pick.UNIT },
                            )
                            if (wallet?.holdsWords == true) {
                                DropdownMenuItem(
                                    text = { MenuValue(stringResource(R.string.setting_protection), protectionName(settings.protection)) },
                                    onClick = { vm.closeMenu(); pick = Pick.PROTECTION },
                                )
                            }
                            DropdownMenuItem(
                                text = { MenuValue(stringResource(R.string.setting_theme), themeName(settings.theme)) },
                                onClick = { vm.closeMenu(); pick = Pick.THEME },
                            )
                            DropdownMenuItem(
                                text = { MenuValue(stringResource(R.string.setting_language), languageName(settings.language)) },
                                onClick = { vm.closeMenu(); pick = Pick.LANGUAGE },
                            )
                            DropdownMenuItem(
                                text = { MenuValue(stringResource(R.string.setting_fiat), fiatMenuValue(settingsVm.fiat)) },
                                onClick = { vm.closeMenu(); settingsVm.fiat.open(locale) },
                            )
                            DropdownMenuItem(text = { Text(stringResource(R.string.more)) }, onClick = { vm.closeMenu(); onMore() })
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = LocalSatsColors.current.banner,
                    titleContentColor = LocalSatsColors.current.onBrand,
                    navigationIconContentColor = LocalSatsColors.current.onBrand,
                    actionIconContentColor = LocalSatsColors.current.onBrand,
                ),
            )

            if (st.damaged.isNotEmpty()) {
                Surface(
                    Modifier.fillMaxWidth().clickable { vm.openDamaged() },
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Text(
                        stringResource(R.string.damaged_banner, st.damaged.size),
                        Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
            MoveBanner(st.moveBanner, onErase = onEraseMoved, onFinish = onFinishMove, onCancel = onCancelMove)
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BalanceBlock(vm, settings.unit, vm.fiatBalance(locale), onRetry = { offMain { vm.retryHistory() } })
                wallet?.let { Muted(honestLineText(it.honestLine), Modifier.padding(horizontal = 16.dp)) }
                if (wallet?.level == ColdLevel.THREE && !LocalLevel3.current) {
                    Muted(stringResource(R.string.level_three_off_note), Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
                if (st.isOffline && wallet?.backupPassed == true) OfflineLine(st.ledger?.ageMillis, Modifier.padding(vertical = 4.dp))
                if (st.singleSource) SingleSourceBadge(Modifier.padding(vertical = 4.dp))
                var now by remember { mutableStateOf(System.currentTimeMillis()) }
                var listOpen by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    while (true) {
                        kotlinx.coroutines.delay(1_000)
                        withContext(kotlinx.coroutines.Dispatchers.IO) { vm.refreshLedgerIfActive() }
                        now = System.currentTimeMillis()
                    }
                }
                ScanProgressLine(vm.scanUi(now), now, { offMain { vm.cancelScan() } }, { listOpen = true })
                if (listOpen && st.ledger != null) SetAsideListDialog(st.ledger!!, settings.unit) { listOpen = false }
                LedgerNotices(st.ledger, st.gap, { vm.showGuard() }, onRetry = onSync, offline = st.isOffline, onReleaseHeld = onReleaseHeld?.let { f -> { offMain { f() } } }, onAcknowledgeUnread = { offMain { vm.acknowledgeUnread() } }, unit = settings.unit)
                // The code takes the room the screen has, never under 40 percent of the width (the bottom bar stays in view).
                BoxWithConstraints(Modifier.weight(3f, fill = false).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    val payload = vm.qrPayload
                    if (payload != null) {
                        val full = minOf(maxWidth, 200.dp).value
                        QrCode(payload, QrFit.side(full, maxHeight.value).dp, onClick = { vm.openActions() })
                    } else if (st.historyUnavailable) {
                        Muted(stringResource(R.string.history_unavailable_why), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    } else Muted(stringResource(R.string.home_no_address), Modifier.padding(32.dp))
                }
                st.address?.let { a ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SealView(a.seal, 28.dp, subject = a.address)
                        Text(a.seal.code, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onBackground)
                        Muted(shortAddress(a.address))
                    }
                }
                Box(
                    Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                holding = true
                                tryAwaitRelease()
                                holding = false
                            },
                            onLongPress = { vm.openScan() },
                        )
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    if (holding) {
                        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
                            Text(
                                stringResource(R.string.scan_preview),
                                Modifier.padding(16.dp),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        Muted(stringResource(R.string.scan_hold_hint), Modifier.padding(16.dp))
                    }
                }
            }

            Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
                Column {
                    if (st.goOnlineRefused && st.isOffline) {
                        Text(stringResource(if (st.goOnlineReset) R.string.error_network_reset else R.string.error_storage_busy), Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    }
                    if (st.offline && st.ledger?.notice != Notice.NO_ROUTE) torProblemText()?.let {
                        Text(it, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    }
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (st.offline) Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.error)
                            Text(
                                if (st.isOffline) stringResource(R.string.network_mode_offline) else stringResource(R.string.route_line, routeName(st.route)),
                                color = if (st.offline) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        when {
                            st.isOffline -> AppButton(stringResource(R.string.go_online), { vm.goOnline() })
                            st.offline -> QuietButton(stringResource(R.string.retry), { vm.retry() })
                            else -> QuietButton(stringResource(R.string.go_offline), { vm.goOffline() })
                        }
                    }
                }
            }
        }
    }

    st.scanRejected?.let { why ->
        AlertDialog(
            onDismissRequest = { vm.dismissScanRejected() },
            title = { Text(stringResource(R.string.scan_title_home)) },
            text = {
                DialogColumn {
                    Text(
                        stringResource(
                            when (why) {
                                ScanReject.NOT_RECOGNISED -> if (LocalLevel3.current) R.string.scan_not_recognised else R.string.scan_not_recognised_basic
                                ScanReject.NO_WAITING_SEND -> R.string.scan_no_waiting_send
                            },
                        ),
                    )
                }
            },
            confirmButton = { QuietButton(stringResource(R.string.close), { vm.dismissScanRejected() }) },
        )
    }

    st.pickId?.let { id ->
        var typed by remember(id) { mutableStateOf("") }
        val offMain = rememberOffMain()
        AlertDialog(
            onDismissRequest = { vm.cancelPick() },
            title = { Text(st.wallets.firstOrNull { it.id == id }?.title.orEmpty()) },
            text = {
                DialogColumn {
                    AppField(typed, { typed = it }, stringResource(R.string.pin_or_password), password = true, kind = FieldKind.PASSWORD)
                    ErrorText(
                        when (st.pickError) {
                            UnlockError.WRONG -> stringResource(R.string.error_password_wrong)
                            UnlockError.THROTTLED -> stringResource(R.string.error_throttled, st.pickWait)
                            UnlockError.UNAVAILABLE -> stringResource(R.string.error_storage_lost)
                            UnlockError.STORAGE -> storageProblemText(st.pickProblem)
                            null -> null
                        },
                    )
                }
            },
            confirmButton = { QuietButton(stringResource(R.string.unlock), { val t = typed; typed = ""; offMain { vm.confirmPick(t) } }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { vm.cancelPick() }) },
        )
    }

    if (st.pickerOpen) WalletPicker(st.wallets, settings.unit, wallet?.id, { vm.selectWallet(it) }, { vm.closePicker() }, { id -> vm.walletFigure(id, locale) }) { vm.closePicker(); onAddWallet() }

    if (st.actionsOpen) {
        ModalBottomSheet(onDismissRequest = { vm.closeActions() }, containerColor = MaterialTheme.colorScheme.surface) {
            Column(Modifier.navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp)) {
                ListRow(stringResource(R.string.copy)) {
                    vm.qrPayload?.let(onCopy)
                    vm.closeActions()
                }
                ListRow(stringResource(R.string.request_amount)) { vm.openRequest() }
                ListRow(stringResource(R.string.new_address)) { vm.newAddress() }
            }
        }
    }

    if (st.requestOpen) {
        AlertDialog(
            onDismissRequest = { vm.closeRequest() },
            title = { Text(stringResource(R.string.request_amount)) },
            text = {
                DialogColumn(0.dp) {
                    AppField(
                        st.requestText, { vm.setRequestText(it) },
                        stringResource(R.string.amount_in, unitName(settings.unit)),
                        keyboard = androidx.compose.ui.text.input.KeyboardType.Decimal,
                    )
                    if (st.requestComma) ErrorText(stringResource(R.string.error_amount_comma))
                    FiatFigureText(vm.fiatRequest(locale))
                }
            },
            confirmButton = { QuietButton(stringResource(R.string.done), { vm.closeRequest() }) },
            dismissButton = { QuietButton(stringResource(R.string.clear), { vm.clearRequest() }) },
        )
    }

    if (st.guardBlocked) {
        AlertDialog(
            onDismissRequest = { vm.dismissGuard() },
            title = { Text(stringResource(R.string.guard_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.guard_body))
                    Text(stringResource(R.string.guard_list_title), Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurface)
                    for (a in st.outstanding) {
                        Row(
                            Modifier.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(a.pathLabel, fontFamily = FontFamily.Monospace)
                            Text(shortAddress(a.address), fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            },
            confirmButton = { QuietButton(stringResource(R.string.close), { vm.dismissGuard() }) },
        )
    }

    when (pick) {
        Pick.UNIT -> ChoiceDialog(
            stringResource(R.string.setting_unit),
            listOf(AmountUnit.BSV to stringResource(R.string.unit_bsv), AmountUnit.SATS to stringResource(R.string.unit_sats)),
            settings.unit, { settingsVm.setUnit(it) }, { pick = null },
        )
        Pick.PROTECTION -> ChoiceDialog(
            stringResource(R.string.setting_protection),
            settingsVm.protectionChoices.map { it to protectionName(it) },
            settings.protection, { protectionTarget = it }, { pick = null },
        )
        Pick.THEME -> ChoiceDialog(
            stringResource(R.string.setting_theme),
            ThemeMode.values().map { it to themeName(it) },
            settings.theme, { settingsVm.setTheme(it) }, { pick = null },
        )
        Pick.LANGUAGE -> ChoiceDialog(
            stringResource(R.string.setting_language),
            LanguageChoice.values().map { it to languageName(it) },
            settings.language, { settingsVm.setLanguage(it) }, { pick = null },
            note = stringResource(R.string.language_note),
        )
        null -> Unit
    }

    if (st.damagedOpen) DamagedWallets(vm, st)

    FiatDialog(settingsVm.fiat)

    protectionTarget?.let { target ->
        var secret by remember(target) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { protectionTarget = null },
            title = { Text(stringResource(R.string.protection_confirm_title)) },
            text = {
                DialogColumn(0.dp) {
                    Body(stringResource(R.string.protection_confirm_body))
                    AppField(secret, { secret = it }, stringResource(R.string.pin_or_password), password = true)
                    ErrorText(
                        when (settings.protectionError) {
                            ProtectionError.WRONG -> stringResource(R.string.error_password_wrong)
                            ProtectionError.THROTTLED -> stringResource(R.string.error_throttled, settings.waitSeconds)
                            ProtectionError.UNAVAILABLE -> stringResource(R.string.error_protection_unavailable)
                            null -> null
                        },
                    )
                }
            },
            confirmButton = {
                QuietButton(stringResource(R.string.unlock), {
                    val typed = secret
                    secret = ""
                    offMain {
                        settingsVm.setProtection(target, typed)
                        if (settingsVm.state.protectionError == null) protectionTarget = null
                    }
                })
            },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { protectionTarget = null }) },
        )
    }
}

@Composable
private fun MenuValue(label: String, value: String) {
    Column {
        Text(label)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = LocalSatsColors.current.muted)
    }
}

@Composable
private fun BalanceBlock(vm: HomeViewModel, unit: AmountUnit, fiat: FiatLine?, onRetry: () -> Unit) {
    val st = vm.observe()
    val balance = st.balance
    if (balance == null) {
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(R.string.balance_unavailable),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            QuietButton(stringResource(R.string.retry), onRetry)
        }
        return
    }
    Column(
        Modifier.fillMaxWidth().clickable { vm.toggleHidden() }.padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Muted(stringResource(R.string.balance_proven))
        Text(
            if (st.hidden) stringResource(R.string.balance_hidden) else amountWithUnit(balance.proven, unit),
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (!st.hidden) FiatFigureText(fiat, align = TextAlign.Center)
        if (!st.hidden && balance.reportedOnly > 0) {
            Text(
                stringResource(R.string.balance_reported, amountWithUnit(balance.reportedOnly, unit)),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalSatsColors.current.warning,
            )
        }
        if (!st.hidden && balance.immature > 0) {
            Text(
                stringResource(R.string.balance_immature, amountWithUnit(balance.immature, unit)),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalSatsColors.current.warning,
            )
        }
    }
}

@Composable
private fun WalletPicker(
    wallets: List<WalletInfo>,
    unit: AmountUnit,
    currentId: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    figure: (String) -> WalletFigure?,
    onAdd: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wallets)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (w in wallets) {
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(w.id) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SealView(w.seal, 36.dp)
                        Column(Modifier.weight(1f)) {
                            Text(w.title, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                levelName(w.level) + "  " + w.seal.code,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            when (val f = figure(w.id)) {
                                is WalletFigure.Known -> {
                                    Text(amountWithUnit(f.sats, unit), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                    FiatFigureText(f.line)
                                }
                                WalletFigure.Unavailable ->
                                    Text(stringResource(R.string.figure_unavailable), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                null -> {}
                            }
                        }
                        if (w.id == currentId) Text(stringResource(R.string.current), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                ListRow(stringResource(R.string.add_wallet), onClick = onAdd)
            }
        },
        confirmButton = { QuietButton(stringResource(R.string.close), onDismiss) },
    )
}

@Composable
fun protectionName(p: Protection): String =
    stringResource(if (p == Protection.PASSWORD) R.string.protection_password else R.string.protection_fingerprint)

@Composable
fun themeName(t: ThemeMode): String = stringResource(
    when (t) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    },
)

@Composable
fun languageName(l: LanguageChoice): String = stringResource(
    when (l) {
        LanguageChoice.SYSTEM -> R.string.language_system
        LanguageChoice.ENGLISH -> R.string.language_english
        LanguageChoice.GERMAN -> R.string.language_german
        LanguageChoice.SPANISH -> R.string.language_spanish
        LanguageChoice.FRENCH -> R.string.language_french
        LanguageChoice.JAPANESE -> R.string.language_japanese
        LanguageChoice.PORTUGUESE -> R.string.language_portuguese
        LanguageChoice.RUSSIAN -> R.string.language_russian
        LanguageChoice.CHINESE -> R.string.language_chinese
    },
)
