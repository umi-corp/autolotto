package com.umicorp.autolotto.charge

import com.umicorp.autolotto.ui.vm.SettingsViewModel
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

// ---------------------------------------------------------------- 판독 표

/** 키패드 숫자 칸 수(0~9). 나머지 두 칸은 전체삭제·지우기다. */
const val DIGIT_SLOTS = 10

sealed interface DigitChoice {
    /** slotOf['3'] = 숫자 3이 그려진 칸 번호(위→아래, 왼→오른 순). */
    data class Ok(val slotOf: Map<Char, Int>) : DigitChoice
    data class Rejected(val reason: ChargeReason) : DigitChoice
}

/** 칸별 판독값 → 숫자→칸 표. 0~9가 정확히 한 번씩, 칸마다 숫자 하나일 때만. */
fun buildDigitMap(readings: List<String>?): Map<Char, Int>? {
    if (readings == null || readings.size != DIGIT_SLOTS) return null
    if (readings.any { it.length != 1 || it[0] !in '0'..'9' }) return null
    return readings.withIndex().associate { (i, r) -> r[0] to i }.takeIf { it.size == DIGIT_SLOTS }
}

/**
 * 스프라이트 원본 판독이 주 경로, 화면 그리기 판독이 교차 확인(P1: 원본 14/14, 화면 11/14는 모두 기권).
 * 원본이 불완전하면 R13, 둘 다 완전한데 다르면 R14. 화면 판독만 불완전하면 원본 표를 쓴다.
 */
fun chooseDigitMap(sprite: List<String>?, view: List<String>?): DigitChoice {
    val primary = buildDigitMap(sprite) ?: return DigitChoice.Rejected(ChargeReason.R13)
    val cross = buildDigitMap(view)
    if (cross != null && cross != primary) return DigitChoice.Rejected(ChargeReason.R14)
    return DigitChoice.Ok(primary)
}

// ---------------------------------------------------------------- 성공 판정

/**
 * 6자리째 뒤 한 번 살핀 사이트 상태. [dots] -1 = 키패드 팝업 없음, [submitStarted] null = 감시 스크립트 없음,
 * [confirmTapped] = 이번 시도에서 처리 지연 팝업의 확인 요청을 이미 눌렀다.
 */
data class Observation(
    val balance: Int?,
    val alert: String?,
    val delayPopup: Boolean,
    val unknownPopup: Boolean,
    val submitStarted: Boolean?,
    val dots: Int,
    val elapsedMs: Long,
    val confirmTapped: Boolean,
)

sealed interface Verdict {
    data class Success(val after: Int) : Verdict
    data class Failed(val reason: ChargeReason, val siteMessage: String?, val after: Int?) : Verdict
    data class Unconfirmed(val reason: ChargeReason, val after: Int?) : Verdict

    /** 처리 지연 팝업: 확인 요청을 한 번 누르고(누르기 전에 기록) 계속 살핀다. */
    data object TapDelayConfirm : Verdict
    data object Wait : Verdict
}

const val SUBMIT_GRACE_MS = 5_000L
const val REFLECT_WAIT_MS = 300_000L
/** 사이트 완료 알림 "예치금 충전이 완료되었습니다."(P3). "완료되지 않았습니다" 같은 문구는 완료가 아니다. */
private const val COMPLETION_TEXT = "충전이 완료되었습니다"

/**
 * 충전 결과 판정(F9). 성공은 다시 읽은 잔액이 정확히 전 + 금액이고 부정 신호가 없을 때뿐이다.
 * 사이트 완료 문구는 보조 증거일 뿐이다(P3: URL 파라미터만으로도 같은 문구가 나온다).
 * 처리 지연 팝업은 확인 요청을 한 번 누른 뒤 잔액·사이트 메시지로 판정하고, 5분 안에 둘 다 없으면 미확인 R22(D5).
 * 지연 팝업 없이 5분을 기다려도 잔액이 그대로면 미확인 R23.
 */
fun judgeCharge(before: Int, amount: Int, o: Observation): Verdict = when {
    o.unknownPopup -> Verdict.Failed(ChargeReason.R20, null, o.balance)
    o.delayPopup && !o.confirmTapped -> Verdict.TapDelayConfirm
    o.alert != null && !o.alert.split(" / ").all { COMPLETION_TEXT in it } -> Verdict.Failed(ChargeReason.R18, o.alert, o.balance)
    o.balance == before + amount -> Verdict.Success(o.balance)
    o.balance != null && o.balance != before -> Verdict.Failed(ChargeReason.R19, null, o.balance)
    o.elapsedMs >= SUBMIT_GRACE_MS && !o.confirmTapped && o.alert == null && o.submitStarted != true && o.dots in 0..5 ->
        Verdict.Failed(ChargeReason.R21, null, o.balance)
    o.elapsedMs >= REFLECT_WAIT_MS -> Verdict.Unconfirmed(if (o.confirmTapped) ChargeReason.R22 else ChargeReason.R23, o.balance)
    else -> Verdict.Wait
}

// ---------------------------------------------------------------- 워커 게이트

sealed interface ChargeGate {
    /** 기존 구매 경로 그대로. */
    data object Purchase : ChargeGate

    /** 이번 회차·오늘 이미 시도함: 기록·알림·구매 없이 끝낸다(첫 시도가 이미 알렸다). */
    data object SilentStop : ChargeGate

    /** 충전이 필요할 수 있다: 사전 확인으로 간다. */
    data object Check : ChargeGate
}

/**
 * 예약 구매 한 번의 충전 분기(순수). 이번 회차 시도 기록이 무엇보다 먼저다: 실패·미확인 뒤 같은 회차
 * 재실행이 구매하거나 기존 실패 알림을 보내면 "이번 회차는 구매하지 않았다"는 알림과 어긋난다.
 */
fun chargeGate(data: ChargeData, userId: String, round: Int, today: LocalDate, balance: Int?, cost: Int): ChargeGate {
    val mine = data.attemptOf(userId)
    return when {
        mine?.round == round -> if (mine.state == AttemptState.SUCCESS) ChargeGate.Purchase else ChargeGate.SilentStop
        !data.activeFor(userId) -> ChargeGate.Purchase
        balance != null && balance >= cost -> ChargeGate.Purchase
        data.paused -> ChargeGate.Purchase
        mine?.date == today -> ChargeGate.SilentStop
        else -> ChargeGate.Check
    }
}

sealed interface ChargeAction {
    /** 시도하지 않는다: 기록·알림을 남긴다. */
    data class Skip(val reason: ChargeReason) : ChargeAction

    /** 바뀐 고지에 동의하지 않은 채 충전이 필요해짐: 끄고 비밀번호를 지운다(R03·N5). */
    data object TurnOff : ChargeAction

    data object Charge : ChargeAction
}

/** 사전 확인 뒤 할 일. 재동의 미비로 끄는 것은 실제로 충전하려는 순간뿐이다(사전 확인이 막으면 그 이유를 남긴다, DESIGN Q7). */
fun chargeAction(blocker: ChargeReason?, data: ChargeData): ChargeAction = when {
    blocker != null -> ChargeAction.Skip(blocker)
    data.needsReconsent(CHARGE_NOTICE_VERSION) -> ChargeAction.TurnOff
    else -> ChargeAction.Charge
}

// ---------------------------------------------------------------- 사전 확인 (F7)

data class EasyChargeInfo(val linked: Boolean, val usable: Boolean, val maintenance: Boolean, val todayCount: Int)

/** 충전 전 사이트 읽기(돈 안 움직임). 연결 실패는 IOException. */
interface ChargeSiteReads {
    suspend fun roundPurchasedGames(round: Int, today: LocalDate): Int
    suspend fun saleLimitOpen(): Boolean
    suspend fun easyChargeInfo(): EasyChargeInfo
}

private const val ROUND_LIMIT_GAMES = 5
private const val DAILY_CHARGE_COUNT_LIMIT = 7

/** 동행복권 충전 가능 시간(00:10~23:55, KST). */
fun isChargeWindow(now: LocalTime): Boolean =
    !now.isBefore(LocalTime.of(0, 10)) && now.isBefore(LocalTime.of(23, 55))

/**
 * 키패드를 열기 전 "시도하지 않는 조건"의 첫 번째(없으면 null). SPEC 판정 순서: 판매 시간 → 이번 회차 구매액 →
 * 사이트 판매 한도 → 잔액, 그 뒤 충전 쪽 조건. 앞 조건이 걸리면 뒤의 사이트 읽기는 하지 않는다.
 * 오늘 충전 가능 금액(R07)과 충전 전 사이트 오류(R12)는 충전 화면에서 엔진이 판정한다.
 */
suspend fun chargeBlocker(site: ChargeSiteReads, now: ZonedDateTime, round: Int, balance: Int?): ChargeReason? {
    if (!SettingsViewModel.isValidPurchaseTime(now.dayOfWeek.value, now.hour)) return ChargeReason.R08
    if (site.roundPurchasedGames(round, now.toLocalDate()) >= ROUND_LIMIT_GAMES) return ChargeReason.R09
    if (!site.saleLimitOpen()) return ChargeReason.R10
    if (balance == null) return ChargeReason.R02
    if (!isChargeWindow(now.toLocalTime())) return ChargeReason.R04
    val info = site.easyChargeInfo()
    return when {
        !info.linked -> ChargeReason.R11
        !info.usable || info.maintenance -> ChargeReason.R05
        info.todayCount >= DAILY_CHARGE_COUNT_LIMIT -> ChargeReason.R06
        else -> null
    }
}
