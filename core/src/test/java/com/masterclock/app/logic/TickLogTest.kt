package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Covers what a clock writes in the game's log by itself: [clockChangeEvent], [phaseEvent],
 * [coupledMoveEvents] and [tickEvents], each asked alone, and then over games played at random on
 * [ClockSim], where every flag that falls has to be found in the log.
 */
class TickLogTest {

    private fun settingsIn(mode: TimerMode) = ChessClockSettings(main = PlayerSettings(mode = mode, initialTimeMs = 60_000))

    private val running = PlayerState(timeRemainingMs = 5_000)
    private val flagged = PlayerState(timeRemainingMs = 0, isOutOfTime = true)

    @Test
    fun `a flag is logged once, as it falls`() {
        val settings = settingsIn(TimerMode.FISCHER)
        val flag = clockChangeEvent(running, flagged, settings, 2)!!
        assertEquals("FLAG", flag.eventType)
        assertEquals(2, flag.playerIndex)
        assertEquals("Time Up", flag.detail)
        // The overrun after it, under NEGATIVE and REVERSE, is not a second flag.
        assertNull(clockChangeEvent(flagged, flagged.copy(timeRemainingMs = 3_000, isNegative = true), settings, 2))
        assertNull("a second of play", clockChangeEvent(running, running.copy(timeRemainingMs = 4_000), settings, 2))
    }

    @Test
    fun `out of moves is a limit and not a flag, and the table's clock is nobody's flag`() {
        val limit = clockChangeEvent(running, flagged, settingsIn(TimerMode.MOVE_COUNTS_DOWN), 1)!!
        assertEquals("LIMIT", limit.eventType)
        assertEquals(1, limit.playerIndex)

        val table = clockChangeEvent(running, flagged, settingsIn(TimerMode.CHRONO_COUNTDOWN), 1)!!
        assertEquals("FLAG", table.eventType)
        assertNull(table.playerIndex)
    }

    @Test
    fun `a period run out is logged by the number it had, and a byoyomi period by what is left`() {
        val fide = clockChangeEvent(running.copy(currentPeriodIndex = 0), running.copy(currentPeriodIndex = 1), settingsIn(TimerMode.FIDE_PERIODS), 1)!!
        assertEquals("PERIOD", fide.eventType)
        assertEquals("Period 1 ran out", fide.detail)

        val byo = running.copy(isInByoyomi = true, byoyomiPeriodsRemaining = 3)
        val lost = clockChangeEvent(byo, byo.copy(byoyomiPeriodsRemaining = 2), settingsIn(TimerMode.BYOYOMI_JAPANESE), 1)!!
        assertEquals("PERIOD", lost.eventType)
        assertEquals("Byoyomi period lost, 2 left", lost.detail)
        // Going into byoyomi loses nothing.
        assertNull(clockChangeEvent(running.copy(byoyomiPeriodsRemaining = 3), byo, settingsIn(TimerMode.BYOYOMI_JAPANESE), 1))
        // And a flag in the same change is the flag alone.
        assertEquals("FLAG", clockChangeEvent(byo, byo.copy(byoyomiPeriodsRemaining = 0, isOutOfTime = true), settingsIn(TimerMode.BYOYOMI_JAPANESE), 1)!!.eventType)
    }

    @Test
    fun `every stage a phases game goes through is logged, and its end is not a flag`() {
        val settings = settingsIn(TimerMode.PHASES)
        val inPhase = PlayerState(timeRemainingMs = 0, currentPhaseIndex = 1)
        fun table(p: PlayerState, finished: Boolean = false) = ChessClockState(players = listOf(p, PlayerState(timeRemainingMs = 0)), activePlayer = 1, phasesFinished = finished)

        assertEquals("Phase 3", phaseEvent(inPhase, table(inPhase.copy(currentPhaseIndex = 2)), settings)!!.detail)
        assertEquals("Pause", phaseEvent(inPhase, table(inPhase.copy(isInInterPhasePause = true)), settings)!!.detail)
        assertNull("a pause going on", phaseEvent(inPhase.copy(isInInterPhasePause = true), table(inPhase.copy(isInInterPhasePause = true)), settings))
        assertEquals("Phase 2 over", phaseEvent(inPhase, table(inPhase.copy(isPhaseAwaitingTap = true)), settings)!!.detail)
        assertNull("still waiting for its tap", phaseEvent(inPhase.copy(isPhaseAwaitingTap = true), table(inPhase.copy(isPhaseAwaitingTap = true)), settings))

        val finished = phaseEvent(inPhase, table(inPhase.copy(isOutOfTime = true), finished = true), settings)!!
        assertEquals("PHASE", finished.eventType)
        assertEquals("Finished", finished.detail)
        val flag = phaseEvent(inPhase, table(inPhase.copy(isOutOfTime = true)), settings)!!
        assertEquals("FLAG", flag.eventType)
        assertEquals(1, flag.playerIndex)
        assertNull("over already", phaseEvent(inPhase.copy(isOutOfTime = true), table(inPhase.copy(isOutOfTime = true), finished = true), settings))
        assertTrue(listOf(finished, flag).all { it.playerIndex == 1 })
    }

    @Test
    fun `the moves a clock passes by itself are logged with the count they make and the time they took`() {
        val settings = ChessClockSettings(main = PlayerSettings(mode = TimerMode.MOVE_TIMER_SHARED, moveTimeMs = 30_000))
        val after = ChessClockState(players = listOf(PlayerState(timeRemainingMs = 0, moveCount = 4), PlayerState(timeRemainingMs = 0, moveCount = 3)), activePlayer = 2)

        val handed = coupledMoveEvents(CoupledTick(after, handedOverBy = 1), settings).single()
        assertEquals("MOVE", handed.eventType)
        assertEquals(1, handed.playerIndex)
        assertEquals(4, handed.moveCount)
        assertEquals(30_000L, handed.timeSpentMs)
        assertNull("the clock is the table's", handed.timeRemainingMs)

        val gong = coupledMoveEvents(CoupledTick(after, gongMoves = listOf(1 to 7_000L, 2 to 9_000L)), settings)
        assertEquals(listOf(1 to 7_000L, 2 to 9_000L), gong.map { it.playerIndex to it.timeSpentMs })
        assertEquals(listOf(4, 3), gong.map { it.moveCount })
        assertTrue(coupledMoveEvents(CoupledTick(after), settings).isEmpty())
    }

    @Test
    fun `one tick writes the clock's change, then the phase, then the moves passed`() {
        val settings = ChessClockSettings(main = PlayerSettings(mode = TimerMode.MOVE_TIMER_SHARED, moveTimeMs = 30_000))
        // Not a tick any one clock makes: each of the three is there, to be found in its place.
        val after = ChessClockState(players = listOf(running.copy(moveCount = 1), running), activePlayer = 2)
        val tick = ClockTick(
            state = after,
            cue = TickCue(running, flagged, playerIndex = 2),
            coupled = CoupledTick(after, handedOverBy = 1),
            phaseChangedFrom = PlayerState(timeRemainingMs = 0, isInInterPhasePause = true),
        )
        assertEquals(listOf("FLAG", "PHASE", "MOVE"), tickEvents(tick, settings).map { it.eventType })
        assertTrue(tickEvents(ClockTick(state = after), settings).isEmpty())
    }

    @Test
    fun `whatever is played, every flag that falls is in the log, and nothing is there that did not happen`() {
        var flags = 0; var periods = 0; var passed = 0
        for (seed in 0 until 400) {
            val r = Random(seed)
            val sim = ClockSim(randomSimSettings(r))
            val settings = sim.settings
            repeat(150) { step ->
                val action = randomSimAction(r, sim)
                val before = sim.state
                val logBefore = sim.log
                action.applyTo(sim)
                val after = sim.state
                val where = "seed $seed, step $step, $action, ${settings.playerSettings(1).mode}"
                val added = (sim.log?.events ?: emptyList()).drop(logBefore?.events?.size ?: 0)
                if (sim.log == null) return@repeat

                val ends = added.filter { it.eventType == "FLAG" || it.eventType == "LIMIT" || (it.eventType == "PHASE" && it.detail == "Finished") }
                val fell = before.players.indices.filter { !before.players[it].isOutOfTime && after.players[it].isOutOfTime }
                // A log opened by this very action has its flags too: only what is older is not asked.
                if (logBefore != null || action is SimAction.Tick) {
                    if (fell.isNotEmpty() && action !is SimAction.ArbiterMoves) assertTrue("$where: $fell out of time and nothing written, ${added.map { it.eventType }}", ends.isNotEmpty())
                }
                if (ends.isNotEmpty()) {
                    flags += ends.size
                    assertTrue("$where: ${ends.map { it.eventType to it.playerIndex }} written and nobody newly out of time", fell.isNotEmpty())
                    for (end in ends) end.playerIndex?.let { assertTrue("$where: written for P$it, and it is ${fell.map { i -> i + 1 }} who fell", it - 1 in fell) }
                }
                for (period in added.filter { it.eventType == "PERIOD" }) {
                    periods++
                    val i = period.playerIndex!! - 1
                    val was = before.players[i]; val now = after.players[i]
                    assertTrue("$where: a period written for P${i + 1} who lost none", now.currentPeriodIndex > was.currentPeriodIndex || now.byoyomiPeriodsRemaining < was.byoyomiPeriodsRemaining || now.isInByoyomi != was.isInByoyomi)
                }
                if (action is SimAction.Tick) for (move in added.filter { it.eventType == "MOVE" }) {
                    passed++
                    val mode = settings.playerSettings(move.playerIndex!!).mode
                    assertTrue("$where: a move written by a tick in $mode", mode == TimerMode.GONG || mode == TimerMode.MOVE_TIMER_SHARED)
                    assertNull("$where", move.timeRemainingMs)
                }
            }
        }
        assertTrue("flags fell: $flags", flags > 300)
        // Few of the games drawn have periods at all; each kind is asked alone above.
        assertTrue("periods ran out: $periods", periods > 5)
        assertTrue("moves were passed by the clock: $passed", passed > 50)
    }
}
