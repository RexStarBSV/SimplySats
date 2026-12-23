// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.background
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.window.DialogProperties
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import io.github.rexstarbsv.simplysats.app.AndroidExplorerStore
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.vm.UnlockError
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusRequester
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
import io.github.rexstarbsv.simplysats.core.model.FeeRate
import io.github.rexstarbsv.simplysats.core.model.IdleTimeout
import io.github.rexstarbsv.simplysats.core.model.ThemeMode
import io.github.rexstarbsv.simplysats.core.model.FiatLine
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.ProtectionError
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.vm.ScanReject
import io.github.rexstarbsv.simplysats.core.vm.cancellable
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import io.github.rexstarbsv.simplysats.ui.theme.LocalSatsColors

private enum class Pick { UNIT, PROTECTION, THEME, LANGUAGE, HAPTICS, IDLE, FEE, EXPLORER }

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
    val haptic = rememberHaptic()
    val locale = currentLocale()
    var pick by remember { mutableStateOf<Pick?>(null) }
    val explorerSettings = AndroidExplorerStore.settings(androidx.compose.ui.platform.LocalContext.current)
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
            adaptive = true,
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
                        wallet?.let { SealView(it.seal, SealSizes.ADDRESS) }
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
                                text = { MenuValue(stringResource(R.string.setting_haptics), stringResource(if (settings.haptics) R.string.setting_on else R.string.setting_off)) },
                                onClick = { vm.closeMenu(); pick = Pick.HAPTICS },
                            )
                            DropdownMenuItem(
                                text = { MenuValue(stringResource(R.string.setting_idle_lock), pluralText(R.plurals.offline_age_minutes, settings.idleTimeout.minutes)) },
                                onClick = { vm.closeMenu(); pick = Pick.IDLE },
                            )
                            DropdownMenuItem(
                                text = { MenuValue(stringResource(R.string.setting_fee), feeRateName(settings.feeRate)) },
                                onClick = { vm.closeMenu(); pick = Pick.FEE },
                            )
                            DropdownMenuItem(
                                text = { MenuValue(stringResource(R.string.setting_explorer), explorerMenuValue(explorerSettings)) },
                                onClick = { vm.closeMenu(); pick = Pick.EXPLORER },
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
                        pluralText(R.plurals.damaged_banner, st.damaged.size, st.damaged.size),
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
                        withContext(kotlinx.coroutines.Dispatchers.IO) { vm.tickNoRoute(android.os.SystemClock.elapsedRealtime()) }
                        now = System.currentTimeMillis()
                    }
                }
                ScanProgressLine(vm.scanUi(now), now, { offMain { vm.cancelScan() } }, { listOpen = true })
                if (listOpen && st.ledger != null) SetAsideListDialog(st.ledger!!, settings.unit) { listOpen = false }
                LedgerNotices(st.ledger, st.gap, { vm.showGuard() }, onRetry = onSync, offline = st.isOffline, onReleaseHeld = onReleaseHeld?.let { f -> { offMain { f() } } }, onAcknowledgeUnread = { offMain { vm.acknowledgeUnread() } }, unit = settings.unit, onRequest = { vm.openRequest() })
                // The code takes the room the screen has and never more: a squeezed screen gets a smaller code, never one over the seal row or the request button.
                val holdShown = vm.qrPayload == null && !st.historyUnavailable && st.gap?.scanWait == true
                if (!holdShown) BoxWithConstraints(Modifier.weight(3f, fill = false).padding(vertical = 8.dp).clipToBounds(), contentAlignment = Alignment.Center) {
                    val payload = vm.qrPayload
                    if (payload != null) {
                        val full = minOf(maxWidth, 280.dp).value
                        val asked = st.requestSats
                        if (!st.requesting) {
                            QrCode(payload, QrFit.within(full, maxHeight.value).dp, onClick = { vm.openActions() }, copyText = payload, copyIsLink = false)
                        } else {
                            // The frame, its label and the amount take about 100 dp above and below the code.
                            RequestFrame(asked?.let { amountWithUnit(it, settings.unit) }, vm.fiatRequest(locale)) {
                                QrCode(payload, QrFit.within(full - 32f, maxHeight.value - 100f).dp, onClick = { vm.openPresent() }, copyText = payload)
                            }
                        }
                    } else if (st.historyUnavailable) {
                        Muted(stringResource(R.string.history_unavailable_why), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    } else Muted(stringResource(if (st.gap?.waiting == true) R.string.receive_waiting else R.string.home_no_address), Modifier.padding(32.dp))
                }
                if (vm.qrPayload != null) BatterySaverHint()
                if (holdShown) {
                    val running = st.ledger?.running == true || vm.scanUi(now).cancellable
                    // the code box is not drawn while the hold shows, and this column takes its weight: the text wraps to any font size, the button is never squeezed, and the column scrolls if the room is short
                    Column(
                        Modifier.weight(3f, fill = false).verticalScroll(rememberProbedScroll("HomeScreen1")).padding(horizontal = 32.dp, vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Muted(stringResource(if (running) R.string.receive_scan_wait else R.string.receive_scan_retry))
                        if (!running) QuietButton(stringResource(R.string.restore_scan_retry), { vm.checkAgain(); onSync() })
                    }
                }
                st.address?.let { a ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SealView(a.seal, SealSizes.ADDRESS, subject = a.address)
                        Text(a.seal.code, Modifier.copySealCode(a.seal), fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onBackground)
                        Muted(shortAddress(a.address), Modifier.copyFullAddress(a.address))
                    }
                    if (vm.qrPayload != null) {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            QuietButton(stringResource(R.string.request_amount), { vm.openRequest() })
                            if (st.requesting) QuietButton(stringResource(R.string.clear), { vm.clearRequest() })
                        }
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
                            onLongPress = { haptic(Tap.Press); vm.openScan() },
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
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(Modifier.weight(1f, fill = false).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            UnlockError.THROTTLED -> pluralText(R.plurals.error_throttled, st.pickWait)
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

    if (st.pickerOpen) WalletPicker(st.wallets, settings.unit, wallet?.id, { vm.selectWallet(it) }, { vm.closePicker() }, st.hidden, { id -> vm.walletLoaded(id) }, { id -> vm.walletProven(id) }, { id -> vm.fiatWallet(id, locale) }) { vm.closePicker(); onAddWallet() }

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

    androidx.compose.runtime.LaunchedEffect(settings.unit) { vm.unitChanged(settings.unit) }
    if (st.requestOpen) {
        AlertDialog(
            onDismissRequest = { vm.closeRequest() },
            title = { Text(stringResource(R.string.request_amount)) },
            text = {
                // Open straight into the amount field with the number pad up; the helper keeps a focus race from crashing the dialog.
                val amountFocus = rememberAutoFocus()
                DialogColumn(0.dp) {
                    val anyAmount = settings.anyAmount
                    if (!anyAmount) {
                        AppField(
                            st.requestText, { vm.setRequestText(it) },
                            stringResource(R.string.amount_in, unitName(settings.unit)),
                            modifier = Modifier.focusRequester(amountFocus),
                            keyboard = androidx.compose.ui.text.input.KeyboardType.Decimal,
                        )
                        if (st.requestComma) ErrorText(stringResource(R.string.error_amount_comma))
                        when (st.requestProblem) {
                            io.github.rexstarbsv.simplysats.core.model.AmountProblem.TOO_MANY_DECIMALS -> ErrorText(stringResource(R.string.error_amount_decimals))
                            io.github.rexstarbsv.simplysats.core.model.AmountProblem.NOT_WHOLE -> ErrorText(stringResource(R.string.error_amount_whole))
                            io.github.rexstarbsv.simplysats.core.model.AmountProblem.COMMA_USE -> ErrorText(stringResource(R.string.error_amount_comma))
                            io.github.rexstarbsv.simplysats.core.model.AmountProblem.NOT_AN_AMOUNT -> if (!st.requestComma) ErrorText(stringResource(R.string.error_amount))
                            null -> Unit
                        }
                        FiatFigureText(vm.fiatRequest(locale))
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.setAnyAmount(!anyAmount) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(checked = anyAmount, onCheckedChange = { vm.setAnyAmount(it) })
                        Text(stringResource(R.string.request_any_amount), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            },
            confirmButton = { QuietButton(stringResource(R.string.done), { vm.confirmRequest() }) },
            dismissButton = { QuietButton(stringResource(R.string.clear), { vm.clearRequest() }) },
        )
    }

    if (st.presentOpen) {
        val payload = vm.qrPayload
        val asked = st.requestSats
        if (payload != null && (asked != null || st.requestAny)) {
            PresentRequest(asked?.let { amountWithUnit(it, settings.unit) }, payload) { haptic(Tap.Tick); vm.closePresent() }
        }
    }

    if (st.guardBlocked) {
        AlertDialog(
            onDismissRequest = { vm.dismissGuard() },
            title = { Text(stringResource(R.string.guard_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberProbedScroll("HomeScreen2"))) {
                    if (st.gap?.waiting == true) Text(stringResource(R.string.receive_waiting))
                    else Text(stringResource(R.string.guard_body))
                    if (st.gap?.waiting != true) Text(stringResource(R.string.guard_list_title), Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurface)
                    for (a in st.outstanding) {
                        Row(
                            Modifier.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(a.pathLabel, fontFamily = FontFamily.Monospace)
                            Text(shortAddress(a.address), Modifier.copyFullAddress(a.address), fontFamily = FontFamily.Monospace)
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
        Pick.HAPTICS -> ChoiceDialog(
            stringResource(R.string.setting_haptics),
            listOf(true to stringResource(R.string.setting_on), false to stringResource(R.string.setting_off)),
            settings.haptics, { settingsVm.setHaptics(it) }, { pick = null },
        )
        Pick.IDLE -> ChoiceDialog(
            stringResource(R.string.setting_idle_lock),
            IdleTimeout.entries.map { it to pluralText(R.plurals.offline_age_minutes, it.minutes) },
            settings.idleTimeout, { settingsVm.setIdleTimeout(it) }, { pick = null },
            note = stringResource(R.string.idle_lock_note),
        )
        Pick.FEE -> ChoiceDialog(
            stringResource(R.string.setting_fee),
            FeeRate.entries.map { it to feeRateName(it) },
            settings.feeRate, { settingsVm.setFeeRate(it) }, { pick = null },
            note = stringResource(R.string.fee_note),
            withApply = true,
        )
        Pick.EXPLORER -> ExplorerDialog(explorerSettings) { pick = null }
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
                            ProtectionError.THROTTLED -> pluralText(R.plurals.error_throttled, settings.waitSeconds)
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

/** Request mode: a green frame round the code, "Requesting" and the amount in large type above it, the own-rate value under it. The code stays black on white. */
@Composable
private fun RequestFrame(amount: String?, fiat: FiatLine?, code: @Composable () -> Unit) {
    val green = LocalSatsColors.current.positive
    Column(
        Modifier.border(3.dp, green, RoundedCornerShape(12.dp)).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (amount == null) {
            Text(stringResource(R.string.request_pay_me), style = MaterialTheme.typography.headlineMedium, color = green, textAlign = TextAlign.Center)
        } else {
            Text(stringResource(R.string.request_frame_label), style = MaterialTheme.typography.bodyMedium, color = green)
            Text(amount, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
        }
        code()
        FiatFigureText(fiat, Modifier.padding(top = 2.dp), align = TextAlign.Center)
    }
}

/**
 * The full-screen "show to payer" view. It draws only the requested amount and the QR inside a large
 * green frame with an outward ripple. Nothing that identifies the wallet (no balance, wallet name,
 * seal, address text or route) is shown, so the person paying sees only what they need. Tap anywhere
 * to close.
 */
@Composable
private fun PresentRequest(amount: String?, payload: String, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // A payer scans this. Make it easy: full brightness, and keep the screen on, since a screen timeout now locks the app.
        val dialogWindow = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        androidx.compose.runtime.DisposableEffect(dialogWindow) {
            dialogWindow?.apply {
                addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                attributes = attributes.apply { screenBrightness = 1f }
            }
            onDispose {
                dialogWindow?.apply {
                    clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    attributes = attributes.apply { screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
                }
            }
        }
        val green = LocalSatsColors.current.positive
        val ripple = rememberInfiniteTransition(label = "present-ripple")
        val phase by ripple.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2800, easing = LinearEasing)),
            label = "phase",
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onClose() }) },
            contentAlignment = Alignment.Center,
        ) {
            BoxWithConstraints(contentAlignment = Alignment.Center) {
                val qr = minOf(maxWidth - 120.dp, 300.dp)
                val margin = 52.dp
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (amount == null) {
                        Text(stringResource(R.string.request_pay_me), style = MaterialTheme.typography.headlineLarge, color = green, textAlign = TextAlign.Center)
                    } else {
                        Text(stringResource(R.string.request_frame_label), style = MaterialTheme.typography.titleLarge, color = green)
                        Text(amount, style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(28.dp))
                    Box(contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(qr + 48.dp + margin * 2)) {
                            val borderHalf = (qr + 48.dp).toPx() / 2f
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val cr = 24.dp.toPx()
                            val maxGrow = margin.toPx()
                            for (i in 0 until 3) {
                                val p = (phase + i / 3f) % 1f
                                val half = borderHalf + p * maxGrow
                                drawRoundRect(
                                    color = green.copy(alpha = (1f - p) * 0.5f),
                                    topLeft = Offset(cx - half, cy - half),
                                    size = Size(half * 2f, half * 2f),
                                    cornerRadius = CornerRadius(cr + p * maxGrow),
                                    style = Stroke(width = 3.dp.toPx()),
                                )
                            }
                        }
                        Box(Modifier.border(4.dp, green, RoundedCornerShape(24.dp)).padding(20.dp)) {
                            QrCode(payload, qr, copyText = payload, onDoubleClick = onClose)
                        }
                    }
                    Spacer(Modifier.height(32.dp))
                    Muted(stringResource(R.string.present_double_tap_to_close))
                }
            }
        }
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
    hidden: Boolean,
    loaded: (String) -> Boolean,
    proven: (String) -> Long?,
    fiat: (String) -> FiatLine?,
    onAdd: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wallets)) },
        text = {
            Column(Modifier.verticalScroll(rememberProbedScroll("HomeScreen3"))) {
                for (w in wallets) {
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(w.id) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SealView(w.seal, SealSizes.ADDRESS)
                        Column(Modifier.weight(1f)) {
                            Text(w.title, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                levelName(w.level) + "  " + w.seal.code,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (!hidden && !loaded(w.id)) {
                                Text(stringResource(R.string.figure_loading), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else if (!hidden) {
                                val sats = proven(w.id)
                                if (sats != null) {
                                    Text(amountWithUnit(sats, unit), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                    FiatFigureText(fiat(w.id))
                                } else {
                                    Text(stringResource(R.string.figure_unavailable), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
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
fun feeRateName(r: FeeRate): String = stringResource(
    when (r) {
        FeeRate.STANDARD -> R.string.fee_standard
        FeeRate.PRIORITY -> R.string.fee_priority
        FeeRate.MAXIMUM -> R.string.fee_maximum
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
