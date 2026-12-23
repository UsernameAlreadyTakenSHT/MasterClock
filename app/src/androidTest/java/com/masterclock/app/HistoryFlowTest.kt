package com.masterclock.app

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.masterclock.app.logic.ChessClockSettings
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.FlavorConfig
import com.masterclock.app.logic.GameLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * What is deleted from Last Games, which is the one thing here that destroys what the player made:
 * the trim is a query in the database, the limit it is given is chosen in the ViewModel, and nothing
 * in `core` runs the two together.
 */
class HistoryFlowTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]

    private fun history() = viewModel.gameHistory.value

    private fun settings(change: (ChessClockSettings) -> ChessClockSettings) =
        rule.runOnUiThread { viewModel.updateSettings(change(viewModel.settings.value)) }

    /** A game of one move, played here and ended; returns once it is in Last Games. */
    private fun playAGame() {
        // By its id, not by the count: a history already at its limit grows no longer.
        val before = history().map { it.id }.toSet()
        rule.runOnUiThread { viewModel.startOrSwitch(1) }
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer != null && !viewModel.uiState.value.isPaused }
        val mover = viewModel.uiState.value.activePlayer!!
        rule.runOnUiThread { viewModel.startOrSwitch(mover) }
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer != mover }
        rule.runOnUiThread { viewModel.reset() }
        rule.waitUntil(TIMEOUT_MS) { history().any { it.id !in before } }
    }

    @Before
    fun startFromTheDefaults() {
        assumeTrue(FlavorConfig.keepsGameHistory())
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        rule.waitUntil(TIMEOUT_MS) { viewModel.isHistoryLoaded.value }
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            viewModel.reset()
            viewModel.clearAllLogs()
        }
        rule.waitUntil(TIMEOUT_MS) { history().isEmpty() }
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(hasContentDescription(rule.activity.getString(R.string.timer_start))).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun importedGamesAreTrimmedBeforeTheOnesPlayedHere() {
        settings { it.copy(logHistoryLimit = 3) }
        playAGame()
        playAGame()
        val played = history().map { it.id }.toSet()
        assertEquals(2, played.size)

        // Five from a friend, every one of them newer than anything played here: by date alone
        // they are the three to keep.
        val later = System.currentTimeMillis() + 3_600_000
        val theirs = List(5) { GameLog(startTime = later + it, settings = ChessClockSettings()) }
        rule.runOnUiThread { viewModel.updateSettings(viewModel.settings.value, logsToImport = theirs, isImport = true) }
        rule.waitUntil(TIMEOUT_MS) { history().any { it.imported } }
        rule.waitForIdle()

        assertEquals("the history is over its limit", 3, history().size)
        assertTrue("a game played here went before an imported one", history().map { it.id }.containsAll(played))
    }

    @Test
    fun theGameJustPlayedOutlivesAHistoryFullOfImports() {
        settings { it.copy(logHistoryLimit = 2) }
        val later = System.currentTimeMillis() + 3_600_000
        val theirs = List(4) { GameLog(startTime = later + it, settings = ChessClockSettings()) }
        rule.runOnUiThread { viewModel.updateSettings(viewModel.settings.value, logsToImport = theirs, isImport = true) }
        rule.waitUntil(TIMEOUT_MS) { history().size == 2 }

        playAGame()

        assertEquals(2, history().size)
        assertEquals("the game just played is not in Last Games", 1, history().count { !it.imported })
    }

    @Test
    fun aSharedFileLeavesTheHistoryLimitAloneAndARestoreOnlyLengthensIt() {
        settings { it.copy(logHistoryLimit = 50) }
        fun bring(limit: Int, restore: Boolean) = rule.runOnUiThread {
            viewModel.updateSettings(viewModel.settings.value.copy(logHistoryLimit = limit), isImport = true, isRestore = restore)
        }

        bring(5, restore = false)
        assertEquals("a friend's file shortened the history", 50, viewModel.settings.value.logHistoryLimit)
        bring(500, restore = false)
        assertEquals("a friend's file changed the history limit", 50, viewModel.settings.value.logHistoryLimit)
        bring(200, restore = true)
        assertEquals("a backup's longer history was trimmed to this device's", 200, viewModel.settings.value.logHistoryLimit)
        bring(5, restore = true)
        assertEquals("a backup shortened the history", 200, viewModel.settings.value.logHistoryLimit)
        bring(-1, restore = true)
        assertEquals("a backup with no limit was given one", -1, viewModel.settings.value.logHistoryLimit)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
