@file:OptIn(ExperimentalMaterial3Api::class)

package com.umicorp.autolotto.ui.screen

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.umicorp.autolotto.R
import com.umicorp.autolotto.data.Purchase
import com.umicorp.autolotto.ui.appViewModel
import com.umicorp.autolotto.ui.theme.LgAmber
import com.umicorp.autolotto.ui.theme.LgGold
import com.umicorp.autolotto.ui.theme.LgTeal
import com.umicorp.autolotto.ui.theme.MotionSpecs
import com.umicorp.autolotto.ui.util.formatNumber
import com.umicorp.autolotto.ui.util.localizedRank
import com.umicorp.autolotto.ui.vm.HistoryViewModel
import kotlinx.coroutines.delay

/**
 * 구매/당첨 기록 (원본 history_screen.dart 1:1) — Lucky Gloss 리디자인.
 *
 * 로그인 상태면 dhlottery에서 최근 구매내역 라이브 조회. 회차별 프로스트 카드(틴트 헤더 + StatusPill),
 * 게임 A~E = 글로시 캔디 볼 6개 + 행별 상태 필. 낙첨 회차는 볼 dimmed로 은은하게 뮤트.
 * 시그니처 모션: 카드 스태거 등장(fade + rise, MotionSpecs.staggerDelay).
 */
@Composable
fun HistoryScreen(modifier: Modifier = Modifier, visible: Boolean = true, onShowPrizes: (Int) -> Unit) {
    val vm: HistoryViewModel = appViewModel()
    // 탭은 keep-alive라 재진입·앱 복귀 때 누적 요약을 다시 맞춘다(워커가 원장을 갱신했을 수 있다).
    LifecycleResumeEffect(visible) {
        if (visible) vm.syncLedger()
        onPauseOrDispose {}
    }
    val purchases by vm.purchases.collectAsState()
    val loading by vm.loading.collectAsState()
    val loadingMore by vm.loadingMore.collectAsState()
    val canLoadMore by vm.canLoadMore.collectAsState()
    val loadFailed by vm.loadFailed.collectAsState()
    val isLoggedIn by vm.isLoggedIn.collectAsState()
    val ledger by vm.ledger.collectAsState()
    var showMonthly by remember { mutableStateOf(false) }
    val summaryCard: @Composable (Modifier) -> Unit = { m ->
        if (isLoggedIn) LedgerSummaryCard(ledger, onOpenMonthly = { showMonthly = true }, onRetry = { vm.syncLedger(force = true) }, modifier = m)
    }

    Scaffold(
        modifier = modifier.creamPageBackground(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.historyTitle), fontWeight = FontWeight.ExtraBold) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Color.Transparent),
                actions = {
                    IconButton(onClick = { vm.loadHistory() }, enabled = !loading) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.cdRefresh),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
            )
        },
    ) { inner ->
        // 로딩→빈화면→목록 전환을 부드럽게(표준 Crossfade — 1.4.0엔 Expressive 컴포넌트 미수록).
        // 실패는 "기록 없음"보다 앞선다 — 못 불러온 것을 없는 것으로 보여주면 안 된다.
        val phase = when {
            loading && purchases.isEmpty() -> 0
            isLoggedIn && loadFailed && purchases.isEmpty() -> 3
            purchases.isEmpty() -> 1
            else -> 2
        }
        Box(Modifier.fillMaxSize().padding(inner)) {
            Crossfade(targetState = phase, label = "historyState") { p ->
                when (p) {
                    0 -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }

                    // 카드는 원장 값이라 목록이 비거나 조회에 실패해도 남는다.
                    1 -> Column(Modifier.fillMaxSize()) {
                        summaryCard(Modifier.padding(20.dp))
                        Box(Modifier.weight(1f)) {
                            EmptyState(
                                isLoggedIn = isLoggedIn,
                                // 최근 3개월이 비어도 이전 창에 내역이 있을 수 있음 → 빈 화면에서도 더 보기
                                canLoadMore = isLoggedIn && canLoadMore,
                                loadingMore = loadingMore,
                                onLoadMore = vm::loadMore,
                            )
                        }
                    }

                    3 -> Column(Modifier.fillMaxSize()) {
                        summaryCard(Modifier.padding(20.dp))
                        Box(Modifier.weight(1f)) { ConnectionErrorState(onRetry = vm::loadHistory) }
                    }

                    else -> PullToRefreshBox(
                        isRefreshing = loading,
                        onRefresh = { vm.loadHistory() },
                    ) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(20.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            if (isLoggedIn) item { summaryCard(Modifier) }
                            itemsIndexed(purchases) { i, item -> HistoryCard(item, index = i, onShowPrizes = onShowPrizes) }
                            if (canLoadMore) {
                                item { LoadMoreButton(loading = loadingMore, onClick = vm::loadMore) }
                            }
                        }
                    }
                }
            }
        }
    }
    val summary = ledger.summary
    if (showMonthly && summary != null) LedgerMonthlySheet(summary, onDismiss = { showMonthly = false })
}

@Composable
private fun EmptyState(
    isLoggedIn: Boolean,
    canLoadMore: Boolean = false,
    loadingMore: Boolean = false,
    onLoadMore: () -> Unit = {},
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        GlossyIconTile(Icons.Rounded.History, tint = LgTeal, size = 64.dp)
        Spacer(Modifier.height(16.dp))
        Text(
            if (isLoggedIn) stringResource(R.string.historyNoRecords)
            else stringResource(R.string.historyLoginToLoad),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        if (canLoadMore) {
            Spacer(Modifier.height(8.dp))
            LoadMoreButton(loading = loadingMore, onClick = onLoadMore)
        }
    }
}

/**
 * 동행복권에 닿지 못했을 때. "구매 기록이 없습니다"로 위장하던 자리다.
 * 원인을 단정하지 않는다 — 같은 타임아웃이 사용자 폰이 오프라인일 때도 난다.
 */
@Composable
internal fun ConnectionErrorState(
    onRetry: () -> Unit,
    title: Int = R.string.connectionErrorTitle,
    modifier: Modifier = Modifier.fillMaxSize(),
) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        GlossyIconTile(Icons.Rounded.CloudOff, tint = LgAmber, size = 64.dp)
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(title),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.connectionErrorBody),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onRetry) {
            Text(
                stringResource(R.string.retry),
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.ExtraBold,
            )
        }
    }
}

/** 목록 하단/빈 화면 공용 "더 보기" — 로드 중엔 같은 자리에서 스피너로 교체. */
@Composable
private fun LoadMoreButton(loading: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().height(48.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        } else {
            TextButton(onClick = onClick) {
                Text(
                    stringResource(R.string.historyLoadMore),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }
    }
}

@Composable
internal fun HistoryCard(item: Purchase, index: Int, onShowPrizes: (Int) -> Unit) {
    val winner = item.rank != null && item.rank != "nowin"
    val dateStr = "%04d-%02d-%02d".format(item.date.year, item.date.monthValue, item.date.dayOfMonth)

    // 시그니처 모션: 스태거 등장 (fade + rise). ponytail: 스크롤로 재진입 시 재생됨 — 짧고 은은해 허용.
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(MotionSpecs.staggerDelay(index).toLong())
        shown = true
    }
    val appear by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = MotionSpecs.emphasized(),
        label = "cardAppear",
    )

    val shape = MaterialTheme.shapes.large
    // 헤더 틴트: 당첨=골드(진하게), 대기=골드(옅게), 낙첨=틸 민트(뮤트).
    val headerAccent = if (item.checked && !winner) LgTeal else LgGold
    val headerBg = lerp(headerAccent, MaterialTheme.colorScheme.surfaceContainerLowest, if (winner) 0.70f else 0.86f)

    SectionCard(
        modifier = Modifier
            .graphicsLayer {
                alpha = appear
                translationY = (1f - appear) * 24.dp.toPx()
            }
            .then(if (winner) Modifier.border(2.dp, LgGold, shape) else Modifier),
        contentPadding = PaddingValues(0.dp),
    ) {
        // 헤더: 제 {n}회 + 날짜 + StatusPill (+ 추첨 완료 시 당첨번호 미니 볼 줄)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(headerBg)
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.roundLabel, item.round),
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        dateStr,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                when {
                    !item.checked -> StatusPill(stringResource(R.string.statusPending), PillTone.Pending)
                    winner -> StatusPill(
                        stringResource(R.string.rankWithEmoji, localizedRank(item.rank ?: "nowin")),
                        PillTone.Win,
                    )
                    else -> StatusPill(stringResource(R.string.statusNoWin), PillTone.Lose)
                }
            }
            // 회차 당첨번호 미니 볼 — 아래 게임 행의 할로 볼과 색으로 대조(사용자 피드백). 미추첨이면 없음.
            item.winningNumbers?.let { win ->
                Spacer(Modifier.height(10.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    win.forEach { LottoBall(it, size = 24.dp) }
                    item.bonusNumber?.let { b ->
                        Text(
                            "+",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        LottoBall(b, size = 24.dp)
                    }
                }
            }
        }

        // 본문: 게임 A~E — 글로시 볼 + 행별 상태
        val rankTextWidth = widestTextWidth(
            item.gameRanks.orEmpty().distinct().map { gameRankText(it) },
            MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        )
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item.numbers.forEachIndexed { i, nums ->
                GameRow(
                    letter = ('A' + i).toString(),
                    nums = nums,
                    winningNumbers = item.winningNumbers,
                    bonusNumber = item.bonusNumber,
                    checked = item.checked,
                    gameRank = item.gameRanks?.getOrNull(i),
                    rankTextWidth = rankTextWidth,
                )
            }
        }

        // 푸터: 당첨금 (골드 밴드)
        if (winner) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(lerp(LgGold, MaterialTheme.colorScheme.surfaceContainerLowest, 0.70f))
                    .padding(14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.prizeLabel, formatNumber(item.prize)),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.ExtraBold,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        if (item.checked) PrizeByRankLink { onShowPrizes(item.round) }
    }
}

/**
 * 게임 1줄: 라벨 + 글로시 볼(당첨 강조/흐림/보너스 림) + 상태 필(우측 고정).
 * 좁은 기기에선 FlowRow 줄바꿈으로 필이 아래줄 왼쪽에 떨어지던 문제 → 볼 크기를 가용 폭에 맞춰
 * 축소해 항상 한 줄 유지 (갤럭시 유효 폭 384dp 사용자 리포트).
 */
@Composable
private fun GameRow(
    letter: String,
    nums: List<Int>,
    winningNumbers: List<Int>?,
    bonusNumber: Int?,
    checked: Boolean,
    gameRank: String?,
    rankTextWidth: Dp,
) {
    val hasResult = checked && winningNumbers != null
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            letter,
            modifier = Modifier.width(24.dp),
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.ExtraBold,
            style = MaterialTheme.typography.labelLarge,
        )
        // 라벨·필이 자연 폭을 가져간 뒤 남는 폭을 볼들이 나눠 갖는다 (weight=나머지 전부).
        BoxWithConstraints(Modifier.weight(1f)) {
            // 하한 없음: 큰 글씨·긴 필로 폭이 더 좁아져도 필을 침범하는 대신 볼이 계속 줄어든다
            val gaps = (nums.size - 1).coerceAtLeast(0)
            val ball = ((maxWidth - 6.dp * gaps) / nums.size.coerceAtLeast(1))
                .coerceIn(0.dp, 32.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                nums.forEach { n ->
                    val isMatch = winningNumbers?.contains(n) == true
                    val isBonusMatch = bonusNumber != null && bonusNumber == n
                    LottoBall(
                        n = n,
                        size = ball,
                        dimmed = hasResult && !(isMatch || isBonusMatch),
                        // 맞은 번호는 잉크 할로 링 — 같은 계열 어두운 림은 볼에 묻혀 안 보임(사용자 피드백)
                        matched = hasResult && (isMatch || isBonusMatch),
                    )
                }
            }
        }
        if (gameRank != null) {
            StatusPill(
                text = gameRankText(gameRank),
                tone = gameRankTone(gameRank),
                minTextWidth = rankTextWidth,
            )
        }
    }
}

private fun gameRankTone(gameRank: String): PillTone = when (gameRank) {
    "nowin" -> PillTone.Lose
    "pending" -> PillTone.Pending
    else -> PillTone.Win
}

@Composable
private fun gameRankText(gameRank: String): String =
    if (gameRankTone(gameRank) == PillTone.Win) stringResource(R.string.rankWithEmoji, localizedRank(gameRank))
    else localizedRank(gameRank)
