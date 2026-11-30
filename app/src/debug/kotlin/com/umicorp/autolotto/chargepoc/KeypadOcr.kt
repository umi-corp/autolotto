package com.umicorp.autolotto.chargepoc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 키 칸 그림을 흑백으로 바꿔 ML Kit(번들 라틴 모델)로 칸마다 따로 읽는다.
 * ML Kit 는 글자 방향을 스스로 추정하므로 숫자 하나만 주면 9를 뒤집어 6으로 읽는다(실측).
 * 그래서 칸 왼쪽에 방향이 분명한 기준 글자 [ANCHOR] 를 그려 넣고, 결과가 정확히 ANCHOR+숫자 한 자일 때만 채택한다.
 * 맞지 않으면 배율을 바꿔 다시 읽되, 같은 규칙을 통과한 판독만 쓴다.
 * 칸끼리 한 그림에 섞지 않으므로 글자를 다른 칸에 잘못 배정할 일도 없다.
 */
class KeypadOcr {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /** 칸마다 판독 숫자. 규칙에 맞지 않으면 원문 앞에 '?'를 붙여 돌려준다(빈 판독은 '?'). */
    suspend fun readSlots(screen: Bitmap, slots: List<Rect>): List<String> = slots.map { slot ->
        val tile = tile(screen, slot, pad = 0)
        val texts = mutableListOf<String>()
        for (scale in SCALES) {
            val text = recognize(anchored(Bitmap.createScaledBitmap(tile, (tile.width * scale).toInt(), (tile.height * scale).toInt(), true)))
            if (text.length == ANCHOR.length + 1 && text.startsWith(ANCHOR) && text.last() in '0'..'9') return@map text.takeLast(1)
            texts += text
        }
        "?" + texts.joinToString("/")
    }

    private suspend fun recognize(bmp: Bitmap): String =
        recognizer.process(InputImage.fromBitmap(bmp, 0)).await().text.filterNot { it.isWhitespace() }

    fun close() = recognizer.close()

    companion object {
        const val ANCHOR = "KEY"

        /** 규칙에 맞는 판독이 나올 때까지 시도하는 칸 배율. 원본에서 한 글자를 두 기호로 쪼개 읽는 경우가 있다(실측). */
        private val SCALES = listOf(1.0f, 0.6f)

        /** 칸 그림 왼쪽에 기준 글자를 숫자와 비슷한 크기로 그린다. */
        private fun anchored(tile: Bitmap): Bitmap {
            val paint = Paint().apply { color = Color.BLACK; textSize = tile.height * 0.55f; isAntiAlias = true }
            val gap = tile.height / 2
            val anchorWidth = paint.measureText(ANCHOR).toInt()
            val out = Bitmap.createBitmap(gap + anchorWidth + tile.width + gap, tile.height + gap * 2, Bitmap.Config.ARGB_8888)
            Canvas(out).apply {
                drawColor(Color.WHITE)
                drawText(ANCHOR, gap.toFloat(), gap + tile.height * 0.5f + paint.textSize * 0.35f, paint)
                drawBitmap(tile, (gap + anchorWidth).toFloat(), gap.toFloat(), null)
            }
            return out
        }

        /** 칸을 잘라 흰 글자→검정, 파란 바탕→흰색으로 이진화하고 pad 만큼 여백을 두른다. */
        fun tile(screen: Bitmap, rect: Rect, pad: Int): Bitmap {
            val crop = Bitmap.createBitmap(screen, rect.left, rect.top, rect.width(), rect.height())
            val px = IntArray(crop.width * crop.height)
            crop.getPixels(px, 0, crop.width, 0, 0, crop.width, crop.height)
            for (i in px.indices) {
                val c = px[i]
                val luma = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
                px[i] = if (luma > 140) Color.BLACK else Color.WHITE
            }
            val out = Bitmap.createBitmap(rect.width() + pad * 2, rect.height() + pad * 2, Bitmap.Config.ARGB_8888)
            Canvas(out).apply {
                drawColor(Color.WHITE)
                drawBitmap(Bitmap.createBitmap(px, crop.width, crop.height, Bitmap.Config.ARGB_8888), pad.toFloat(), pad.toFloat(), null)
            }
            return out
        }

        /** 키패드 영역만 잘라 칸마다 판독값을 빨간 글씨로 덧그린 확인용 그림. */
        fun annotate(screen: Bitmap, keypad: Rect, slots: List<Rect>, readings: List<String>): Bitmap {
            val out = Bitmap.createBitmap(screen, keypad.left, keypad.top, keypad.width(), keypad.height()).copy(Bitmap.Config.ARGB_8888, true)
            val canvas = Canvas(out)
            val box = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 4f; color = Color.YELLOW }
            val text = Paint().apply { color = Color.RED; textSize = 56f; isFakeBoldText = true }
            val bg = Paint().apply { color = Color.WHITE }
            slots.forEachIndexed { i, r ->
                val l = (r.left - keypad.left).toFloat(); val t = (r.top - keypad.top).toFloat()
                canvas.drawRect(l, t, l + r.width(), t + r.height(), box)
                val label = "#$i→" + readings.getOrElse(i) { "?" }.ifEmpty { "∅" }
                canvas.drawRect(l + 6, t + 6, l + 6 + text.measureText(label) + 8, t + 70, bg)
                canvas.drawText(label, l + 10, t + 60, text)
            }
            return out
        }
    }
}

suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
}
