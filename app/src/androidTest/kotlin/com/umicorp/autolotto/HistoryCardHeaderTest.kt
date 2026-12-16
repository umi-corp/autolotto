package com.umicorp.autolotto

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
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
import kotlin.math.abs

private const val SIDE_PADDING = 20
private const val HEADER_PADDING = 20
private const val PILL_PADDING = 12
private const val DATE = "2026-12-01"
private val WIDTHS = listOf(360, 384)
private val RESULTS = listOf("pending", "nowin", "rank1", "rank2", "rank3", "rank4", "rank5")

private class HeaderStrings(val language: String, val round: String, val pills: List<String>)

private val KO = HeaderStrings("ko", "제 1200회", listOf("확인 대기", "낙첨", "1등 🎉", "2등 🎉", "3등 🎉", "4등 🎉", "5등 🎉"))
private val EN = HeaderStrings("en", "Draw #1200", listOf("Pending", "No Win", "1st 🎉", "2nd 🎉", "3rd 🎉", "4th 🎉", "5th 🎉"))
private val JA = HeaderStrings("ja", "第1200回", listOf("確認待ち", "落選", "1等 🎉", "2等 🎉", "3等 🎉", "4等 🎉", "5等 🎉"))

class HistoryCardHeaderTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    @Test fun headerReadsInFullAtLargeTextInKorean() = assertHeaderReadsInFullAtLargeText(KO)

    @Test fun headerReadsInFullAtLargeTextInEnglish() = assertHeaderReadsInFullAtLargeText(EN)

    @Test fun headerReadsInFullAtLargeTextInJapanese() = assertHeaderReadsInFullAtLargeText(JA)

    @Test fun pillSitsBesideRoundAtNormalTextInKorean() = assertPillSitsBesideRound(KO)

    @Test fun pillSitsBesideRoundAtNormalTextInEnglish() = assertPillSitsBesideRound(EN)

    @Test fun pillSitsBesideRoundAtNormalTextInJapanese() = assertPillSitsBesideRound(JA)

    private fun assertHeaderReadsInFullAtLargeText(locale: HeaderStrings) {
        showCards(locale, fontScale = 2f)
        val broken = cards(locale).flatMap { (tag, pill) ->
            val card = screen.onNode(hasTestTag(tag)).getUnclippedBoundsInRoot()
            listOf(locale.round, DATE, pill).mapNotNull { text ->
                val node = textIn(tag, text)
                val layout = layoutOf(node)
                val bounds = node.getUnclippedBoundsInRoot()
                val wordBroken = layout.multiParagraph.minIntrinsicWidth > layout.layoutInput.constraints.maxWidth + 0.5f
                val wrapped = text != locale.round && layout.lineCount != 1
                val outside = bounds.right > card.right || bounds.left < card.left
                if (wordBroken || wrapped || outside) "$tag '$text' lines=${layout.lineCount}" else null
            }
        }
        assertEquals("Header text broken or clipped", emptyList<String>(), broken)
    }

    private fun assertPillSitsBesideRound(locale: HeaderStrings) {
        showCards(locale, fontScale = 1f)
        cards(locale).forEach { (tag, pill) ->
            val card = screen.onNode(hasTestTag(tag)).getUnclippedBoundsInRoot()
            val round = textIn(tag, locale.round).getUnclippedBoundsInRoot()
            val date = textIn(tag, DATE).getUnclippedBoundsInRoot()
            val pillText = textIn(tag, pill)
            val pillBounds = pillText.getUnclippedBoundsInRoot()
            val centerGap = abs((round.top + round.bottom).value - (pillBounds.top + pillBounds.bottom).value) / 2
            val rightGap = card.right.value - HEADER_PADDING - PILL_PADDING - pillBounds.right.value
            val dateGap = abs((round.top + round.bottom).value - (date.top + date.bottom).value) / 2
            assertEquals("$tag pill lines", 1, layoutOf(pillText).lineCount)
            assertTrue("$tag date off the round row by $dateGap dp", dateGap < 0.5f)
            assertTrue("$tag pill off the round row by $centerGap dp", centerGap < 0.5f)
            assertTrue("$tag pill not at the right edge, gap $rightGap dp", abs(rightGap) < 0.5f)
        }
    }

    private fun cards(locale: HeaderStrings) = WIDTHS.flatMap { width ->
        RESULTS.zip(locale.pills).map { (result, pill) -> cardTag(width, result) to pill }
    }

    private fun cardTag(width: Int, result: String) = "$width-$result"

    private fun textIn(tag: String, text: String) =
        screen.onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).onFirst()

    private fun layoutOf(node: SemanticsNodeInteraction): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val getLayout = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
        screen.runOnUiThread { getLayout(layouts) }
        return layouts.single()
    }

    private fun showCards(locale: HeaderStrings, fontScale: Float) {
        screen.setContent {
            AutoLottoTheme {
                LocalizedApp(locale.language) {
                    val device = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(device.density, fontScale)) {
                        Column(Modifier.wrapContentHeight(unbounded = true)) {
                            WIDTHS.forEach { width ->
                                RESULTS.forEach { result ->
                                    Box(Modifier.requiredWidth((width - 2 * SIDE_PADDING).dp).testTag(cardTag(width, result))) {
                                        HistoryCard(purchase(result), index = 0, onShowPrizes = {})
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun purchase(result: String): Purchase {
        val checked = result != "pending"
        return Purchase(
            round = 1200,
            date = LocalDateTime.of(2026, 12, 1, 9, 0),
            numbers = listOf((11..16).toList(), (21..26).toList()),
            autoCount = 2,
            manualCount = 0,
            amount = 2000,
            checked = checked,
            rank = result.takeIf { checked },
            prize = if (result.startsWith("rank")) 5000 else 0,
            gameRanks = if (checked) listOf(result, "nowin") else null,
            winningNumbers = if (checked) listOf(21, 22, 23, 43, 44, 45) else null,
            bonusNumber = if (checked) 10 else null,
        )
    }
}
