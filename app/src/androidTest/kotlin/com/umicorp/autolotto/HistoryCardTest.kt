package com.umicorp.autolotto

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.umicorp.autolotto.data.Purchase
import com.umicorp.autolotto.ui.LocalizedApp
import com.umicorp.autolotto.ui.screen.HistoryCard
import com.umicorp.autolotto.ui.theme.AutoLottoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDateTime

private const val SCREEN_SIDE_PADDING = 20
private const val MATCH_RING_WIDTH = 4

class HistoryCardTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    private val games = listOf((11..16).toList(), (21..26).toList(), (31..36).toList())
    private val winningNumbers = listOf(21, 22, 23, 43, 44, 45)
    private val bonusNumber = 10

    @Test fun ballsLineUpWhenWinningAndLosingGamesAreMixed360dp() = assertBallsLineUp(screenWidth = 360)

    @Test fun ballsLineUpWhenWinningAndLosingGamesAreMixed384dp() = assertBallsLineUp(screenWidth = 384)

    @Test fun ballsLineUpWhenWinningAndLosingGamesAreMixed411dp() = assertBallsLineUp(screenWidth = 411)

    @Test fun everyNumberShowsInFullAtLargeText360dp() = assertNumbersShowInFullAtLargeText(screenWidth = 360)

    @Test fun everyNumberShowsInFullAtLargeText384dp() = assertNumbersShowInFullAtLargeText(screenWidth = 384)

    @Test fun everyNumberShowsInFullAtLargeText411dp() = assertNumbersShowInFullAtLargeText(screenWidth = 411)

    private fun assertBallsLineUp(screenWidth: Int) {
        showMixedCard(screenWidth)
        val centers = games.map { game ->
            game.map { n ->
                screen.onAllNodesWithText("$n").onLast().getUnclippedBoundsInRoot().let { (it.left.value + it.right.value) / 2 }
            }
        }
        val spread = (0..5).maxOf { i -> centers.maxOf { it[i] } - centers.minOf { it[i] } }
        assertTrue("Ball centers differ by $spread dp: $centers", spread < 0.5f)
    }

    private fun assertNumbersShowInFullAtLargeText(screenWidth: Int) {
        showMixedCard(screenWidth, fontScale = 2f)
        val numbers = screen.onAllNodes(SemanticsMatcher("ball number") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text?.toIntOrNull() != null
        }).fetchSemanticsNodes()
        val layouts = mutableListOf<TextLayoutResult>()
        screen.runOnUiThread { numbers.forEach { it.config[SemanticsActions.GetTextLayoutResult].action!!(layouts) } }
        val ballsOnCard = (winningNumbers + bonusNumber).map { it to false } +
            games.flatten().map { it to (it in winningNumbers) }
        assertEquals(ballsOnCard.map { "${it.first}" }, layouts.map { it.layoutInput.text.text })

        val cutOff = ballsOnCard.zip(layouts).filter { (ball, layout) ->
            val ring = if (ball.second) 2 * MATCH_RING_WIDTH * layout.layoutInput.density.density else 0f
            layout.multiParagraph.maxIntrinsicWidth > layout.layoutInput.constraints.maxWidth - ring
        }.map { (ball, _) -> ball.first }
        assertEquals("Numbers cut off", emptyList<Int>(), cutOff)
    }

    private fun showMixedCard(screenWidth: Int, fontScale: Float? = null) {
        val purchase = Purchase(
            round = 1200,
            date = LocalDateTime.of(2026, 12, 1, 9, 0),
            numbers = games,
            autoCount = 3,
            manualCount = 0,
            amount = 3000,
            checked = true,
            rank = "rank5",
            prize = 5000,
            gameRanks = listOf("nowin", "rank5", "nowin"),
            winningNumbers = winningNumbers,
            bonusNumber = bonusNumber,
        )
        screen.setContent {
            AutoLottoTheme {
                LocalizedApp("ko") {
                    val device = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(device.density, fontScale ?: device.fontScale)) {
                        Box(Modifier.requiredWidth((screenWidth - 2 * SCREEN_SIDE_PADDING).dp)) {
                            HistoryCard(purchase, index = 0, onShowPrizes = {})
                        }
                    }
                }
            }
        }
    }
}
