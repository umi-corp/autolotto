package com.umicorp.autolotto.chargepoc

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.FrameLayout
import com.umicorp.autolotto.dhlottery.ApiConstants
import com.umicorp.autolotto.dhlottery.AuthService
import com.umicorp.autolotto.dhlottery.DhlotterySession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * 충전 키패드 POC 화면(디버그 소스셋 전용). 명령은 adb 인텐트 extra `cmd` 로 받는다.
 *
 * 자격증명은 앱 전용 저장소 `files/poc.env` 에서 한 번 읽고 즉시 지운다(값은 로그에 남기지 않는다).
 */
class ChargePocActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running: Job? = null
    private lateinit var web: WebView
    private lateinit var driver: WebDriver
    private var creds: PocCredentials? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WebView.setWebContentsDebuggingEnabled(true)
        web = WebView(this)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            userAgentString = ApiConstants.DEFAULT_HEADERS.getValue("User-Agent")
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        driver = WebDriver(web)
        web.webViewClient = driver.client
        web.webChromeClient = driver.chromeClient
        // edge-to-edge 에서 키패드 아랫줄이 제스처 바 밑에 깔리지 않게 시스템 바만큼 비운다.
        val root = FrameLayout(this).apply { addView(web) }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsets.CONSUMED
        }
        setContentView(root)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun handle(intent: Intent?) {
        val cmd = intent?.getStringExtra("cmd") ?: return
        if (running?.isActive == true) {
            log("busy: '$cmd' 무시")
            return
        }
        running = scope.launch {
            runCatching { dispatch(cmd, intent) }
                .onFailure { log("cmd=$cmd 실패: ${it.javaClass.simpleName}: ${it.message}") }
        }
    }

    private suspend fun dispatch(cmd: String, intent: Intent) {
        log("cmd=$cmd 시작")
        when (cmd) {
            "cookie-login" -> cookieLogin()
            "open" -> driver.load(CHARGE_URL)
            "cycle" -> cycles(intent.getIntExtra("n", 1))
            "tap-test" -> tapTest(intent.getStringExtra("seq").orEmpty(), intent.getLongExtra("gap", 400))
            "charge" -> chargeOnce(intent)
            else -> log("알 수 없는 cmd=$cmd")
        }
        log("cmd=$cmd 끝 url=${driver.currentUrl().substringBefore('?')}")
    }

    private fun loadCreds(): PocCredentials {
        creds?.let { return it }
        val file = File(filesDir, "poc.env")
        val parsed = PocCredentials.parse(file.takeIf { it.exists() }?.readText().orEmpty())
        file.delete()
        creds = parsed
        log("자격증명 로드: id=${parsed.userId.isNotEmpty()} pw=${parsed.password.isNotEmpty()} pin=${parsed.pin != null}")
        return parsed
    }

    /** 앱의 기존 HTTP 로그인(OkHttp)으로 세션을 만들고 쿠키를 WebView 로 옮긴다. */
    private suspend fun cookieLogin() {
        val c = loadCreds()
        val session = DhlotterySession()
        AuthService(session).login(c.userId, c.password)
        val cm = CookieManager.getInstance()
        cm.removeAllCookies(null)
        for ((domain, cookies) in session.cookies.snapshot()) {
            val host = domain.removePrefix(".")
            for ((name, value) in cookies) {
                val attrs = if (domain.startsWith(".")) "; Domain=$domain" else ""
                cm.setCookie("https://$host", "$name=$value; Path=/; Secure$attrs")
            }
            log("쿠키 이식 domain=$domain names=${cookies.keys}")
        }
        cm.flush()
        driver.load(CHARGE_URL)
    }

    // ---------------------------------------------------------------- 키패드 공통

    private class Keypad(val keypad: Rect, val digitSlots: List<Rect>, val clear: Rect)

    private class Reading(val keypad: Keypad, val screen: Bitmap, val readings: List<String>, val map: DigitMapResult)

    /** 금액·시간·점검 확인 → 충전 화면 새로 열기 → 5,000원 선택 → 충전하기 → 키패드 대기. */
    private suspend fun openKeypad(): Keypad {
        check(isChargeWindow(LocalTime.now(KST))) { "충전 가능 시간(00:10~23:55) 밖" }
        driver.load(CHARGE_URL)
        check(!driver.currentUrl().contains("/login")) { "로그인 세션 없음" }
        check(driver.waitFor(PageScripts.SITE_FLAGS_LOADED, timeoutMs = 10_000)) { "간편충전 상태 조회 시간 초과" }
        val flags = JSONObject(WebDriver.unquote(driver.eval(PageScripts.SITE_FLAGS, logResult = false)))
        check(flags.optString("use") == "Y" && flags.optString("maint") == "N") { "간편충전 중지 또는 점검 중: $flags" }
        val selected = WebDriver.unquote(driver.eval(PageScripts.selectAmount(POC_AMOUNT), logResult = false))
        check(selected == POC_AMOUNT.toString()) { "금액 선택 실패: $selected" }
        check(WebDriver.unquote(driver.eval(PageScripts.PRESS_CHARGE, logResult = false)) == "clicked") { "충전하기 버튼 없음" }
        check(driver.waitFor(PageScripts.KEYPAD_READY, timeoutMs = 10_000)) { "키패드 미표시 dialogs=${driver.dialogs.takeLast(2)}" }
        delay(400) // 팝업 등장 애니메이션
        return layout()
    }

    private suspend fun layout(): Keypad {
        val j = JSONObject(WebDriver.unquote(driver.eval(PageScripts.KEYPAD_LAYOUT, logResult = false)))
        val scale = web.width / j.getDouble("innerWidth")
        fun rect(a: org.json.JSONArray) = Rect(
            (a.getDouble(0) * scale).roundToInt(), (a.getDouble(1) * scale).roundToInt(),
            ((a.getDouble(0) + a.getDouble(2)) * scale).roundToInt(), ((a.getDouble(1) + a.getDouble(3)) * scale).roundToInt(),
        )
        val keys = j.getJSONArray("keys").let { arr -> (0 until arr.length()).map { arr.getJSONObject(it) } }
        val keypad = rect(j.getJSONArray("keypad"))
        check(keypad.bottom <= web.height) { "키패드가 화면 밖: $keypad web=${web.width}x${web.height}" }
        return Keypad(
            keypad = keypad,
            digitSlots = keys.filter { it.getString("kind") == "data" }.map { rect(it.getJSONArray("rect")) },
            clear = keys.single { it.getString("kind") == "clear" }.let { rect(it.getJSONArray("rect")) },
        )
    }

    private suspend fun readKeypad(ocr: KeypadOcr, kp: Keypad): Reading {
        val screen = ViewOps.capture(this, web)
        val readings = withContext(Dispatchers.Default) { ocr.readSlots(screen, kp.digitSlots) }
        return Reading(kp, screen, readings, buildDigitMap(readings))
    }

    private suspend fun tapRect(r: Rect) = ViewOps.tap(web, r.exactCenterX(), r.exactCenterY())

    /**
     * 숫자 칸 탭. nProtect 는 방금 누른 칸 위에 터치 효과 오버레이를 500ms 띄우고, 그 위에 떨어진 터치는
     * data-action 이 없어 조용히 버린다(실측: 같은 칸 420ms 간격 재탭 유실). 칸 중심이 칸 자신을 가리킬 때까지 기다린다.
     */
    private suspend fun tapDigit(kp: Keypad, slot: Int) {
        check(driver.waitFor(PageScripts.digitKeyFree(slot), timeoutMs = 3_000, stepMs = 50)) { "숫자 칸 #$slot 이 3초 동안 가려져 있음" }
        tapRect(kp.digitSlots[slot])
    }

    private suspend fun dots(): Int = driver.eval(PageScripts.DOTS, logResult = false).toInt()

    private suspend fun closePopup(): Boolean {
        driver.eval(PageScripts.CLOSE_POPUP, logResult = false)
        return driver.waitFor(PageScripts.POPUP_GONE, timeoutMs = 3_000)
    }

    private suspend fun siteStatus(): String {
        driver.eval(PageScripts.FETCH_STATUS, logResult = false)
        check(driver.waitFor(PageScripts.STATUS_READY, timeoutMs = 10_000)) { "잔액 조회 시간 초과" }
        return WebDriver.unquote(driver.eval(PageScripts.STATUS_VALUE, logResult = false))
    }

    private fun save(name: String, bmp: Bitmap) {
        val dir = File(filesDir, "poc").apply { mkdirs() }
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ---------------------------------------------------------------- Phase 1

    /**
     * 키패드를 n 번 열어 OCR 표를 만들고, 숫자 한 칸 탭 → 점 1개 확인 → 전체삭제 → 점 0개 확인 → 닫기.
     * PIN 은 쓰지 않는다(한 자리만 누르므로 6자리째 자동 제출이 일어날 수 없다).
     */
    private suspend fun cycles(n: Int) {
        val ocr = KeypadOcr()
        driver.load(CHARGE_URL)
        log("status before ${siteStatusSafe()}")
        var mapped = 0
        var tapOk = 0
        try {
            for (i in 1..n) {
                val t0 = System.currentTimeMillis()
                var line = "cycle $i/$n"
                try {
                    val kp = openKeypad()
                    val t1 = System.currentTimeMillis()
                    val r = readKeypad(ocr, kp)
                    val t2 = System.currentTimeMillis()
                    save("cycle_%02d.png".format(i), KeypadOcr.annotate(r.screen, kp.keypad, kp.digitSlots, r.readings))
                    line += " readings=${r.readings} open=${t1 - t0}ms ocr=${t2 - t1}ms"
                    val map = r.map
                    if (map !is DigitMapResult.Ok) {
                        line += " ABORT(${(map as DigitMapResult.Rejected).reason})"
                    } else {
                        mapped++
                        val digit = ('0' + (i % 10))
                        tapDigit(kp, map.slotOf.getValue(digit))
                        delay(300)
                        val afterTap = dots()
                        tapRect(kp.clear)
                        delay(300)
                        val afterClear = dots()
                        if (afterTap == 1 && afterClear == 0) tapOk++
                        line += " tap(slot=${map.slotOf[digit]}) dots=$afterTap clear→$afterClear"
                    }
                } catch (e: Exception) {
                    line += " ERROR ${e.message}"
                } finally {
                    line += " closed=${closePopup()} total=${System.currentTimeMillis() - t0}ms"
                    log(line)
                }
            }
        } finally {
            ocr.close()
        }
        log("SUMMARY mapped=$mapped/$n tapVerified=$tapOk/$n")
        log("status after ${siteStatusSafe()}")
    }

    /**
     * 더미 숫자열(1~5자리, 실제 PIN 아님)을 gap 간격으로 눌러 점 개수가 자릿수와 같은지 본다. 6자리째는 자동 제출이라 막는다.
     * 같은 칸 연속 입력이 터치 효과 오버레이에 먹히던 문제의 회귀 확인용.
     */
    private suspend fun tapTest(seq: String, gap: Long) {
        check(seq.length in 1..5 && seq.all { it in '0'..'9' }) { "seq 는 1~5자리 숫자만" }
        val ocr = KeypadOcr()
        try {
            val kp = openKeypad()
            val r = readKeypad(ocr, kp)
            val map = r.map as? DigitMapResult.Ok ?: error("OCR 불완전: ${r.readings}")
            for (ch in seq) {
                val t = System.currentTimeMillis()
                tapDigit(kp, map.slotOf.getValue(ch))
                delay((gap - (System.currentTimeMillis() - t)).coerceAtLeast(0))
            }
            delay(300)
            log("tap-test seq=$seq gap=${gap}ms dots=${dots()} expect=${seq.length}")
        } finally {
            ocr.close()
            runCatching { layout().let { tapRect(it.clear) }; delay(300); log("tap-test clear→${dots()}") }
            log("tap-test closed=${closePopup()}")
        }
    }

    private suspend fun siteStatusSafe() = runCatching { siteStatus() }.getOrElse { "조회 실패: ${it.message}" }

    // ---------------------------------------------------------------- Phase 2

    /**
     * 실제 5,000원 충전 1회. 소유자 승인 후 `--es confirm phase2-5000` 으로만 실행된다.
     * PIN 첫 자리를 누르기 전에 시도 표식을 남겨 어떤 경우에도 두 번째 시도를 막는다.
     */
    private suspend fun chargeOnce(intent: Intent) {
        check(intent.getStringExtra("confirm") == "phase2-5000") { "승인 토큰 없음" }
        val marker = File(filesDir, "poc_charge_attempted")
        check(!marker.exists()) { "이미 한 번 시도함(${marker.readText()}) — 재시도 금지" }
        val pin = checkNotNull(loadCreds().pin) { "PIN 없음" }
        check(pin.length == 6 && pin.all { it in '0'..'9' }) { "PIN 형식 오류(6자리 숫자 아님)" }

        val t0 = System.currentTimeMillis()
        driver.load(CHARGE_URL)
        val before = JSONObject(siteStatus())
        val beforeBalance = before.getInt("balance")
        log("before balance=$beforeBalance charges=${before.getInt("charges")}")

        val ocr = KeypadOcr()
        val kp = openKeypad()
        val tOcr = System.currentTimeMillis()
        val r = try { readKeypad(ocr, kp) } finally { ocr.close() }
        val ocrMs = System.currentTimeMillis() - tOcr
        save("charge_keypad.png", KeypadOcr.annotate(r.screen, kp.keypad, kp.digitSlots, r.readings))
        val map = r.map
        if (map !is DigitMapResult.Ok) {
            closePopup()
            error("OCR 불완전, PIN 미입력으로 중단: ${(map as DigitMapResult.Rejected).reason}")
        }

        marker.writeText(java.time.ZonedDateTime.now(KST).toString())
        for ((k, ch) in pin.withIndex()) {
            tapDigit(kp, map.slotOf.getValue(ch))
            delay(350)
            log("PIN 자리 ${k + 1}/6 입력(******)")
            if (k < pin.lastIndex) {
                val d = dots()
                if (d != k + 1) {
                    tapRect(kp.clear)
                    closePopup()
                    error("점 개수 불일치(기대 ${k + 1}, 실제 $d) — 제출 전 중단, 재시도 금지")
                }
            }
        }
        // 6자리째에서 키패드가 doenterCharge() 로 ecAccountWithdraw.do 를 자동 호출한다. 결과는 잔액으로 판정한다.
        val tSubmit = System.currentTimeMillis()
        var verdict: ChargeVerdict = ChargeVerdict.Pending
        var alert = ""
        var after: JSONObject? = null
        while (verdict == ChargeVerdict.Pending && System.currentTimeMillis() - tSubmit < 90_000) {
            delay(1_000)
            val popups = JSONObject(WebDriver.unquote(driver.eval(PageScripts.SITE_POPUPS, logResult = false)))
            alert = popups.getString("alert")
            val others = popups.getJSONArray("others")
            if (others.length() > 0) { verdict = ChargeVerdict.Failed("알 수 없는 팝업: $others"); break }
            if (System.currentTimeMillis() - tSubmit > 5_000 && dots() in 0..5 && alert.isEmpty()) {
                verdict = ChargeVerdict.Failed("6자리째 미등록(점 ${dots()}개)"); break
            }
            after = runCatching { JSONObject(siteStatus()) }.getOrNull()
            verdict = judgeCharge(beforeBalance, after?.getInt("balance"), alert)
        }
        val totalMs = System.currentTimeMillis() - t0
        log("RESULT verdict=$verdict before=$beforeBalance/${before.getInt("charges")} after=${after?.optInt("balance")}/${after?.optInt("charges")} alert='$alert' ocrMs=$ocrMs totalMs=$totalMs")
        when (val v = verdict) {
            ChargeVerdict.Succeeded -> driver.eval(PageScripts.CLOSE_ALERT, logResult = false)
            is ChargeVerdict.Failed -> error("충전 실패: ${v.reason} — 재시도 금지")
            ChargeVerdict.Pending -> error("90초 내 판정 불가(미확인) — 재시도 금지")
        }
    }

    private fun log(msg: String) = Log.i(TAG, msg)

    companion object {
        const val TAG = "ChargePoc"
        const val MOBILE = "https://m.dhlottery.co.kr"
        const val CHARGE_URL = "$MOBILE/mypage/mndpChrg"
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
