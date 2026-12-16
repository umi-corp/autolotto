package com.umicorp.autolotto

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.umicorp.autolotto.data.Purchase
import com.umicorp.autolotto.ui.LocalizedApp
import com.umicorp.autolotto.ui.screen.HistoryCard
import com.umicorp.autolotto.ui.theme.AutoLottoTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDateTime

class HistoryCardTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    @Test fun ballsLineUpWhenWinningAndLosingGamesAreMixed360dp() = assertBallsLineUp(screenWidth = 360)

    @Test fun ballsLineUpWhenWinningAndLosingGamesAreMixed384dp() = assertBallsLineUp(screenWidth = 384)

    @Test fun ballsLineUpWhenWinningAndLosingGamesAreMixed411dp() = assertBallsLineUp(screenWidth = 411)

    private fun assertBallsLineUp(screenWidth: Int) {
        val games = listOf((11..16).toList(), (21..26).toList(), (31..36).toList())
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
            winningNumbers = (40..45).toList(),
            bonusNumber = 10,
        )
        screen.setContent {
            AutoLottoTheme {
                LocalizedApp("ko") {
                    Box(Modifier.requiredWidth((screenWidth - 40).dp)) {
                        HistoryCard(purchase, index = 0, onShowPrizes = {})
                    }
                }
            }
        }

        val centers = games.map { game ->
            game.map { n ->
                screen.onNodeWithText("$n").getUnclippedBoundsInRoot().let { (it.left.value + it.right.value) / 2 }
            }
        }
        val spread = (0..5).maxOf { i -> centers.maxOf { it[i] } - centers.minOf { it[i] } }
        assertTrue("Ball centers differ by $spread dp: $centers", spread < 0.5f)
    }
}
