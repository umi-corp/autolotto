package com.umicorp.autolotto.charge

import androidx.annotation.StringRes
import com.umicorp.autolotto.R
import java.time.LocalDate

/** 위험 고지 판. 고지 문구(C0~C10)를 바꾸면 올린다 — 올린 판으로 업데이트되면 다음 충전 전에 다시 동의받는다. */
const val CHARGE_NOTICE_VERSION = 1
const val CHARGE_NOTICE_MONTH = "2026-12"

/** 고를 수 있는 충전 금액(F2). 100,000·150,000원은 오작동 1회의 출금 상한을 줄이려고 뺀다. */
val CHARGE_AMOUNTS = listOf(5_000, 10_000, 20_000, 30_000, 50_000)
const val DEFAULT_CHARGE_AMOUNT = 5_000

/** 케이뱅크 간편충전 비밀번호 자릿수. 6자리째를 누르면 사이트가 바로 제출한다. */
const val CHARGE_PIN_LENGTH = 6

private const val MAX_RECORDS = 50

enum class ChargeResult { SUCCESS, NOT_CHARGED, FAILED, UNCONFIRMED, IN_PROGRESS }

/** 기록·알림의 이유. 이름이 문구 파일의 키(R02~R24)와 같다. */
enum class ChargeReason(@StringRes val text: Int) {
    R02(R.string.chargeReasonR02),
    R03(R.string.chargeReasonR03),
    R04(R.string.chargeReasonR04),
    R05(R.string.chargeReasonR05),
    R06(R.string.chargeReasonR06),
    R07(R.string.chargeReasonR07),
    R08(R.string.chargeReasonR08),
    R09(R.string.chargeReasonR09),
    R10(R.string.chargeReasonR10),
    R11(R.string.chargeReasonR11),
    R12(R.string.chargeReasonR12),
    R13(R.string.chargeReasonR13),
    R14(R.string.chargeReasonR14),
    R15(R.string.chargeReasonR15),
    R16(R.string.chargeReasonR16),
    R17(R.string.chargeReasonR17),
    R18(R.string.chargeReasonR18),
    R19(R.string.chargeReasonR19),
    R20(R.string.chargeReasonR20),
    R21(R.string.chargeReasonR21),
    R22(R.string.chargeReasonR22),
    R23(R.string.chargeReasonR23),
    R24(R.string.chargeReasonR24),
}

/** 회차·하루 시도 몫과 종료 복구 표식. 표시용 기록과 따로 둬서 기록을 지워도 몫이 남는다. */
enum class AttemptState { IN_PROGRESS, SUCCESS, STOPPED }

/**
 * [owner] = 시도한 계정(다른 계정의 몫으로 막지 않는다). [confirmTapped] = 처리 지연 팝업의 '간편충전 확인 요청'을
 * 눌렀다(누르기 전에 기록, 두 번 누르지 않는다 — SPEC D5).
 */
data class Attempt(
    val round: Int,
    val date: LocalDate,
    val state: AttemptState,
    val recordId: Long,
    val owner: String? = null,
    val confirmTapped: Boolean = false,
)

data class ChargeRecord(
    val id: Long,
    val at: Long,
    val round: Int,
    val amount: Int,
    val result: ChargeResult,
    val reason: ChargeReason?,
    val before: Int?,
    val after: Int?,
    val siteMessage: String? = null,
    val siteCode: String? = null,
)

/**
 * 자동 충전 저장 상태 전체. 모든 변경은 이 순수 함수들로 새 값을 만들고 [com.umicorp.autolotto.data.SecureStore.updateCharge]
 * 가 한 번의 commit으로 쓴다(여러 키가 함께 바뀌거나 함께 안 바뀐다).
 */
data class ChargeData(
    val pin: String?,
    val enabled: Boolean,
    val amount: Int,
    val consentVersion: Int,
    val consentAt: String?,
    val paused: Boolean,
    val owner: String?,
    val records: List<ChargeRecord>,
    val attempt: Attempt?,
) {
    /** 로그아웃·계정 변경 안내(`chargeSnackLogout`·`chargeSnackAccountChanged`)를 보일지: 켜져 있었거나 기록이 있었을 때만. */
    val noticeOnWipe: Boolean get() = enabled || records.isNotEmpty()

    /** 데이터 초기화 안내(`chargeResetNote`)를 덧붙일지: 기능을 켠 적이 있을 때만. */
    val everUsed: Boolean get() = noticeOnWipe || owner != null || pin != null

    fun enable(pin: String, amount: Int, consentVersion: Int, consentAt: String, owner: String) = copy(
        pin = pin, enabled = true, amount = amount, consentVersion = consentVersion, consentAt = consentAt,
        paused = false, owner = owner,
    )

    fun disable() = copy(pin = null, enabled = false, paused = false)

    /** 로그아웃·계정 변경. 시도 몫은 남겨 같은 회차 두 번 충전을 막고, 진행 중 표식은 새 계정에 넘기지 않는다. */
    fun wipeAccount() = EMPTY.copy(attempt = attempt?.let { if (it.state == AttemptState.IN_PROGRESS) it.copy(state = AttemptState.STOPPED) else it })

    fun changePin(pin: String) = copy(pin = pin)

    fun changeAmount(amount: Int) = copy(amount = amount)

    /** 꺼진 상태에서는 아무것도 바꾸지 않는다(스위치가 꺼졌는데 비밀번호가 저장되지 않게). */
    fun resume(newPin: String?) = if (!enabled) this else copy(paused = false, pin = newPin ?: pin)

    fun reconsent(version: Int, at: String) = copy(consentVersion = version, consentAt = at)

    fun needsReconsent(currentVersion: Int) = enabled && consentVersion < currentVersion

    /** 이 계정으로 자동 충전이 켜져 있고 비밀번호가 있다. */
    fun activeFor(userId: String) = enabled && pin != null && owner == userId

    /** 이 계정의 시도. 로그아웃 뒤에도 남아 같은 계정이 같은 회차·날에 다시 충전하지 않게 한다. */
    fun attemptOf(userId: String): Attempt? = attempt?.takeIf { it.owner == userId }


    /** 첫 숫자를 누르기 전 표식. 이 commit 뒤로는 이번 회차·오늘의 몫을 쓴 것이다. */
    fun beginAttempt(id: Long, at: Long, round: Int, date: LocalDate, before: Int, amount: Int = this.amount) = copy(
        records = prepend(ChargeRecord(id, at, round, amount, ChargeResult.IN_PROGRESS, null, before, null)),
        attempt = Attempt(round, date, AttemptState.IN_PROGRESS, id, owner = owner),
    )

    /**
     * 처리 지연 팝업의 확인 요청을 누르기 직전 기록. 충전을 완료시킬 수 있는 쓰기 동작이라 시도 안에서 한 번뿐이다.
     * 진행 중이 아니거나 이미 눌렀으면 null(누르지 않는다).
     */
    fun markDelayConfirm(): ChargeData? {
        val current = attempt?.takeIf { it.state == AttemptState.IN_PROGRESS && !it.confirmTapped } ?: return null
        return copy(attempt = current.copy(confirmTapped = true))
    }

    /** 진행 중 시도의 결과. 실패·미확인은 사람이 확인할 때까지 정지한다(도중에 꺼졌으면 꺼진 채로 둔다). */
    fun finishAttempt(
        result: ChargeResult,
        reason: ChargeReason?,
        after: Int?,
        siteMessage: String? = null,
        siteCode: String? = null,
    ): ChargeData {
        val current = attempt ?: return this
        val stop = result == ChargeResult.FAILED || result == ChargeResult.UNCONFIRMED
        return copy(
            records = records.map {
                if (it.id == current.recordId) {
                    it.copy(result = result, reason = reason, after = after, siteMessage = siteMessage, siteCode = siteCode)
                } else {
                    it
                }
            },
            attempt = current.copy(state = if (result == ChargeResult.SUCCESS) AttemptState.SUCCESS else AttemptState.STOPPED),
            paused = enabled && (paused || stop),
        )
    }

    /** 제출 전에 사용자가 끈 경우. 돈이 움직이지 않아 진행 중 기록을 지우고 몫은 쓴 것으로 둔다. */
    fun cancelAttempt(): ChargeData {
        val current = attempt ?: return this
        return copy(records = records.filterNot { it.id == current.recordId }, attempt = current.copy(state = AttemptState.STOPPED))
    }

    /** 앞선 실행이 결과를 쓰기 전에 끝난 흔적. 제출했는지 알 수 없어 미확인·정지로 둔다. */
    fun recoverStaleAttempt(): ChargeData {
        val current = attempt?.takeIf { it.state == AttemptState.IN_PROGRESS } ?: return this
        val known = records.any { it.id == current.recordId }
        val base = if (known) {
            this
        } else {
            copy(records = prepend(ChargeRecord(current.recordId, current.recordId, current.round, amount, ChargeResult.IN_PROGRESS, null, null, null)))
        }
        return base.finishAttempt(ChargeResult.UNCONFIRMED, ChargeReason.R24, after = null)
    }

    /** 같은 회차·같은 이유가 이미 맨 위 기록이면 그대로 둔다(재실행 때 한 줄). */
    fun recordNotCharged(id: Long, at: Long, round: Int, before: Int?, reason: ChargeReason, siteMessage: String? = null): ChargeData {
        val top = records.firstOrNull()
        if (top != null && top.round == round && top.reason == reason && top.result == ChargeResult.NOT_CHARGED) return this
        return copy(records = prepend(ChargeRecord(id, at, round, amount, ChargeResult.NOT_CHARGED, reason, before, null, siteMessage)))
    }

    /** 정지 중이거나 진행 중이면 null(지울 수 없음). 정지는 기록을 보고 확인하라는 상태라 그 근거를 남긴다. */
    fun clearHistory(): ChargeData? =
        if (paused || attempt?.state == AttemptState.IN_PROGRESS) null else copy(records = emptyList())

    private fun prepend(record: ChargeRecord) = (listOf(record) + records).take(MAX_RECORDS)

    override fun toString() =
        "ChargeData(pin=${if (pin == null) "none" else "***"}, enabled=$enabled, amount=$amount, consentVersion=$consentVersion, " +
            "paused=$paused, owner=${owner != null}, records=${records.size}, attempt=$attempt)"

    /** 화면용 값(비밀번호 제외). */
    fun view() = ChargeView(
        enabled = enabled,
        amount = amount,
        paused = paused,
        needsReconsent = needsReconsent(CHARGE_NOTICE_VERSION),
        records = records,
        everUsed = everUsed,
        canClearHistory = clearHistory() != null,
    )

    companion object {
        val EMPTY = ChargeData(
            pin = null, enabled = false, amount = DEFAULT_CHARGE_AMOUNT, consentVersion = 0, consentAt = null,
            paused = false, owner = null, records = emptyList(), attempt = null,
        )
    }
}

/** 설정 화면이 보는 충전 상태. 비밀번호는 담지 않는다. */
data class ChargeView(
    val enabled: Boolean,
    val amount: Int,
    val paused: Boolean,
    val needsReconsent: Boolean,
    val records: List<ChargeRecord>,
    val everUsed: Boolean,
    val canClearHistory: Boolean,
) {
    companion object {
        val EMPTY = ChargeData.EMPTY.view()
    }
}

/** 설정 행 상태 6가지. 정지와 재동의가 겹치면 정지가 먼저다. */
enum class ChargeRowState { LOGGED_OUT, OFF, ON, ON_AUTO_OFF, PAUSED, RECONSENT }

fun chargeRowState(loggedIn: Boolean, view: ChargeView, autoPurchaseEnabled: Boolean): ChargeRowState = when {
    !loggedIn -> ChargeRowState.LOGGED_OUT
    !view.enabled -> ChargeRowState.OFF
    view.paused -> ChargeRowState.PAUSED
    view.needsReconsent -> ChargeRowState.RECONSENT
    !autoPurchaseEnabled -> ChargeRowState.ON_AUTO_OFF
    else -> ChargeRowState.ON
}
