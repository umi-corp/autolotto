package com.umicorp.autolotto.chargepoc

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 창 픽셀 복사와 실제 터치 이벤트 주입. 좌표는 모두 뷰 기준 px. */
object ViewOps {
    /** view 영역 전체를 창 픽셀에서 복사한다(하드웨어 가속 WebView 도 그대로 찍힌다). */
    suspend fun capture(activity: Activity, view: View): Bitmap = suspendCancellableCoroutine { cont ->
        val loc = IntArray(2).also { view.getLocationInWindow(it) }
        val src = Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(activity.window, src, bmp, { code ->
            if (code == PixelCopy.SUCCESS) cont.resume(bmp) else cont.resumeWithException(IllegalStateException("PixelCopy=$code"))
        }, Handler(Looper.getMainLooper()))
    }

    suspend fun tap(view: View, x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, t: Long) = MotionEvent.obtain(down, t, action, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }.also { view.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN, down)
        delay(60)
        send(MotionEvent.ACTION_UP, SystemClock.uptimeMillis())
    }
}
