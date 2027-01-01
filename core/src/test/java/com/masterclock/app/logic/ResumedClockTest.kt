package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Covers what a saved game comes back to: [logCutBackToSave] and [resumedClock] asked alone, and
 * then games played at random on [ClockSim] and closed at every step, where the clock that comes
 * back has to be the one play would have shown.
 */
class ResumedClockTest {

    private val settings = ChessClockSettings(main = PlayerSettings(mode = TimerMode.FISCHER, initialTimeMs = 60_000, incrementMs = 2_000), flagBehavior = FlagBehavior.FREEZE)

    private fun clocks(p1: Long, p2: Long, active: Int? = 1, paused: Boolean = false) =
        ChessClockState(players = listOf(PlayerState(timeRemainingMs = p1), PlayerState(timeRemainingMs = p2)), activePlayer = active, isPaused = paused)

    private fun event(type: String, at: Long, player: Int? = null) = GameEvent(timestamp = at, eventType = type, playerIndex = player)

    @Test
    fun `the log comes back with what it held at the save, and what the clock ran on through`() {
        val log = GameLog(settings = settings, events = listOf(event("START", 100), event("MOVE", 200, 1), event("MOVE", 900, 2), event("FLAG", 1_400, 1)))
        val saved = clocks(5_000, 5_000).toProxy().copy(logEventCount = 2)

        assertEquals(listOf("START", "MOVE"), logCutBackToSave(log, saved, savedAt = 500, ranOnMs = 0).events.map { it.eventType })
        // The move played after the save goes: played again, it would be there twice. Not what
        // fell while the clock ran on, which the clock that comes back shows.
        assertEquals(listOf(100L, 200L, 900L), logCutBackToSave(log, saved, savedAt = 500, ranOnMs = 400).events.map { it.timestamp })
        assertSame("nothing to cut", log, logCutBackToSave(log, saved.copy(logEventCount = 4), savedAt = 500, ranOnMs = 0))
        assertSame(log, logCutBackToSave(log, saved, savedAt = 500, ranOnMs = 900))
    }

    @Test
    fun `a game saved paused comes back as it was saved`() {
        val state = clocks(42_000, 37_000, active = 2, paused = true)
        val back = resumedClock(state.toProxy().copy(moveElapsedMs = 6_500), savedAt = 500, ranOnMs = 0, settings, log = null)
        assertEquals(state, back.state)
        assertEquals(6_500L, back.moveElapsedMs)
        assertTrue(back.flagsToLog.isEmpty())
        assertNull(back.randomRoll)
        assertFalse(back.isOver)
    }

    @Test
    fun `a game saved running comes back paused, on from its save by what its mark says`() {
        val back = resumedClock(clocks(42_000, 37_000).toProxy().copy(moveElapsedMs = 6_500), savedAt = 500, ranOnMs = 3_200, settings, log = null)
        assertTrue(back.state.isPaused)
        assertEquals(1, back.state.activePlayer)
        assertEquals(38_800L, back.state.players[0].timeRemainingMs)
        assertEquals(37_000L, back.state.players[1].timeRemainingMs)
        // The move in progress has had both: Bronstein credited only what came after the resume.
        assertEquals(9_700L, back.moveElapsedMs)
    }

    @Test
    fun `a flag that fell while the clock ran on is the game's to record, once`() {
        val saved = clocks(1_500, 37_000).toProxy()
        val back = resumedClock(saved, savedAt = 500, ranOnMs = 4_000, settings, log = null)
        assertTrue(back.state.players[0].isOutOfTime)
        assertEquals(listOf(1), back.flagsToLog)
        assertTrue("under FREEZE the game is over, and its save goes", back.isOver)

        // The tick that saw it fall had the time to write it down: it is not written again.
        val logged = GameLog(settings = settings, events = listOf(event("START", 100), event("FLAG", 2_100, 1)))
        assertTrue(resumedClock(saved, 500, 4_000, settings, logged).flagsToLog.isEmpty())
        // One from before the save is another flag, of a game that went on.
        val older = GameLog(settings = settings, events = listOf(event("START", 100), event("FLAG", 400, 1)))
        assertEquals(listOf(1), resumedClock(saved, 500, 4_000, settings, older).flagsToLog)

        // Where play goes on after a flag, the game comes back in play.
        assertFalse(resumedClock(saved, 500, 4_000, settings.copy(flagBehavior = FlagBehavior.NEGATIVE), null).isOver)
    }

    @Test
    fun `a table's clock running out is one flag, and nobody's, as play writes it`() {
        val chrono = ChessClockSettings(main = PlayerSettings(mode = TimerMode.CHRONO_COUNTDOWN, initialTimeMs = 60_000), flagBehavior = FlagBehavior.FREEZE)
        val saved = initialClockState(chrono, ClockSim.RANDOM_ROLL).copy(activePlayer = 2, isPaused = false, globalTimeMs = 1_000)
        val back = resumedClock(saved.toProxy(), savedAt = 500, ranOnMs = 5_000, chrono, log = null)
        assertTrue(back.state.players.all { it.isOutOfTime })
        assertEquals(listOf<Int?>(null), back.flagsToLog)
        // Already in the log from the tick that saw it: not a second time.
        val logged = GameLog(settings = chrono, events = listOf(GameEvent(timestamp = 900, eventType = "FLAG", playerIndex = null, detail = "Time Up")))
        assertTrue(resumedClock(saved.toProxy(), savedAt = 500, ranOnMs = 5_000, chrono, logged).flagsToLog.isEmpty())
        // And the log reads as the same game played through: the event play's own rule writes.
        val before = saved.players[1]
        val inPlay = clockChangeEvent(before, before.copy(isOutOfTime = true), chrono, 2)!!
        assertEquals(inPlay.playerIndex, back.flagsToLog.single())
    }

    @Test
    fun `a random game comes back with the roll it was played on, and a move's time no save can stretch`() {
        val random = settings.copy(main = settings.main.copy(mode = TimerMode.RANDOM))
        val state = clocks(42_000, 37_000, paused = true).let { s -> s.copy(players = s.players.map { it.copy(initialTotalTimeMs = 420_000, secondaryTimeMs = 3_000) }) }
        assertEquals(420_000L to 3_000L, resumedClock(state.toProxy(), 500, 0, random, null).randomRoll)
        assertNull(resumedClock(state.toProxy(), 500, 0, settings, null).randomRoll)

        assertEquals(MAX_IMPORTED_DURATION_MS, resumedClock(state.toProxy().copy(moveElapsedMs = Long.MAX_VALUE / 2), 500, 0, settings, null).moveElapsedMs)
        assertEquals(0L, resumedClock(state.toProxy().copy(moveElapsedMs = -5), 500, 0, settings, null).moveElapsedMs)
    }

    /**
     * A clock as a save holds it, paused, to be compared with another. Less what HIDDEN is showing
     * of its time, which goes by the ticks and not by the clock: how long it shows starts from the
     * end of the tick that reached a mark, and a tick that passes two marks at once shows the first
     * and leaves the second to the next. The time itself is the same either way.
     */
    private fun asSaved(state: ChessClockState) =
        state.copy(isPaused = true).toProxy().let { p -> p.copy(players = p.players.map { it.copy(revealTimeUntilMs = 0, lastRevealPercentage = 0) }) }

    /**
     * The same clock, to the millisecond -- but for two that count in fractions of one. An hourglass
     * shared by three or four divides what leaves one clock among the others at each tick, and the
     * odd millisecond of the division falls differently by how the time was cut into ticks. And
     * Fast Move carries the fraction its acceleration leaves from tick to tick, which a save does
     * not hold: a clock that comes back starts from none.
     */
    private fun assertSameClock(where: String, played: ChessClockState, back: ChessClockState, settings: ChessClockSettings) {
        val mode = settings.playerSettings(1).mode
        val countsInFractions = mode == TimerMode.FAST_MOVE || (mode == TimerMode.HOURGLASS && settings.numberOfPlayers > 2)
        if (!countsInFractions) return assertEquals(where, asSaved(played), asSaved(back))
        fun lessTimes(state: ChessClockState) = asSaved(state).let { p -> p.copy(players = p.players.map { it.copy(timeRemainingMs = 0) }) }
        assertEquals(where, lessTimes(played), lessTimes(back))
        played.players.zip(back.players).forEach { (a, b) ->
            assertTrue("$where: ${a.timeRemainingMs} played, ${b.timeRemainingMs} back", kotlin.math.abs(a.timeRemainingMs - b.timeRemainingMs) <= ODD_MS)
        }
    }

    @Test
    fun `closed at any moment, a game comes back to the clock play would have shown`() {
        var asked = 0; var ranOn = 0; var flagsFound = 0; var over = 0
        for (seed in 0 until 400) {
            val r = Random(seed)
            val sim = ClockSim(randomSimSettings(r))
            val s = sim.settings
            repeat(150) { step ->
                val action = randomSimAction(r, sim)
                val where = "seed $seed, step $step, $action, ${s.playerSettings(1).mode}, ${s.flagBehavior}"

                // Closed now with the clock left running for as long as the next tick is: what
                // comes back is what that tick is about to show.
                val foretold = if (action is SimAction.Tick && sim.running && sim.saved != null) sim.cameBack(laterMs = action.ms) else null
                val logBefore = sim.log
                action.applyTo(sim)
                if (foretold != null) {
                    ranOn++
                    assertSameClock("$where: run on through the tick", sim.state, foretold.clock.state, s)
                    assertEquals("$where: over", clockIsOver(sim.state, s), foretold.clock.isOver)
                    val fell = (sim.log?.events ?: emptyList()).drop(logBefore?.events?.size ?: 0)
                        // Named alike: a countdown for the table is nobody's flag either way.
                        .filter { it.eventType == "FLAG" }.map { it.playerIndex }
                    assertEquals("$where: the flags play wrote and the ones the way back found", fell.filter { it == null || it == sim.state.activePlayer }, foretold.clock.flagsToLog)
                    flagsFound += foretold.clock.flagsToLog.size
                    if (foretold.clock.isOver) over++
                }

                // And closed after it, as it stands.
                val back = sim.cameBack() ?: return@repeat
                asked++
                val held = sim.saved!!.snapshot.state
                assertTrue("$where: came back running", back.clock.state.isPaused)
                assertSameClock("$where: the clock", sim.state, back.clock.state, s)
                if (held.isPaused) assertEquals("$where: saved paused, and not back as saved", held.toState(), back.clock.state)
                // Not where the clock passes the turn by itself: a turn handed over while it ran on
                // started a move the way back does not know of. Nothing reads that time in those
                // modes -- a press there plays no move, and the clock logs its own with their length.
                val passesTheTurn = s.playerSettings(1).mode.let { it == TimerMode.GONG || it == TimerMode.MOVE_TIMER_SHARED }
                if (!passesTheTurn) assertEquals("$where: how far into the move", sim.moveElapsedMs, back.clock.moveElapsedMs)
                assertTrue("$where: a flag found on the way back to a clock that play had followed", back.clock.flagsToLog.isEmpty())
                assertEquals("$where: the log", sim.log?.events, back.log?.events)
            }
        }
        assertTrue("games closed and come back to: $asked", asked > 10_000)
        assertTrue("clocks run on through a tick: $ranOn", ranOn > 3_000)
        assertTrue("flags found on the way back: $flagsFound", flagsFound > 50)
        assertTrue("games that ended while closed: $over", over > 50)
    }

    private companion object {
        /** A millisecond a tick at most, over the few dozen ticks a save can be old by. */
        const val ODD_MS = 50L
    }
}
