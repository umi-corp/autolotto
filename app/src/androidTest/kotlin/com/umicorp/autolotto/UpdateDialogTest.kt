package com.umicorp.autolotto

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import com.umicorp.autolotto.ui.UpdateDialog
import com.umicorp.autolotto.ui.theme.AutoLottoTheme
import com.umicorp.autolotto.update.UpdateInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class UpdateDialogTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    @Test fun userCanScrollToFinalReleaseNoteWithTitleAndButtonsFixed() {
        val version = "9.9.9"
        val finalLine = "End of release notes"
        val body = List(36) { "Release note ${it + 1}: Improvements to the update screen." } + finalLine
        screen.setContent {
            AutoLottoTheme {
                UpdateDialog(UpdateInfo(version, "https://example.invalid/update.apk", body.joinToString("\n")))
            }
        }

        val activity = screen.activity
        val fixedLabels = listOf(
            activity.getString(R.string.updateAvailableTitle, version),
            activity.getString(R.string.buttonUpdateNow),
            activity.getString(R.string.buttonUpdateLater),
        ).map { screen.onNodeWithText(it).assertIsDisplayed() }
        val initialBounds = fixedLabels.map { it.getBoundsInRoot() }

        val notes = screen.onNodeWithText(finalLine, substring = true).assertIsDisplayed()
        repeat(10) { notes.performTouchInput { swipeUp() } }

        val layouts = mutableListOf<TextLayoutResult>()
        notes.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val text = layouts.single()
        val node = notes.fetchSemanticsNode()
        val lastTop = node.positionInRoot.y + text.getLineTop(text.lineCount - 1)
        val lastBottom = node.positionInRoot.y + text.getLineBottom(text.lineCount - 1)
        val visible = node.boundsInRoot
        assertTrue(
            "Final line $lastTop–$lastBottom px, visible notes $visible",
            !text.hasVisualOverflow && lastTop >= visible.top - 1 && lastBottom <= visible.bottom + 1,
        )
        assertEquals(initialBounds, fixedLabels.map { it.assertIsDisplayed().getBoundsInRoot() })
    }
}
