package com.umicorp.autolotto.chargepoc

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.Presentation
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Base64
import android.util.Log
import android.view.PixelCopy
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.umicorp.autolotto.dhlottery.ApiConstants
import com.umicorp.autolotto.dhlottery.AuthService
import com.umicorp.autolotto.dhlottery.DhlotterySession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.ZonedDateTime
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/**
 * P1 백그라운드 확인용(디버그 전용). 운영 예약 구매와 같은 경로:
 * `schedule` → `setExactAndAllowWhileIdle` 알람 → 이 리시버 → expedited [ChargeProbeWorker].
 * 키패드를 열고 판독한 뒤 숫자 한 칸만 누르고 지운다. PIN 은 읽지도 쓰지도 않는다.
 */
class ChargeProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val mode = intent.getStringExtra("mode") ?: MODE_DETACHED
        when (intent.getStringExtra("cmd")) {
            "schedule" -> {
                val delaySec = intent.getIntExtra("delay", 60)
                val fire = Intent(context, ChargeProbeReceiver::class.java).putExtra("cmd", "fire").putExtra("mode", mode)
                val pi = PendingIntent.getBroadcast(context, 7001, fire, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val at = System.currentTimeMillis() + delaySec * 1000L
                context.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                Log.i(TAG, "scheduled mode=$mode in ${delaySec}s")
            }
            "fire" -> {
                Log.i(TAG, "alarm fired mode=$mode ${deviceState(context)}")
                val req = OneTimeWorkRequestBuilder<ChargeProbeWorker>()
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .setInputData(workDataOf("mode" to mode))
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueue(req)
            }
        }
    }
}

class ChargeProbeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val mode = inputData.getString("mode") ?: MODE_DETACHED
        val out = JSONObject().put("at", ZonedDateTime.now(ChargePocActivity.KST).toString()).put("mode", mode)
            .put("pid", android.os.Process.myPid()).put("stateStart", deviceState(applicationContext))
        val t0 = System.currentTimeMillis()
        runCatching { withContext(Dispatchers.Main) { BgKeypadProbe(applicationContext, mode, out).run() } }
            .onFailure { out.put("error", "${it.javaClass.simpleName}: ${it.message}") }
        out.put("stateEnd", deviceState(applicationContext)).put("totalMs", System.currentTimeMillis() - t0)
        Log.i(TAG, "RESULT $out")
        File(applicationContext.filesDir, "bg_runs.log").appendText("$out\n")
        return Result.success()
    }
}

private class BgKeypadProbe(private val ctx: Context, private val mode: String, private val out: JSONObject) {
    private lateinit var web: WebView
    private lateinit var driver: WebDriver
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var presentation: Presentation? = null

    suspend fun run() {
        val dm = ctx.resources.displayMetrics
        val w = minOf(dm.widthPixels, dm.heightPixels)
        val h = maxOf(dm.widthPixels, dm.heightPixels)
        try {
            val tWeb = System.currentTimeMillis()
            web = when (mode) {
                MODE_VDISPLAY -> attachToVirtualDisplay(w, h, dm.densityDpi)
                else -> WebView(ctx).also {
                    it.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                    it.layout(0, 0, w, h)
                }
            }
            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            web.settings.userAgentString = ApiConstants.DEFAULT_HEADERS.getValue("User-Agent")
            driver = WebDriver(web)
            web.webViewClient = driver.client
            web.webChromeClient = driver.chromeClient
            out.put("webSize", "${web.width}x${web.height}").put("webCreateMs", System.currentTimeMillis() - tWeb)

            val tLoad = System.currentTimeMillis()
            driver.load(ChargePocActivity.CHARGE_URL)
            if (driver.currentUrl().contains("/login")) {
                cookieLogin()
                out.put("login", "http")
            } else {
                out.put("login", "cookie-reused")
            }
            check(!driver.currentUrl().contains("/login")) { "로그인 세션 없음" }
            out.put("pageLoad", true).put("loadMs", System.currentTimeMillis() - tLoad)
            out.put("js", jsProbe())

            val tKp = System.currentTimeMillis()
            val kp = openKeypad()
            out.put("keypadRendered", true).put("keypadMs", System.currentTimeMillis() - tKp)

            val ocr = KeypadOcr()
            try {
                val tCap = System.currentTimeMillis()
                val screen = captureView()
                val keypadCrop = Bitmap.createBitmap(screen, kp.keypad.left, kp.keypad.top, kp.keypad.width(), kp.keypad.height())
                out.put("capture", JSONObject().put("ms", System.currentTimeMillis() - tCap).put("blueRatio", blueRatio(keypadCrop)))
                val tOcr = System.currentTimeMillis()
                val readings = ocr.readSlots(screen, kp.digitSlots)
                val map = buildDigitMap(readings)
                save("${stamp()}_${mode}_capture.png", KeypadOcr.annotate(screen, kp.keypad, kp.digitSlots, readings))
                out.put("ocrView", JSONObject().put("ms", System.currentTimeMillis() - tOcr).put("readings", readings.toString()).put("ok", map is DigitMapResult.Ok))

                val sprite = spriteOcr(ocr, kp)
                val tapMap = (map as? DigitMapResult.Ok) ?: sprite
                if (tapMap == null) {
                    out.put("tap", "skipped(OCR 불완전)")
                } else {
                    val digit = ('0' + (System.currentTimeMillis() % 10).toInt())
                    val slot = tapMap.slotOf.getValue(digit)
                    check(driver.waitFor(PageScripts.digitKeyFree(slot), timeoutMs = 3_000, stepMs = 50)) { "숫자 칸 가려짐" }
                    ViewOps.tap(web, kp.digitSlots[slot].exactCenterX(), kp.digitSlots[slot].exactCenterY())
                    delay(300)
                    val afterTap = dots()
                    ViewOps.tap(web, kp.clear.exactCenterX(), kp.clear.exactCenterY())
                    delay(300)
                    out.put("tap", JSONObject().put("source", if (map is DigitMapResult.Ok) "view" else "sprite").put("dots", afterTap).put("afterClear", dots()))
                }
            } finally {
                ocr.close()
                out.put("closed", runCatching { closePopup() }.getOrDefault(false))
            }
        } finally {
            if (::web.isInitialized) web.destroy()
            presentation?.dismiss()
            display?.release()
            reader?.close()
        }
    }

    private suspend fun attachToVirtualDisplay(w: Int, h: Int, dpi: Int): WebView {
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2).also { reader = it }
        val vd = ctx.getSystemService(DisplayManager::class.java).createVirtualDisplay("chargeprobe", w, h, dpi, r.surface, 0)
        display = vd
        val p = Presentation(ctx, vd.display)
        val wv = WebView(p.context)
        p.setContentView(wv)
        p.show()
        presentation = p
        repeat(40) { if (wv.width > 0 && wv.isAttachedToWindow) return wv; delay(50) }
        error("가상 디스플레이에 WebView 가 붙지 않음(${wv.width}x${wv.height})")
    }

    private suspend fun captureView(): Bitmap {
        val p = presentation
        if (p != null) {
            return suspendCancellableCoroutine { cont ->
                val bmp = Bitmap.createBitmap(web.width, web.height, Bitmap.Config.ARGB_8888)
                PixelCopy.request(p.window!!, bmp, { code ->
                    if (code == PixelCopy.SUCCESS) cont.resume(bmp) else cont.resumeWithException(IllegalStateException("PixelCopy=$code"))
                }, Handler(Looper.getMainLooper()))
            }
        }
        return Bitmap.createBitmap(web.width, web.height, Bitmap.Config.ARGB_8888).also { web.draw(Canvas(it)) }
    }

    /** 이미 받은 스프라이트 그림을 같은 출처 canvas 에 그려 꺼낸 뒤, 칸 사각형으로 잘라 판독한다(화면 그리기와 무관). */
    private suspend fun spriteOcr(ocr: KeypadOcr, kp: Keypad): DigitMapResult.Ok? {
        val t = System.currentTimeMillis()
        val res = runCatching {
            val j = JSONObject(WebDriver.unquote(driver.eval(SPRITE_DUMP, logResult = false)))
            val bytes = Base64.decode(j.getString("png").substringAfter(","), Base64.DEFAULT)
            val sprite = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            val img = j.getJSONArray("img")
            val sx = sprite.width / img.getDouble(2)
            val sy = sprite.height / img.getDouble(3)
            val rects = j.getJSONArray("keys").let { a -> (0 until a.length()).map { a.getJSONArray(it) } }.map { k ->
                Rect(((k.getDouble(0) - img.getDouble(0)) * sx).roundToInt(), ((k.getDouble(1) - img.getDouble(1)) * sy).roundToInt(),
                    ((k.getDouble(0) + k.getDouble(2) - img.getDouble(0)) * sx).roundToInt(), ((k.getDouble(1) + k.getDouble(3) - img.getDouble(1)) * sy).roundToInt())
            }
            save("${stamp()}_${mode}_sprite.png", sprite)
            ocr.readSlots(sprite, rects)
        }
        val readings = res.getOrNull()
        val map = readings?.let { buildDigitMap(it) }
        out.put("ocrSprite", JSONObject().put("ms", System.currentTimeMillis() - t).put("readings", readings.toString())
            .put("ok", map is DigitMapResult.Ok).put("error", res.exceptionOrNull()?.message))
        return map as? DigitMapResult.Ok
    }

    private suspend fun cookieLogin() {
        val c = PocCredentials.parse(File(ctx.filesDir, "poc.env").takeIf { it.exists() }?.readText().orEmpty())
        check(c.userId.isNotEmpty() && c.password.isNotEmpty()) { "poc.env 없음" }
        val session = DhlotterySession()
        AuthService(session).login(c.userId, c.password)
        val cm = CookieManager.getInstance()
        cm.removeAllCookies(null)
        for ((domain, cookies) in session.cookies.snapshot()) {
            val attrs = if (domain.startsWith(".")) "; Domain=$domain" else ""
            for ((name, value) in cookies) cm.setCookie("https://${domain.removePrefix(".")}", "$name=$value; Path=/; Secure$attrs")
        }
        cm.flush()
        driver.load(ChargePocActivity.CHARGE_URL)
    }

    /** 페이지 가시성, requestAnimationFrame 동작, setTimeout(100ms) 실제 지연. */
    private suspend fun jsProbe(): JSONObject {
        driver.eval(JS_PROBE_START, logResult = false)
        delay(1_500)
        return JSONObject(WebDriver.unquote(driver.eval(JS_PROBE_READ, logResult = false)))
    }

    private class Keypad(val keypad: Rect, val digitSlots: List<Rect>, val clear: Rect)

    private suspend fun openKeypad(): Keypad {
        check(driver.waitFor(PageScripts.SITE_FLAGS_LOADED, timeoutMs = 10_000)) { "간편충전 상태 조회 시간 초과" }
        val flags = JSONObject(WebDriver.unquote(driver.eval(PageScripts.SITE_FLAGS, logResult = false)))
        check(flags.optString("use") == "Y" && flags.optString("maint") == "N") { "간편충전 중지 또는 점검 중: $flags" }
        check(WebDriver.unquote(driver.eval(PageScripts.selectAmount(POC_AMOUNT), logResult = false)) == POC_AMOUNT.toString()) { "금액 선택 실패" }
        check(WebDriver.unquote(driver.eval(PageScripts.PRESS_CHARGE, logResult = false)) == "clicked") { "충전하기 버튼 없음" }
        check(driver.waitFor(PageScripts.KEYPAD_READY, timeoutMs = 10_000)) { "키패드 미표시 dialogs=${driver.dialogs.takeLast(2)}" }
        delay(400)
        val j = JSONObject(WebDriver.unquote(driver.eval(PageScripts.KEYPAD_LAYOUT, logResult = false)))
        val scale = web.width / j.getDouble("innerWidth")
        fun rect(a: org.json.JSONArray) = Rect(
            (a.getDouble(0) * scale).roundToInt(), (a.getDouble(1) * scale).roundToInt(),
            ((a.getDouble(0) + a.getDouble(2)) * scale).roundToInt(), ((a.getDouble(1) + a.getDouble(3)) * scale).roundToInt(),
        )
        val keys = j.getJSONArray("keys").let { arr -> (0 until arr.length()).map { arr.getJSONObject(it) } }
        val keypad = rect(j.getJSONArray("keypad"))
        check(keypad.bottom <= web.height) { "키패드가 화면 밖: $keypad" }
        return Keypad(
            keypad,
            keys.filter { it.getString("kind") == "data" }.map { rect(it.getJSONArray("rect")) },
            keys.single { it.getString("kind") == "clear" }.let { rect(it.getJSONArray("rect")) },
        )
    }

    private suspend fun dots(): Int = driver.eval(PageScripts.DOTS, logResult = false).toInt()

    private suspend fun closePopup(): Boolean {
        driver.eval(PageScripts.CLOSE_POPUP, logResult = false)
        return driver.waitFor(PageScripts.POPUP_GONE, timeoutMs = 3_000)
    }

    private fun save(name: String, bmp: Bitmap) {
        val dir = File(ctx.filesDir, "bg").apply { mkdirs() }
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun stamp() = out.getString("at").substring(11, 19).replace(":", "")

    companion object {
        /** 키패드 영역에서 파란 바탕 픽셀 비율. 빈 캡처면 0 에 가깝다. */
        fun blueRatio(bmp: Bitmap): Double {
            val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
            return px.count { Color.blue(it) > Color.red(it) + 60 }.toDouble() / px.size
        }

        const val JS_PROBE_START = """(function(){window.__bg={vis:document.visibilityState, hidden:document.hidden, raf:0, to:null};
            requestAnimationFrame(function(){window.__bg.raf++}); var t0=performance.now();
            setTimeout(function(){window.__bg.to=Math.round(performance.now()-t0)},100); return true;})()"""
        const val JS_PROBE_READ = """JSON.stringify(window.__bg)"""

        /** 스프라이트 PNG(data URL), 스프라이트 img 사각형, 숫자 칸 사각형(위→아래, 왼→오른). 좌표는 CSS px. */
        const val SPRITE_DUMP = """
            (function(){var k=document.querySelector('${PageScripts.KEYPAD}'); var img=k.querySelector('img.kpd-image-button');
              var r=function(e){var b=e.getBoundingClientRect(); return [b.left,b.top,b.width,b.height];};
              var c=document.createElement('canvas'); c.width=img.naturalWidth; c.height=img.naturalHeight; c.getContext('2d').drawImage(img,0,0);
              var keys=[...k.querySelectorAll('img.kpd-data')].filter(function(e){return e.getBoundingClientRect().width>0})
                .filter(function(e){return (e.getAttribute('data-action')||'').indexOf('data:')==0})
                .sort(function(a,b){var p=a.getBoundingClientRect(), q=b.getBoundingClientRect(); return (p.top-q.top)||(p.left-q.left);}).map(r);
              return JSON.stringify({png:c.toDataURL('image/png'), img:r(img), keys:keys});})()
        """
    }
}

private const val TAG = "ChargeBg"
private const val MODE_DETACHED = "detached"
private const val MODE_VDISPLAY = "vdisplay"

private fun deviceState(ctx: Context): JSONObject {
    val pm = ctx.getSystemService(PowerManager::class.java)
    val km = ctx.getSystemService(KeyguardManager::class.java)
    return JSONObject().put("interactive", pm.isInteractive).put("keyguardLocked", km.isKeyguardLocked).put("idle", pm.isDeviceIdleMode)
}
