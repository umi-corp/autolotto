package com.umicorp.autolotto.charge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ChargeDataTest {

    private val day = LocalDate.of(2026, 12, 6)

    private fun enabled() = ChargeData.EMPTY.enable(
        pin = "135790", amount = 10_000, consentVersion = 1, consentAt = "2026-12-01T10:00+09:00", owner = "umi",
    )

    @Test
    fun `turning off deletes the pin and keeps the history`() {
        val withHistory = enabled().recordNotCharged(id = 1, at = 1L, round = 1250, before = 1_000, reason = ChargeReason.R05)

        val off = withHistory.disable()

        assertNull(off.pin)
        assertFalse(off.enabled)
        assertEquals(1, off.records.size)
    }

    @Test
    fun `logout or account change deletes pin, settings, consent and history`() {
        val used = enabled().recordNotCharged(id = 1, at = 1L, round = 1250, before = 1_000, reason = ChargeReason.R05)

        val wiped = used.wipeAccount()

        assertNull(wiped.pin)
        assertFalse(wiped.enabled)
        assertNull(wiped.owner)
        assertEquals(0, wiped.consentVersion)
        assertTrue(wiped.records.isEmpty())
        assertFalse(wiped.everUsed)
    }

    @Test
    fun `the settings row shows paused before re-consent and needs a login`() {
        val view = enabled().beginAttempt(id = 7, at = 5L, round = 1251, date = day, before = 2_000)
            .finishAttempt(ChargeResult.FAILED, ChargeReason.R21, after = 2_000).copy(consentVersion = 0).view()

        assertEquals(ChargeRowState.PAUSED, chargeRowState(loggedIn = true, view = view, autoPurchaseEnabled = true))
        assertEquals(ChargeRowState.LOGGED_OUT, chargeRowState(loggedIn = false, view = view, autoPurchaseEnabled = true))
        assertEquals(ChargeRowState.RECONSENT, chargeRowState(true, view.copy(paused = false), true))
        assertEquals(ChargeRowState.ON_AUTO_OFF, chargeRowState(true, enabled().view(), false))
        assertEquals(ChargeRowState.ON, chargeRowState(true, enabled().view(), true))
        assertEquals(ChargeRowState.OFF, chargeRowState(true, ChargeView.EMPTY, true))
        assertFalse(view.canClearHistory)
    }

    @Test
    fun `an attempt is marked before the first digit and its result replaces the same record`() {
        val started = enabled().beginAttempt(id = 7, at = 5L, round = 1251, date = day, before = 2_000)

        assertEquals(AttemptState.IN_PROGRESS, started.attempt?.state)
        assertEquals(ChargeResult.IN_PROGRESS, started.records.single().result)

        val done = started.finishAttempt(ChargeResult.SUCCESS, reason = null, after = 12_000)

        assertEquals(AttemptState.SUCCESS, done.attempt?.state)
        val record = done.records.single()
        assertEquals(ChargeResult.SUCCESS, record.result)
        assertEquals(2_000, record.before)
        assertEquals(12_000, record.after)
        assertEquals(10_000, record.amount)
        assertFalse(done.paused)
    }

    @Test
    fun `a failed or unconfirmed result pauses the feature and keeps the pin`() {
        val started = enabled().beginAttempt(id = 7, at = 5L, round = 1251, date = day, before = 2_000)

        val failed = started.finishAttempt(ChargeResult.FAILED, ChargeReason.R18, after = 2_000, siteMessage = "잔액이 부족합니다")
        val unconfirmed = started.finishAttempt(ChargeResult.UNCONFIRMED, ChargeReason.R23, after = 2_000)

        assertTrue(failed.paused)
        assertTrue(unconfirmed.paused)
        assertEquals("135790", failed.pin)
        assertEquals("잔액이 부족합니다", failed.records.single().siteMessage)
        assertEquals(AttemptState.STOPPED, failed.attempt?.state)
    }

    @Test
    fun `a stop before submitting keeps the feature on but still uses the round`() {
        val stopped = enabled().beginAttempt(id = 7, at = 5L, round = 1251, date = day, before = 2_000)
            .finishAttempt(ChargeResult.NOT_CHARGED, ChargeReason.R15, after = null)

        assertFalse(stopped.paused)
        assertTrue(stopped.enabled)
        assertTrue(stopped.attempt?.round == 1251)
        assertTrue(stopped.attempt?.date == day)
        assertFalse(stopped.attempt?.round == 1252)
    }

    @Test
    fun `the delay confirmation is recorded before the tap and can only be recorded once`() {
        val started = enabled().beginAttempt(id = 7, at = 5L, round = 1251, date = day, before = 2_000)

        val marked = started.markDelayConfirm()!!

        assertTrue(marked.attempt!!.confirmTapped)
        assertNull(marked.markDelayConfirm())
        assertNull(enabled().markDelayConfirm())
        assertNull(marked.recoverStaleAttempt().markDelayConfirm())
        assertEquals(ChargeReason.R24, marked.recoverStaleAttempt().records.single().reason)
    }

    @Test
    fun `a leftover in-progress attempt is recovered as unconfirmed and pauses`() {
        val crashed = enabled().beginAttempt(id = 7, at = 5L, round = 1251, date = day, before = 2_000)

        val recovered = crashed.recoverStaleAttempt()

        assertTrue(recovered.paused)
        assertEquals(AttemptState.STOPPED, recovered.attempt?.state)
        assertEquals(ChargeResult.UNCONFIRMED, recovered.records.single().result)
        assertEquals(ChargeReason.R24, recovered.records.single().reason)
        assertEquals(enabled(), enabled().recoverStaleAttempt())
    }

    @Test
    fun `recovery still pauses when the in-progress record is gone from history`() {
        val crashed = enabled().beginAttempt(id = 7, at = 5L, round = 1251, date = day, before = 2_000)
            .copy(records = emptyList())

        val recovered = crashed.recoverStaleAttempt()

        assertTrue(recovered.paused)
        assertEquals(ChargeResult.UNCONFIRMED, recovered.records.single().result)
        assertEquals(1251, recovered.records.single().round)
    }

    @Test
    fun `turning off during the result wait leaves the feature off, not paused, with history clearable`() {
        val off = enabled().beginAttempt(id = 7, at = 5L, round = 1251, date = day, before = 2_000).disable()

        val failed = off.finishAttempt(ChargeResult.FAILED, ChargeReason.R18, after = 2_000, siteMessage = "잔액 부족")
        val recovered = off.recoverStaleAttempt()

        assertFalse(failed.paused)
        assertFalse(recovered.paused)
        assertEquals(ChargeResult.FAILED, failed.records.single().result)
        assertTrue(failed.view().canClearHistory)
    }

    @Test
    fun `resuming does nothing while the feature is off`() {
        val off = enabled().disable()

        assertEquals(off, off.resume(newPin = "246801"))
    }

    @Test
    fun `the text form never shows the pin`() {
        assertFalse("135790" in enabled().toString())
    }

    @Test
    fun `turning off mid-attempt drops the in-progress record but the round stays used`() {
        val started = enabled().beginAttempt(id = 7, at = 5L, round = 1251, date = day, before = 2_000)

        val cancelled = started.disable().cancelAttempt()

        assertTrue(cancelled.records.isEmpty())
        assertEquals(AttemptState.STOPPED, cancelled.attempt?.state)
        assertTrue(cancelled.attempt?.round == 1251)
    }

    @Test
    fun `account wipe keeps the attempt quota but never leaves it in progress`() {
        val started = enabled().beginAttempt(id = 7, at = 5L, round = 1251, date = day, before = 2_000)

        val wiped = started.wipeAccount()

        assertTrue(wiped.attempt?.round == 1251)
        assertEquals(AttemptState.STOPPED, wiped.attempt?.state)
        assertTrue(wiped.records.isEmpty())
    }

    @Test
    fun `the same not-charged reason in the same round is recorded once`() {
        val once = enabled().recordNotCharged(id = 1, at = 1L, round = 1251, before = 1_000, reason = ChargeReason.R05)
        val twice = once.recordNotCharged(id = 2, at = 2L, round = 1251, before = 1_000, reason = ChargeReason.R05)
        val other = twice.recordNotCharged(id = 3, at = 3L, round = 1251, before = 1_000, reason = ChargeReason.R04)

        assertEquals(once, twice)
        assertEquals(listOf(3L, 1L), other.records.map { it.id })
        assertFalse(other.attempt?.round == 1251)
    }

    @Test
    fun `history cannot be cleared while paused or while an attempt is in progress`() {
        val paused = enabled().beginAttempt(id = 7, at = 5L, round = 1251, date = day, before = 2_000)
            .finishAttempt(ChargeResult.FAILED, ChargeReason.R21, after = 2_000)
        val inProgress = enabled().beginAttempt(id = 8, at = 5L, round = 1252, date = day, before = 2_000)
        val off = paused.disable()

        assertNull(paused.clearHistory())
        assertNull(inProgress.clearHistory())
        assertTrue(off.clearHistory()!!.records.isEmpty())
        assertTrue(off.clearHistory()!!.attempt?.round == 1251)
    }

    @Test
    fun `history keeps the newest fifty records`() {
        val many = (1..60).fold(enabled()) { d, i ->
            d.recordNotCharged(id = i.toLong(), at = i.toLong(), round = 1000 + i, before = 0, reason = ChargeReason.R05)
        }

        assertEquals(50, many.records.size)
        assertEquals(60L, many.records.first().id)
    }

    @Test
    fun `resuming clears the pause and can replace the pin`() {
        val paused = enabled().beginAttempt(id = 7, at = 5L, round = 1251, date = day, before = 2_000)
            .finishAttempt(ChargeResult.UNCONFIRMED, ChargeReason.R23, after = 2_000)

        assertEquals("135790", paused.resume(newPin = null).pin)
        val resumed = paused.resume(newPin = "246801")

        assertFalse(resumed.paused)
        assertEquals("246801", resumed.pin)
        assertEquals(1, resumed.records.size)
    }

    @Test
    fun `a notice version newer than the consent needs agreement again`() {
        assertFalse(enabled().needsReconsent(currentVersion = 1))
        assertTrue(enabled().needsReconsent(currentVersion = 2))
        assertFalse(ChargeData.EMPTY.needsReconsent(currentVersion = 2))
        assertFalse(enabled().reconsent(version = 2, at = "x").needsReconsent(currentVersion = 2))
    }
}
