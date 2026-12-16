package com.umicorp.autolotto.ui.screen

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.umicorp.autolotto.ui.theme.LgAmber
import com.umicorp.autolotto.ui.theme.LgMutedPillInk
import com.umicorp.autolotto.ui.theme.LgOnWarnContainer
import com.umicorp.autolotto.ui.theme.LgOnWarnContainerDark
import com.umicorp.autolotto.ui.theme.LgTeal
import com.umicorp.autolotto.ui.theme.LgWarnContainer
import com.umicorp.autolotto.ui.theme.LgWarnContainerDark
import com.umicorp.autolotto.ui.theme.LgWarnInk
import com.umicorp.autolotto.ui.theme.LgWarnInkDark
import com.umicorp.autolotto.ui.theme.MotionSpecs
import com.umicorp.autolotto.ui.theme.ctaGradient
import com.umicorp.autolotto.ui.theme.heroGradient
import com.umicorp.autolotto.ui.util.ballColor

private val MATCH_HALO_INSET = 4.dp
private const val MAX_NUMBER_TO_BALL_RATIO = 0.72f

/**
 * 로또 번호 공 (홈·번호·내역 공유). Lucky Gloss "캔디" 룩: 방사형 하이라이트 + 소프트 그림자 + 림.
 * 공개 API는 기존 그대로 (n, size, selected, dimmed, bordered, onClick) + matched 추가.
 *
 * - [selected]=false: 미선택(번호 그리드) — 중립 톤(surfaceVariant), 흐린 광택.
 * - [dimmed]=true: 추첨 후 비당첨(내역) — ballColor 흐림.
 * - [bordered]=true: 보너스 — 강조 림.
 * - [matched]=true: 당첨 매치(내역) — 할로 링(볼‥카드색 갭‥링). 같은 계열 어두운 림(bordered)은
 *   볼 색에 묻힌다는 사용자 피드백 → 갭이 볼 색과 링을 분리해 5색 볼 전부에서 읽힌다.
 *   링 색: 라이트=앰버, 다크=크림(onSurface) — 둘 다 사용자 피드백 반영. 볼 본체는 링 안쪽
 *   크기로 스케일해 그려 캔디 그라디언트의 진한 가장자리를 보존한다(잘라내면 물빠져 보임).
 * - onClick != null: 탭 시 프레스 스프링(0.92 → overshoot 1.12 → settle), 선택 시 elevation 상승.
 *
 * ponytail: 공 숫자색 흰색은 ballColor 브랜드 처리의 일부(토큰 예외 = ballColor와 한 묶음).
 */
@Composable
fun LottoBall(
    n: Int,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    selected: Boolean = true,
    dimmed: Boolean = false,
    bordered: Boolean = false,
    matched: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val neutral = MaterialTheme.colorScheme.surfaceVariant
    val base by animateColorAsState(
        targetValue = when {
            !selected -> neutral
            dimmed -> lerp(ballColor(n), neutral, 0.55f)
            else -> ballColor(n)
        },
        animationSpec = MotionSpecs.gentle(),
        label = "ballBase",
    )
    val fg = when {
        !selected -> MaterialTheme.colorScheme.onSurfaceVariant
        dimmed -> Color.White.copy(alpha = 0.7f)
        else -> Color.White
    }

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // 프레스 = 0.92로 눌림 → 놓으면 bouncy 스프링이 1.0으로 돌며 overshoot(≈1.12) 발생.
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = MotionSpecs.bouncy(),
        label = "ballScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (selected && !dimmed) 5.dp else 1.dp,
        animationSpec = MotionSpecs.gentle(),
        label = "ballElev",
    )

    val rim = lerp(base, Color.Black, if (selected && !dimmed) 0.28f else 0.12f)
    // 강조 림은 볼 색상과 같은 계열(진한 톤) — 파랑볼→진파랑, 노랑볼→진노랑 (사용자 피드백)
    val bonusRim = lerp(ballColor(n), Color.Black, 0.38f)
    // 당첨 매치 할로: 갭=카드색(SectionCard surfaceContainerLowest), 링=라이트 앰버/다크 크림(사용자 피드백).
    // 라이트 앰버(골드보다 한 톤 진함 — 흰 카드·노랑 볼과 분리)는 3dp, 다크 크림은 2dp 유지.
    val darkTheme = isSystemInDarkTheme()
    val matchGap = MaterialTheme.colorScheme.surfaceContainerLowest
    val matchRing = if (darkTheme) MaterialTheme.colorScheme.onSurface else LgAmber
    val matchRingWidth = if (darkTheme) 2.dp else 3.dp

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(elevation, CircleShape, clip = false)
            .clip(CircleShape)
            .drawBehind {
                val w = this.size.width
                // 할로 시엔 볼 전체를 링 안쪽 크기로 스케일 — 그라디언트 가장자리를 자르면 물빠져 보임.
                val ballScale = if (matched) (w / 2 - MATCH_HALO_INSET.toPx()) / (w / 2) else 1f
                scale(ballScale) { drawCandyBall(base, rim) }
                if (matched) {
                    // 갭(R-4..R-2, 그림자 가림용 불투명)·링(외곽 R 고정) — 갭을 살짝 넓혀 AA 이음새를 덮는다.
                    val ringPx = matchRingWidth.toPx()
                    drawCircle(matchGap, radius = w / 2 - 3.dp.toPx(), style = Stroke(2.5.dp.toPx()))
                    drawCircle(matchRing, radius = w / 2 - ringPx / 2, style = Stroke(ringPx))
                }
            }
            .then(
                when {
                    bordered -> Modifier.border(2.5.dp, bonusRim, CircleShape)
                    !selected -> Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                    else -> Modifier
                }
            )
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center,
    ) {
        // 숫자: 볼 비례 + 소형 볼 하한 11sp(미니 볼 가독성 피드백 2회 반영). lineHeight를 fontSize에
        // 맞추고 폰트 패딩을 없애야 상속 lineHeight(24sp) 탓에 글리프가 우하단으로 밀리는 치우침이 사라진다.
        val numberArea = if (matched) size - MATCH_HALO_INSET * 2 else size
        val maxFs = with(LocalDensity.current) { (numberArea * MAX_NUMBER_TO_BALL_RATIO).coerceAtLeast(11.dp / fontScale).toSp() }
        val fs = (size.value * 0.36f).coerceAtLeast(11f).coerceAtMost(maxFs.value).sp
        Text(
            text = n.toString(),
            color = fg,
            fontWeight = FontWeight.Bold,
            fontSize = fs,
            lineHeight = fs,
            style = LocalTextStyle.current.copy(
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
    }
}

/** 캔디 방사형 셰이딩(좌상단 하이라이트 → base → 하단 어두운 림) + 상단 스페큘러. */
private fun DrawScope.drawCandyBall(base: Color, rim: Color) {
    val w = size.width
    val h = size.height
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(lerp(base, Color.White, 0.65f), base, rim),
            center = Offset(w * 0.35f, h * 0.30f),
            radius = w * 0.85f,
        ),
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color.White.copy(alpha = 0.55f), Color.Transparent),
            center = Offset(w * 0.36f, h * 0.24f),
            radius = w * 0.28f,
        ),
    )
}

/** 구매 때 랜덤으로 채울 자리. [LottoBall]과 같은 질감(그림자·캔디 셰이딩)의 청록 볼에 주사위. */
@Composable
fun DiceBall(modifier: Modifier = Modifier, size: Dp = 36.dp) {
    Box(
        modifier
            .size(size)
            .shadow(5.dp, CircleShape, clip = false)
            .clip(CircleShape)
            .drawBehind { drawCandyBall(LgTeal, lerp(LgTeal, Color.Black, 0.28f)) },
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Rounded.Casino, null, tint = Color.White, modifier = Modifier.size(size * 0.52f)) }
}

/** 라운드 카드(넉넉한 여백) — 화면 공용. 프로스트 표면(surfaceContainerLowest). */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(contentPadding), content = content)
    }
}

/**
 * 홈 카운트다운용 유기적 "리퀴드" 히어로 (blue→teal→orange 그라디언트).
 * [title]은 상단 라벨(예: "제 1232회 추첨까지"), [content]에 큰 숫자 슬롯을 넣는다. 텍스트는 흰색 기준.
 */
@Composable
fun GradientBlobHero(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    // 좌우 비대칭 라운드 = 유기적 blob 느낌.
    val blob = RoundedCornerShape(topStart = 64.dp, topEnd = 44.dp, bottomStart = 44.dp, bottomEnd = 64.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(10.dp, blob, clip = false)
            .clip(blob)
            .background(heroGradient())
            .padding(horizontal = 24.dp, vertical = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            content()
        }
    }
}

/**
 * 컬러 드렌치 카드 (예치금=틸, 자동구매=민트). [accent] 그라디언트로 꽉 채운다. 텍스트/아이콘 흰색 기준.
 * [onClick] 지정 시 클릭 가능(예: 예치금 카드 → 상세).
 */
@Composable
fun ColorDrenchedCard(
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(4.dp, shape, clip = false)
            .clip(shape)
            .background(Brush.linearGradient(listOf(lerp(accent, Color.White, 0.12f), lerp(accent, Color.Black, 0.18f))))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(20.dp),
    ) {
        Column(content = content)
    }
}

/** 톤얼 카드 — [accent]를 옅게 깐 부드러운 컨테이너(색 드렌치 대신 은은한 강조). 텍스트는 onSurface. */
@Composable
fun TonalCard(
    accent: Color,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(lerp(accent, MaterialTheme.colorScheme.surface, 0.82f))
            .border(1.dp, accent.copy(alpha = 0.22f), shape)
            .padding(contentPadding),
        content = content,
    )
}

/** 광택 라운드 스퀘어 아이콘 타일 (설정 행 등). [tint] 그라디언트 위에 흰 아이콘. */
@Composable
fun GlossyIconTile(
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    contentDescription: String? = null,
) {
    val shape = RoundedCornerShape(size.value * 0.32f)
    Box(
        modifier = modifier
            .size(size)
            .shadow(2.dp, shape, clip = false)
            .clip(shape)
            .background(Brush.linearGradient(listOf(lerp(tint, Color.White, 0.28f), tint))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(size * 0.56f),
        )
    }
}

/** StatusPill 톤: 확인 대기 / 낙첨 / 당첨 / 중립 / 오류 / 경고. */
enum class PillTone { Pending, Lose, Win, Neutral, Error, Warning }

/** [texts]를 [style]로 그렸을 때 가장 넓은 폭. */
@Composable
internal fun widestTextWidth(texts: List<String>, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    val widest = remember(measurer, texts, style) { texts.maxOfOrNull { measurer.measure(it, style).size.width } ?: 0 }
    return with(LocalDensity.current) { widest.toDp() }
}

/**
 * 상태 토널 필. [tone]에 따라 색을 고른다. 텍스트는 스킴 파생(Neutral 라이트 글자·Warning은 대비를 맞춘 고정색).
 * [columnTexts]: 같은 열에 놓이는 필들의 글자. 넘기면 그중 가장 넓은 글자에 폭을 맞춘다.
 */
@Composable
fun StatusPill(
    text: String,
    tone: PillTone,
    modifier: Modifier = Modifier,
    columnTexts: List<String> = emptyList(),
) {
    val textStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
    val scheme = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val (bg, fg) = when (tone) {
        PillTone.Win -> scheme.secondaryContainer to scheme.onSecondaryContainer
        PillTone.Lose -> scheme.surfaceVariant to scheme.onSurfaceVariant
        PillTone.Pending -> scheme.primaryContainer to scheme.onPrimaryContainer
        PillTone.Neutral -> scheme.surfaceVariant to if (dark) scheme.onSurfaceVariant else LgMutedPillInk
        PillTone.Error -> scheme.errorContainer to scheme.onErrorContainer
        PillTone.Warning -> if (dark) LgWarnContainerDark to LgOnWarnContainerDark else LgWarnContainer to LgOnWarnContainer
    }
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .widthIn(min = widestTextWidth(columnTexts, textStyle)),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = fg, style = textStyle)
    }
}

/** 경고 글자색(주의 문구). */
@Composable
fun warningInk(): Color = if (isSystemInDarkTheme()) LgWarnInkDark else LgWarnInk

/** 볼드 섹션 헤더 (이모지 헤더 대체). 화면이 넘기는 이모지도 그대로 표시. */
@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        modifier = modifier.padding(vertical = 4.dp),
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.ExtraBold,
    )
}

/** 딥네이비 CTA 그라디언트 버튼 (핵심 액션: 번호 설정/구매). 라벨/아이콘 흰색. */
@Composable
fun CtaButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val shape = CircleShape
    Row(
        modifier = modifier
            .fillMaxWidth()
            .shadow(if (enabled) 6.dp else 0.dp, shape, clip = false)
            .clip(shape)
            .background(if (enabled) ctaGradient() else Brush.linearGradient(listOf(Color(0xFFB9B4A8), Color(0xFFB9B4A8))))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** 은은한 크림 페이지 배경(부드러운 피치 blob 느낌). 스크린 루트에 붙일 수 있는 헬퍼. */
@Composable
fun Modifier.creamPageBackground(): Modifier {
    val scheme = MaterialTheme.colorScheme
    return this.background(
        Brush.verticalGradient(
            listOf(
                lerp(scheme.background, Color(0xFFF7D9B8), 0.10f),
                scheme.background,
            ),
        ),
    )
}
