package com.umicorp.autolotto.charge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.os.SystemClock
import android.util.Base64
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import com.umicorp.autolotto.dhlottery.ApiConstants
import com.umicorp.autolotto.dhlottery.DhlotterySession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** 키패드 칸 위치(WebView px). [digitSlots] 는 위→아래, 왼→오른 순 숫자 칸 10개. */
internal class Keypad(val digitSlots: List<Rect>, val clear: Rect)

/** 사이트 팝업 상태 한 번. */
internal data class Popups(val alert: String?, val delay: Boolean, val others: Int) {
    val anyOpen: Boolean get() = alert != null || delay || others > 0
}

/**
 * 창 없는 WebView 로 충전 화면을 다룬다(P1: 정확 알람 → 워커 경로에서 화면 꺼짐·잠금·Doze 14/14). 메인 스레드 전용.
 * 탭은 실제 터치 이벤트(`dispatchTouchEvent`)라 nProtect 키패드가 사람 입력과 같게 받는다.
 */
internal class ChargePage private constructor(private val web: WebView) {

    private var pageDone: CompletableDeferred<String>? = null

    /** 사이트가 띄운 네이티브 alert 문구(마지막 것). confirm·prompt 는 승인하지 않는다(AC11). */
    var nativeAlert: String? = null
        private set
    var nativeConfirmSeen = false
        private set

    init {
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.userAgentString = ApiConstants.DEFAULT_HEADERS.getValue("User-Agent")
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                pageDone?.complete(url)
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                nativeAlert = message
                result.confirm()
                return true
            }

            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                nativeConfirmSeen = true
                result.cancel()
                return true
            }

            override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String?, result: JsPromptResult): Boolean {
                nativeConfirmSeen = true
                result.cancel()
                return true
            }
        }
    }

    val currentUrl: String get() = web.url.orEmpty()

    suspend fun load(url: String) {
        val done = CompletableDeferred<String>().also { pageDone = it }
        web.loadUrl(url)
        // 시간 초과를 취소 예외가 아닌 오류로 낸다(작업 취소와 구분해 결과로 바꾸려고).
        withTimeoutOrNull(PAGE_TIMEOUT_MS) { done.await() } ?: error("page_timeout")
        delay(500)
    }

    /** JS 결과(JSON 문자열). 값은 로그에 남기지 않는다. */
    suspend fun eval(script: String): String {
        val out = CompletableDeferred<String>()
        web.evaluateJavascript(script) { out.complete(it ?: "null") }
        return withTimeoutOrNull(EVAL_TIMEOUT_MS) { out.await() } ?: error("eval_timeout")
    }

    suspend fun evalString(script: String): String = unquote(eval(script))

    suspend fun waitFor(cond: String, timeoutMs: Long, stepMs: Long = 150): Boolean {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < end) {
            if (eval("(function(){try{return !!($cond)}catch(e){return false}})()") == "true") return true
            delay(stepMs)
        }
        return false
    }

    suspend fun popups(): Popups {
        val j = JSONObject(evalString(PageScripts.POPUPS))
        val alert = listOfNotNull(j.optString("alert").takeIf { it.isNotBlank() }, nativeAlert).joinToString(" / ").ifBlank { null }
        return Popups(alert, j.optBoolean("delay"), j.optInt("others") + if (nativeConfirmSeen) 1 else 0)
    }

    suspend fun dots(): Int = eval(PageScripts.DOTS).toIntOrNull() ?: -1

    /** 키패드 칸 위치. CSS px → WebView px. 키패드가 화면 밖이거나 칸 수가 다르면 구조 이상. */
    suspend fun keypad(): Keypad {
        val j = JSONObject(evalString(PageScripts.KEYPAD_LAYOUT))
        val scale = web.width / j.getDouble("innerWidth")
        fun rect(a: JSONArray) = Rect(
            (a.getDouble(0) * scale).roundToInt(), (a.getDouble(1) * scale).roundToInt(),
            ((a.getDouble(0) + a.getDouble(2)) * scale).roundToInt(), ((a.getDouble(1) + a.getDouble(3)) * scale).roundToInt(),
        )
        val keys = j.getJSONArray("keys").let { arr -> (0 until arr.length()).map { arr.getJSONObject(it) } }
        if (rect(j.getJSONArray("keypad")).bottom > web.height) error("keypad_off_screen")
        val digits = keys.filter { it.getString("kind") == "data" }.map { rect(it.getJSONArray("rect")) }
        val clear = keys.singleOrNull { it.getString("kind") == "clear" } ?: error("no_clear_key")
        if (digits.size != DIGIT_SLOTS) error("digit_slots_${digits.size}")
        return Keypad(digits, rect(clear.getJSONArray("rect")))
    }

    /** 화면 그리기 판독용 캡처(교차 확인). */
    fun capture(): Bitmap = Bitmap.createBitmap(web.width, web.height, Bitmap.Config.ARGB_8888).also { web.draw(Canvas(it)) }

    /** 이미 받은 스프라이트 원본과, 원본 좌표로 옮긴 숫자 칸 사각형(주 판독, 화면 해상도와 무관). */
    suspend fun sprite(): Pair<Bitmap, List<Rect>> {
        val j = JSONObject(evalString(PageScripts.SPRITE_DUMP))
        val bytes = Base64.decode(j.getString("png").substringAfter(","), Base64.DEFAULT)
        val sprite = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("sprite_decode")
        val img = j.getJSONArray("img")
        val sx = sprite.width / img.getDouble(2)
        val sy = sprite.height / img.getDouble(3)
        val keys = j.getJSONArray("keys").let { a -> (0 until a.length()).map { a.getJSONArray(it) } }
        val rects = keys.map { k ->
            Rect(
                ((k.getDouble(0) - img.getDouble(0)) * sx).roundToInt(), ((k.getDouble(1) - img.getDouble(1)) * sy).roundToInt(),
                ((k.getDouble(0) + k.getDouble(2) - img.getDouble(0)) * sx).roundToInt(),
                ((k.getDouble(1) + k.getDouble(3) - img.getDouble(1)) * sy).roundToInt(),
            )
        }
        return sprite to rects
    }

    /**
     * 숫자 칸 탭: 터치 효과 오버레이가 걷힐 때까지(최대 3초) 기다린 뒤 누른다. [beforeTap] 은 기다림이 끝나고
     * 실제 터치를 보내기 직전에 불린다(6자리째의 "제출함" 표시를 터치와 붙이려고).
     */
    suspend fun tapDigit(keypad: Keypad, slot: Int, beforeTap: () -> Unit = {}) {
        if (!waitFor(PageScripts.digitKeyFree(slot), timeoutMs = 3_000, stepMs = 50)) error("digit_covered")
        beforeTap()
        tap(keypad.digitSlots[slot])
    }

    /** 전체삭제는 실제 탭으로만 먹는다(nProtect 가 JS click 을 무시한다). */
    suspend fun clear(keypad: Keypad) = tap(keypad.clear)

    suspend fun closePopup(): Boolean {
        eval(PageScripts.CLOSE_POPUP)
        return waitFor(PageScripts.POPUP_GONE, timeoutMs = 3_000)
    }

    private suspend fun tap(r: Rect) {
        val x = r.exactCenterX()
        val y = r.exactCenterY()
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, t: Long) = MotionEvent.obtain(down, t, action, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }.also { web.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN, down)
        delay(60)
        send(MotionEvent.ACTION_UP, SystemClock.uptimeMillis())
    }

    fun destroy() {
        web.stopLoading()
        web.clearCache(true)
        web.destroy()
    }

    companion object {
        private const val PAGE_TIMEOUT_MS = 20_000L
        private const val EVAL_TIMEOUT_MS = 10_000L

        /**
         * 창에 붙이지 않은 WebView 를 화면 크기로 배치하고, 워커가 HTTP 로그인한 세션 쿠키를 옮겨 심는다.
         * 메인 스레드에서 부른다.
         */
        fun open(context: Context, session: DhlotterySession): ChargePage {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            for ((domain, cookies) in session.cookies.snapshot()) {
                val attrs = if (domain.startsWith(".")) "; Domain=$domain" else ""
                for ((name, value) in cookies) cm.setCookie("https://${domain.removePrefix(".")}", "$name=$value; Path=/; Secure$attrs")
            }
            cm.flush()
            val dm = context.resources.displayMetrics
            val w = minOf(dm.widthPixels, dm.heightPixels)
            val h = maxOf(dm.widthPixels, dm.heightPixels)
            val web = WebView(context)
            web.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            web.layout(0, 0, w, h)
            return ChargePage(web)
        }

        /** evaluateJavascript 가 돌려준 JSON 문자열 값을 Kotlin 문자열로 푼다. */
        fun unquote(json: String): String = if (json == "null") "" else JSONArray("[$json]").getString(0)
    }
}
