package com.umicorp.autolotto.charge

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
 * 키 칸 그림을 흑백으로 바꿔 ML Kit(번들 라틴 모델, 기기 안에서만 판독)로 칸마다 따로 읽는다.
 * ML Kit 는 글자 방향을 스스로 추정해 숫자 하나만 주면 9를 6으로 뒤집어 읽는다(POC v3 실측).
 * 그래서 칸 왼쪽에 방향이 분명한 기준 글자 [ANCHOR] 를 그려 넣고, 결과가 정확히 ANCHOR+숫자 한 자일 때만 채택한다.
 * 판독용 그림은 메모리에만 두고 파일로 쓰지 않는다(AC4-3).
 */
internal class KeypadOcr : AutoCloseable {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /** 칸마다 판독 숫자. 규칙에 맞지 않으면 "?". */
    suspend fun readSlots(image: Bitmap, slots: List<Rect>): List<String> = slots.map { slot ->
        val tile = tile(image, slot)
        try {
            for (scale in SCALES) {
                val scaled = Bitmap.createScaledBitmap(tile, (tile.width * scale).toInt(), (tile.height * scale).toInt(), true)
                val text = anchored(scaled).let { a -> try { recognize(a) } finally { a.recycle() } }
                if (scaled !== tile) scaled.recycle()
                if (text.length == ANCHOR.length + 1 && text.startsWith(ANCHOR) && text.last() in '0'..'9') return@map text.takeLast(1)
            }
            "?"
        } finally {
            tile.recycle()
        }
    }

    private suspend fun recognize(bmp: Bitmap): String =
        recognizer.process(InputImage.fromBitmap(bmp, 0)).await().text.filterNot { it.isWhitespace() }

    override fun close() = recognizer.close()

    private companion object {
        const val ANCHOR = "KEY"

        /** 원본에서 한 글자를 두 기호로 쪼개 읽는 경우가 있어(POC v4) 0.6배로 한 번 더 읽는다. */
        val SCALES = listOf(1.0f, 0.6f)

        fun anchored(tile: Bitmap): Bitmap {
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

        /** 칸을 잘라 흰 글자→검정, 파란 바탕→흰색으로 이진화한다. */
        fun tile(image: Bitmap, rect: Rect): Bitmap {
            val crop = Bitmap.createBitmap(image, rect.left, rect.top, rect.width(), rect.height())
            val px = IntArray(crop.width * crop.height)
            crop.getPixels(px, 0, crop.width, 0, 0, crop.width, crop.height)
            for (i in px.indices) {
                val c = px[i]
                val luma = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
                px[i] = if (luma > 140) Color.BLACK else Color.WHITE
            }
            val out = Bitmap.createBitmap(px, crop.width, crop.height, Bitmap.Config.ARGB_8888)
            if (crop !== image) crop.recycle()
            return out
        }
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
}
