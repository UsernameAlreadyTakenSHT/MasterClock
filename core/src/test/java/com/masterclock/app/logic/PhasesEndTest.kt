package com.masterclock.app.logic

import org.junit.Test
import org.junit.Assert.*

/** Covers [nextPhaseState], where a PHASES game that runs out of phases finishes rather than flags. */
class PhasesEndTest {

    private val phases = listOf(GamePhase("Opening", 5_000), GamePhase("Final", 5_000))

    private fun stateAt(phaseIndex: Int) = ChessClockState(
        players = listOf(PlayerState(timeRemainingMs = 0, currentPhaseIndex = phaseIndex), PlayerState(timeRemainingMs = 0)),
        activePlayer = 1,
    )

    @Test
    fun `a long sleep goes through every phase and pause it lasted`() {
        // Two-minute phases with ten seconds between them, a minute into the first. One tick of
        // 400 s ended that phase, emptied the pause, and started the second phase whole.
        val settings = ChessClockSettings(
            main = PlayerSettings(mode = TimerMode.PHASES, phases = List(5) { GamePhase("P$it", 120_000) }),
            pauseBetweenPhasesMs = 10_000,
        )
        val running = initialClockState(settings, 0L to 0L).copy(activePlayer = 1, isPaused = false, globalTimeMs = 60_000)

        // 60 s of the first phase, then 10 + 120 three times over is 330 s: 70 s into the fourth.
        val back = advanceClock(running, 400_000, settings)
        assertEquals(3, back.players[0].currentPhaseIndex)
        assertFalse(back.players[0].isInInterPhasePause)
        assertEquals(50_000, back.globalTimeMs)

        // Inside a pause: 60 + 10 + 120 + 4.
        val paused = advanceClock(running, 194_000, settings)
        assertEquals(1, paused.players[0].currentPhaseIndex)
        assertTrue(paused.players[0].isInInterPhasePause)
        assertEquals(6_000, paused.players[0].pauseTimeRemainingMs)

        // Past the last phase the game is finished, as it would have been at the table.
        assertTrue(advanceClock(running, 3_600_000, settings).phasesFinished)

        // A pause that waits for a tap is where the sleep stops, however long it was.
        val untilTap = settings.copy(pauseUntilTap = true)
        val waiting = advanceClock(initialClockState(untilTap, 0L to 0L).copy(activePlayer = 1, isPaused = false, globalTimeMs = 60_000), 400_000, untilTap)
        assertTrue(waiting.players[0].isInInterPhasePause)
        assertEquals(0, waiting.players[0].currentPhaseIndex)
    }

    @Test
    fun `a phase renamed is the same game, a phase retimed is another`() {
        val before = ChessClockSettings(main = PlayerSettings(mode = TimerMode.PHASES, phases = phases))
        fun with(change: (GamePhase) -> GamePhase) = before.copy(main = before.main.copy(phases = listOf(change(phases[0]), phases[1])))

        assertFalse(settingsEndTheGame(before, with { it.copy(name = "Opening moves") }))
        assertFalse(settingsEndTheGame(before, with { it.copy(name = "") }))
        assertTrue(settingsEndTheGame(before, with { it.copy(timeMs = 6_000) }))
        assertTrue(settingsEndTheGame(before, with { it.copy(name = "Opening moves", autoAdvance = false) }))
        // One player's own settings, as the table's.
        val each = before.copy(differentSettingsPerPlayer = true, p2Custom = before.main)
        assertFalse(settingsEndTheGame(each, each.copy(p2Custom = each.p2Custom.copy(phases = phases.map { it.copy(name = "x") }))))
    }

    @Test
    fun `running out of phases finishes the game without a flag`() {
        val end = nextPhaseState(stateAt(1), 1, phases, loop = false)

        assertTrue(end.phasesFinished)
        // Still out of time, so everything that stops a finished game stops this one.
        assertTrue(end.players[0].isOutOfTime)
        assertEquals(ClockAnnouncement.Finished, clockAnnouncement(end))
    }

    @Test
    fun `moving to the next phase is not a finish`() {
        val next = nextPhaseState(stateAt(0), 1, phases, loop = false)

        assertFalse(next.phasesFinished)
        assertEquals(1, next.players[0].currentPhaseIndex)
        assertEquals(5_000, next.globalTimeMs)
    }

    @Test
    fun `a looping game goes back to the first phase and clears a finish`() {
        val looped = nextPhaseState(stateAt(1).copy(phasesFinished = true), 1, phases, loop = true)

        assertFalse(looped.phasesFinished)
        assertEquals(0, looped.players[0].currentPhaseIndex)
        assertFalse(looped.players[0].isOutOfTime)
    }

    @Test
    fun `no phases at all is an ended game, not a finished one`() {
        val end = nextPhaseState(stateAt(0), 1, emptyList(), loop = true)

        assertTrue(end.players[0].isOutOfTime)
        assertFalse(end.phasesFinished)
        assertEquals(ClockAnnouncement.OutOfTime(1), clockAnnouncement(end))
    }

    @Test
    fun `phases that all last nothing finish rather than loop for ever`() {
        val empty = listOf(GamePhase("A", 0), GamePhase("B", 0))
        val end = nextPhaseState(stateAt(1), 1, empty, loop = true)
        assertTrue(end.phasesFinished)
    }

    @Test
    fun `moving on ends the wait for a tap`() {
        val waiting = stateAt(0).let { it.copy(players = it.players.toMutableList().apply { this[0] = this[0].copy(isPhaseAwaitingTap = true) }) }
        assertFalse(nextPhaseState(waiting, 1, phases, loop = false).players[0].isPhaseAwaitingTap)
        // Saved with the clock, so a resumed game still waits instead of reading as flagged.
        assertTrue(waiting.toProxy().toState().players[0].isPhaseAwaitingTap)
    }

    @Test
    fun `what a tick ran past a phase's end comes off the next`() {
        val running = stateAt(0).copy(isPaused = false)
        val next = nextPhaseState(running, 1, phases, loop = false).carryPhaseOvershoot(60)
        assertEquals(4_940, next.globalTimeMs)
        val pause = running.let { it.copy(players = it.players.toMutableList().apply { this[0] = this[0].copy(isInInterPhasePause = true, pauseTimeRemainingMs = 3_000) }) }
        assertEquals(2_940, pause.carryPhaseOvershoot(60).players[0].pauseTimeRemainingMs)
        // A finished game has nothing to take it from.
        val end = nextPhaseState(stateAt(1), 1, phases, loop = false)
        assertSame(end, end.carryPhaseOvershoot(60))
    }

    @Test
    fun `the table's clock starts on the first phase`() {
        assertEquals(5_000, initialGlobalTimeMs(PlayerSettings(mode = TimerMode.PHASES, phases = phases)))
    }

    @Test
    fun `PHASES turns per-player settings off`() {
        val p1 = PlayerSettings(mode = TimerMode.PHASES, phases = phases)
        val s = ChessClockSettings(differentSettingsPerPlayer = true, p1Custom = p1, p2Custom = PlayerSettings(mode = TimerMode.PHASES)).wholeTableSettings()
        assertFalse(s.differentSettingsPerPlayer)
        assertEquals(p1, s.main)
    }

    @Test
    fun `a finished game survives being saved and restored`() {
        val end = nextPhaseState(stateAt(1), 1, phases, loop = false)

        assertTrue(end.toProxy().toState().phasesFinished)
    }

    @Test
    fun `with no phases at all the flag is the table's first`() {
        val state = ChessClockState(players = listOf(PlayerState(0)), activePlayer = 1)
        assertEquals(1, nextPhaseState(state, 1, emptyList(), loop = false).firstToFlag)
    }

    @Test
    fun `a PHASES game started is kept in the history`() {
        val log = GameLog(settings = ChessClockSettings(main = PlayerSettings(mode = TimerMode.PHASES)), events = listOf(GameEvent(eventType = "RESUME")))
        assertTrue(log.isWorthKeeping())
    }
}
