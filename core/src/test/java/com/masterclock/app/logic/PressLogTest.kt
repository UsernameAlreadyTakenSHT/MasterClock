package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Covers what a press writes in the game's log: [pressStartsNoGame], [openedGameLog], [withEvent],
 * [initialPressEvent], [moveEvent] and [penaltyHeardFrom], each asked alone, and then together over
 * games played at random on [ClockSim], which writes its log where the ViewModel writes its own.
 */
class PressLogTest {

    private fun settingsIn(mode: TimerMode, flag: FlagBehavior = FlagBehavior.FLAG, oneForAll: Boolean = false) =
        ChessClockSettings(main = PlayerSettings(mode = mode, initialTimeMs = 60_000), flagBehavior = flag, isOneForAll = oneForAll)

    @Test
    fun `only the two clocks that Play alone starts have a press that starts no game`() {
        for (mode in TimerMode.entries) {
            val table = mode.name.startsWith("CHRONO")
            assertEquals("$mode, each their own", mode == TimerMode.MOVE_TIMER_SHARED, pressStartsNoGame(mode, isOneForAll = false))
            assertEquals("$mode, one for all", mode == TimerMode.MOVE_TIMER_SHARED || table, pressStartsNoGame(mode, isOneForAll = true))
        }
    }

    @Test
    fun `a log opens with its START, the time control without the notebook, and the Berserks after`() {
        val settings = settingsIn(TimerMode.FISCHER).copy(notebookNotes = listOf(NotebookNote(title = "kept out")))
        val start = listOf(PlayerStateProxy(timeRemainingMs = 60_000), PlayerStateProxy(timeRemainingMs = 60_000))
        val players = listOf(PlayerState(timeRemainingMs = 60_000), PlayerState(timeRemainingMs = 30_000, hasBerserked = true))

        val log = openedGameLog(settings, start, startedBy = 2, players = players)

        assertEquals(listOf("START", "BERSERK"), log.events.map { it.eventType })
        assertEquals("Game started by P2", log.events[0].detail)
        assertEquals(2, log.events[1].playerIndex)
        assertEquals(start, log.initialPlayerStates)
        assertTrue("the notebook stays out of the history", log.settings.notebookNotes.isEmpty())
        assertEquals(settings.main, log.settings.main)
        assertFalse("nothing has happened in it yet", log.isWorthKeeping())
    }

    @Test
    fun `an event is cut to what an import would keep of it, and past the ceiling is not written`() {
        val log = GameLog(settings = settingsIn(TimerMode.FISCHER))
        val long = log.withEvent(GameEvent(eventType = "MOVE", moveNotation = "x".repeat(500), detail = "y".repeat(5_000)))
        assertEquals(MAX_MOVE_NOTATION_CHARS, long.events.single().moveNotation!!.length)
        assertEquals(MAX_IMPORTED_EVENT_DETAIL_CHARS, long.events.single().detail!!.length)

        val move = GameEvent(eventType = "MOVE")
        val room = MAX_IMPORTED_EVENTS_PER_LOG - ENDING_EVENTS_HEADROOM
        val full = log.copy(events = List(room) { move })
        assertSame("a move past the ceiling", full, full.withEvent(move))
        // What ends a game is still written: that is what the headroom is kept for.
        assertEquals(room + 1, full.withEvent(GameEvent(eventType = "FLAG")).events.size)
        val brim = log.copy(events = List(MAX_IMPORTED_EVENTS_PER_LOG) { move })
        assertSame("and nothing at all past the cap itself", brim, brim.withEvent(GameEvent(eventType = "FLAG")))
    }

    @Test
    fun `the first press is logged for the one who pressed, and names the clock it started`() {
        val event = initialPressEvent(pressedBy = 1, started = 2)
        assertEquals("INITIAL_PRESS", event.eventType)
        assertEquals(1, event.playerIndex)
        assertEquals("P2 clock started", event.detail)
    }

    @Test
    fun `a move is logged with the count it makes and the time its clock shows`() {
        val settings = settingsIn(TimerMode.FISCHER)
        val state = ChessClockState(
            players = listOf(PlayerState(timeRemainingMs = 41_000, moveCount = 6), PlayerState(timeRemainingMs = 50_000, moveCount = 6)),
            activePlayer = 1,
        )
        val event = moveEvent(state, playerIndex = 1, settings = settings, notation = "e2e4", timeSpentMs = 1_900)!!
        assertEquals("MOVE", event.eventType)
        assertEquals(1, event.playerIndex)
        assertEquals(7, event.moveCount)
        assertEquals(41_000L, event.timeRemainingMs)
        assertEquals("e2e4", event.moveNotation)
        assertEquals(1_900L, event.timeSpentMs)

        assertNull("a player the table does not have", moveEvent(state, playerIndex = 3, settings = settings, notation = null, timeSpentMs = 0))
        assertNull(moveEvent(state, playerIndex = 0, settings = settings, notation = null, timeSpentMs = 0))
    }

    @Test
    fun `moves counted down are logged one fewer, never under none, and with no time`() {
        val settings = settingsIn(TimerMode.MOVE_COUNTS_DOWN)
        fun at(moves: Int) = ChessClockState(players = listOf(PlayerState(timeRemainingMs = 0, moveCount = moves), PlayerState(timeRemainingMs = 0)), activePlayer = 1)
        assertEquals(4, moveEvent(at(5), 1, settings, null, 0)!!.moveCount)
        assertEquals(0, moveEvent(at(0), 1, settings, null, 0)!!.moveCount)
        assertNull(moveEvent(at(5), 1, settings, null, 0)!!.timeRemainingMs)
        assertNull(moveEvent(at(5), 1, settingsIn(TimerMode.MOVE_COUNTS_UP), null, 0)!!.timeRemainingMs)
    }

    @Test
    fun `a move made over time is logged with no time left, not with the overrun`() {
        val settings = settingsIn(TimerMode.SUDDEN_DEATH, flag = FlagBehavior.NEGATIVE)
        val over = ChessClockState(
            players = listOf(PlayerState(timeRemainingMs = 120_000, isOutOfTime = true, isNegative = true), PlayerState(timeRemainingMs = 50_000)),
            activePlayer = 1,
        )
        assertEquals(0L, moveEvent(over, 1, settings, null, 0)!!.timeRemainingMs)
    }

    @Test
    fun `a penalty is heard only where it took what the time running out would have`() {
        val before = PlayerState(timeRemainingMs = 60_000)
        assertNull("time taken and nothing else", penaltyHeardFrom(before, before.copy(timeRemainingMs = 30_000)))
        assertSame("a flag", before, penaltyHeardFrom(before, before.copy(timeRemainingMs = 0, isOutOfTime = true)))
        assertSame("a FIDE period gone", before, penaltyHeardFrom(before, before.copy(currentPeriodIndex = 1)))

        val inByoyomi = PlayerState(timeRemainingMs = 10_000, isInByoyomi = true, byoyomiPeriodsRemaining = 5)
        assertSame("a byoyomi period lost", inByoyomi, penaltyHeardFrom(inByoyomi, inByoyomi.copy(byoyomiPeriodsRemaining = 2)))
        assertNull("byoyomi entered with every period still there", penaltyHeardFrom(before.copy(byoyomiPeriodsRemaining = 5), before.copy(isInByoyomi = true, byoyomiPeriodsRemaining = 5)))

        // The main time and periods with it, at once: read from byoyomi's start.
        val main = PlayerState(timeRemainingMs = 60_000, byoyomiPeriodsRemaining = 5)
        val from = penaltyHeardFrom(main, main.copy(timeRemainingMs = 10_000, isInByoyomi = true, byoyomiPeriodsRemaining = 3))
        assertNotNull(from)
        assertTrue(from!!.isInByoyomi)
        assertEquals(5, from.byoyomiPeriodsRemaining)
    }

    @Test
    fun `whatever is played, the log a press writes says what the presses did`() {
        var moves = 0
        for (seed in 0 until 400) {
            val r = Random(seed)
            val sim = ClockSim(randomSimSettings(r))
            repeat(150) { step ->
                val action = randomSimAction(r, sim)
                val before = sim.state
                val logBefore = sim.log
                action.applyTo(sim)
                val where = "seed $seed, step $step, $action"
                val log = sim.log
                val added = (log?.events ?: emptyList()).drop(logBefore?.events?.size ?: 0)
                val types = added.map { it.eventType }

                if (logBefore != null) assertEquals("$where: a log once open is added to, never begun again", logBefore.events, log!!.events.take(logBefore.events.size))
                if (sim.state.activePlayer != null) assertNotNull("$where: a game under way has a log", log)
                if (log != null) {
                    assertEquals("$where: one START, first", listOf(0), log.events.indices.filter { log.events[it].eventType == "START" })
                    assertTrue("$where: one first press at most", log.events.count { it.eventType == "INITIAL_PRESS" } <= 1)
                }
                when (action) {
                    is SimAction.Press -> {
                        val mode = sim.settings.playerSettings(action.player).mode
                        if (pressStartsNoGame(mode, sim.settings.isOneForAll)) assertEquals("$where: a face that starts nothing writes nothing", logBefore, log)
                        // A press settles nothing here, so every MOVE in it is its own.
                        assertTrue("$where: one move or one first press at most, and $types", types.count { it == "MOVE" || it == "INITIAL_PRESS" } <= 1)
                        if ("INITIAL_PRESS" in types) {
                            assertNull("$where: a first press, with somebody already on the move", before.activePlayer)
                            assertEquals("$where", "P${sim.state.activePlayer} clock started", added.first { it.eventType == "INITIAL_PRESS" }.detail)
                        }
                        added.firstOrNull { it.eventType == "MOVE" }?.let { move ->
                            moves++
                            assertEquals("$where: a move by the player on the move", before.activePlayer, move.playerIndex)
                            assertFalse("$where: a move on a stopped clock", before.isPaused)
                            assertTrue("$where: a time logged under none, ${move.timeRemainingMs}", (move.timeRemainingMs ?: 0L) >= 0L)
                            assertTrue("$where: a count under none", (move.moveCount ?: 0) >= 0)
                        }
                        // And the other way: a press that passed the turn is a move written down.
                        val passed = before.activePlayer == action.player && !before.isPaused && sim.state.activePlayer != before.activePlayer
                        if (passed) assertTrue("$where: the turn passed and no MOVE, $types", "MOVE" in types)
                    }
                    is SimAction.Resume -> assertTrue("$where: Play writes no move, $types", types.none { it == "MOVE" || it == "INITIAL_PRESS" })
                    else -> assertTrue("$where: no first press but by a press, $types", "INITIAL_PRESS" !in types)
                }
            }
        }
        assertTrue("moves were played and logged: $moves", moves > 2_000)
    }
}
