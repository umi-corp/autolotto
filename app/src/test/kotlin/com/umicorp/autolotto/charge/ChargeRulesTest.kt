package com.umicorp.autolotto.charge

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ChargeRulesTest {

    // ---- 성공 판정 (F9, AC12, AC13-1) ----

    private fun seen(
        balance: Int? = null,
        alert: String? = null,
        delayPopup: Boolean = false,
        unknownPopup: Boolean = false,
        submitStarted: Boolean? = true,
        dots: Int = -1,
        elapsedMs: Long = 1_000,
        confirmTapped: Boolean = false,
    ) = Observation(balance, alert, delayPopup, unknownPopup, submitStarted, dots, elapsedMs, confirmTapped)

    @Test
    fun `only an exact balance increase is a success`() {
        assertEquals(Verdict.Success(15_000), judgeCharge(5_000, 10_000, seen(balance = 15_000)))
        assertEquals(Verdict.Failed(ChargeReason.R19, null, 10_000), judgeCharge(5_000, 10_000, seen(balance = 10_000)))
        assertEquals(Verdict.Wait, judgeCharge(5_000, 10_000, seen(balance = 5_000)))
    }

    @Test
    fun `the completion text alone is not a success`() {
        assertEquals(Verdict.Wait, judgeCharge(5_000, 10_000, seen(balance = 5_000, alert = "예치금 충전이 완료되었습니다.")))
        assertEquals(
            Verdict.Unconfirmed(ChargeReason.R23, 5_000),
            judgeCharge(5_000, 10_000, seen(balance = 5_000, alert = "예치금 충전이 완료되었습니다.", elapsedMs = 300_000)),
        )
    }

    @Test
    fun `a failure message containing the completion words still fails`() {
        assertEquals(
            Verdict.Failed(ChargeReason.R18, "예치금 충전이 완료되지 않았습니다.", 5_000),
            judgeCharge(5_000, 10_000, seen(balance = 5_000, alert = "예치금 충전이 완료되지 않았습니다.")),
        )
        val joined = "예치금 충전이 완료되었습니다. / 처리 중 오류가 발생했습니다."
        assertEquals(Verdict.Failed(ChargeReason.R18, joined, 5_000), judgeCharge(5_000, 10_000, seen(balance = 5_000, alert = joined)))
    }

    @Test
    fun `a site failure message is kept verbatim`() {
        assertEquals(
            Verdict.Failed(ChargeReason.R18, "비밀번호가 일치하지 않습니다.", 5_000),
            judgeCharge(5_000, 10_000, seen(balance = 5_000, alert = "비밀번호가 일치하지 않습니다.")),
        )
    }

    @Test
    fun `the delay popup asks for the confirmation tap only once`() {
        assertEquals(Verdict.TapDelayConfirm, judgeCharge(5_000, 10_000, seen(balance = 5_000, delayPopup = true)))
        assertEquals(Verdict.Wait, judgeCharge(5_000, 10_000, seen(balance = 5_000, delayPopup = true, confirmTapped = true)))
    }

    @Test
    fun `after the confirmation tap the balance or a site message decides`() {
        assertEquals(Verdict.Success(15_000), judgeCharge(5_000, 10_000, seen(balance = 15_000, delayPopup = true, confirmTapped = true)))
        assertEquals(
            Verdict.Failed(ChargeReason.R18, "간편충전 처리 중 오류", 5_000),
            judgeCharge(5_000, 10_000, seen(balance = 5_000, alert = "간편충전 처리 중 오류", confirmTapped = true)),
        )
    }

    @Test
    fun `unconfirmed after five minutes says R22 if the confirmation was tapped and R23 otherwise`() {
        assertEquals(
            Verdict.Unconfirmed(ChargeReason.R22, 5_000),
            judgeCharge(5_000, 10_000, seen(balance = 5_000, delayPopup = true, confirmTapped = true, elapsedMs = 300_000)),
        )
        assertEquals(
            Verdict.Unconfirmed(ChargeReason.R23, 5_000),
            judgeCharge(5_000, 10_000, seen(balance = 5_000, elapsedMs = 300_000)),
        )
    }

    @Test
    fun `an unknown popup fails even with the exact balance`() {
        assertEquals(Verdict.Failed(ChargeReason.R20, null, 15_000), judgeCharge(5_000, 10_000, seen(balance = 15_000, unknownPopup = true)))
    }

    @Test
    fun `no submission five seconds after the sixth digit fails`() {
        assertEquals(Verdict.Wait, judgeCharge(5_000, 10_000, seen(submitStarted = false, dots = 5, elapsedMs = 4_000)))
        assertEquals(
            Verdict.Failed(ChargeReason.R21, null, null),
            judgeCharge(5_000, 10_000, seen(submitStarted = false, dots = 5, elapsedMs = 5_000)),
        )
        assertEquals(
            Verdict.Failed(ChargeReason.R21, null, null),
            judgeCharge(5_000, 10_000, seen(submitStarted = null, dots = 5, elapsedMs = 6_000)),
        )
        assertEquals(Verdict.Wait, judgeCharge(5_000, 10_000, seen(submitStarted = true, dots = 5, elapsedMs = 6_000)))
    }

    @Test
    fun `after the confirmation tap a missing submit signal is not a failure`() {
        assertEquals(
            Verdict.Wait,
            judgeCharge(5_000, 10_000, seen(balance = 5_000, submitStarted = null, dots = 0, elapsedMs = 30_000, confirmTapped = true)),
        )
    }

    // ---- 판독 표 (AC9, P1) ----

    private val sprite = listOf("3", "7", "0", "9", "1", "6", "2", "8", "4", "5")

    @Test
    fun `the sprite reading is used when the screen reading abstains`() {
        val choice = chooseDigitMap(sprite, sprite.toMutableList().also { it[2] = "?" })

        assertEquals(2, (choice as DigitChoice.Ok).slotOf.getValue('0'))
    }

    @Test
    fun `an incomplete sprite reading presses nothing`() {
        assertEquals(DigitChoice.Rejected(ChargeReason.R13), chooseDigitMap(sprite.toMutableList().also { it[0] = "?" }, sprite))
        assertEquals(DigitChoice.Rejected(ChargeReason.R13), chooseDigitMap(sprite.toMutableList().also { it[3] = "6" }, null))
    }

    @Test
    fun `two complete readings that disagree press nothing`() {
        val swapped = sprite.toMutableList().also { it[3] = "6"; it[5] = "9" }

        assertEquals(DigitChoice.Rejected(ChargeReason.R14), chooseDigitMap(sprite, swapped))
    }

    // ---- 워커 게이트 (AC5·AC7·AC8·AC18) ----

    private val day = LocalDate.of(2026, 12, 6)
    private val on = ChargeData.EMPTY.enable("135790", 10_000, CHARGE_NOTICE_VERSION, "x", "umi")

    private fun gate(data: ChargeData, balance: Int? = 1_000, round: Int = 1251, today: LocalDate = day) =
        chargeGate(data, userId = "umi", round = round, today = today, balance = balance, cost = 5_000)

    @Test
    fun `a never-enabled user and a sufficient balance keep the old purchase path`() {
        assertEquals(ChargeGate.Purchase, gate(ChargeData.EMPTY))
        assertEquals(ChargeGate.Purchase, gate(on, balance = 5_000))
        assertEquals(ChargeGate.Purchase, gate(on.copy(owner = "other")))
    }

    @Test
    fun `a paused feature leaves the old purchase path`() {
        assertEquals(ChargeGate.Purchase, gate(on.copy(paused = true)))
    }

    @Test
    fun `a re-run in a round that already tried does not charge again`() {
        val failed = on.beginAttempt(1, 1L, 1251, day, 1_000).finishAttempt(ChargeResult.FAILED, ChargeReason.R18, 1_000)
        val succeeded = on.beginAttempt(1, 1L, 1251, day, 1_000).finishAttempt(ChargeResult.SUCCESS, null, 11_000)

        assertEquals(ChargeGate.SilentStop, gate(failed))
        assertEquals(ChargeGate.SilentStop, gate(failed.disable(), balance = 50_000))
        assertEquals(ChargeGate.Purchase, gate(succeeded))
        assertEquals(ChargeGate.Check, gate(failed.resume(null), round = 1252, today = day.plusDays(7)))
    }

    @Test
    fun `another account's attempt in this round does not block a different user`() {
        val othersFailure = on.copy(owner = "other").beginAttempt(1, 1L, 1251, day, 1_000)
            .finishAttempt(ChargeResult.FAILED, ChargeReason.R18, 1_000).wipeAccount()

        assertEquals(ChargeGate.Purchase, gate(othersFailure))
        assertEquals(ChargeGate.Check, gate(othersFailure.enable("135790", 10_000, CHARGE_NOTICE_VERSION, "x", "umi")))
    }

    @Test
    fun `the same user re-enabling in a round that already tried does not charge again`() {
        val failedThenWiped = on.beginAttempt(1, 1L, 1251, day, 1_000)
            .finishAttempt(ChargeResult.FAILED, ChargeReason.R18, 1_000).wipeAccount()

        assertEquals(ChargeGate.SilentStop, gate(failedThenWiped.enable("135790", 10_000, CHARGE_NOTICE_VERSION, "x", "umi")))
    }

    @Test
    fun `a second round on the same day does not charge`() {
        val tried = on.beginAttempt(1, 1L, 1251, day, 1_000).finishAttempt(ChargeResult.NOT_CHARGED, ChargeReason.R15, null)

        assertEquals(ChargeGate.SilentStop, gate(tried, round = 1252))
    }

    @Test
    fun `an outdated consent turns the feature off only when a charge is actually about to run`() {
        val outdated = on.copy(consentVersion = CHARGE_NOTICE_VERSION - 1)

        assertEquals(ChargeGate.Check, gate(outdated, balance = null))
        assertEquals(ChargeAction.Skip(ChargeReason.R02), chargeAction(ChargeReason.R02, outdated))
        assertEquals(ChargeAction.Skip(ChargeReason.R08), chargeAction(ChargeReason.R08, outdated))
        assertEquals(ChargeAction.TurnOff, chargeAction(null, outdated))
        assertEquals(ChargeAction.Charge, chargeAction(null, on))
    }

    // ---- F7 사전 확인 순서 ----

    private val kst = ZoneId.of("Asia/Seoul")
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, kst)

    private class FakeSite(
        var games: Int = 0,
        var saleOpen: Boolean = true,
        var info: EasyChargeInfo = EasyChargeInfo(linked = true, usable = true, maintenance = false, todayCount = 0),
    ) : ChargeSiteReads {
        val calls = mutableListOf<String>()
        override suspend fun roundPurchasedGames(round: Int, today: LocalDate): Int = games.also { calls += "ledger" }
        override suspend fun saleLimitOpen(): Boolean = saleOpen.also { calls += "saleLimit" }
        override suspend fun easyChargeInfo(): EasyChargeInfo = info.also { calls += "info" }
    }

    private suspend fun blocker(site: FakeSite, now: ZonedDateTime = at(6, 9), balance: Int? = 1_000) =
        chargeBlocker(site, now, round = 1251, balance = balance)

    @Test
    fun `everything open means no blocker`() = runTest {
        assertNull(blocker(FakeSite()))
    }

    @Test
    fun `sale time is judged first without touching the site`() = runTest {
        val site = FakeSite(games = 5, saleOpen = false)

        assertEquals(ChargeReason.R08, blocker(site, now = at(5, 20, 10)))
        assertTrue(site.calls.isEmpty())
        assertEquals(ChargeReason.R08, blocker(site, now = at(7, 5, 59)))
    }

    @Test
    fun `the round limit comes before the site sale limit and the balance`() = runTest {
        assertEquals(ChargeReason.R09, blocker(FakeSite(games = 5, saleOpen = false), balance = null))
        assertEquals(ChargeReason.R10, blocker(FakeSite(games = 4, saleOpen = false), balance = null))
        assertEquals(ChargeReason.R02, blocker(FakeSite(), balance = null))
    }

    @Test
    fun `charge hours and the easy charge state come after the balance`() = runTest {
        assertEquals(ChargeReason.R04, blocker(FakeSite(), now = at(6, 23, 56)))
        assertEquals(ChargeReason.R11, blocker(FakeSite(info = EasyChargeInfo(false, true, false, 0))))
        assertEquals(ChargeReason.R05, blocker(FakeSite(info = EasyChargeInfo(true, false, false, 0))))
        assertEquals(ChargeReason.R05, blocker(FakeSite(info = EasyChargeInfo(true, true, true, 0))))
        assertEquals(ChargeReason.R06, blocker(FakeSite(info = EasyChargeInfo(true, true, false, 7))))
        assertNull(blocker(FakeSite(info = EasyChargeInfo(true, true, false, 6))))
    }

    @Test
    fun `a failed site read propagates as a connection failure`() = runTest {
        val site = object : ChargeSiteReads {
            override suspend fun roundPurchasedGames(round: Int, today: LocalDate): Int = throw IOException("down")
            override suspend fun saleLimitOpen() = true
            override suspend fun easyChargeInfo() = EasyChargeInfo(true, true, false, 0)
        }
        val error = runCatching { chargeBlocker(site, at(6, 9), 1251, 1_000) }.exceptionOrNull()

        assertTrue(error is IOException)
    }

    @Test
    fun `charge hours are 00 10 to 23 55`() {
        assertFalse(isChargeWindow(at(6, 0, 9).toLocalTime()))
        assertTrue(isChargeWindow(at(6, 0, 10).toLocalTime()))
        assertTrue(isChargeWindow(at(6, 23, 54).toLocalTime()))
        assertFalse(isChargeWindow(at(6, 23, 55).toLocalTime()))
    }
}
