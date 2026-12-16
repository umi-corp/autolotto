package com.umicorp.autolotto

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.umicorp.autolotto.data.RankPrize
import com.umicorp.autolotto.ui.LocalizedApp
import com.umicorp.autolotto.ui.screen.PrizeRankRow
import com.umicorp.autolotto.ui.theme.AutoLottoTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PrizeByRankSheetTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    @Test fun matchConditionsStartTogetherInEnglish() =
        assertMatchConditionsStartTogether("en", listOf("6 numbers", "5 + bonus", "5 numbers", "4 numbers", "3 numbers"))

    @Test fun matchConditionsStartTogetherInKoreanWithProportionalDigits() =
        assertMatchConditionsStartTogether("ko", listOf("6개 일치", "5개+보너스", "5개 일치", "4개 일치", "3개 일치"), "pnum")

    private fun assertMatchConditionsStartTogether(
        language: String,
        conditions: List<String>,
        fontFeatures: String? = null,
    ) {
        screen.setContent {
            AutoLottoTheme {
                val typography = MaterialTheme.typography
                MaterialTheme(
                    typography = typography.copy(
                        titleMedium = typography.titleMedium.copy(fontFeatureSettings = fontFeatures),
                    ),
                ) {
                    LocalizedApp(language) {
                        Column(Modifier.requiredWidth(320.dp)) {
                            (1..5).forEach { PrizeRankRow(it, RankPrize(10, 5000), games = emptyList(), afterTax = false) }
                        }
                    }
                }
            }
        }

        val starts = conditions.map { screen.onNodeWithText(it, useUnmergedTree = true).getUnclippedBoundsInRoot().left }
        assertEquals("Match condition starts: $starts", 1, starts.distinct().size)
    }
}
