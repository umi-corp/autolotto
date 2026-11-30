package com.umicorp.autolotto.charge

import android.content.Context
import com.umicorp.autolotto.data.LEDGER_ZONE
import com.umicorp.autolotto.data.SecureStore
import com.umicorp.autolotto.dhlottery.AuthService
import com.umicorp.autolotto.dhlottery.DhlotterySession
import java.time.ZonedDateTime

/** 예약 구매 워커의 충전 단계. 모두 PurchaseLock 안에서 부른다. */
object AutoChargeStep {
    /** 결과를 쓰기 전에 끝난 시도를 미확인(R24)·정지로 바꾸고 알린다. 남은 시도가 없으면 아무것도 하지 않는다. */
    fun recoverStale(context: Context, store: SecureStore) {
        if (store.readCharge().attempt?.state != AttemptState.IN_PROGRESS) return
        val recovered = store.updateCharge { it.recoverStaleAttempt() }
        val record = recovered.records.firstOrNull { it.id == recovered.attempt?.recordId } ?: return
        ChargeNotifier.show(context, store.getLanguage(), ChargeNotice.Unconfirmed(record.round, record))
    }

    /**
     * 구매 직전 충전 분기. true = 구매로 넘어간다(충전 불필요·기능 꺼짐·충전 성공). false = 이번 회차는 사지 않는다
     * (충전 안 함·실패·미확인·이미 시도함). 사전 확인의 사이트 읽기 실패는 던져 워커의 재시도에 맡긴다.
     */
    suspend fun chargeIfNeeded(
        context: Context,
        store: SecureStore,
        session: DhlotterySession,
        auth: AuthService,
        userId: String,
        round: Int,
        cost: Int,
    ): Boolean {
        val now = ZonedDateTime.now(LEDGER_ZONE)
        val data = store.readCharge()
        val mayCharge = data.attemptOf(userId)?.round != round && data.activeFor(userId)
        val balance = if (mayCharge) auth.getBalance() else null
        val language = store.getLanguage()
        when (chargeGate(data, userId, round, now.toLocalDate(), balance, cost)) {
            ChargeGate.Purchase -> return true
            ChargeGate.SilentStop -> return false
            ChargeGate.Check -> Unit
        }
        when (val action = chargeAction(chargeBlocker(ChargeSite(session), now, round, balance), data)) {
            is ChargeAction.Skip -> {
                recordNotCharged(context, store, language, now, round, balance, action.reason, null)
                return false
            }
            ChargeAction.TurnOff -> {
                val id = now.toInstant().toEpochMilli()
                store.updateCharge { it.disable().recordNotCharged(id, id, round, balance, ChargeReason.R03) }
                ChargeNotifier.show(context, language, ChargeNotice.TurnedOff(round))
                return false
            }
            ChargeAction.Charge -> Unit
        }
        val before = checkNotNull(balance)
        val outcome = ChargeEngine(context, store, session, auth, userId) { ZonedDateTime.now(LEDGER_ZONE) }.run(round, data.amount, before)
        return when (outcome) {
            is EngineOutcome.NotCharged -> {
                recordNotCharged(context, store, language, now, round, before, outcome.reason, outcome.siteMessage)
                false
            }
            EngineOutcome.Cancelled, EngineOutcome.Unresolved -> false
            is EngineOutcome.Finished -> {
                val r = outcome.record
                val notice = when (r.result) {
                    ChargeResult.SUCCESS -> ChargeNotice.Charged(round, r.amount, r.after ?: before + r.amount)
                    ChargeResult.FAILED -> ChargeNotice.Failed(round, r)
                    ChargeResult.UNCONFIRMED -> ChargeNotice.Unconfirmed(round, r)
                    ChargeResult.NOT_CHARGED, ChargeResult.IN_PROGRESS -> ChargeNotice.NotCharged(round, r)
                }
                ChargeNotifier.show(context, language, notice)
                r.result == ChargeResult.SUCCESS
            }
        }
    }

    /** 같은 회차·이유가 이미 맨 위 기록이면 기록도 알림도 더하지 않는다(재실행 때 한 줄·알림 하나). */
    private fun recordNotCharged(
        context: Context,
        store: SecureStore,
        language: String,
        now: ZonedDateTime,
        round: Int,
        balance: Int?,
        reason: ChargeReason,
        siteMessage: String?,
    ) {
        val id = now.toInstant().toEpochMilli()
        val record = store.updateCharge { it.recordNotCharged(id, id, round, balance, reason, siteMessage) }.records.first()
        if (record.id == id) ChargeNotifier.show(context, language, ChargeNotice.NotCharged(round, record))
    }
}
