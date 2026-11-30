package com.umicorp.autolotto.charge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import com.umicorp.autolotto.data.SecureStore
import com.umicorp.autolotto.dhlottery.ApiConstants
import com.umicorp.autolotto.dhlottery.AuthService
import com.umicorp.autolotto.dhlottery.DhlotterySession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.ZonedDateTime

/** 충전 엔진 한 번의 결과. */
sealed interface EngineOutcome {
    /** 첫 숫자 전에 멈춤(시도 몫 안 씀). 기록·알림은 호출자가 한다. */
    data class NotCharged(val reason: ChargeReason, val siteMessage: String? = null) : EngineOutcome

    /** 시도 표식 뒤 결과가 기록됐다(성공·실패·미확인, 또는 제출 전 멈춤 R15·R16). */
    data class Finished(val record: ChargeRecord) : EngineOutcome

    /** 제출 전에 사용자가 끄거나 계정이 바뀌었다. 진행 중 기록은 지웠고 몫은 썼다. */
    data object Cancelled : EngineOutcome

    /** 시도 표식 뒤 결과를 저장하지 못했다. 진행 중 표식이 남아 다음 실행·앱 시작이 미확인으로 바꾸고 알린다. */
    data object Unresolved : EngineOutcome
}

/**
 * 예약 구매 워커 안에서 충전을 정확히 한 번 수행한다(재시도 없음, SPEC F8·AC14). PurchaseLock 안에서 부른다.
 *
 * 쓰기 경계: 첫 숫자를 누르기 전에 진행 중 표식을, 처리 지연 팝업의 확인 요청을 누르기 전에 그 사실을,
 * 결과가 나오면 같은 기록을 확정한다. 작업이 취소되거나 프로세스가 끝나면 표식이 남아 다음 실행이 미확인·정지로
 * 바꾸고 알린다. 표식 뒤로는 취소 말고는 예외를 던지지 않는다(워커 재시도로 새지 않게) — 결과로 바꾼다.
 */
class ChargeEngine(
    private val context: Context,
    private val store: SecureStore,
    private val session: DhlotterySession,
    private val auth: AuthService,
    private val userId: String,
    private val now: () -> ZonedDateTime,
) {

    suspend fun run(round: Int, amount: Int, before: Int): EngineOutcome = withContext(Dispatchers.Main) {
        val page = ChargePage.open(context, session)
        try {
            prepare(page, amount)?.let { return@withContext it }
            val keypad = page.keypad()
            val digits = when (val choice = readDigits(page, keypad)) {
                is DigitChoice.Rejected -> return@withContext close(page, EngineOutcome.NotCharged(choice.reason))
                is DigitChoice.Ok -> choice.slotOf
            }
            enter(page, keypad, digits, round, amount, before)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 표식 전: 사이트 구조가 예상과 다르거나 응답이 없다. 숫자를 누르지 않았다.
            close(page, EngineOutcome.NotCharged(ChargeReason.R17))
        } finally {
            page.destroy()
            clearChargeWebData()
        }
    }

    /** 키패드 열기까지. 막히면 시도 안 함 결과, 열리면 null. */
    private suspend fun prepare(page: ChargePage, amount: Int): EngineOutcome? {
        page.load(session.mobile(ApiConstants.CHARGE_PAGE))
        if (page.currentUrl.contains(ApiConstants.LOGIN_PAGE)) return EngineOutcome.NotCharged(ChargeReason.R17)
        runCatching { page.eval(PageScripts.SUBMIT_HOOK) }
        if (!page.waitFor(PageScripts.SITE_FLAGS_LOADED, timeoutMs = 10_000)) return EngineOutcome.NotCharged(ChargeReason.R17)
        val flags = JSONObject(page.evalString(PageScripts.SITE_FLAGS))
        if (flags.optString("use") != "Y" || flags.optString("maint") == "Y") return EngineOutcome.NotCharged(ChargeReason.R05)
        page.popups().takeIf { it.anyOpen }?.let {
            return EngineOutcome.NotCharged(if (it.alert != null) ChargeReason.R12 else ChargeReason.R17, it.alert)
        }
        val available = parseAvailableAmount(page.evalString(PageScripts.AVAILABLE_AMOUNT)) ?: return EngineOutcome.NotCharged(ChargeReason.R17)
        if (available < amount) return EngineOutcome.NotCharged(ChargeReason.R07)
        if (page.evalString(PageScripts.selectAmount(amount)) != amount.toString()) return EngineOutcome.NotCharged(ChargeReason.R17)
        if (page.evalString(PageScripts.PRESS_CHARGE) != "clicked") return EngineOutcome.NotCharged(ChargeReason.R17)
        // 충전하기 → ecAccountCheck.do 사전 확인. 오류면 알림 레이어, 통과하면 키패드 팝업.
        val end = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < end) {
            val popups = page.popups()
            if (popups.alert != null) return EngineOutcome.NotCharged(ChargeReason.R12, popups.alert)
            if (popups.others > 0 || popups.delay) return close(page, EngineOutcome.NotCharged(ChargeReason.R17))
            if (page.eval(PageScripts.KEYPAD_READY) == "true") {
                delay(400) // 팝업 등장 애니메이션
                // 화면 select 값이 아니라 팝업이 실제로 제출할 금액을 확인한다.
                if (page.evalString(PageScripts.POPUP_AMOUNT) != amount.toString()) {
                    return close(page, EngineOutcome.NotCharged(ChargeReason.R17))
                }
                return null
            }
            delay(150)
        }
        return close(page, EngineOutcome.NotCharged(ChargeReason.R17))
    }

    /** 스프라이트 원본 판독이 불완전하면(R13) 화면 판독은 하지 않는다. 판독 그림은 끝나면 바로 버린다. */
    private suspend fun readDigits(page: ChargePage, keypad: Keypad): DigitChoice = KeypadOcr().use { ocr ->
        suspend fun read(image: Bitmap, slots: List<Rect>): List<String>? = try {
            runCatching { withContext(Dispatchers.Default) { ocr.readSlots(image, slots) } }.getOrNull()
        } finally {
            image.recycle()
        }
        val sprite = runCatching { page.sprite() }.getOrNull()?.let { (image, rects) -> read(image, rects) }
        val view = if (buildDigitMap(sprite) == null) null else read(page.capture(), keypad.digitSlots)
        chooseDigitMap(sprite, view)
    }

    /** 시도 표식 → 1~5자리(매번 점 확인) → 6자리째(제출) → 판정. */
    private suspend fun enter(
        page: ChargePage,
        keypad: Keypad,
        digits: Map<Char, Int>,
        round: Int,
        amount: Int,
        before: Int,
    ): EngineOutcome {
        val pin = currentPin() ?: return close(page, EngineOutcome.Cancelled)
        if (pin.size != CHARGE_PIN_LENGTH || pin.any { it !in '0'..'9' }) {
            pin.fill('\u0000')
            return close(page, EngineOutcome.NotCharged(ChargeReason.R17))
        }
        val started = now()
        val id = started.toInstant().toEpochMilli()
        try {
            io { store.updateCharge { it.beginAttempt(id, id, round, started.toLocalDate(), before, amount) } }
        } catch (e: Exception) {
            pin.fill('\u0000')
            return close(page, EngineOutcome.NotCharged(ChargeReason.R17))
        }
        var submitted = false
        try {
            for (k in 0 until CHARGE_PIN_LENGTH) {
                if (!io { store.chargeStillOn(userId) }) {
                    runCatching { page.clear(keypad) }
                    page.closePopup()
                    io { store.updateCharge { it.cancelAttempt() } }
                    return EngineOutcome.Cancelled
                }
                if (page.popups().anyOpen) return stopBeforeSubmit(page, keypad, ChargeReason.R16)
                val last = k == CHARGE_PIN_LENGTH - 1
                page.tapDigit(keypad, digits.getValue(pin[k])) { if (last) submitted = true }
                if (!last) {
                    delay(350)
                    if (page.dots() != k + 1) return stopBeforeSubmit(page, keypad, ChargeReason.R15)
                }
            }
            pin.fill('\u0000')
            return judge(page, amount, before)
        } catch (e: CancellationException) {
            // 진행 중 표식을 그대로 둔다: 다음 실행(워커 재시도·앱 시작)이 미확인(R24)·정지로 바꾸고 알린다.
            throw e
        } catch (e: Exception) {
            return if (submitted) {
                finish(ChargeResult.UNCONFIRMED, ChargeReason.R23, null)
            } else {
                stopBeforeSubmit(page, keypad, ChargeReason.R17)
            }
        } finally {
            pin.fill('\u0000')
        }
    }

    /** 6자리째 뒤: 최대 5분 동안 사이트 상태와 잔액을 살핀다. 확인 요청은 기록한 뒤 한 번만 누른다. */
    private suspend fun judge(page: ChargePage, amount: Int, before: Int): EngineOutcome {
        val start = SystemClock.elapsedRealtime()
        var confirmTapped = false
        var balance: Int? = null
        var lastBalanceRead = 0L
        while (true) {
            delay(1_000)
            val elapsed = SystemClock.elapsedRealtime() - start
            val popups = runCatching { page.popups() }.getOrNull()
            val submit = runCatching { JSONObject(page.evalString(PageScripts.SUBMIT_STATE)) }.getOrNull()
            // 5분이 되는 순간에도 새로 읽어, 마지막 판정이 오래된 잔액으로 미확인이 되지 않게 한다.
            if (elapsed - lastBalanceRead >= balanceInterval(elapsed) || elapsed >= REFLECT_WAIT_MS) {
                balance = auth.getBalance() ?: balance
                lastBalanceRead = elapsed
            }
            val observation = Observation(
                balance = balance,
                alert = popups?.alert,
                delayPopup = popups?.delay == true,
                unknownPopup = (popups?.others ?: 0) > 0,
                submitStarted = submit?.takeIf { it.optBoolean("hook") }?.let { !it.isNull("submit") },
                dots = runCatching { page.dots() }.getOrDefault(-1),
                elapsedMs = elapsed,
                confirmTapped = confirmTapped,
            )
            val siteCode = submit?.optJSONObject("submit")?.optString("code")?.takeIf { it.isNotEmpty() && it != "null" }
            when (val verdict = judgeCharge(before, amount, observation)) {
                Verdict.Wait -> Unit
                Verdict.TapDelayConfirm -> {
                    // 기록이 실패하면 누르지 않는다(예외 → 미확인). 기록된 뒤에만 한 번 누른다.
                    io { store.updateCharge { it.markDelayConfirm() ?: error("delay_confirm_already_tapped") } }
                    confirmTapped = true
                    runCatching { page.eval(PageScripts.TAP_DELAY_CONFIRM) }
                }
                is Verdict.Success -> return finish(ChargeResult.SUCCESS, null, verdict.after, siteCode = siteCode)
                is Verdict.Failed -> return finish(ChargeResult.FAILED, verdict.reason, verdict.after, verdict.siteMessage, siteCode)
                is Verdict.Unconfirmed -> return finish(ChargeResult.UNCONFIRMED, verdict.reason, verdict.after, siteCode = siteCode)
            }
        }
    }

    /** 반영 지연을 생각해 처음 20초는 2초마다, 그 뒤로는 15초마다 잔액을 다시 읽는다. */
    private fun balanceInterval(elapsed: Long) = if (elapsed < 20_000) 2_000L else 15_000L

    private suspend fun stopBeforeSubmit(page: ChargePage, keypad: Keypad, reason: ChargeReason): EngineOutcome {
        runCatching { page.clear(keypad) }
        runCatching { page.closePopup() }
        return finish(ChargeResult.NOT_CHARGED, reason, null)
    }

    private suspend fun finish(
        result: ChargeResult,
        reason: ChargeReason?,
        after: Int?,
        siteMessage: String? = null,
        siteCode: String? = null,
    ): EngineOutcome = try {
        val data = io { store.updateCharge { it.finishAttempt(result, reason, after, siteMessage, siteCode) } }
        EngineOutcome.Finished(data.records.first { it.id == data.attempt?.recordId })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        EngineOutcome.Unresolved
    }

    /** 꺼졌거나(비밀번호 삭제) 계정이 바뀌었으면 null. */
    private suspend fun currentPin(): CharArray? = io {
        store.readCharge().takeIf { it.activeFor(userId) }?.pin?.toCharArray()
    }

    private suspend fun close(page: ChargePage, outcome: EngineOutcome): EngineOutcome {
        runCatching { page.closePopup() }
        return outcome
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }
}
