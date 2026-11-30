package com.umicorp.autolotto.charge

import android.content.Context
import android.content.res.Configuration
import com.umicorp.autolotto.R
import com.umicorp.autolotto.scheduler.Notifications
import java.util.Locale

/** 자동 충전 알림 한 건(SPEC F10). 결과마다 하나, 같은 ID로 덮어써 회차당 하나만 남는다. */
sealed interface ChargeNotice {
    val round: Int

    data class Charged(override val round: Int, val amount: Int, val after: Int) : ChargeNotice
    data class NotCharged(override val round: Int, val record: ChargeRecord) : ChargeNotice
    data class Failed(override val round: Int, val record: ChargeRecord) : ChargeNotice
    data class Unconfirmed(override val round: Int, val record: ChargeRecord) : ChargeNotice
    data class TurnedOff(override val round: Int) : ChargeNotice
}

object ChargeNotifier {
    private const val CHANNEL_ID = "auto_charge"
    private const val NOTIF_ID = 60

    /**
     * 백그라운드에서도 앱 언어(설정의 "system"/"ko"/"en"/"ja")로 문구를 고른다. 워커에는 화면 컨텍스트가 없어
     * 저장된 언어로 설정 컨텍스트를 만든다. "system"이면 기기 언어를 따르는 앱 컨텍스트 그대로.
     */
    fun localized(context: Context, language: String): Context =
        if (language == "system") {
            context
        } else {
            context.createConfigurationContext(
                Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) },
            )
        }

    fun show(context: Context, language: String, notice: ChargeNotice) {
        val c = localized(context, language)
        val (title, body) = when (notice) {
            is ChargeNotice.Charged -> c.getString(R.string.chargeNotifySuccessTitle) to
                c.getString(R.string.chargeNotifySuccessBody, notice.round, won(c, notice.amount), won(c, notice.after))
            is ChargeNotice.NotCharged -> c.getString(R.string.chargeNotifySkipTitle) to
                c.getString(R.string.chargeNotifySkipBody, chargeReasonText(c, notice.record), notice.round)
            is ChargeNotice.Failed -> c.getString(R.string.chargeNotifyFailTitle) to
                c.getString(R.string.chargeNotifyFailBody, chargeReasonText(c, notice.record), notice.round)
            is ChargeNotice.Unconfirmed -> c.getString(R.string.chargeNotifyCheckTitle) to
                c.getString(R.string.chargeNotifyCheckBody, won(c, notice.record.amount), chargeReasonText(c, notice.record), notice.round)
            is ChargeNotice.TurnedOff -> c.getString(R.string.chargeNotifyOffTitle) to
                c.getString(R.string.chargeNotifyOffBody, notice.round)
        }
        Notifications.show(
            context = context,
            title = title,
            body = c.getString(R.string.chargeNotifyExperimentPrefix) + body,
            id = NOTIF_ID,
            tab = Notifications.TAB_CHARGE_HISTORY,
            channelId = CHANNEL_ID,
            channelName = c.getString(R.string.chargeChannelName),
        )
    }
}

/** 금액 표기(기존 `ledgerWon` 틀: ko "5,000원" · en "₩5,000" · ja "5,000ウォン"). */
fun won(context: Context, amount: Int): String =
    context.getString(R.string.ledgerWon, Notifications.formatThousands(amount.toLong()))

/** 기록·알림의 이유 한 줄. 사이트 메시지는 원문 그대로 넣는다. */
fun chargeReasonText(context: Context, record: ChargeRecord): String {
    val unknown = context.getString(R.string.chargeUnknown)
    fun money(v: Int?) = v?.let { won(context, it) } ?: unknown
    return when (val reason = record.reason ?: return "") {
        ChargeReason.R07 -> context.getString(reason.text, won(context, record.amount))
        ChargeReason.R12, ChargeReason.R18 -> context.getString(reason.text, record.siteMessage.orEmpty())
        ChargeReason.R19 -> context.getString(reason.text, money(record.before), money(record.after))
        else -> context.getString(reason.text)
    }
}
