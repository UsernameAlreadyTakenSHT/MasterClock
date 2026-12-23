package com.masterclock.app

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.PlayerSettings
import com.masterclock.app.logic.TimerMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Random's drawn time: a reset keeps it, so that restarting a game does not change the time under
 * the players, and the re-roll is the one thing that draws again. Both live in what the ViewModel
 * remembers between two games, which nothing in `core` holds.
 */
class RandomRerollFlowTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]

    private fun drawn() = viewModel.uiState.value.players.map { it.timeRemainingMs }

    @Before
    fun aRandomClock() {
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            // To the second over an hour: two draws alike are one chance in thousands.
            viewModel.updateSettings(viewModel.settings.value.copy(
                main = PlayerSettings(mode = TimerMode.RANDOM, randomMinTimeMs = 60_000, randomMaxTimeMs = 3_600_000, roundedTime = false),
            ))
            viewModel.reset()
        }
        rule.waitForIdle()
    }

    @Test
    fun aResetKeepsTheTimeDrawnAndARerollDrawsAgain() {
        val first = drawn()
        assertTrue("no time was drawn within the range: $first", first.all { it in 60_000..3_600_000 })

        rule.runOnUiThread { viewModel.reset() }
        rule.waitForIdle()
        assertEquals("a reset changed the time under the players", first, drawn())

        val rerolled = List(4) {
            rule.runOnUiThread { viewModel.rerollRandomTime() }
            rule.waitForIdle()
            drawn()
        }
        assertTrue("four re-rolls drew the same time: $first", rerolled.any { it != first })
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
