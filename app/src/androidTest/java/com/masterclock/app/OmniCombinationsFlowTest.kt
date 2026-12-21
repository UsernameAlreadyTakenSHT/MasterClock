package com.masterclock.app

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.FlavorConfig
import com.masterclock.app.logic.OmniGameSettings
import com.masterclock.app.logic.OmniPhaseSettings
import com.masterclock.app.logic.OmniRoundSettings
import com.masterclock.app.logic.OmniSettings
import com.masterclock.app.logic.OmniTimerViewModel
import com.masterclock.app.logic.PlayerOrderType
import com.masterclock.app.logic.RoundTurnLogic
import com.masterclock.app.logic.TransitionType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/**
 * The Omni combinations a table is most likely to set up and no test played: the Snake order, a
 * random order drawn each round, phases, a pause between turns -- on its own or waiting for a hand --
 * a session taken up again in the middle of a round, and what TalkBack hears through all of it. Six
 * screen tests covered Omni, all on the default plain order; both reviews of Omni asked for these.
 *
 * What is checked is what the table sees: the "PLAYER n" on screen, the overlay's words, the live
 * region. The ViewModel is read beside it only to say why something failed.
 */
class OmniCombinationsFlowTest {

    /**
     * A limit to each test, outside everything else. A session left running redraws its clock every
     * 10 ms through its last ten seconds, and a wait for an idle screen then waits for one that does
     * not come: on a saturated emulator on 2026-12-21 one test that had failed twice held the whole
     * series for more than ten minutes, until the app was stopped by hand. The longest test here
     * runs for two minutes; past four it has failed, and says so.
     */
    @get:Rule(order = 0)
    val limit: Timeout = Timeout.seconds(TEST_LIMIT_S)

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]
    private val omni get() = ViewModelProvider(rule.activity)[OmniTimerViewModel::class.java]
    private val state get() = omni.omniState.value

    private fun say(id: Int) = rule.activity.getString(id)
    private fun say(id: Int, n: Int) = rule.activity.getString(id, n)

    private fun exists(matcher: SemanticsMatcher, merged: Boolean = true) =
        rule.onAllNodes(matcher, useUnmergedTree = !merged).fetchSemanticsNodes().isNotEmpty()

    private fun await(matcher: SemanticsMatcher, merged: Boolean = true) =
        rule.waitUntil(TIMEOUT_MS) { exists(matcher, merged) }

    private fun control(id: Int) = rule.onNode(hasContentDescription(say(id)) and hasClickAction())

    /** The live region, which is what TalkBack speaks without being asked. */
    private fun announced(text: String) = hasContentDescription(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    /** The player the screen shows on turn, from its "PLAYER n". */
    private fun shownPlayer(players: Int): Int {
        fun shown() = (1..players).filter { exists(hasText(say(R.string.common_player_n, it), ignoreCase = true)) }
        // A pause between turns or rounds shows nobody on turn, and on a slow emulator a read could
        // land in it: Snake and the shared reserve failed so at 411dp on 2026-12-12, the app being
        // right. Wait for one player on the screen, then say who.
        runCatching { rule.waitUntil(TIMEOUT_MS) { shown().size == 1 } }
        val now = shown()
        assertEquals("the screen shows one player on turn", 1, now.size)
        return now.single()
    }

    private fun next() {
        control(R.string.omni_next).performClick()
        rule.waitForIdle()
    }

    @Before
    fun startFromTheDefaults() {
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        assumeTrue(FlavorConfig.hasOmni())
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            viewModel.reset()
        }
        await(hasContentDescription(say(R.string.timer_settings)))
        rule.runOnUiThread { omni.resetOmni() }
    }

    @After
    fun backToOmniDefaults() {
        rule.runOnUiThread {
            omni.resetOmni()
            omni.updateOmniSettings(OmniSettings())
        }
    }

    private fun setUp(settings: OmniSettings) = rule.runOnUiThread { omni.updateOmniSettings(settings.copy(launchCountdownMs = 0)) }

    /** From the clock through the wizard to a running session, as OmniFlowTest does. */
    private fun launchASession() {
        control(R.string.timer_settings).performClick()
        await(hasTestTag("more_modes"))
        rule.onNode(hasTestTag("more_modes")).performScrollTo().performClick()
        await(hasText("Omni-Timer", substring = true))
        rule.onNode(hasText("Omni-Timer", substring = true) and hasClickAction()).performScrollTo().performClick()
        val next = hasText(say(R.string.omni_cfg_next_step)) and hasClickAction()
        val launch = hasText(say(R.string.omni_cfg_launch_game)) and hasClickAction()
        await(next)
        repeat(MAX_WIZARD_STEPS) {
            if (exists(next)) rule.onNode(next).performClick()
            rule.waitForIdle()
        }
        await(launch)
        rule.onNode(launch).performClick()
        await(hasText(say(R.string.omni_running)))
    }

    private fun fixedRounds(n: Int) = OmniGameSettings(rounds = List(n) { OmniRoundSettings(turnLogic = RoundTurnLogic.FIXED) })

    // --- Orders ---

    @Test
    fun snakeTurnsBackOnScreenAtEachRound() {
        setUp(OmniSettings(numberOfPlayers = 3, playerOrderType = PlayerOrderType.SNAKE, games = listOf(fixedRounds(3))))
        launchASession()

        val seen = mutableListOf(shownPlayer(3))
        repeat(5) { next(); seen += shownPlayer(3) }

        assertEquals("from ${state}", listOf(1, 2, 3, 3, 2, 1), seen)
    }

    @Test
    fun aRandomOrderDrawnEachRoundGivesEveryoneOneTurnAndNoRepeatAcrossTheRound() {
        setUp(OmniSettings(numberOfPlayers = 4, playerOrderType = PlayerOrderType.RANDOM, randomEachTurn = false, randomAvoidBackToBack = true, games = listOf(fixedRounds(3))))
        launchASession()

        val seen = mutableListOf(shownPlayer(4))
        repeat(11) {
            next()
            val shown = shownPlayer(4)
            assertEquals("the screen and the clock name the same player", state.currentPlayerIndex + 1, shown)
            seen += shown
        }

        // Three rounds of four: each a draw of everyone, once.
        seen.chunked(4).forEach { round -> assertEquals("a round of $seen", setOf(1, 2, 3, 4), round.toSet()) }
        // Nobody plays the last turn of one round and the first of the next.
        assertNotEquals(seen[3], seen[4])
        assertNotEquals(seen[7], seen[8])
    }

    // --- Phases ---

    @Test
    fun aTurnGoesThroughItsPhasesThenPassesToTheNextPlayer() {
        val phases = listOf(OmniPhaseSettings(name = "Draw", durationMs = 30_000), OmniPhaseSettings(name = "Play", durationMs = 30_000))
        setUp(OmniSettings(numberOfPlayers = 2, usePhaseClock = true, games = listOf(OmniGameSettings(rounds = listOf(OmniRoundSettings(turnLogic = RoundTurnLogic.FIXED, fixedTurnPhases = phases))))))
        launchASession()

        await(hasText("Draw:"))
        assertEquals(1, shownPlayer(2))

        next()
        // The next phase, the same player.
        await(hasText("Play:"))
        assertEquals(1, shownPlayer(2))

        next()
        // The next player, from the first phase.
        await(hasText("Draw:"))
        assertEquals(2, shownPlayer(2))
    }

    // --- Pauses between turns ---

    @Test
    fun aPauseBetweenTurnsShowsWhoIsNextHoldsTheirClockAndEndsOnItsOwn() {
        setUp(OmniSettings(numberOfPlayers = 3, interTurnPauseMs = 3_000, transitionType = TransitionType.AUTOMATIC))
        launchASession()

        next()
        await(hasText(say(R.string.omni_turn_finished)))
        assertTrue(exists(hasText(say(R.string.omni_next_player, 2))))
        // Nothing to press through it, and the next player's clock not yet running.
        assertFalse(exists(hasContentDescription(say(R.string.omni_next)) and hasClickAction()))
        val held = state.currentTurnTimeMs
        Thread.sleep(1_000)
        assertEquals(held, state.currentTurnTimeMs)

        // It ends by itself, on player 2.
        rule.waitUntil(TIMEOUT_MS) { !exists(hasText(say(R.string.omni_turn_finished))) }
        assertEquals(2, shownPlayer(3))
    }

    @Test
    fun aPauseThatWaitsForAHandStaysUntilReady() {
        setUp(OmniSettings(numberOfPlayers = 2, interTurnPauseMs = 1_000, transitionType = TransitionType.MANUAL_READY))
        launchASession()

        next()
        await(hasText(say(R.string.omni_i_am_ready)) and hasClickAction())
        // Long past its second, it is still there.
        Thread.sleep(2_500)
        assertTrue(exists(hasText(say(R.string.omni_turn_finished))))

        rule.onNode(hasText(say(R.string.omni_i_am_ready)) and hasClickAction()).performClick()
        rule.waitUntil(TIMEOUT_MS) { !exists(hasText(say(R.string.omni_turn_finished))) }
        assertEquals(2, shownPlayer(2))
    }

    // --- Taken up again ---

    @Test
    fun aSessionClosedInTheMiddleOfARoundComesBackOnTheSameTurn() {
        setUp(OmniSettings(numberOfPlayers = 3, playerOrderType = PlayerOrderType.SNAKE, games = listOf(fixedRounds(2))))
        launchASession()
        // Into the second round, which Snake plays backwards: player 3, then player 2.
        repeat(4) { next() }
        assertEquals(2, shownPlayer(3))
        control(R.string.omni_pause).performClick()
        await(hasText(say(R.string.omni_paused)))
        val left = state

        // What a new process does after Android closed the app: a new ViewModel, reading the store.
        lateinit var fresh: OmniTimerViewModel
        rule.runOnUiThread { fresh = OmniTimerViewModel(rule.activity.application as Application) }
        rule.waitUntil(TIMEOUT_MS) { fresh.omniState.value.hasStarted }
        val back = fresh.omniState.value
        assertFalse(back.isRunning)
        assertEquals(left.currentRoundIndex, back.currentRoundIndex)
        assertEquals(left.turnCounterInRound, back.turnCounterInRound)
        assertEquals(left.currentPlayerIndex, back.currentPlayerIndex)
        assertEquals(left.tablePass, back.tablePass)

        // Taken up, the round goes on in its own order: player 1 last.
        rule.runOnUiThread { fresh.startOmni(); fresh.advanceOmni() }
        assertEquals(0, fresh.omniState.value.currentPlayerIndex)
        rule.runOnUiThread { fresh.pauseOmni() }
    }

    // --- The shared reserve ---

    @Test
    fun aTurnWhoseOwnTimeIsOutGoesOnOnTheSharedReserve() {
        // Forty-second turns, the reserve shared. Player 1 passes at once and saves nearly all of theirs.
        // Long enough that player 2's turn is read well before its last ten seconds, where the clock redraws
        // every 10ms and the screen is never idle for the test to read it: with twenty, a slow launch at
        // 360dp let the test wait out player 2's whole turn and read 0 (2026-12-12).
        setUp(OmniSettings(numberOfPlayers = 2, timeBankMode = com.masterclock.app.logic.TimeBankMode.GLOBAL_RESERVE,
            timeBankScope = com.masterclock.app.logic.TimeBankScope.GAME_TO_GAME, turnForcesCutoff = true,
            games = listOf(OmniGameSettings(rounds = List(3) { OmniRoundSettings(turnLogic = RoundTurnLogic.FIXED, turnDurationMs = 40_000) }))))
        launchASession()
        next()
        // Player 2 starts with their own forty seconds: the reserve is not handed over. Read once their
        // turn has begun, past any pause before it, where the turn's time is not loaded yet.
        rule.waitUntil(TIMEOUT_MS) { !state.isInTransition }
        assertEquals(2, shownPlayer(2))
        // The whole state on failure: at 360dp on 2026-12-12 player 2's turn read 0 past any pause, once.
        assertTrue("player 2 started with ${state.currentTurnTimeMs}, in $state", state.currentTurnTimeMs in 30_000..40_000)

        // Past those forty seconds, still player 2's turn, on the reserve, the clock still running.
        Thread.sleep(42_000)
        // No wait for an idle screen here, nor below: the reserve may be in its last ten seconds by
        // now, where the screen is never idle. shownPlayer waits for what it reads.
        assertEquals(2, shownPlayer(2))
        assertEquals(0, state.currentTurnTimeMs)
        val pool = com.masterclock.app.logic.omniSharedPoolMs(state, omni.omniSettings.value)
        assertTrue("the reserve read $pool", pool in 1_000..40_000)
        assertFalse("the clock stood at 00:00", exists(hasText("00:00")))

        // With the reserve gone too, the turn's cutoff passes it on. Player 2's is the round's last turn,
        // so the round's pause comes first, where the screen shows no player on turn: wait for the
        // clock to reach player 1 past it, then read the screen. shownPlayer inside the wait threw at
        // that pause instead of waiting, which a run caught at 411dp on 2026-12-12.
        rule.waitUntil(60_000) { !state.isInTransition && state.currentPlayerIndex == 0 }
        assertEquals(1, shownPlayer(2))
    }

    // --- The wizard with the turn clock off ---

    @Test
    fun withTheTurnClockOffTheWizardStillOffersLoopAndLaunchesWithPhases() {
        // Phases longer than the turn's hidden duration: Launch was refused for a length nobody could
        // see or change, and the round could not be set to loop.
        val phases = listOf(OmniPhaseSettings(name = "Draw", durationMs = 45_000), OmniPhaseSettings(name = "Play", durationMs = 45_000))
        setUp(OmniSettings(numberOfPlayers = 2, useTurnClock = false, usePhaseClock = true,
            games = listOf(OmniGameSettings(rounds = listOf(OmniRoundSettings(turnLogic = RoundTurnLogic.FIXED, turnDurationMs = 60_000, fixedTurnPhases = phases))))))

        control(R.string.timer_settings).performClick()
        await(hasTestTag("more_modes"))
        rule.onNode(hasTestTag("more_modes")).performScrollTo().performClick()
        await(hasText("Omni-Timer", substring = true))
        rule.onNode(hasText("Omni-Timer", substring = true) and hasClickAction()).performScrollTo().performClick()
        val next = hasText(say(R.string.omni_cfg_next_step)) and hasClickAction()
        val launch = hasText(say(R.string.omni_cfg_launch_game)) and hasClickAction()
        await(next)
        var sawLoop = false
        repeat(MAX_WIZARD_STEPS) {
            if (exists(hasText(say(R.string.omni_cfg_loop_turns)))) sawLoop = true
            if (exists(next)) rule.onNode(next).performClick()
            rule.waitForIdle()
        }
        assertTrue("the turns step offered no Loop with the turn clock off", sawLoop)
        await(launch)
        rule.onNode(launch).performClick()
        await(hasText(say(R.string.omni_running)))
    }

    // --- Next before Play ---

    @Test
    fun nextBeforeASessionHasStartedMovesNothing() {
        setUp(OmniSettings(numberOfPlayers = 3))
        rule.runOnUiThread { repeat(3) { omni.advanceOmni() } }
        // Three taps showed player 2, and Play then started from player 1 all the same.
        assertEquals(0, state.currentPlayerIndex)
        assertEquals(0, state.turnCounterInRound)
    }

    // --- TalkBack ---

    @Test
    fun talkBackHearsTheTurnThePauseAndThePlayerAfterIt() {
        setUp(OmniSettings(numberOfPlayers = 3, interTurnPauseMs = 2_000, transitionType = TransitionType.AUTOMATIC))
        launchASession()
        await(announced(say(R.string.common_player_n, 1)), merged = false)

        next()
        await(announced(say(R.string.omni_turn_finished) + ". " + say(R.string.omni_next_player, 2)), merged = false)
        await(announced(say(R.string.common_player_n, 2)), merged = false)

        control(R.string.omni_pause).performClick()
        await(announced(say(R.string.a11y_announce_paused)), merged = false)
    }

    @Test
    fun talkBackHearsThePhaseWithThePlayer() {
        val phases = listOf(OmniPhaseSettings(name = "Draw", durationMs = 30_000), OmniPhaseSettings(name = "Play", durationMs = 30_000))
        setUp(OmniSettings(numberOfPlayers = 2, usePhaseClock = true, games = listOf(OmniGameSettings(rounds = listOf(OmniRoundSettings(turnLogic = RoundTurnLogic.FIXED, fixedTurnPhases = phases))))))
        launchASession()
        await(announced(say(R.string.common_player_n, 1) + ", Draw"), merged = false)
        next()
        await(announced(say(R.string.common_player_n, 1) + ", Play"), merged = false)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val TEST_LIMIT_S = 240L
        const val MAX_WIZARD_STEPS = 12
    }
}
