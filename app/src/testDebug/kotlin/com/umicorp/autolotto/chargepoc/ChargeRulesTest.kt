package com.umicorp.autolotto.chargepoc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class ChargeRulesTest {
    private val shuffled = listOf("0", "2", "1", "3", "4", "6", "5", "9", "7", "8")

    @Test fun `all ten digits once maps each digit to its slot`() {
        val ok = buildDigitMap(shuffled) as DigitMapResult.Ok
        assertEquals(1, ok.slotOf['2'])
        assertEquals(9, ok.slotOf['8'])
    }

    @Test fun `rejects missing, duplicate, non-digit and multi-char readings`() {
        assertTrue(buildDigitMap(shuffled.dropLast(1)) is DigitMapResult.Rejected)
        assertTrue(buildDigitMap(shuffled.toMutableList().also { it[9] = "7" }) is DigitMapResult.Rejected)
        assertTrue(buildDigitMap(shuffled.toMutableList().also { it[0] = "O" }) is DigitMapResult.Rejected)
        assertTrue(buildDigitMap(shuffled.toMutableList().also { it[0] = "" }) is DigitMapResult.Rejected)
        assertTrue(buildDigitMap(shuffled.toMutableList().also { it[0] = "01" }) is DigitMapResult.Rejected)
    }

    @Test fun `charge window is 00_10 to 23_55`() {
        assertFalse(isChargeWindow(LocalTime.of(0, 9)))
        assertTrue(isChargeWindow(LocalTime.of(0, 10)))
        assertTrue(isChargeWindow(LocalTime.of(23, 54)))
        assertFalse(isChargeWindow(LocalTime.of(23, 55)))
    }

    @Test fun `charge succeeds only on exact balance increase`() {
        assertEquals(ChargeVerdict.Succeeded, judgeCharge(10_000, 15_000, "예치금 충전이 완료되었습니다."))
        assertEquals(ChargeVerdict.Succeeded, judgeCharge(10_000, 15_000, ""))
        assertEquals(ChargeVerdict.Pending, judgeCharge(10_000, 10_000, "예치금 충전이 완료되었습니다."))
        assertEquals(ChargeVerdict.Pending, judgeCharge(10_000, null, ""))
        assertTrue(judgeCharge(10_000, 20_000, "") is ChargeVerdict.Failed)
        assertTrue(judgeCharge(10_000, 10_000, "비밀번호가 일치하지 않습니다.") is ChargeVerdict.Failed)
    }
}
