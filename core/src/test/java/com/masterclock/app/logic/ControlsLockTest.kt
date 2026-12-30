package com.masterclock.app.logic

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lock holds while a clock runs, and at no other time. */
class ControlsLockTest {

    private val locking = ChessClockSettings(lockDuringGame = true)

    private fun running(settings: ChessClockSettings = locking) =
        initialClockState(settings, ClockSim.RANDOM_ROLL).copy(activePlayer = 1, isPaused = false)

    @After
    fun restoreFlavor() {
        FlavorConfig.currentFlavor = AppFlavor.COMPLETE
    }

    @Test
    fun `a running game is locked and nothing is without the switch`() {
        assertTrue(controlsLocked(running(), locking))
        assertFalse(controlsLocked(running(), ChessClockSettings()))
    }

    @Test
    fun `a game not started or paused is open`() {
        assertFalse(controlsLocked(initialClockState(locking, ClockSim.RANDOM_ROLL), locking))
        assertFalse(controlsLocked(running().copy(isPaused = true), locking))
    }

    @Test
    fun `the arbiter's panel is not locked out of its own bar`() {
        assertFalse(controlsLocked(running().copy(isArbitreMode = true), locking))
    }

    @Test
    fun `a game a flag has ended is open and one that plays on past a flag is not`() {
        fun flagged(behavior: FlagBehavior): Pair<ChessClockState, ChessClockSettings> {
            val s = locking.copy(flagBehavior = behavior)
            val state = running(s)
            return state.copy(players = state.players.mapIndexed { i, p -> if (i == 0) p.copy(isOutOfTime = true) else p }) to s
        }
        flagged(FlagBehavior.FREEZE).let { (state, s) -> assertFalse(controlsLocked(state, s)) }
        // With two players FLAG goes on after the first flag, as NEGATIVE does: still a game.
        flagged(FlagBehavior.FLAG).let { (state, s) -> assertTrue(controlsLocked(state, s)) }
        flagged(FlagBehavior.NEGATIVE).let { (state, s) -> assertTrue(controlsLocked(state, s)) }
        assertFalse(controlsLocked(running().copy(phasesFinished = true), locking))
    }

    @Test
    fun `only the builds with a Behaviour tab lock`() {
        listOf(AppFlavor.COMPLETE, AppFlavor.STANDARD).forEach {
            FlavorConfig.currentFlavor = it
            assertTrue("$it should lock", controlsLocked(running(), locking))
        }
        listOf(AppFlavor.LITE, AppFlavor.MINI, AppFlavor.E_INK).forEach {
            FlavorConfig.currentFlavor = it
            assertFalse("$it has no switch for it", controlsLocked(running(), locking))
        }
    }
}
