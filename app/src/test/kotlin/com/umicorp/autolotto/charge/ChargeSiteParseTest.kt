package com.umicorp.autolotto.charge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ChargeSiteParseTest {

    // 2026-11-30 받은 selectSmrtChrgInfo.do 응답(개인정보 자리는 가린 값).
    private val linked = """
        {"resultCode":null,"resultMessage":null,"data":{
          "vBankInfo":{"virtualAccountUse":"Y","maintenaceUseYn":"N","configKey":"VC"},
          "easyChargeUser":{"userNm":"x","kbankAccount":"1001234567890","drwAccountUseYn":"Y","easyChargeUse":"Y",
            "easyChargeMsg":"현재 간편충전 처리가 일시적으로 지연되고 있습니다.","accountAuthCnt":5,"eventUse":"N",
            "maintenaceUseYn":"N","maintenaceMsg":"매일 23:55분 부터","configKey":"EC"},
          "dlyMndpChrgNmtm":4}}
    """.trimIndent()

    @Test
    fun `a linked usable account reads as linked with today's count`() {
        assertEquals(EasyChargeInfo(linked = true, usable = true, maintenance = false, todayCount = 4), parseEasyChargeInfo(linked))
    }

    @Test
    fun `no k bank account reads as not linked`() {
        assertFalse(parseEasyChargeInfo(linked.replace("\"1001234567890\"", "\"\"")).linked)
        assertFalse(parseEasyChargeInfo("""{"data":{"easyChargeUser":null,"dlyMndpChrgNmtm":0}}""").linked)
    }

    @Test
    fun `maintenance and a stopped easy charge are reported`() {
        val info = parseEasyChargeInfo(linked.replace("\"easyChargeUse\":\"Y\"", "\"easyChargeUse\":\"N\"").replace("\"maintenaceUseYn\":\"N\",\"maintenaceMsg\"", "\"maintenaceUseYn\":\"Y\",\"maintenaceMsg\""))

        assertFalse(info.usable)
        assertTrue(info.maintenance)
    }

    @Test(expected = IOException::class)
    fun `an html page instead of json is a connection failure`() {
        parseEasyChargeInfo("<!DOCTYPE html><html>login</html>")
    }

    @Test
    fun `the sale limit is closed only on N`() {
        assertTrue(parseSaleLimitOpen("""{"saleAmtChk":"Y"}"""))
        assertFalse(parseSaleLimitOpen("""{"saleAmtChk":"N"}"""))
    }

    @Test(expected = IOException::class)
    fun `a sale limit answer that is not json is a connection failure`() {
        parseSaleLimitOpen("<html></html>")
    }

    @Test
    fun `today's remaining charge amount is read from the rendered text`() {
        assertEquals(130_000, parseAvailableAmount("※ 오늘 충전 가능 금액 : 130,000"))
        assertEquals(150_000, parseAvailableAmount("※ 오늘 충전 가능 금액 : 150,000원"))
        assertEquals(0, parseAvailableAmount("※ 오늘 충전 가능 금액 : 0"))
        assertNull(parseAvailableAmount("※ 오늘 충전 가능 금액 : "))
        assertNull(parseAvailableAmount(""))
    }
}
