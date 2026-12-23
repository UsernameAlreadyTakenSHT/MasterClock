package com.masterclock.app

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.FlavorConfig
import com.masterclock.app.logic.PlayerSettings
import com.masterclock.app.logic.TimerMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.Collections

/**
 * What the voice says of a clock running down, from the real ticker: each warning once, none where
 * the time is hidden, and the end of a table's countdown named as the end, not as a player's flag.
 *
 * Heard as asked, before the speech engine, so it holds on a device with no voice at all.
 */
class VoiceFlowTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]

    private val said: MutableList<String> = Collections.synchronizedList(mutableListOf())

    @Before
    fun listen() {
        assumeTrue(FlavorConfig.hasFullSettingsTabs())
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            viewModel.reset()
            viewModel.listenToTheVoice { what, _, _ -> said += what }
        }
    }

    @After
    fun leaveNothingBehind() {
        if (!FlavorConfig.hasFullSettingsTabs()) return
        rule.runOnUiThread {
            viewModel.listenToTheVoice(null)
            viewModel.reset()
            viewModel.resetAllSettings()
        }
    }

    /** [byPlay] for a clock no press starts: the table's countdown begins by the Play button alone. */
    private fun play(main: PlayerSettings, byPlay: Boolean = false) {
        rule.runOnUiThread {
            viewModel.updateSettings(viewModel.settings.value.copy(main = main, voiceAnnouncementsEnabled = true))
            viewModel.reset()
        }
        rule.waitForIdle()
        rule.runOnUiThread {
            said.clear()
            if (byPlay) viewModel.resume() else viewModel.startOrSwitch(1)
        }
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer != null }
    }

    private fun waitForTheEnd(withinMs: Long) = rule.waitUntil(withinMs) { said.any { it == "voice_time_up" || it == "voice_finished" } }

    @Test
    fun aClockRunningDownIsWarnedOfOnceAtEachMark() {
        play(PlayerSettings(mode = TimerMode.SUDDEN_DEATH, initialTimeMs = 62_000))
        waitForTheEnd(80_000)
        assertEquals(
            listOf("voice_one_minute_left", "voice_thirty_seconds_left", "voice_ten_seconds_left", "voice_time_up"),
            said.toList(),
        )
    }

    @Test
    fun aHiddenClockIsNotGivenAwayByTheVoice() {
        play(PlayerSettings(mode = TimerMode.HIDDEN, randomMinTimeMs = 12_000, randomMaxTimeMs = 12_000, randomMinIncMs = 0, randomMaxIncMs = 0))
        waitForTheEnd(30_000)
        assertEquals(listOf("voice_time_up"), said.toList())
    }

    @Test
    fun theTablesCountdownEndsFinishedAndNotAsAPlayersFlag() {
        play(PlayerSettings(mode = TimerMode.CHRONO_COUNTDOWN, initialTimeMs = 12_000), byPlay = true)
        waitForTheEnd(30_000)
        assertTrue("the table's countdown was called a player's flag: $said", "voice_time_up" !in said)
        assertEquals("voice_finished", said.last())
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
