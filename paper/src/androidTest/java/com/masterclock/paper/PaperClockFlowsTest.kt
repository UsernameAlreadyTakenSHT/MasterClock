package com.masterclock.paper

import androidx.compose.ui.test.performScrollTo
import com.masterclock.app.logic.TimerMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import com.masterclock.app.logic.ChessTimerViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The E-Ink clock, which shares its logic with the phone app and none of its screens. The same paths
 * as the phone's ClockFlowsTest: a press, a pause, Reset and its question, what TalkBack is handed.
 * Run with `:paper:connectedDebugAndroidTest`; they reset the app's settings on that device.
 */
class PaperClockFlowsTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]

    private fun say(id: Int, vararg args: Any) = rule.activity.getString(id, *args)

    private fun exists(matcher: SemanticsMatcher, merged: Boolean = true) =
        rule.onAllNodes(matcher, useUnmergedTree = !merged).fetchSemanticsNodes().isNotEmpty()

    private fun await(matcher: SemanticsMatcher, merged: Boolean = true) = rule.waitUntil(TIMEOUT_MS) { exists(matcher, merged) }

    private fun button(id: Int) = hasText(say(id)) and hasClickAction()

    private fun player(number: Int) = rule.onNode(hasContentDescription(say(R.string.a11y_player_clock, number, ""), substring = true))

    private fun announced(text: String) = hasContentDescription(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    @Before
    fun startFromTheDefaults() {
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            viewModel.reset()
        }
        await(button(R.string.timer_start))
    }

    @Test
    fun startGivesTheClockToPlayerOneAndSaysSo() {
        rule.onNode(button(R.string.timer_start)).performClick()

        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer == 1 }
        await(announced(say(R.string.a11y_announce_to_move, 1)), merged = false)
    }

    @Test
    fun aPressPassesTheTurn() {
        rule.onNode(button(R.string.timer_start)).performClick()
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer == 1 }

        player(1).performClick()

        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer == 2 }
    }

    @Test
    fun pauseStopsTheClock() {
        rule.onNode(button(R.string.timer_start)).performClick()
        await(button(R.string.timer_pause))

        rule.onNode(button(R.string.timer_pause)).performClick()

        await(announced(say(R.string.a11y_announce_paused)), merged = false)
        val stopped = viewModel.uiState.value.players[0].timeRemainingMs
        Thread.sleep(300)
        assertEquals(stopped, viewModel.uiState.value.players[0].timeRemainingMs)
    }

    /** A duration as the clock words it, from the same plurals. */
    private fun spoken(seconds: Long): String {
        val res = rule.activity.resources
        val (m, sec) = (seconds / 60).toInt() to (seconds % 60).toInt()
        return listOfNotNull(
            if (m > 0) res.getQuantityString(R.plurals.a11y_minutes, m, m) else null,
            if (sec > 0 || m == 0) res.getQuantityString(R.plurals.a11y_seconds, sec, sec) else null,
        ).joinToString(" ")
    }

    /**
     * A stopped clock is said as its face shows it, and the face rounds up: 4:59.2 reads 05:00, and
     * was said as four minutes fifty-nine -- one thing on the screen and another in the ear.
     */
    @Test
    fun aStoppedClockIsSaidAsItsFaceShowsIt() {
        rule.runOnUiThread {
            viewModel.updateSettings(viewModel.settings.value.copy(main = viewModel.settings.value.main.copy(initialTimeMs = 299_200)))
            viewModel.reset()
        }
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.players[0].timeRemainingMs == 299_200L }
        // Not yet started: nobody's turn, and five minutes for both.
        await(hasContentDescription(say(R.string.a11y_player_clock, 1, spoken(300))))
        await(hasContentDescription(say(R.string.a11y_player_clock, 2, spoken(300))))

        // Paused part-way through a second: the same rounding, and the turn still said.
        rule.onNode(button(R.string.timer_start)).performClick()
        await(button(R.string.timer_pause))
        Thread.sleep(1_300)
        rule.onNode(button(R.string.timer_pause)).performClick()
        await(announced(say(R.string.a11y_announce_paused)), merged = false)
        val left = viewModel.uiState.value.players[0].timeRemainingMs
        await(hasContentDescription(say(R.string.a11y_player_clock_active, 1, spoken((left + 999) / 1000))))
    }

    /** The digits on a player's area, which its one sentence for TalkBack hid from a test. */
    private fun reading(number: Int): String =
        player(number).fetchSemanticsNode().config[com.masterclock.paper.ui.screens.ClockReading].reading

    /**
     * What the eye reads, beside what the ear is told: both sides at 05:00, rounded up as the face
     * does, then the side on the move alone counting down, and both as the clock itself holds them.
     */
    @Test
    fun theFaceShowsTheTimeLeftInDigits() {
        rule.runOnUiThread {
            viewModel.updateSettings(viewModel.settings.value.copy(main = viewModel.settings.value.main.copy(initialTimeMs = 299_200)))
            viewModel.reset()
        }
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.players[0].timeRemainingMs == 299_200L }
        rule.waitUntil(TIMEOUT_MS) { reading(1) == "05:00" && reading(2) == "05:00" }
        val face = player(1).fetchSemanticsNode().config[com.masterclock.paper.ui.screens.ClockReading]

        rule.onNode(button(R.string.timer_start)).performClick()
        await(button(R.string.timer_pause))
        Thread.sleep(2_300)
        rule.onNode(button(R.string.timer_pause)).performClick()
        await(announced(say(R.string.a11y_announce_paused)), merged = false)
        val left = (viewModel.uiState.value.players[0].timeRemainingMs + 999) / 1000
        assertEquals(true, left in 290..297)
        rule.waitUntil(TIMEOUT_MS) { reading(1) == "04:%02d".format(left - 240) }
        assertEquals("05:00", reading(2))
        // The digits moved and what holds them did not: a new value there each second is a change
        // of content sent to the screen reader each second, which the stepped sentence is there to spare.
        assertSame(face, player(1).fetchSemanticsNode().config[com.masterclock.paper.ui.screens.ClockReading])
    }

    @Test
    fun resetAsksFirstAndCancelKeepsTheGame() {
        rule.onNode(button(R.string.timer_start)).performClick()
        await(button(R.string.timer_pause))

        rule.onNode(button(R.string.common_reset)).performClick()
        await(hasText(say(R.string.timer_reset_title)))
        rule.onNode(button(R.string.common_cancel)).performClick()

        rule.waitUntil(TIMEOUT_MS) { !exists(hasText(say(R.string.timer_reset_title))) }
        assertNotNull(viewModel.uiState.value.activePlayer)
    }

    @Test
    fun resetConfirmedEndsTheGame() {
        rule.onNode(button(R.string.timer_start)).performClick()
        await(button(R.string.timer_pause))

        rule.onNode(button(R.string.common_reset)).performClick()
        await(hasText(say(R.string.timer_reset_title)))
        rule.onAllNodes(button(R.string.common_reset))[1].performClick()

        await(button(R.string.timer_start))
        assertNull(viewModel.uiState.value.activePlayer)
    }

    @Test
    fun settingsPausesAGameInPlay() {
        rule.onNode(button(R.string.timer_start)).performClick()
        await(button(R.string.timer_pause))

        rule.onNode(button(R.string.timer_settings)).performClick()

        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.isPaused }
    }

    @Test
    fun theModesPageChangesTheModeAndComesBack() {
        rule.onNode(button(R.string.timer_settings)).performClick()
        await(hasText(say(R.string.timer_settings).uppercase()))

        // The page itself, not only its heading: a mode chosen there reaches the clock.
        assertEquals(TimerMode.SUDDEN_DEATH, viewModel.settings.value.main.mode)
        rule.onNode(hasText("Fischer") and hasClickAction()).performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { viewModel.settings.value.main.mode == TimerMode.FISCHER }

        rule.onNode(hasContentDescription(say(R.string.common_back)) and hasClickAction()).performClick()

        await(button(R.string.timer_start))
        assertFalse(exists(hasText(say(R.string.timer_settings).uppercase())))
        assertEquals(TimerMode.FISCHER, viewModel.settings.value.main.mode)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
