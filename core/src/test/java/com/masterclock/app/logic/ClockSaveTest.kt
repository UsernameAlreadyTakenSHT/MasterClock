package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Covers the save of a game in play: what [clockSnapshot] puts in it, when [safetySaveIsDue],
 * [lastSaveAtForNewGame] and [saveAfterCorrection] call for one, and, over games played at random
 * on [ClockSim], that the save on the disk is never older than the rules allow.
 */
class ClockSaveTest {

    private val settings = ChessClockSettings(main = PlayerSettings(mode = TimerMode.FISCHER, initialTimeMs = 60_000, incrementMs = 2_000))

    @Test
    fun `a save holds the clocks, where the move and the log stood, and no notebook`() {
        val withNotes = settings.copy(notebookNotes = listOf(NotebookNote(id = "n", title = "Opening")))
        val state = initialClockState(withNotes, ClockSim.RANDOM_ROLL).copy(activePlayer = 2, isPaused = false)
        val log = GameLog(settings = withNotes, events = listOf(GameEvent(eventType = "START"), GameEvent(eventType = "MOVE", playerIndex = 1)))

        val saved = clockSnapshot(withNotes, state, log, moveElapsedMs = 4_200, savedAtElapsedMs = 90_000)
        assertTrue(saved.settings.notebookNotes.isEmpty())
        assertEquals(withNotes.copy(notebookNotes = emptyList()), saved.settings)
        assertEquals(state, saved.state.toState())
        assertEquals(log.id, saved.state.gameLogId)
        assertEquals(2, saved.state.logEventCount)
        assertEquals(4_200L, saved.state.moveElapsedMs)
        assertEquals(90_000L, saved.state.savedAtElapsedMs)

        // A game with no log -- Mini's, or one whose history was cleared -- is saved all the same.
        val bare = clockSnapshot(withNotes, state, null, 0, 0).state
        assertNull(bare.gameLogId)
        assertNull(bare.logEventCount)
    }

    @Test
    fun `the move's time is taken up to the pause, and is nothing where nobody is on the move`() {
        assertEquals(7_000L, moveElapsedToSave(true, moveStartedAt = 1_000, pausedAt = null, now = 8_000))
        assertEquals(3_000L, moveElapsedToSave(true, moveStartedAt = 1_000, pausedAt = 4_000, now = 8_000))
        assertEquals(0L, moveElapsedToSave(false, moveStartedAt = 1_000, pausedAt = null, now = 8_000))
        assertEquals("a move's start put after the save", 0L, moveElapsedToSave(true, moveStartedAt = 9_000, pausedAt = null, now = 8_000))
    }

    @Test
    fun `only a running clock is marked alive`() {
        val running = initialClockState(settings, ClockSim.RANDOM_ROLL).copy(activePlayer = 1, isPaused = false)
        assertEquals(555L, aliveSaveIdOf(running.toProxy(), 555))
        assertEquals(0L, aliveSaveIdOf(running.copy(isPaused = true).toProxy(), 555))
        assertEquals(0L, aliveSaveIdOf(running.copy(activePlayer = null).toProxy(), 555))
    }

    @Test
    fun `a running clock is saved every ten seconds, and a new game first at two`() {
        assertFalse(safetySaveIsDue(now = 9_999, lastSaveAt = 0))
        assertTrue(safetySaveIsDue(now = 10_000, lastSaveAt = 0))
        val started = 50_000L
        val last = lastSaveAtForNewGame(started)
        assertFalse(safetySaveIsDue(started, last))
        assertFalse(safetySaveIsDue(started + NEW_GAME_FIRST_SAVE_MS - 1, last))
        assertTrue(safetySaveIsDue(started + NEW_GAME_FIRST_SAVE_MS, last))
    }

    @Test
    fun `a correction is saved, one that ends the game clears the save, and one before the game does neither`() {
        val state = initialClockState(settings, ClockSim.RANDOM_ROLL)
        assertEquals(CorrectionSave.NOTHING, saveAfterCorrection(state, settings))
        val inPlay = state.copy(activePlayer = 1, isPaused = true)
        assertEquals(CorrectionSave.SAVE, saveAfterCorrection(inPlay, settings))
        val flagged = inPlay.copy(players = inPlay.players.mapIndexed { i, p -> if (i == 0) p.copy(timeRemainingMs = 0, isOutOfTime = true) else p })
        assertEquals(CorrectionSave.CLEAR, saveAfterCorrection(flagged, settings.copy(flagBehavior = FlagBehavior.FREEZE)))
        // Where play goes on after a flag, the game is not over and the correction is kept.
        assertEquals(CorrectionSave.SAVE, saveAfterCorrection(flagged, settings.copy(flagBehavior = FlagBehavior.NEGATIVE)))
    }

    @Test
    fun `a new game is not saved at its first press, and is two seconds in or at its first move`() {
        val byTime = ClockSim(settings)
        byTime.press(1)
        assertNull("the game interrupted before this one is still the one on offer", byTime.saved)
        byTime.tick(1_900)
        assertNull(byTime.saved)
        byTime.tick(100)
        assertNotNull(byTime.saved)

        val byMove = ClockSim(settings)
        byMove.press(1)
        byMove.tick(300)
        byMove.press(2)
        assertEquals(byMove.state, byMove.saved!!.snapshot.state.toState())
        assertEquals(0L, byMove.saved!!.snapshot.state.moveElapsedMs)
    }

    @Test
    fun `a clock started from a pause is saved as it starts`() {
        val sim = ClockSim(settings)
        sim.press(1); sim.tick(3_000); sim.pause()
        assertTrue(sim.saved!!.snapshot.state.isPaused)
        assertEquals(0L, sim.saved!!.aliveId)
        sim.tick(60_000)
        sim.resume()
        // Not ten seconds later: its alive mark is written against this save, and had none.
        assertFalse(sim.saved!!.snapshot.state.isPaused)
        assertTrue(sim.saved!!.aliveId != 0L)
        assertEquals(sim.now, sim.saved!!.at)
        assertEquals(3_000L, sim.saved!!.snapshot.state.moveElapsedMs)
    }

    @Test
    fun `whatever is played, the save is the game as it stands or no older than the rules allow`() {
        var saves = 0; var cleared = 0; var paused = 0; var young = 0
        for (seed in 0 until 400) {
            val r = Random(seed)
            val sim = ClockSim(randomSimSettings(r))
            val s = sim.settings
            repeat(150) { step ->
                val action = randomSimAction(r, sim)
                val hadSave = sim.saved != null
                action.applyTo(sim)
                val state = sim.state
                val saved = sim.saved
                val where = "seed $seed, step $step, $action, ${s.playerSettings(1).mode}, ${s.flagBehavior}"
                // Over as stopIfGameOver finds it: a PHASES game run to its end is, which isGameOver does not know.
                val over = state.activePlayer != null && clockIsOver(state, s)

                if (state.activePlayer == null) assertNull("$where: saved before the game began", saved)
                if (over) {
                    assertNull("$where: a game that is over is still saved", saved)
                    if (hadSave) cleared++
                }
                if (saved != null) {
                    saves++
                    val held = saved.snapshot.state
                    assertTrue("$where: a notebook in the save", saved.snapshot.settings.notebookNotes.isEmpty())
                    assertEquals("$where: another game's log", sim.log?.id, held.gameLogId)
                    assertTrue("$where: more of the log than there is", (held.logEventCount ?: 0) <= (sim.log?.events?.size ?: 0))
                    assertEquals("$where: the alive mark", !held.isPaused, saved.aliveId != 0L)
                    assertTrue("$where: saved in the future", saved.at <= sim.now)
                }
                if (!over && state.activePlayer != null && state.isPaused && action !is SimAction.Tick) {
                    // A clock stopped by a hand: nothing is lost by closing the app now.
                    paused++
                    assertNotNull("$where: paused and not saved", saved)
                    // As a save holds it: the fraction of a millisecond Fast Move carries is not kept.
                    assertEquals("$where: paused, and the save is of another moment", state.toProxy().toState(), saved!!.snapshot.state.toState())
                    assertEquals("$where", sim.moveElapsedMs, saved.snapshot.state.moveElapsedMs)
                }
                if (sim.running) {
                    assertFalse("$where: running with a save overdue", safetySaveIsDue(sim.now, sim.lastSaveAt))
                    if (saved == null) {
                        young++
                        assertTrue("$where: running unsaved, and not in a new game's first two seconds", sim.now - sim.newGameAt!! < NEW_GAME_FIRST_SAVE_MS)
                    } else {
                        assertTrue("$where: the save is ${sim.now - saved.at} ms old", sim.now - saved.at < SAFETY_SAVE_EVERY_MS)
                        assertFalse("$where: a paused save under a running clock", saved.snapshot.state.isPaused)
                    }
                }
            }
        }
        assertTrue("saves seen: $saves", saves > 10_000)
        assertTrue("saves cleared by a game ending: $cleared", cleared > 100)
        assertTrue("paused clocks checked: $paused", paused > 2_000)
        assertTrue("new games seen before their first save: $young", young > 50)
    }
}
