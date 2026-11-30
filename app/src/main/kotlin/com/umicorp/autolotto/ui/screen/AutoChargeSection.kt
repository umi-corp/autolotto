@file:OptIn(ExperimentalLayoutApi::class)

package com.umicorp.autolotto.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.umicorp.autolotto.R
import com.umicorp.autolotto.charge.CHARGE_AMOUNTS
import com.umicorp.autolotto.charge.ChargeRowState
import com.umicorp.autolotto.charge.chargeRowState
import com.umicorp.autolotto.charge.won
import com.umicorp.autolotto.ui.theme.LgAmber
import com.umicorp.autolotto.ui.vm.SettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class ChargeSheet { Enable, ChangePin, Reconsent, Resume, History }

/**
 * 설정 › 계정의 "예치금 자동 충전 [실험]" 행과 종속 행, 그 시트들(DESIGN 결정 1·2).
 * 켜기는 시트 끝 버튼에서만, 끄기는 스위치만 한다(켜진 상태에서 행 본문은 반응하지 않는다).
 * [historyRequest]가 바뀌면 충전 기록 시트를 연다(알림 진입).
 */
@Composable
internal fun AutoChargeRows(
    vm: SettingsViewModel,
    isLoggedIn: Boolean,
    autoEnabled: Boolean,
    historyRequest: Int,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val charge by vm.charge.collectAsState()
    val state = chargeRowState(isLoggedIn, charge, autoEnabled)
    var sheet by remember { mutableStateOf<ChargeSheet?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(historyRequest) { if (historyRequest > 0) sheet = ChargeSheet.History }

    fun turnOff() {
        vm.disableCharge()
        onMessage(resources.getString(R.string.chargeSnackOff))
    }

    fun save(message: Int?, pin: CharArray?, closeSheet: Boolean = true, action: suspend () -> Unit) {
        if (saving) {
            pin?.fill('\u0000')
            return
        }
        saving = true
        scope.launch {
            val done = try {
                action()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            } finally {
                pin?.fill('\u0000')
                saving = false
            }
            if (closeSheet) sheet = null
            if (done && message != null) onMessage(resources.getString(message))
        }
    }

    val rowSheet = when (state) {
        ChargeRowState.OFF -> ChargeSheet.Enable
        ChargeRowState.PAUSED -> ChargeSheet.History
        ChargeRowState.RECONSENT -> ChargeSheet.Reconsent
        else -> null
    }
    val alert = state == ChargeRowState.PAUSED || state == ChargeRowState.RECONSENT
    val switchDescription = stringResource(R.string.chargeSwitchDesc) +
        if (alert) ", " + stringResource(R.string.chargeStatePaused) else ""
    ListItem(
        modifier = if (rowSheet != null) Modifier.clickable { sheet = rowSheet } else Modifier,
        colors = transparentListColors(),
        leadingContent = { SettingIcon(Icons.Rounded.Bolt, LgAmber) },
        headlineContent = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.chargeTitle), fontWeight = FontWeight.Bold)
                ExperimentalPill()
            }
        },
        supportingContent = { ChargeRowStatus(state, alert, won(context, charge.amount)) },
        trailingContent = {
            Switch(
                checked = state != ChargeRowState.LOGGED_OUT && charge.enabled,
                onCheckedChange = { if (state == ChargeRowState.OFF) sheet = ChargeSheet.Enable else turnOff() },
                enabled = state != ChargeRowState.LOGGED_OUT,
                modifier = Modifier.semantics { contentDescription = switchDescription },
            )
        },
    )

    when {
        state == ChargeRowState.LOGGED_OUT -> Unit
        charge.enabled -> {
            HorizontalDivider()
            if (state == ChargeRowState.PAUSED) {
                DependentRow(stringResource(R.string.chargeHistoryResume), MaterialTheme.colorScheme.error) { sheet = ChargeSheet.History }
            } else {
                DependentRow(stringResource(R.string.chargeHistory)) { sheet = ChargeSheet.History }
            }
            HorizontalDivider()
            ListItem(
                colors = transparentListColors(),
                leadingContent = { Spacer(Modifier.width(40.dp)) },
                headlineContent = { Text(stringResource(R.string.chargeAmount), fontWeight = FontWeight.SemiBold) },
                trailingContent = {
                    InlineDropdown(
                        selected = charge.amount,
                        options = CHARGE_AMOUNTS,
                        label = { won(context, it) },
                        onSelect = { vm.setChargeAmount(it) },
                    )
                },
            )
            HorizontalDivider()
            DependentRow(stringResource(R.string.chargeChangePin)) { sheet = ChargeSheet.ChangePin }
        }
        charge.records.isNotEmpty() -> {
            HorizontalDivider()
            DependentRow(stringResource(R.string.chargeHistory)) { sheet = ChargeSheet.History }
        }
    }

    val close = { sheet = null }
    when (sheet) {
        ChargeSheet.Enable -> EnableChargeSheet(
            initialAmount = charge.amount,
            autoEnabled = autoEnabled,
            saving = saving,
            checkLink = vm::checkChargeLink,
            onDismiss = close,
            onEnable = { pin, amount ->
                save(if (autoEnabled) R.string.chargeSnackOn else R.string.chargeSnackOnAutoOff, pin) { vm.enableCharge(pin, amount) }
            },
        )
        ChargeSheet.ChangePin -> ChangePinSheet(
            saving = saving,
            onDismiss = close,
            onPin = { pin -> save(R.string.chargeSnackPinChanged, pin) { vm.changeChargePin(pin) } },
        )
        ChargeSheet.Reconsent -> ReconsentSheet(
            saving = saving,
            onDismiss = close,
            onAgree = { save(null, null) { vm.reconsentCharge() } },
            onDecline = {
                sheet = null
                turnOff()
            },
        )
        ChargeSheet.Resume -> ResumeChargeSheet(
            charge = charge,
            saving = saving,
            onDismiss = close,
            onResume = { pin, reconsented ->
                save(R.string.chargeSnackResumed, pin) { vm.resumeCharge(pin, reconsented) }
            },
        )
        ChargeSheet.History -> ChargeHistorySheet(
            charge = charge,
            onRefresh = vm::refreshCharge,
            onDismiss = close,
            onResume = { sheet = ChargeSheet.Resume },
            onClear = { save(null, null, closeSheet = false) { vm.clearChargeHistory() } },
        )
        null -> Unit
    }
}

/** 상태별 보조 문구(DESIGN 결정 2 표). 멈춤·재동의는 아이콘보다 문구가 먼저다. */
@Composable
private fun ChargeRowStatus(state: ChargeRowState, alert: Boolean, amount: String) {
    val error = MaterialTheme.colorScheme.error
    val (text, color) = when (state) {
        ChargeRowState.LOGGED_OUT -> stringResource(R.string.hintLoginRequired) to error
        ChargeRowState.OFF -> stringResource(R.string.chargeRowOff) to Color.Unspecified
        ChargeRowState.ON -> stringResource(R.string.chargeRowOn, amount) to Color.Unspecified
        ChargeRowState.ON_AUTO_OFF -> stringResource(R.string.chargeRowAutoOff) to warningInk()
        ChargeRowState.PAUSED -> stringResource(R.string.chargeRowPaused) to error
        ChargeRowState.RECONSENT -> stringResource(R.string.chargeRowReconsent) to warningInk()
    }
    val weight = if (alert || state == ChargeRowState.ON_AUTO_OFF) FontWeight.SemiBold else null
    if (alert) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Rounded.Warning, contentDescription = null, tint = color, modifier = Modifier.padding(top = 2.dp).size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(text, color = color, fontWeight = weight)
        }
    } else {
        Text(text, color = color, fontWeight = weight)
    }
}

/** 기능 행 아래 종속 행(아이콘 자리만큼 들여 쓴다). */
@Composable
private fun DependentRow(title: String, color: Color = Color.Unspecified, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = transparentListColors(),
        leadingContent = { Spacer(Modifier.width(40.dp)) },
        headlineContent = { Text(title, color = color, fontWeight = FontWeight.SemiBold) },
        trailingContent = {
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        },
    )
}
