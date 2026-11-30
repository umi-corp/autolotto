@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.umicorp.autolotto.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowOutward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.SecureFlagPolicy
import com.umicorp.autolotto.AppContainer.ChargeLink
import com.umicorp.autolotto.R
import com.umicorp.autolotto.charge.CHARGE_AMOUNTS
import com.umicorp.autolotto.charge.CHARGE_NOTICE_MONTH
import com.umicorp.autolotto.charge.CHARGE_NOTICE_VERSION
import com.umicorp.autolotto.charge.ChargeView
import com.umicorp.autolotto.charge.DEFAULT_CHARGE_AMOUNT
import com.umicorp.autolotto.charge.won
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 자동 충전 시트의 단일 틀(전체 높이, 머리 고정). [secure]면 시트 창에 스크린숏·화면 녹화 차단을 건다(AC4-2) —
 * 비밀번호를 받을 수 있는 시트(켜기·비밀번호 바꾸기·다시 켜기)는 모두 여기로 연다.
 */
@Composable
internal fun ChargeModalSheet(
    onDismiss: () -> Unit,
    secure: Boolean,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    step: Int? = null,
    onClose: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val close = rememberSheetCloser(sheetState, onDismiss)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(
            securePolicy = if (secure) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
        ),
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight()) {
            ChargeSheetHeader(onClose ?: close, step)
            Box(Modifier.weight(1f), content = content)
        }
    }
}

/** 시트 머리: 닫기 · 실험 알약 · 단계(1/3). 스크롤해도 남는다. */
@Composable
private fun ChargeSheetHeader(onClose: () -> Unit, step: Int? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = onClose) {
            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.chargeClose))
        }
        ExperimentalPill()
        Spacer(Modifier.weight(1f))
        if (step != null) {
            Text(
                stringResource(R.string.chargeStep, step),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "실험" 알약(DESIGN 결정 13). 스크린 리더는 "실험 기능"으로 읽는다. */
@Composable
internal fun ExperimentalPill(modifier: Modifier = Modifier) {
    val description = stringResource(R.string.chargeExperimentalDesc)
    StatusPill(
        stringResource(R.string.chargeExperimental),
        PillTone.Warning,
        modifier.clearAndSetSemantics { contentDescription = description },
    )
}

/** 단계 본문: 위는 스크롤, [bottom]은 아래 고정. */
@Composable
private fun StepScaffold(
    bottom: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            content = content,
        )
        HorizontalDivider()
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = bottom,
        )
    }
}

@Composable
internal fun StepTitle(text: String, modifier: Modifier = Modifier, textAlign: TextAlign? = null) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.ExtraBold,
        textAlign = textAlign,
        modifier = modifier.padding(top = 4.dp, bottom = 8.dp).semantics { heading() },
    )
}

@Composable
private fun Lead(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 14.dp),
    )
}

/** 경고 글자색 한 줄 안내(점검 중·자동 구매 꺼짐). */
@Composable
private fun WarnNotice(text: String, icon: Boolean) {
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
        if (icon) {
            Icon(Icons.Rounded.Warning, contentDescription = null, tint = warningInk(), modifier = Modifier.padding(top = 2.dp).size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = warningInk(), style = MaterialTheme.typography.bodyMedium)
    }
    HorizontalDivider()
}

@Composable
private fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** 바깥 브라우저로 여는 줄("… ↗"). */
@Composable
internal fun ExternalLink(text: String, url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Row(
        modifier.heightIn(min = 48.dp)
            .clickable(role = Role.Button) { openUrl(context, url) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(4.dp))
        Icon(Icons.Rounded.ArrowOutward, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
    }
}

/** 아래 고정 주 버튼(딥네이비). */
@Composable
private fun SheetButton(text: String, enabled: Boolean = true, external: Boolean = false, onClick: () -> Unit) {
    CtaButton(onClick = onClick, enabled = enabled, modifier = Modifier.semantics { role = Role.Button }) {
        Text(text, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (external) {
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Rounded.ArrowOutward, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

private val NOTICE_ITEMS = listOf(
    R.string.chargeNotice1Head to R.string.chargeNotice1Body,
    R.string.chargeNotice2Head to R.string.chargeNotice2Body,
    R.string.chargeNotice3Head to R.string.chargeNotice3Body,
    R.string.chargeNotice4Head to R.string.chargeNotice4Body,
    R.string.chargeNotice5Head to R.string.chargeNotice5Body,
    R.string.chargeNotice6Head to R.string.chargeNotice6Body,
    R.string.chargeNotice7Head to R.string.chargeNotice7Body,
)

/** 위험 안내 ①~⑦과 목록 끝의 동의 체크 하나(DESIGN 결정 4). */
@Composable
private fun NoticeStep(
    title: String,
    intro: Boolean,
    maintenance: Boolean,
    agreed: Boolean,
    onAgreed: (Boolean) -> Unit,
    bottom: @Composable ColumnScope.() -> Unit,
) {
    StepScaffold(bottom = bottom) {
        StepTitle(title)
        if (maintenance) WarnNotice(stringResource(R.string.chargeMaintenanceNotice), icon = false)
        if (intro) Lead(stringResource(R.string.chargeNoticeIntro))
        NOTICE_ITEMS.forEachIndexed { index, (head, body) ->
            Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                Text(
                    stringResource(head),
                    fontWeight = FontWeight.Bold,
                    color = if (index == NOTICE_ITEMS.lastIndex) MaterialTheme.colorScheme.error else Color.Unspecified,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider()
        }
        CheckRow(stringResource(R.string.chargeNoticeAgree), agreed, onAgreed)
        Text(
            stringResource(R.string.chargeNoticeVersion, CHARGE_NOTICE_VERSION, CHARGE_NOTICE_MONTH),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
        )
    }
}

/** 충전 금액 고르기(DESIGN 결정 6). */
@Composable
private fun AmountStep(
    amount: Int,
    onAmount: (Int) -> Unit,
    autoEnabled: Boolean,
    bottom: @Composable ColumnScope.() -> Unit,
) {
    val context = LocalContext.current
    StepScaffold(bottom = bottom) {
        StepTitle(stringResource(R.string.chargeAmountTitle))
        Lead(stringResource(R.string.chargeAmountGuide))
        Column(Modifier.selectableGroup()) {
            CHARGE_AMOUNTS.forEach { value ->
                val hint = when (value) {
                    5_000 -> stringResource(R.string.chargeAmountMin)
                    50_000 -> stringResource(R.string.chargeAmountMax)
                    else -> null
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .selectable(selected = value == amount, role = Role.RadioButton) { onAmount(value) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = value == amount, onClick = null)
                    Spacer(Modifier.width(14.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        Text(won(context, value), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (hint != null) {
                            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                HorizontalDivider()
            }
        }
        val selected = won(context, amount)
        Text(
            boldPart(stringResource(R.string.chargeAmountWeekly, selected), selected),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(vertical = 14.dp),
        )
        if (!autoEnabled) WarnNotice(stringResource(R.string.chargeAmountAutoOff), icon = true)
        Spacer(Modifier.padding(bottom = 16.dp))
    }
}

/** 단계 0: 케이뱅크 간편충전 연결 확인. 1초 안에 끝나면 진행 표시 없이 넘어간다. */
@Composable
private fun LinkCheckStep(
    checkLink: suspend () -> ChargeLink,
    onLinked: (maintenance: Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val latestOnLinked by rememberUpdatedState(onLinked)
    var result by remember { mutableStateOf<ChargeLink?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(attempt) {
        result = null
        slow = false
        val spinner = launch {
            delay(1_000)
            slow = true
        }
        val link = checkLink()
        spinner.cancel()
        if (link is ChargeLink.Linked) latestOnLinked(link.maintenance) else result = link
    }
    when (result) {
        null -> if (slow) {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            ) {
                CircularProgressIndicator()
                Text(stringResource(R.string.chargeLinkChecking), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        ChargeLink.NotLinked -> StepScaffold(bottom = {
            SheetButton(stringResource(R.string.chargeLinkButton), external = true) {
                openUrl(context, URL_CHARGE)
            }
            TextButton(onClick = onClose) { Text(stringResource(R.string.chargeClose)) }
        }) {
            StepTitle(stringResource(R.string.chargeLinkMissingTitle))
            Lead(stringResource(R.string.chargeLinkMissingBody))
            Text(stringResource(R.string.chargeLinkSteps), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 16.dp))
        }
        else -> StepScaffold(bottom = {
            SheetButton(stringResource(R.string.retry)) { attempt++ }
            TextButton(onClick = onClose) { Text(stringResource(R.string.chargeClose)) }
        }) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(36.dp))
                Text(stringResource(R.string.chargeLinkError), textAlign = TextAlign.Center)
            }
        }
    }
}

/** 시트를 내린 뒤 닫는다. */
@Composable
private fun rememberSheetCloser(sheetState: SheetState, onDismiss: () -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    return remember(sheetState) {
        val close: () -> Unit = { scope.launch { sheetState.hide() }.invokeOnCompletion { latestOnDismiss() } }
        close
    }
}

/**
 * 켜기 흐름(DESIGN 결정 3): 0 연결 확인 → 1 위험 안내 → 2 비밀번호 ×2 → 3 금액. 마지막 버튼 전에는 아무것도 저장하지 않는다.
 * 2·3단계에서는 닫기·끌어 내리기가 그만두기 확인을 묻고, 뒤로 가기는 앞 단계로 간다.
 */
@Composable
internal fun EnableChargeSheet(
    initialAmount: Int,
    autoEnabled: Boolean,
    saving: Boolean,
    checkLink: suspend () -> ChargeLink,
    onDismiss: () -> Unit,
    onEnable: (pin: CharArray, amount: Int) -> Unit,
) {
    var step by remember { mutableIntStateOf(0) }
    var maintenance by remember { mutableStateOf(false) }
    var agreed by remember { mutableStateOf(false) }
    var amount by remember { mutableIntStateOf(initialAmount.takeIf { it in CHARGE_AMOUNTS } ?: DEFAULT_CHARGE_AMOUNT) }
    var askQuit by remember { mutableStateOf(false) }
    var quitting by remember { mutableStateOf(false) }
    val pin = remember { PinHolder() }
    DisposableEffect(pin) { onDispose { pin.clear() } }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = remember {
            { value: SheetValue ->
                val blocked = value == SheetValue.Hidden && step >= 2 && !quitting
                if (blocked) askQuit = true
                !blocked
            }
        },
    )
    val close = rememberSheetCloser(sheetState, onDismiss)
    ChargeModalSheet(
        onDismiss = onDismiss,
        secure = true,
        sheetState = sheetState,
        step = step.takeIf { it > 0 },
        onClose = { if (step >= 2) askQuit = true else close() },
    ) {
        BackHandler(enabled = step >= 2) {
            if (step == 3) pin.clear()
            step--
        }
        when (step) {
            0 -> LinkCheckStep(checkLink, onLinked = { maintenance = it; step = 1 }, onClose = close)
            1 -> NoticeStep(stringResource(R.string.chargeEnableTitle), intro = true, maintenance, agreed, { agreed = it }) {
                SheetButton(stringResource(R.string.chargeNoticeContinue), enabled = agreed) { step = 2 }
            }
            2 -> PinStep(stringResource(R.string.chargePinTitle), onComplete = { pin.put(it); step = 3 })
            else -> AmountStep(amount, { amount = it }, autoEnabled) {
                SheetButton(stringResource(R.string.chargeTurnOn), enabled = !saving) {
                    pin.take()?.let { onEnable(it, amount) }
                }
            }
        }
        if (askQuit) {
            QuitDialog(
                onKeep = { askQuit = false },
                onQuit = {
                    askQuit = false
                    quitting = true
                    pin.clear()
                    close()
                },
            )
        }
    }
}

@Composable
private fun QuitDialog(onKeep: () -> Unit, onQuit: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.chargeQuitTitle)) },
        text = { Text(stringResource(R.string.chargeQuitBody)) },
        confirmButton = { TextButton(onClick = onQuit) { Text(stringResource(R.string.chargeQuitStop)) } },
        dismissButton = { TextButton(onClick = onKeep) { Text(stringResource(R.string.chargeQuitKeep)) } },
    )
}

/** 비밀번호 바꾸기: 비밀번호 단계만, 단계 표시 없음. 지금 비밀번호는 묻지 않는다(DESIGN 결정 5). */
@Composable
internal fun ChangePinSheet(saving: Boolean, onDismiss: () -> Unit, onPin: (CharArray) -> Unit) {
    ChargeModalSheet(onDismiss = onDismiss, secure = true) {
        PinStep(stringResource(R.string.chargePinNewTitle), onComplete = onPin, enabled = !saving)
    }
}

/** 재동의(DESIGN 결정 9): 고지 단계만. 닫으면 재동의 필요 상태로 남는다. */
@Composable
internal fun ReconsentSheet(saving: Boolean, onDismiss: () -> Unit, onAgree: () -> Unit, onDecline: () -> Unit) {
    var agreed by remember { mutableStateOf(false) }
    ChargeModalSheet(onDismiss = onDismiss, secure = false) {
        NoticeStep(stringResource(R.string.chargeReconsentTitle), intro = false, maintenance = false, agreed, { agreed = it }) {
            SheetButton(stringResource(R.string.chargeReconsentAgree), enabled = agreed && !saving, onClick = onAgree)
            TextButton(onClick = onDecline, enabled = !saving) {
                Text(stringResource(R.string.chargeReconsentDecline), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/**
 * 정지에서 다시 켜기(DESIGN 결정 10): 마지막 기록 요약, 실패·미확인이면 사이트 내역 확인 체크, 선택적으로 새 비밀번호.
 * 고지 판이 바뀌었으면 바뀐 고지를 먼저 보인다(결정 2).
 */
@Composable
internal fun ResumeChargeSheet(
    charge: ChargeView,
    saving: Boolean,
    onDismiss: () -> Unit,
    onResume: (newPin: CharArray?, reconsented: Boolean) -> Unit,
) {
    val reconsent = remember { charge.needsReconsent }
    var step by remember { mutableIntStateOf(if (reconsent) 0 else 1) }
    var agreed by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }
    var newPin by remember { mutableStateOf(false) }
    val last = charge.records.firstOrNull()
    val needsCheck = last != null && resultSpec(last.result).siteCheck
    ChargeModalSheet(onDismiss = onDismiss, secure = true) {
        BackHandler(enabled = step == 2 || (step == 1 && reconsent)) { step-- }
        when (step) {
            0 -> NoticeStep(stringResource(R.string.chargeReconsentTitle), intro = false, maintenance = false, agreed, { agreed = it }) {
                SheetButton(stringResource(R.string.chargeNoticeContinue), enabled = agreed) { step = 1 }
            }
            1 -> StepScaffold(bottom = {
                SheetButton(
                    stringResource(if (newPin) R.string.chargeNext else R.string.chargeResume),
                    enabled = (checked || !needsCheck) && !saving,
                ) { if (newPin) step = 2 else onResume(null, reconsent) }
            }) {
                StepTitle(stringResource(R.string.chargeResumeTitle))
                if (last != null) ResumeSummary(last)
                if (needsCheck) {
                    CheckRow(stringResource(R.string.chargeResumeChecked), checked) { checked = it }
                    ExternalLink(stringResource(R.string.chargeSiteHistory), URL_CHARGE_HISTORY, Modifier.padding(start = 36.dp))
                }
                CheckRow(stringResource(R.string.chargeResumeNewPin), newPin) { newPin = it }
            }
            else -> PinStep(stringResource(R.string.chargePinTitle), onComplete = { onResume(it, reconsent) }, enabled = !saving)
        }
    }
}
