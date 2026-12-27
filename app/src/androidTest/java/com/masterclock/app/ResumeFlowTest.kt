package com.masterclock.app

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.masterclock.app.data.GameDatabase
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.FlavorConfig
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * A game left and taken up again: the activity closed for good, so its ViewModel is cleared and the
 * next one reads only what reached the database. That is also the proof that the writes queued as the
 * screen closes finish, which is what a game depends on and nothing in `core` can reach.
 */
class ResumeFlowTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun say(id: Int) = app.getString(id)

    private fun viewModelOf(scenario: ActivityScenario<MainActivity>): ChessTimerViewModel {
        lateinit var found: ChessTimerViewModel
        scenario.onActivity { found = ViewModelProvider(it)[ChessTimerViewModel::class.java] }
        return found
    }

    private fun tap(id: Int) = rule.onNode(hasContentDescription(say(id)) and hasClickAction()).performClick()

    @Test
    fun aGameLeftComesBackWhereItStood() {
        // Where the game is offered rather than resumed by itself: Mini has no such question. Asked
        // before the launch, which the skip otherwise left open.
        assumeTrue(FlavorConfig.hasArbitre())
        val first = ActivityScenario.launch(MainActivity::class.java)
        val before = viewModelOf(first)
        rule.waitUntil(TIMEOUT_MS) { before.isReady.value }
        first.onActivity {
            before.resetAllSettings()
            before.reset()
        }
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(hasContentDescription(say(R.string.timer_start))).fetchSemanticsNodes().isNotEmpty() }

        tap(R.string.timer_start)
        rule.waitUntil(TIMEOUT_MS) { before.uiState.value.activePlayer == 1 }
        Thread.sleep(1_200)
        first.onActivity { before.startOrSwitch(1) }
        rule.waitUntil(TIMEOUT_MS) { before.uiState.value.activePlayer == 2 }
        tap(R.string.timer_pause)
        rule.waitUntil(TIMEOUT_MS) { before.uiState.value.isPaused }
        val left = before.uiState.value.players
        first.close()

        val second = ActivityScenario.launch(MainActivity::class.java)
        val after = viewModelOf(second)
        rule.waitUntil(TIMEOUT_MS) { after.isReady.value }
        rule.waitUntil(TIMEOUT_MS) { after.hasSavedClock.value }

        // Asked at the launch, over fresh clocks and Start: the game was behind the arbiter's Resume
        // alone, and a player who never opens that panel took it for lost.
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(hasText(say(R.string.timer_offer_saved_title))).fetchSemanticsNodes().isNotEmpty() }
        val resume = hasText(say(R.string.timer_resume)) and hasClickAction()
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(resume).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(resume).performClick()

        rule.waitUntil(TIMEOUT_MS) { after.uiState.value.activePlayer == 2 }
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(hasText(say(R.string.timer_offer_saved_title))).fetchSemanticsNodes().isEmpty() }
        val back = after.uiState.value.players
        assertEquals(1, back[0].moveCount)
        assertEquals(left[0].timeRemainingMs, back[0].timeRemainingMs)
        // Player 2's clock was paused, and comes back as it was left, give or take the tick that
        // settles it: anything more is time charged for the app being closed.
        val drift = left[1].timeRemainingMs - back[1].timeRemainingMs
        assertTrue("${back[1].timeRemainingMs} against ${left[1].timeRemainingMs}", drift in 0..RESUME_TOLERANCE_MS)
        second.close()
    }

    @Test
    fun anArbitersPenaltyComesBackWithTheGame() {
        // Given on a paused clock and the app then closed: pause() has nothing to do on a clock already
        // paused, and the game came back from the save before the penalty.
        assumeTrue(FlavorConfig.hasArbitre())
        val first = ActivityScenario.launch(MainActivity::class.java)
        val before = viewModelOf(first)
        rule.waitUntil(TIMEOUT_MS) { before.isReady.value }
        first.onActivity {
            before.resetAllSettings()
            before.reset()
        }
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(hasContentDescription(say(R.string.timer_start))).fetchSemanticsNodes().isNotEmpty() }
        tap(R.string.timer_start)
        rule.waitUntil(TIMEOUT_MS) { before.uiState.value.activePlayer == 1 }
        first.onActivity { before.startOrSwitch(1) }
        rule.waitUntil(TIMEOUT_MS) { before.uiState.value.activePlayer == 2 }
        tap(R.string.timer_pause)
        rule.waitUntil(TIMEOUT_MS) { before.uiState.value.isPaused }
        first.onActivity {
            before.toggleArbitreMode()
            before.adjustTime(1, -60_000)
            before.toggleArbitreMode()
        }
        val penalised = before.uiState.value.players[0].timeRemainingMs
        first.close()

        val second = ActivityScenario.launch(MainActivity::class.java)
        val after = viewModelOf(second)
        rule.waitUntil(TIMEOUT_MS) { after.isReady.value }
        rule.waitUntil(TIMEOUT_MS) { after.hasSavedClock.value }
        // The launch's question, closed: the game stays where it always was, behind the arbiter's Resume.
        val close = hasText(say(R.string.common_close)) and hasClickAction()
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(close).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(close).performClick()
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(hasText(say(R.string.timer_offer_saved_title))).fetchSemanticsNodes().isEmpty() }
        assertTrue("closing the question dropped the game", after.hasSavedClock.value)
        tap(R.string.timer_arbitre)
        val resume = hasText(say(R.string.timer_resume)) and hasClickAction()
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(resume).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(resume).performClick()
        rule.waitUntil(TIMEOUT_MS) { after.uiState.value.activePlayer == 2 }
        assertEquals("the penalty was lost", penalised, after.uiState.value.players[0].timeRemainingMs)
        second.close()
    }

    /**
     * The offer closed, the game waits with nothing of it on the screen, and Reset over the fresh
     * clock ends it: it asks first, as it does of a game in play. It deleted the game without a word.
     */
    @Test
    fun resetAsksBeforeItEndsTheGameThatWaits() {
        assumeTrue(FlavorConfig.hasArbitre())
        val first = ActivityScenario.launch(MainActivity::class.java)
        val before = viewModelOf(first)
        rule.waitUntil(TIMEOUT_MS) { before.isReady.value }
        first.onActivity {
            before.resetAllSettings()
            before.reset()
        }
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(hasContentDescription(say(R.string.timer_start))).fetchSemanticsNodes().isNotEmpty() }
        tap(R.string.timer_start)
        rule.waitUntil(TIMEOUT_MS) { before.uiState.value.activePlayer == 1 }
        tap(R.string.timer_pause)
        rule.waitUntil(TIMEOUT_MS) { before.hasSavedClock.value }
        first.close()

        val second = ActivityScenario.launch(MainActivity::class.java)
        val after = viewModelOf(second)
        rule.waitUntil(TIMEOUT_MS) { after.isReady.value && after.hasSavedClock.value }
        val close = hasText(say(R.string.common_close)) and hasClickAction()
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(close).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(close).performClick()
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(hasContentDescription(say(R.string.common_reset)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }

        tap(R.string.common_reset)
        val asked = hasText(say(R.string.preset_end_waiting_game_title))
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(asked).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("the game went before the answer", after.hasSavedClock.value)
        rule.onNode(hasText(say(R.string.common_cancel)) and hasClickAction()).performClick()
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(asked).fetchSemanticsNodes().isEmpty() }
        assertTrue("Cancel ended the game", after.hasSavedClock.value)

        tap(R.string.common_reset)
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(asked).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasText(say(R.string.common_reset)) and hasClickAction()).performClick()
        rule.waitUntil(TIMEOUT_MS) { !after.hasSavedClock.value }
        second.close()
    }

    @Test
    fun aNewGameLeavesTheInterruptedOneOnOfferAtFirst() {
        val first = ActivityScenario.launch(MainActivity::class.java)
        assumeTrue(FlavorConfig.hasArbitre())
        val before = viewModelOf(first)
        rule.waitUntil(TIMEOUT_MS) { before.isReady.value }
        first.onActivity {
            before.resetAllSettings()
            before.reset()
        }
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(hasContentDescription(say(R.string.timer_start))).fetchSemanticsNodes().isNotEmpty() }
        tap(R.string.timer_start)
        rule.waitUntil(TIMEOUT_MS) { before.uiState.value.activePlayer == 1 }
        tap(R.string.timer_pause)
        rule.waitUntil(TIMEOUT_MS) { before.hasSavedClock.value }
        first.close()

        val second = ActivityScenario.launch(MainActivity::class.java)
        val after = viewModelOf(second)
        rule.waitUntil(TIMEOUT_MS) { after.isReady.value && after.hasSavedClock.value }
        val saved = runBlocking { GameDatabase.getDatabase(app).gameLogDao().getSavedClock() }
        second.onActivity { after.startOrSwitch(1) }
        rule.waitUntil(TIMEOUT_MS) { after.uiState.value.activePlayer != null }
        Thread.sleep(1_500)

        val still = runBlocking { GameDatabase.getDatabase(app).gameLogDao().getSavedClock() }
        assertEquals(saved?.timestamp, still?.timestamp)
        second.close()
    }

    /**
     * Berserk is taken before the first press, so on a clock nobody has started: the save it wrote
     * replaced the interrupted game still on offer, as the first press of a new game once did.
     */
    @Test
    fun aBerserkBeforeTheFirstPressLeavesTheInterruptedGameOnOffer() {
        assumeTrue(FlavorConfig.hasArbitre() && FlavorConfig.hasFullSettingsTabs())
        val first = ActivityScenario.launch(MainActivity::class.java)
        val before = viewModelOf(first)
        rule.waitUntil(TIMEOUT_MS) { before.isReady.value }
        first.onActivity {
            before.resetAllSettings()
            before.updateSettings(before.settings.value.copy(
                allowBerserk = true,
                main = com.masterclock.app.logic.PlayerSettings(mode = com.masterclock.app.logic.TimerMode.SUDDEN_DEATH, initialTimeMs = 300_000),
            ))
            before.reset()
        }
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(hasContentDescription(say(R.string.timer_start))).fetchSemanticsNodes().isNotEmpty() }
        tap(R.string.timer_start)
        rule.waitUntil(TIMEOUT_MS) { before.uiState.value.activePlayer == 1 }
        tap(R.string.timer_pause)
        rule.waitUntil(TIMEOUT_MS) { before.hasSavedClock.value }
        first.close()

        val second = ActivityScenario.launch(MainActivity::class.java)
        val after = viewModelOf(second)
        rule.waitUntil(TIMEOUT_MS) { after.isReady.value && after.hasSavedClock.value }
        val saved = runBlocking { GameDatabase.getDatabase(app).gameLogDao().getSavedClock() }
        second.onActivity { after.berserk(1) }
        // Or the test would pass on a Berserk that was refused.
        assertTrue("the Berserk was not taken", after.uiState.value.players[0].hasBerserked)
        Thread.sleep(1_500)

        val still = runBlocking { GameDatabase.getDatabase(app).gameLogDao().getSavedClock() }
        assertEquals(saved?.timestamp, still?.timestamp)
        second.close()
    }

    /** A fresh clock and an empty Last Games, then Play and, if [move], one press; the app is then closed. */
    private fun playThenClose(move: Boolean) {
        val first = ActivityScenario.launch(MainActivity::class.java)
        val before = viewModelOf(first)
        rule.waitUntil(TIMEOUT_MS) { before.isReady.value && before.isHistoryLoaded.value }
        first.onActivity {
            before.resetAllSettings()
            before.reset()
            before.clearAllLogs()
        }
        rule.waitUntil(TIMEOUT_MS) { before.gameHistory.value.isEmpty() }
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(hasContentDescription(say(R.string.timer_start))).fetchSemanticsNodes().isNotEmpty() }
        tap(R.string.timer_start)
        rule.waitUntil(TIMEOUT_MS) { before.uiState.value.activePlayer == 1 }
        if (move) {
            first.onActivity { before.startOrSwitch(1) }
            rule.waitUntil(TIMEOUT_MS) { before.uiState.value.activePlayer == 2 }
        }
        Thread.sleep(1_500)
        first.close()
    }

    /**
     * Last Games is read at launch and when a game ends, so a game still being played is not in it;
     * closed unfinished, it is there the next time, from its first move on.
     */
    @Test
    fun aGameLeftUnfinishedIsInLastGamesAtTheNextLaunch() {
        assumeTrue(FlavorConfig.keepsGameHistory())
        playThenClose(move = true)

        val second = ActivityScenario.launch(MainActivity::class.java)
        val after = viewModelOf(second)
        rule.waitUntil(TIMEOUT_MS) { after.isReady.value && after.isHistoryLoaded.value }
        val games = after.gameHistory.value
        assertEquals("the game left unfinished is not in Last Games", 1, games.size)
        assertTrue(games[0].events.any { it.eventType == "MOVE" })
        second.close()
    }

    /** Play and nothing after it is no game: nothing happened in it, and Last Games does not list it. */
    @Test
    fun aClockStartedAndNeverPressedIsNotAGameInLastGames() {
        assumeTrue(FlavorConfig.keepsGameHistory())
        playThenClose(move = false)

        val second = ActivityScenario.launch(MainActivity::class.java)
        val after = viewModelOf(second)
        rule.waitUntil(TIMEOUT_MS) { after.isReady.value && after.isHistoryLoaded.value }
        assertEquals(emptyList<String>(), after.gameHistory.value.map { it.id })
        second.close()
    }

    private companion object {
        const val RESUME_TOLERANCE_MS = 1_000L
        const val TIMEOUT_MS = 10_000L
    }
}
