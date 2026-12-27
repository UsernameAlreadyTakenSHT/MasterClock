package com.masterclock.app

import android.annotation.SuppressLint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.lifecycle.ViewModelProvider
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.FlavorConfig
import com.masterclock.app.logic.NotebookNote
import com.masterclock.app.logic.NotebookNoteType
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * A board note's pieces moved by the finger. The notebook is Complete's alone, and so are its
 * strings, which are looked up by name for that reason: the other builds compile these tests
 * without them.
 */
class BoardNoteFlowTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]

    private fun say(id: Int) = rule.activity.getString(id)

    /** One of Complete's own strings. */
    @SuppressLint("DiscouragedApi")
    private fun complete(name: String): String =
        rule.activity.getString(rule.activity.resources.getIdentifier(name, "string", rule.activity.packageName))

    private fun await(matcher: SemanticsMatcher) =
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun note(): NotebookNote = viewModel.settings.value.notebookNotes.single()

    private fun grid() = rule.onNode(hasTestTag("board_grid"))

    private fun gridWidth() = grid().fetchSemanticsNode().size.width

    /** A white pawn on e2 and nothing else. Squares run from a1, a rank at a time. */
    @Before
    fun startFromOneBoardNote() {
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        assumeTrue(FlavorConfig.hasMoreTab())
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            // A game an earlier class left saved is offered at the launch, over the clock and its buttons:
            // ended here, so that the screen under it is the one these tests start from.
            viewModel.reset()
            val position = List(64) { if (it == E2) "P" else "" }
            viewModel.updateSettings(
                viewModel.settings.value.copy(
                    notebookNotes = listOf(NotebookNote(title = TITLE, type = NotebookNoteType.BOARD, boardPosition = position)),
                ),
            )
        }
        await(hasContentDescription(say(R.string.timer_settings)))
    }

    private fun openTheNote() {
        rule.onNode(hasContentDescription(say(R.string.timer_settings)) and hasClickAction()).performClick()
        await(hasText(say(R.string.settings_tab_more)))
        rule.onAllNodesWithText(say(R.string.settings_tab_more))[0].performClick()
        await(hasText(say(R.string.settings_more_notebook)))
        rule.onNode(hasText(say(R.string.settings_more_notebook)) and hasClickAction()).performScrollTo().performClick()
        await(hasContentDescription(complete("tools_new_note")))
        rule.onNode(hasText(TITLE)).performClick()
        await(hasTestTag("board_grid"))
        rule.waitForIdle()
    }

    /** The finger from the middle of one square to the middle of another, by the board as it is drawn now. */
    private fun drag(from: Int, to: Int) {
        grid().performTouchInput {
            val square = width / 8f
            fun middle(index: Int) = Offset((index % 8 + 0.5f) * square, (7 - index / 8 + 0.5f) * square)
            swipe(middle(from), middle(to), durationMillis = 600)
        }
    }

    private fun waitForThePawnOn(square: Int) {
        try {
            rule.waitUntil(TIMEOUT_MS) { note().boardPosition.withIndex().filter { it.value.isNotEmpty() }.map { it.index to it.value } == listOf(square to "P") }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val found = note().boardPosition.withIndex().filter { it.value.isNotEmpty() }.map { "${it.value} on ${it.index}" }
            throw AssertionError("the pawn was to end on square $square: the board holds $found", e)
        }
    }

    @Test
    fun aPieceIsDraggedToTheSquareTheFingerLeavesItOn() {
        openTheNote()

        drag(E2, E4)

        waitForThePawnOn(E4)
    }

    @Test
    fun aPieceIsStillDraggedSquareToSquareOnceTheKeyboardHasResizedTheBoard() {
        openTheNote()
        // A first drag, before the board changes size: the board's drag detection starts at its
        // first touch, and from then on kept the size it started with. Without it there is nothing
        // stale to go by, and this passed with the fault still in.
        drag(E2, E4)
        waitForThePawnOn(E4)
        val before = gridWidth()

        // The title's keyboard takes the height the board was sized by.
        rule.onNode(hasSetTextAction()).performClick()
        val resized = runCatching { rule.waitUntil(TIMEOUT_MS) { gridWidth() != before } }.isSuccess
        // On a screen tall enough the board keeps its size, and there is nothing to tell apart.
        assumeTrue("the keyboard left the board its size on this screen", resized)
        rule.waitForIdle()

        drag(E4, E6)

        waitForThePawnOn(E6)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val TITLE = "Position"
        const val E2 = 12
        const val E4 = 28
        const val E6 = 44
    }
}
