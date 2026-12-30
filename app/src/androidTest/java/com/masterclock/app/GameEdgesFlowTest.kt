package com.masterclock.app

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.masterclock.app.data.GameDatabase
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.FlavorConfig
import com.masterclock.app.logic.OmniSettings
import com.masterclock.app.logic.TimerMode
import com.masterclock.app.ui.screens.StepAdvancedRules
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Three rules that live where `core`'s tests do not reach, each of which was broken and found by
 * reading: when a game's log opens, what a Berserk saves, and what the Omni wizard keeps on screen
 * while a pause is retyped.
 */
class GameEdgesFlowTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]
    private val dao get() = GameDatabase.getDatabase(InstrumentationRegistry.getInstrumentation().targetContext).gameLogDao()

    @Before
    fun startFromTheDefaults() {
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            viewModel.reset()
        }
    }

    @After
    fun leaveNothingBehind() {
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            viewModel.reset()
        }
    }

    @Test
    fun aFaceThatStartsNothingDoesNotDateTheGame() {
        assumeTrue(FlavorConfig.keepsGameHistory())
        rule.waitUntil(TIMEOUT_MS) { viewModel.isHistoryLoaded.value }
        rule.runOnUiThread {
            viewModel.clearAllLogs()
            viewModel.updateSettings(viewModel.settings.value.let { it.copy(isOneForAll = true, main = it.main.copy(mode = TimerMode.CHRONO_COUNTUP)) })
        }
        rule.waitUntil(TIMEOUT_MS) { viewModel.gameHistory.value.isEmpty() }

        // The table's clock, which only Play starts: a face touched first starts nothing.
        rule.runOnUiThread { viewModel.startOrSwitch(1) }
        rule.waitForIdle()
        assertTrue(viewModel.uiState.value.isPaused)
        Thread.sleep(1_500)

        val played = System.currentTimeMillis()
        rule.runOnUiThread { viewModel.resume() }
        rule.waitUntil(TIMEOUT_MS) { !viewModel.uiState.value.isPaused }
        // Stopped and started once more: a table clock's game is kept for having been resumed.
        rule.runOnUiThread { viewModel.pause() }
        rule.runOnUiThread { viewModel.resume() }
        rule.waitUntil(TIMEOUT_MS) { !viewModel.uiState.value.isPaused }
        rule.runOnUiThread { viewModel.pause() }
        rule.runOnUiThread { viewModel.reset() }
        rule.waitUntil(TIMEOUT_MS) { viewModel.gameHistory.value.isNotEmpty() }

        // It began when Play was pressed, not at the touch a second and a half before.
        val started = viewModel.gameHistory.value.single().startTime
        assertTrue("the game is dated ${played - started} ms before Play", started >= played - 200)
    }

    @Test
    fun aBerserkIsSavedInAGameWhoseLogWasCleared() {
        assumeTrue(FlavorConfig.hasFullSettingsTabs() && FlavorConfig.savesGameInPlay())
        rule.runOnUiThread {
            viewModel.updateSettings(viewModel.settings.value.copy(allowBerserk = true))
            viewModel.startOrSwitch(1)
        }
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer != null }
        // Paused, so that nothing saves the game again but the Berserk itself.
        rule.runOnUiThread { viewModel.pause() }
        rule.waitUntil(TIMEOUT_MS) { runBlocking { dao.getSavedClock() } != null }
        assertTrue(runBlocking { dao.getSavedClock() }!!.stateJson.let { BERSERKED !in it })

        val mover = viewModel.uiState.value.activePlayer!!
        rule.runOnUiThread {
            viewModel.clearAllLogs()
            viewModel.berserk(mover)
        }
        assertTrue(viewModel.uiState.value.players[mover - 1].hasBerserked)
        rule.waitUntil(TIMEOUT_MS) { runBlocking { dao.getSavedClock() }?.stateJson.orEmpty().contains(BERSERKED) }
    }

    @Test
    fun aPauseSetEarlierCanBeRetyped() {
        var omni by mutableStateOf(OmniSettings(interTurnPauseMs = 5_000, interRoundPauseMs = 0, interGamePauseMs = 0))
        rule.runOnUiThread {
            rule.activity.setContent {
                MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) { StepAdvancedRules(omni) { omni = it } } }
            }
        }
        val durations = hasText(rule.activity.getString(R.string.omni_cfg_pauses_durations))
        val field = hasSetTextAction() and hasText("5")
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(field).fetchSemanticsNodes().size == 1 }

        // Emptied to type another length: every pause is at zero for a moment.
        rule.onNode(field).performScrollTo().performTextClearance()
        rule.waitForIdle()
        assertEquals(0L, omni.interTurnPauseMs)
        assertEquals("the durations went with the last of them", 1, rule.onAllNodes(durations).fetchSemanticsNodes().size)

        // And the field is still there to type in.
        rule.onAllNodes(hasSetTextAction())[2].performTextInput("8")
        rule.waitForIdle()
        assertEquals(8_000L, omni.interTurnPauseMs)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val BERSERKED = "\"hasBerserked\":true"
    }
}
