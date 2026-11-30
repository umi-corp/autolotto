package com.umicorp.autolotto.charge

import com.umicorp.autolotto.data.Window
import com.umicorp.autolotto.dhlottery.ApiConstants
import com.umicorp.autolotto.dhlottery.DhlotterySession
import com.umicorp.autolotto.dhlottery.LedgerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate

/** 로그인된 세션으로 충전 전 사이트 값을 읽는다(돈 안 움직임). 켜기 시트 단계 0과 예약 구매 워커가 같이 쓴다. */
class ChargeSite(private val session: DhlotterySession) : ChargeSiteReads {

    override suspend fun easyChargeInfo(): EasyChargeInfo = withContext(Dispatchers.IO) {
        parseEasyChargeInfo(getJson(session.mobile(ApiConstants.SMART_CHARGE_INFO), session.mobile(ApiConstants.CHARGE_PAGE)))
    }

    override suspend fun saleLimitOpen(): Boolean = withContext(Dispatchers.IO) {
        val body = session.post(
            session.ol(ApiConstants.SALE_LIMIT_CHECK),
            "",
            mapOf("X-Requested-With" to "XMLHttpRequest", "Accept" to "application/json", "Referer" to session.ol(ApiConstants.GAME645)),
        ).use {
            if (!it.isSuccessful) throw IOException("sale_limit_http_${it.code}")
            it.body?.string().orEmpty()
        }
        parseSaleLimitOpen(body)
    }

    /** 원장에서 이번 회차 6/45 구매 게임 수(PC·모바일·앱 합산, P2). 회차는 최근 일주일 창 안에 있다. */
    override suspend fun roundPurchasedGames(round: Int, today: LocalDate): Int =
        LedgerService(session).fetch(Window(today.minusDays(7), today)).filter { it.r == round }.sumOf { it.q }

    private fun getJson(url: String, referer: String): String = session.get(
        url,
        mapOf("X-Requested-With" to "XMLHttpRequest", "Accept" to "application/json", "Referer" to referer),
    ).use {
        if (!it.isSuccessful) throw IOException("charge_info_http_${it.code}")
        it.body?.string().orEmpty()
    }
}

/** `selectSmrtChrgInfo.do` 응답. 케이뱅크 계좌 값이 없으면 미연결(사이트 화면의 `.easyBefore` 분기와 같은 기준). */
fun parseEasyChargeInfo(body: String): EasyChargeInfo {
    val data = json(body).optJSONObject("data") ?: throw IOException("charge_info_no_data")
    val user = data.optJSONObject("easyChargeUser")
    return EasyChargeInfo(
        linked = user?.optString("kbankAccount").orEmpty().isNotBlank(),
        usable = user?.optString("easyChargeUse") == "Y",
        maintenance = user?.optString("maintenaceUseYn") == "Y",
        todayCount = data.optInt("dlyMndpChrgNmtm", 0),
    )
}

/** `isSaleLmtAmtChk.do` 응답. "N"일 때만 회차 판매 한도 소진(`game645.do`의 `fnSaleLmtAmtChk`). */
fun parseSaleLimitOpen(body: String): Boolean = json(body).optString("saleAmtChk") != "N"

/** 충전 화면의 "※ 오늘 충전 가능 금액 : 130,000" 문구에서 금액. 숫자가 없으면 null. */
fun parseAvailableAmount(text: String): Int? =
    text.substringAfterLast(':').filter(Char::isDigit).takeIf { it.isNotEmpty() }?.toIntOrNull()

private fun json(body: String): JSONObject {
    if (!body.trimStart().startsWith("{")) throw IOException("charge_not_json")
    return JSONObject(body)
}
