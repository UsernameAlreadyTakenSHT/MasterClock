package com.masterclock.app

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.FlavorConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The lock on the clock's bar: what a touch, a hold, Back and Pause do to a running game. */
class LockFlowTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]
    private fun button(label: Int) = rule.onNode(hasContentDescription(rule.activity.getString(label)))

    @Before
    fun startALockedGame() {
        assumeTrue(FlavorConfig.hasFullSettingsTabs())
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            viewModel.reset()
            // No question before Reset: a touch that got through would end the game outright.
            viewModel.updateSettings(viewModel.settings.value.copy(lockDuringGame = true, confirmReset = false))
            viewModel.startOrSwitch(1)
        }
        rule.waitUntil(TIMEOUT_MS) { !viewModel.uiState.value.isPaused && viewModel.uiState.value.activePlayer != null }
        // And the screen has drawn it: Back is held by what is composed, not by the state.
        rule.waitForIdle()
    }

    @After
    fun leaveNothingBehind() {
        rule.runOnUiThread {
            if (viewModel.uiState.value.isArbitreMode) viewModel.toggleArbitreMode()
            viewModel.resetAllSettings()
            viewModel.reset()
        }
    }

    private fun assertStillPlaying() {
        rule.waitForIdle()
        val state = viewModel.uiState.value
        assertFalse("the game was paused", state.isPaused)
        assertFalse("the arbiter's panel opened", state.isArbitreMode)
        assertTrue("the game was reset", state.activePlayer != null)
    }

    @Test
    fun aTouchOnTheBarDoesNothingToARunningGame() {
        button(R.string.common_reset).performClick()
        assertStillPlaying()
        button(R.string.timer_settings).performClick()
        assertStillPlaying()
        button(R.string.timer_presets).performClick()
        assertStillPlaying()
        button(R.string.timer_arbitre).performClick()
        assertStillPlaying()
        // Still the clock: neither Settings nor Presets was opened behind a game left running.
        button(R.string.timer_pause).assertExists()
    }

    @Test
    fun backDoesNotLeaveALockedGame() {
        // Twice, which leaves the app from an open clock, and pauses the game as it goes.
        repeat(2) { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() } }
        assertStillPlaying()
        button(R.string.timer_pause).assertExists()
    }

    @Test
    fun aHoldDoesWhatTheButtonDoes() {
        // Settings, which pauses the game on its way out, as a touch on an open bar does.
        button(R.string.timer_settings).performTouchInput { longClick() }
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.isPaused }
        rule.waitForIdle()
        button(R.string.timer_settings).assertDoesNotExist()
        // Opened once: the click that ends the hold finds the bar open, and one Back is the clock.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        button(R.string.timer_settings).assertExists()
    }

    @Test
    fun pauseOpensTheBar() {
        val mover = viewModel.uiState.value.activePlayer
        button(R.string.timer_pause).performClick()
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.isPaused }
        assertEquals(mover, viewModel.uiState.value.activePlayer)
        button(R.string.common_reset).performClick()
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer == null }
        assertNull(viewModel.uiState.value.activePlayer)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
