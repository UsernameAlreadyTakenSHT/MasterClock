package com.masterclock.app

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.PlayerSettings
import com.masterclock.app.logic.TimerMode
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * A pause in the middle of a move, on the clocks that give time back for the move: the delay is not
 * had twice, and what the move earns is the time played on both sides of the pause, no more. The
 * rules are pinned in `core`; that a pause and a resume from the real ViewModel, with its own count
 * of the time a move took, keep to them is what is checked here.
 */
class PauseMidMoveFlowTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]

    private fun state() = viewModel.uiState.value

    private fun play(main: PlayerSettings) {
        rule.runOnUiThread {
            viewModel.updateSettings(viewModel.settings.value.copy(main = main))
            viewModel.reset()
            viewModel.startOrSwitch(1)
        }
        rule.waitUntil(TIMEOUT_MS) { state().activePlayer != null && !state().isPaused }
        mover = state().activePlayer!!
    }

    /** Whoever the first press set going. */
    private var mover = 1

    private fun moverClock() = state().players[mover - 1]

    private fun pauseThenResume() {
        Thread.sleep(PLAYED_MS)
        rule.runOnUiThread { viewModel.pause() }
        rule.waitUntil(TIMEOUT_MS) { state().isPaused }
        Thread.sleep(500)
        rule.runOnUiThread { viewModel.resume() }
        rule.waitUntil(TIMEOUT_MS) { !state().isPaused }
    }

    @Before
    fun startFromTheDefaults() {
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            viewModel.reset()
        }
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(hasContentDescription(rule.activity.getString(R.string.timer_start))).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun aUsDelayIsNotHadAgainAfterAPause() {
        play(PlayerSettings(mode = TimerMode.US_DELAY, initialTimeMs = START_MS, incrementMs = BONUS_MS))
        pauseThenResume()

        val left = moverClock().delayRemainingMs
        assertTrue("the delay began again after the pause: $left ms of it left", left <= BONUS_MS - PLAYED_MS + SLACK_MS)
        assertTrue("the main time ran during the delay", moverClock().timeRemainingMs == START_MS)
    }

    @Test
    fun bronsteinGivesBackOnlyTheTimePlayedAroundAPause() {
        play(PlayerSettings(mode = TimerMode.BRONSTEIN, initialTimeMs = START_MS, incrementMs = BONUS_MS))
        pauseThenResume()
        rule.runOnUiThread { viewModel.startOrSwitch(mover) }
        rule.waitUntil(TIMEOUT_MS) { state().activePlayer != mover }

        val after = moverClock().timeRemainingMs
        // To within the few milliseconds between the last tick and the press: the move's length is
        // read off the system clock and the time taken off in ticks, and the two came back 3 ms apart.
        assertTrue("a move shorter than the delay left the clock above its start: $after", after <= START_MS + 50)
        assertTrue("the time played before the pause was not given back: $after", after >= START_MS - SLACK_MS)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val START_MS = 60_000L
        const val BONUS_MS = 8_000L
        const val PLAYED_MS = 1_500L
        const val SLACK_MS = 400L
    }
}
