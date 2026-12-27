package com.masterclock.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import com.masterclock.app.data.SettingsRepository
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.FlavorConfig
import com.masterclock.app.logic.PlayerSettings
import com.masterclock.app.logic.TimerMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * A time control of the player's own, through the Presets screen: saved under a name, renamed,
 * chosen, deleted, and on the disk at each step. The list is the one place a player's own setups
 * are kept, and nothing else goes through the screen that keeps them.
 */
class PresetsFlowTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]

    private fun say(id: Int) = rule.activity.getString(id)

    private fun exists(matcher: SemanticsMatcher) = rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun await(matcher: SemanticsMatcher) = rule.waitUntil(TIMEOUT_MS) { exists(matcher) }

    private fun tapText(id: Int) {
        await(hasText(say(id)) and hasClickAction())
        rule.onNode(hasText(say(id)) and hasClickAction()).performClick()
    }

    private fun names() = viewModel.customPresets.value.map { it.name }

    /** What a new process would read. */
    private fun stored() = runBlocking { SettingsRepository(rule.activity.applicationContext).customPresetsFlow.first() }.map { it.name }

    private fun openMyPresets() {
        await(hasContentDescription(say(R.string.timer_presets)) and hasClickAction())
        rule.onNode(hasContentDescription(say(R.string.timer_presets)) and hasClickAction()).performClick()
        tapText(R.string.preset_tab_mine)
    }

    /** The row's long press, as TalkBack offers it, which opens Rename and Delete. */
    private fun manage(name: String) {
        await(hasText(name))
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick) and hasAnyDescendantOrSelf(name), useUnmergedTree = false)
            .performSemanticsAction(SemanticsActions.OnLongClick)
    }

    private fun hasAnyDescendantOrSelf(text: String) = hasText(text, substring = true)

    private fun play(main: PlayerSettings) = rule.runOnUiThread {
        viewModel.updateSettings(viewModel.settings.value.copy(main = main))
        viewModel.reset()
    }

    @Before
    fun startWithNoPresetOfOnesOwn() {
        assumeTrue(FlavorConfig.hasPresets())
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            viewModel.reset()
            viewModel.customPresets.value.forEach { viewModel.deletePreset(it.id) }
        }
        rule.waitUntil(TIMEOUT_MS) { names().isEmpty() }
    }

    @Test
    fun aTimeControlIsSavedRenamedChosenAndDeleted() {
        val mine = PlayerSettings(mode = TimerMode.FISCHER, initialTimeMs = 420_000, incrementMs = 3_000)
        play(mine)
        openMyPresets()

        tapText(R.string.preset_save_current)
        await(hasSetTextAction())
        rule.onNode(hasSetTextAction()).performTextReplacement("Club night")
        tapText(R.string.common_save)
        rule.waitUntil(TIMEOUT_MS) { names() == listOf("Club night") }
        rule.waitUntil(TIMEOUT_MS) { stored() == listOf("Club night") }

        manage("Club night")
        tapText(R.string.common_rename)
        await(hasSetTextAction())
        rule.onNode(hasSetTextAction()).performTextReplacement("Friday")
        tapText(R.string.common_rename)
        rule.waitUntil(TIMEOUT_MS) { names() == listOf("Friday") }
        rule.waitUntil(TIMEOUT_MS) { stored() == listOf("Friday") }

        // Another clock set meanwhile: choosing the preset brings its own back.
        play(PlayerSettings(mode = TimerMode.SUDDEN_DEATH, initialTimeMs = 60_000))
        await(hasText("Friday"))
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick) and hasText("Friday", substring = true)).performClick()
        rule.waitUntil(TIMEOUT_MS) { viewModel.settings.value.main.mode == TimerMode.FISCHER }
        assertEquals(mine.initialTimeMs, viewModel.settings.value.main.initialTimeMs)
        assertEquals(mine.incrementMs, viewModel.settings.value.main.incrementMs)
        assertEquals(mine.initialTimeMs, viewModel.uiState.value.players[0].timeRemainingMs)

        // Choosing one goes back to the clock.
        if (!exists(hasText("Friday"))) openMyPresets()
        manage("Friday")
        tapText(R.string.common_delete)
        // The menu's Delete has gone; the question's is the one left.
        await(hasText(say(R.string.preset_delete_message)))
        tapText(R.string.common_delete)
        rule.waitUntil(TIMEOUT_MS) { names().isEmpty() }
        rule.waitUntil(TIMEOUT_MS) { stored().isEmpty() }
    }

    /**
     * A game played, in Last Games once it has ended: its tile sets the clock as that game had it,
     * whatever has been set since.
     */
    @Test
    fun aGameInLastGamesSetsTheClockAsItWas() {
        assumeTrue(FlavorConfig.keepsGameHistory())
        val played = PlayerSettings(mode = TimerMode.FISCHER, initialTimeMs = 420_000, incrementMs = 3_000)
        rule.runOnUiThread { viewModel.clearAllLogs() }
        rule.waitUntil(TIMEOUT_MS) { viewModel.isHistoryLoaded.value && viewModel.gameHistory.value.isEmpty() }
        play(played)
        // The first press starts a clock, which one depends on the setup; the second is its move.
        rule.runOnUiThread { viewModel.startOrSwitch(1) }
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer != null && !viewModel.uiState.value.isPaused }
        val mover = viewModel.uiState.value.activePlayer!!
        rule.runOnUiThread { viewModel.startOrSwitch(mover) }
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer != mover }
        rule.runOnUiThread { viewModel.reset() }
        rule.waitUntil(TIMEOUT_MS) { viewModel.gameHistory.value.size == 1 }

        play(PlayerSettings(mode = TimerMode.SUDDEN_DEATH, initialTimeMs = 60_000))
        await(hasContentDescription(say(R.string.timer_presets)) and hasClickAction())
        rule.onNode(hasContentDescription(say(R.string.timer_presets)) and hasClickAction()).performClick()
        tapText(R.string.preset_tab_last_games)
        // The one tile there: its mode, its time control and its date, in one card.
        val tile = hasText("Fischer", substring = true) and hasClickAction()
        await(tile)
        rule.onNode(tile).performClick()

        rule.waitUntil(TIMEOUT_MS) { viewModel.settings.value.main.mode == TimerMode.FISCHER }
        assertEquals(played.initialTimeMs, viewModel.settings.value.main.initialTimeMs)
        assertEquals(played.incrementMs, viewModel.settings.value.main.incrementMs)
        assertEquals(played.initialTimeMs, viewModel.uiState.value.players[0].timeRemainingMs)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
