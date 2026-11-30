package com.umicorp.autolotto.ui.screen

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.umicorp.autolotto.R
import com.umicorp.autolotto.charge.CHARGE_PIN_LENGTH
import kotlin.math.min

private const val ZERO = '\u0000'

/** 화면이 그리는 입력 상태. 숫자는 담지 않는다. */
internal data class PinView(
    val count: Int = 0,
    val confirming: Boolean = false,
    val mismatch: Boolean = false,
    val mismatches: Int = 0,
)

/**
 * 충전 비밀번호 6자리를 두 번 받는다. 숫자는 CharArray에만 두고 확정·불일치·폐기 때 0으로 덮는다.
 * [press]가 두 번째 입력까지 일치하면 확정된 비밀번호 사본을 돌려주고, 받은 쪽이 다 쓴 뒤 0으로 덮는다.
 */
internal class PinCapture {
    private val first = CharArray(CHARGE_PIN_LENGTH)
    private val second = CharArray(CHARGE_PIN_LENGTH)

    var view = PinView()
        private set

    fun press(digit: Char): CharArray? {
        val buffer = if (view.confirming) second else first
        buffer[view.count] = digit
        val count = view.count + 1
        view = view.copy(count = count, mismatch = false)
        if (count < CHARGE_PIN_LENGTH) return null
        if (!view.confirming) {
            view = view.copy(count = 0, confirming = true)
            return null
        }
        val pin = if (first.contentEquals(second)) first.copyOf() else null
        val mismatches = view.mismatches + if (pin == null) 1 else 0
        wipe()
        view = view.copy(mismatch = pin == null, mismatches = mismatches)
        return pin
    }

    fun delete() {
        if (view.count == 0) return
        val buffer = if (view.confirming) second else first
        buffer[view.count - 1] = ZERO
        view = view.copy(count = view.count - 1, mismatch = false)
    }

    fun wipe() {
        first.fill(ZERO)
        second.fill(ZERO)
        view = view.copy(count = 0, confirming = false)
    }
}

/** 확정된 비밀번호를 다음 단계까지 들고 있는 칸. 넘겨주면([take]) 받은 쪽이 0으로 덮는다. */
internal class PinHolder {
    private var pin: CharArray? = null

    fun put(value: CharArray) {
        clear()
        pin = value
    }

    fun take(): CharArray? = pin.also { pin = null }

    fun clear() {
        pin?.fill(ZERO)
        pin = null
    }
}

/**
 * 비밀번호 단계. 제목·안내는 위에서 스크롤되고 점 줄·오류 문구·키패드는 아래에 고정된다.
 * 6자리째에서 바로 넘어가고, 두 번이 다르면 점 줄을 흔들고 첫 입력으로 돌아간다.
 */
@Composable
internal fun PinStep(title: String, onComplete: (CharArray) -> Unit, enabled: Boolean = true) {
    val capture = remember { PinCapture() }
    var view by remember { mutableStateOf(capture.view) }
    DisposableEffect(capture) { onDispose { capture.wipe() } }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            StepTitle(
                if (view.confirming) stringResource(R.string.chargePinAgain) else title,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                TextAlign.Center,
            )
            Text(
                stringResource(R.string.chargePinGuide),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(R.string.chargePinWarning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
            )
        }
        PinDots(view.count, view.mismatches)
        Text(
            if (view.mismatch) stringResource(R.string.chargePinMismatch) else "",
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            minLines = 1,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        PinKeypad(
            enabled = enabled,
            onDigit = { digit ->
                val pin = capture.press(digit)
                view = capture.view
                if (pin != null) onComplete(pin)
            },
            onDelete = {
                capture.delete()
                view = capture.view
            },
        )
    }
}

@Composable
private fun PinDots(count: Int, mismatches: Int) {
    val context = LocalContext.current
    val shake = remember { Animatable(0f) }
    LaunchedEffect(mismatches) {
        if (mismatches > 0 && animationsEnabled(context)) {
            listOf(-8f, 8f, -8f, 8f, 0f).forEach { shake.animateTo(it, tween(durationMillis = 70)) }
        }
    }
    val progress = stringResource(R.string.chargePinProgress, count)
    val ink = MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth()
            .padding(top = 12.dp, bottom = 4.dp)
            .offset { IntOffset(shake.value.dp.roundToPx(), 0) }
            .clearAndSetSemantics { contentDescription = progress },
        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
    ) {
        repeat(CHARGE_PIN_LENGTH) { i ->
            val dot = Modifier.size(16.dp)
            Box(if (i < count) dot.background(ink, CircleShape) else dot.border(2.dp, ink, CircleShape))
        }
    }
}

/** 숫자 1~9, 빈칸, 0, 지우기 고정 배치. 칸 높이 64dp, 숫자 글자는 글자 크기 설정과 무관하게 36dp에서 멈춘다. */
@Composable
private fun PinKeypad(enabled: Boolean, onDigit: (Char) -> Unit, onDelete: () -> Unit) {
    val digitSize = with(LocalDensity.current) { min(26.sp.toPx(), 36.dp.toPx()).toSp() }
    val deleteLabel = stringResource(R.string.chargePinDelete)
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider()
        "123456789 0<".chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { key ->
                    val keyModifier = Modifier.weight(1f).height(64.dp)
                    when (key) {
                        ' ' -> Box(keyModifier)
                        '<' -> Box(
                            keyModifier.clickable(enabled = enabled, role = Role.Button, onClick = onDelete),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = deleteLabel) }
                        else -> Box(
                            keyModifier.clickable(enabled = enabled, role = Role.Button) { onDigit(key) },
                            contentAlignment = Alignment.Center,
                        ) { Text(key.toString(), fontSize = digitSize, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }
}

private fun animationsEnabled(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
