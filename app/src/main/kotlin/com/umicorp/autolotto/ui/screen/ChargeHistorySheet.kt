@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.umicorp.autolotto.ui.screen

import android.icu.text.DateFormat
import android.icu.util.TimeZone
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.umicorp.autolotto.R
import com.umicorp.autolotto.charge.ChargeRecord
import com.umicorp.autolotto.charge.ChargeResult
import com.umicorp.autolotto.charge.ChargeView
import com.umicorp.autolotto.charge.chargeReasonText
import com.umicorp.autolotto.charge.won
import com.umicorp.autolotto.data.LEDGER_ZONE
import com.umicorp.autolotto.dhlottery.ApiConstants
import java.util.Date

internal const val URL_CHARGE_HISTORY = ApiConstants.DEFAULT_MOBILE + ApiConstants.CHARGE_PAGE + "?tab=3"

/** [full] 안의 마지막 [part]만 굵게. */
internal fun boldPart(full: String, part: String, color: Color = Color.Unspecified): AnnotatedString = buildAnnotatedString {
    append(full)
    val start = full.lastIndexOf(part)
    if (start >= 0) addStyle(SpanStyle(fontWeight = FontWeight.Bold, color = color), start, start + part.length)
}

/**
 * 충전 기록(DESIGN 결정 7): 정지 안내 → 최신순 기록 → 기록 모두 지우기. 열 때 워커가 바꾼 상태를 다시 읽는다.
 */
@Composable
internal fun ChargeHistorySheet(
    charge: ChargeView,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    onResume: () -> Unit,
    onClear: () -> Unit,
) {
    var askClear by remember { mutableStateOf(false) }
    val latestOnRefresh by rememberUpdatedState(onRefresh)
    LaunchedEffect(Unit) { latestOnRefresh() }
    val timeFormat = rememberRecordTimeFormat()
    ChargeModalSheet(onDismiss = onDismiss, secure = false) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
        ) {
            item { StepTitle(stringResource(R.string.chargeHistory)) }
            if (charge.paused) item { PausedBanner(onResume) }
            if (charge.records.isEmpty()) {
                item {
                    Column(
                        Modifier.fillParentMaxWidth().fillParentMaxHeight(0.6f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                    ) {
                        Text(stringResource(R.string.chargeEmpty), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        Text(
                            stringResource(R.string.chargeEmptySub),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                itemsIndexed(charge.records) { index, record ->
                    if (index > 0) HorizontalDivider()
                    ChargeRecordItem(record, timeFormat)
                }
                item {
                    HorizontalDivider()
                    if (charge.canClearHistory) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                            TextButton(onClick = { askClear = true }) {
                                Text(stringResource(R.string.chargeClearAll), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    } else {
                        Text(
                            stringResource(R.string.chargeClearBlocked),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                        )
                    }
                }
            }
        }
        if (askClear) {
            AlertDialog(
                onDismissRequest = { askClear = false },
                title = { Text(stringResource(R.string.chargeClearTitle)) },
                text = { Text(stringResource(R.string.chargeClearBody)) },
                confirmButton = {
                    TextButton(onClick = { askClear = false; onClear() }) {
                        Text(stringResource(R.string.chargeClearConfirm), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { askClear = false }) { Text(stringResource(R.string.buttonCancel)) }
                },
            )
        }
    }
}

@Composable
private fun PausedBanner(onResume: () -> Unit) {
    val error = MaterialTheme.colorScheme.error
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Warning, contentDescription = null, tint = error, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.chargePausedTitle),
                color = error,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.semantics { heading() },
            )
        }
        Text(
            stringResource(R.string.chargePausedBody),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onResume) { Text(stringResource(R.string.chargeResume)) }
        }
        HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.outline)
    }
}

/**
 * 결과별 표시: 알약(글자·아이콘·톤)과 결과 문장. [siteCheck] = 실패·미확인(진행 중 포함)은 돈이 움직였을 수 있어
 * 사이트 충전 내역을 확인하게 한다.
 */
internal class ResultSpec(val label: Int, val glyph: String, val tone: PillTone, val sentence: Int, val siteCheck: Boolean)

internal fun resultSpec(result: ChargeResult): ResultSpec = when (result) {
    ChargeResult.SUCCESS -> ResultSpec(R.string.chargePillCharged, "✓", PillTone.Pending, R.string.chargeLineSuccess, false)
    ChargeResult.NOT_CHARGED -> ResultSpec(R.string.chargePillNotCharged, "–", PillTone.Neutral, R.string.chargeLineNotCharged, false)
    ChargeResult.FAILED -> ResultSpec(R.string.chargePillFailed, "✕", PillTone.Error, R.string.chargeLineFailed, true)
    ChargeResult.UNCONFIRMED, ChargeResult.IN_PROGRESS ->
        ResultSpec(R.string.chargePillCheck, "?", PillTone.Warning, R.string.chargeLineUnconfirmed, true)
}

/** 기록 일시 표기(앱 언어, KST). 예: ko "11월 29일 (토) 08:00". */
@Composable
private fun rememberRecordTimeFormat(): DateFormat {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) {
        DateFormat.getInstanceForSkeleton("MMMdEEEHHmm", locale).apply { timeZone = TimeZone.getTimeZone(LEDGER_ZONE.id) }
    }
}

private class RecordTexts(
    val spec: ResultSpec,
    val time: String,
    val pill: String,
    val sentence: String,
    val reason: String,
    val balance: AnnotatedString,
) {
    /** 스크린 리더가 한 덩이로 읽을 글. 금액 줄바꿈 방지 문자는 뺀다. */
    fun description(vararg lines: String) = lines.filter { it.isNotBlank() }.joinToString("\n").replace(WORD_JOINER, "")
}

/** 금액은 줄 끝에서 쪼개지 않는다(DESIGN 결정 7, 등수별 당첨금과 같은 규칙). */
private fun unbreakable(text: String) = text.asIterable().joinToString(WORD_JOINER)

/** 한 기록의 줄들: 언제·회차 → 결과 → 무슨 일 → 왜(사이트 문구 원문) → 잔액. 비밀번호·판독 결과는 없다. */
@Composable
private fun recordTexts(record: ChargeRecord, timeFormat: DateFormat): RecordTexts {
    val context = LocalContext.current
    val spec = resultSpec(record.result)
    val unknown = stringResource(R.string.chargeUnknown)
    fun money(value: Int?) = value?.let { unbreakable(won(context, it)) } ?: unknown
    val balance = if (record.result == ChargeResult.NOT_CHARGED) {
        AnnotatedString(stringResource(R.string.chargeBalanceOne, money(record.before)))
    } else {
        val after = money(record.after)
        val full = stringResource(R.string.chargeBalanceChange, money(record.before), after)
        if (record.result == ChargeResult.SUCCESS) boldPart(full, after, MaterialTheme.colorScheme.onSurface) else AnnotatedString(full)
    }
    return RecordTexts(
        spec = spec,
        time = stringResource(R.string.chargeRecordWhen, timeFormat.format(Date(record.at)), record.round),
        pill = stringResource(spec.label),
        sentence = stringResource(spec.sentence, unbreakable(won(context, record.amount))),
        reason = chargeReasonText(context, record),
        balance = balance,
    )
}

/** 일시·회차 줄 + 결과 알약. 알약이 안 들어가면 다음 줄로 내린다. */
@Composable
private fun RecordHead(texts: RecordTexts) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(texts.time, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        StatusPill("${texts.spec.glyph} ${texts.pill}", texts.spec.tone)
    }
}

@Composable
private fun ChargeRecordItem(record: ChargeRecord, timeFormat: DateFormat) {
    val texts = recordTexts(record, timeFormat)
    val description = texts.description("${texts.time}, ${texts.pill}", texts.sentence, texts.reason, texts.balance.text)
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
        Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description }) {
            RecordHead(texts)
            Text(texts.sentence, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            if (texts.reason.isNotBlank()) {
                Text(texts.reason, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 3.dp))
            }
            Text(
                texts.balance,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (texts.spec.siteCheck) ExternalLink(stringResource(R.string.chargeSiteHistory), URL_CHARGE_HISTORY)
    }
}

/** 다시 켜기 시트의 마지막 기록 요약: 일시·회차 + 알약 + 결과 한 문장. */
@Composable
internal fun ResumeSummary(record: ChargeRecord) {
    val texts = recordTexts(record, rememberRecordTimeFormat())
    val label = stringResource(R.string.chargeLastRecord)
    val description = texts.description(label, "${texts.time}, ${texts.pill}", texts.sentence)
    HorizontalDivider()
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp).clearAndSetSemantics { contentDescription = description }) {
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
        RecordHead(texts)
        Text(texts.sentence, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
    }
    HorizontalDivider()
}
