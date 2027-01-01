package com.masterclock.app.logic

import kotlin.random.Random

/**
 * A game played on the clock's pure functions, in the order the ViewModel calls them.
 *
 * tick() is the app's own [tickClock], followed by what [ChessTimerViewModel]'s stopIfGameOver
 * does; press() follows its startOrSwitch, and resume() its resume. Only that
 * orchestration is written again here, and every piece of clock arithmetic is the app's:
 * [computePostMoveState], [phaseTap], [arbiterAdjustTime], [arbiterAdjustMoveCount] and
 * [initialClockState]. Sounds are left out; nothing in them changes a clock. Of the log, what a
 * press, Play and a tick write is kept, through the functions the ViewModel writes it with; and the
 * save is taken and cleared where the ViewModel takes and clears it, see [saved].
 *
 * Time here is a number: [moveElapsedMs] is what the ViewModel measures with elapsedRealtime
 * between a move's start and its press, less the time spent paused, and [now] is elapsedRealtime
 * itself, which only [tick] moves.
 */
internal class ClockSim(val settings: ChessClockSettings) {
    var state: ChessClockState = initialClockState(settings, RANDOM_ROLL)
        private set
    var moveElapsedMs = 0L
        private set

    /**
     * The game's log as the presses, Play and the ticks write it, opened and added to where the
     * ViewModel does, and a penalty's flag or period with them. The arbiter's own ARBITER line, a
     * pause and a reset are not played here.
     */
    var log: GameLog? = null
        // Stamped with this game's own time: what a resume keeps of the log after a save is
        // decided by when it was written, and the wall clock knows nothing of the time played here.
        private set(value) {
            val known = field?.events?.size ?: 0
            field = value?.let { l -> l.copy(events = l.events.mapIndexed { i, e -> if (i >= known) e.copy(timestamp = now) else e }) }
        }

    private fun write(event: GameEvent?) {
        if (event != null) log = log?.withEvent(event)
    }

    private fun openLogIfNone(startedBy: Int) {
        if (log == null) log = openedGameLog(settings, emptyList(), startedBy, state.players)
    }

    /** A save as it stands on the disk: what it holds, when it was taken, and the alive mark's id for it. */
    class Save(val snapshot: ClockSnapshot, val at: Long, val aliveId: Long)

    var now = 1_000L
        private set

    /**
     * The save a closed app would come back to, or null. Taken where the ViewModel calls
     * saveClockForLater -- a clock started, unless it is a new game's first; every ten seconds of
     * a tick; a pause; a phase's tap; a correction -- and cleared where it calls clearSavedClock.
     * Reset, Berserk and the arbiter's own Save are not played here.
     */
    var saved: Save? = null
        private set
    var lastSaveAt = 0L
        private set
    /** When the game's first clock was started, before which nothing is saved for two seconds. */
    var newGameAt: Long? = null
        private set

    private fun save() {
        lastSaveAt = now
        val snapshot = clockSnapshot(settings, state, log, if (state.activePlayer != null) moveElapsedMs else 0L, now)
        // An id that is never 0, which is "no save": the ViewModel's is the wall clock.
        saved = Save(snapshot, now, aliveSaveIdOf(snapshot.state, now + 1))
    }

    /** A game as it comes back: the clock, and the log with the flags the way back found. */
    class CameBack(val clock: ResumedClock, val log: GameLog?)

    /**
     * What the app would come back to, closed now or [laterMs] from now with the clock left
     * running: resumeSavedClock, from the save as it stands and a mark written to the last. Null
     * where there is no save. Nothing here is changed by asking.
     */
    fun cameBack(laterMs: Long = 0): CameBack? {
        val save = saved ?: return null
        val held = save.snapshot.state
        val wasRunning = !held.isPaused && held.activePlayer != null
        val mark = if (save.aliveId != 0L) AliveMark.Reading(save.aliveId, now + laterMs) else null
        val ranOn = aliveGapMs(save.aliveId, held.savedAtElapsedMs, wasRunning, mark)
        val cut = log?.let { logCutBackToSave(it, held, save.at, ranOn) }
        val clock = resumedClock(held, save.at, ranOn, settings, cut)
        return CameBack(clock, clock.flagsToLog.fold(cut) { l, player -> l?.withEvent(GameEvent(eventType = "FLAG", playerIndex = player, detail = "Time Up", timestamp = now + laterMs)) })
    }

    /** What the last tick handed over, for the rules about what a clock says. */
    var lastTick: ClockTick? = null
        private set

    private val fb get() = settings.flagBehavior
    private val players get() = settings.numberOfPlayers.coerceAtLeast(1)
    /** A PHASES game finished or flagged by its phase, which [isGameOver] does not know under NEGATIVE and REVERSE. */
    private val phasesOver get() = settings.playerSettings(1).mode == TimerMode.PHASES && state.players[0].isOutOfTime
    val running get() = state.activePlayer != null && !state.isPaused

    fun tick(delta: Long) {
        lastTick = null
        now += delta
        if (!running) return
        moveElapsedMs += delta
        // In steps, as the ViewModel's tick takes it: see catchUpStepMs. One tickClock for the whole
        // of it was a path the app never takes for the clocks that pass the turn by themselves.
        var left = delta
        var steps = 0
        while (true) {
            val step = if (steps++ < 500) catchUpStepMs(state, left, settings) else left
            val result = tickClock(state, step, settings)
            tickEvents(result, settings).forEach(::write)
            // The step a flag fell in is the one kept, as the ViewModel sounds each step's cue as
            // it comes: the steps after it, under NEGATIVE and REVERSE, have a flag already down.
            val fell = lastTick?.cue?.let { !it.before.isOutOfTime && it.after.isOutOfTime } == true
            if (!fell) lastTick = result
            state = result.state
            result.coupled?.let { if (it.handedOverBy != null || it.gongMoves.isNotEmpty()) moveElapsedMs = 0 }
            left -= step
            if (left <= 0 || state.isPaused || clockIsOver(state, settings)) break
        }
        if (safetySaveIsDue(now, lastSaveAt)) save()
        // stopIfGameOver
        if (state.activePlayer != null && (phasesOver || isGameOver(state, fb, players))) {
            state = state.copy(isPaused = true)
            saved = null
        }
    }

    fun press(playerIndex: Int) {
        val s = settings.playerSettings(playerIndex)
        if (!pressStartsNoGame(s.mode, settings.isOneForAll)) openLogIfNone(playerIndex)
        if (s.mode == TimerMode.GONG && state.activePlayer != null) { if (state.isPaused) resume(); return }
        if (s.mode == TimerMode.PHASES) {
            if (state.players[0].isOutOfTime) return
            if (state.isPaused) { resume(); return }
            phaseTap(state, state.players[0], settings)?.let { write(phaseEvent(state.players[0], it, settings)); state = it; save() }
            return
        }
        if (isGameOver(state, fb, players)) return
        if (s.mode == TimerMode.MOVE_TIMER_SHARED) return
        if (s.mode.name.startsWith("CHRONO") && settings.isOneForAll) return
        val active = state.activePlayer
        if (active != null && active != playerIndex) return
        if (state.isPaused && active != null) { resume(); return }
        val next = nextPlayerInTurn(playerIndex, state.players, players, fb)
        if (active == null) {
            moveElapsedMs = 0
            startClock(next, newGame = true)
            log = log?.withEvent(initialPressEvent(pressedBy = playerIndex, started = next))
            return
        }
        log = log?.withEvent(moveEvent(state, playerIndex, settings, null, moveElapsedMs) ?: return)
        val before = state.players[playerIndex - 1]
        state = computePostMoveState(state, playerIndex, moveElapsedMs, settings, s)
        val after = state.players[playerIndex - 1]
        if (!before.isOutOfTime && after.isOutOfTime) {
            write(clockChangeEvent(before, after, settings, playerIndex))
            if (state.firstToFlag == null) state = state.copy(firstToFlag = playerIndex)
            if (isGameOver(state, fb, players)) { state = state.copy(isPaused = true); saved = null; return }
        }
        moveElapsedMs = 0
        startClock(next)
    }

    fun pause() {
        if (state.activePlayer == null || state.isPaused) return
        state = state.copy(isPaused = true)
        save()
    }

    /** saveCorrection: what the arbiter changed is saved at once, or the save cleared with the game. */
    private fun saveCorrection() {
        when (saveAfterCorrection(state, settings)) {
            CorrectionSave.SAVE -> save()
            CorrectionSave.CLEAR -> saved = null
            CorrectionSave.NOTHING -> Unit
        }
    }

    fun resume() {
        if (phasesOver) return
        if (isGameOver(state, fb, players)) return
        val p1 = settings.playerSettings(1)
        if (p1.mode == TimerMode.MOVE_TIMER_SHARED && p1.moveTimeMs <= 0) return
        val fresh = state.activePlayer == null
        if (fresh) moveElapsedMs = 0
        val active = state.activePlayer ?: 1
        openLogIfNone(active)
        log = log?.withEvent(GameEvent(eventType = "RESUME"))
        val mode = settings.playerSettings(active).mode
        if (flagsEndGame(state.players, fb, players)) return
        val wholeTable = mode == TimerMode.MOVE_TIMER_SHARED || (mode.name.startsWith("CHRONO") && settings.isOneForAll)
        startClock(active, armDelay = fresh && !wholeTable && mode != TimerMode.PHASES, newGame = fresh)
    }

    /** The arbiter's ±time; the panel opens only on a paused clock. */
    fun arbiterTime(playerIndex: Int, amountMs: Long) {
        pause()
        val before = state.players.getOrNull(playerIndex - 1)
        val stateBefore = state
        state = arbiterAdjustTime(state, playerIndex, amountMs, settings)
        // One that changed nothing is not one, and leaves no line and no save; see adjustTime.
        if (state == stateBefore) return
        val after = state.players.getOrNull(playerIndex - 1)
        if (before != null && after != null) penaltyHeardFrom(before, after)?.let { write(clockChangeEvent(it, after, settings, playerIndex)) }
        saveCorrection()
    }

    /** The arbiter's ±1 move, offered for FIDE periods ended by moves. */
    fun arbiterMoves(playerIndex: Int, delta: Int) {
        if (settings.playerSettings(playerIndex).mode != TimerMode.FIDE_PERIODS || !settings.forcedMoveCounter) return
        pause()
        state = arbiterAdjustMoveCount(state, playerIndex, delta, settings)
        saveCorrection()
    }

    private fun startClock(playerIndex: Int, armDelay: Boolean = true, newGame: Boolean = false) {
        val s = settings.playerSettings(playerIndex)
        state = state.copy(
            activePlayer = playerIndex,
            isPaused = false,
            players = state.players.mapIndexed { idx, p ->
                if (armDelay && idx + 1 == playerIndex && turnStartsWithDelay(s.mode, p, fb)) p.copy(delayRemainingMs = s.incrementMs) else p
            },
        )
        // Not a new game's first press: the game interrupted before it is still on offer.
        if (newGame) { newGameAt = now; lastSaveAt = lastSaveAtForNewGame(now) } else save()
    }

    companion object {
        /** RANDOM and HIDDEN's draw, fixed so a failure replays. */
        val RANDOM_ROLL = 30_000L to 2_000L
    }
}

internal sealed class SimAction {
    data class Tick(val ms: Long) : SimAction()
    data class Press(val player: Int) : SimAction()
    object Pause : SimAction() { override fun toString() = "Pause" }
    object Resume : SimAction() { override fun toString() = "Resume" }
    data class ArbiterTime(val player: Int, val ms: Long) : SimAction()
    data class ArbiterMoves(val player: Int, val delta: Int) : SimAction()

    fun applyTo(sim: ClockSim) = when (this) {
        is Tick -> sim.tick(ms)
        is Press -> sim.press(player)
        Pause -> sim.pause()
        Resume -> sim.resume()
        is ArbiterTime -> sim.arbiterTime(player, ms)
        is ArbiterMoves -> sim.arbiterMoves(player, delta)
    }
}

/** A time control small enough that flags, periods and reserves all come within a few dozen actions. */
internal fun randomSimSettings(r: Random): ChessClockSettings {
    fun sec(from: Int, to: Int) = r.nextInt(from, to + 1) * 1000L
    val periods = List(r.nextInt(1, 4)) {
        FidePeriod(timeMs = sec(5, 30), incrementMs = sec(0, 5), movesToNext = r.nextInt(0, 6), isFischer = r.nextBoolean(), hasDelay = r.nextBoolean())
    }
    val s = PlayerSettings(
        mode = TimerMode.entries.random(r),
        // From zero, and with settings that contradict each other: the editor takes them all.
        initialTimeMs = sec(0, 60),
        moveTimeMs = sec(0, 15),
        incrementMs = sec(0, 5),
        timeCapMs = sec(5, 40),
        byoyomiPeriods = r.nextInt(0, 4),
        byoyomiTimeMs = sec(2, 10),
        byoyomiProgression = r.nextInt(0, 3),
        maxMoves = r.nextInt(0, 8),
        fidePeriods = periods,
        phases = List(r.nextInt(1, 5)) { GamePhase(timeMs = sec(0, 15), autoAdvance = r.nextBoolean(), flagOnEnd = r.nextInt(4) == 0) },
        gongSimultaneous = r.nextBoolean(),
        gongReflectionMs = sec(0, 6),
        gongMoveMs = sec(0, 3),
        fastMoveMode = FastMoveType.entries.random(r),
        fastMoveGracePeriodMs = sec(0, 20),
        fastMoveFastPeriodMs = sec(0, 15),
        fastMoveAccelRate = listOf(0.15f, 0.5f, 1f).random(r),
        fastMoveFullAccelRate = listOf(1f, 2f).random(r),
        fastMoveShrinkDecrementMs = sec(0, 5),
        fastMoveShrinkFloorMs = sec(1, 90),
        fastMoveTransferCumulative = r.nextBoolean(),
    ).let {
        // Not from zero with a reserve. One that starts empty has no moment of running out, so its
        // overrun does not begin at zero: known, and to be settled apart from these rules.
        if (it.mode in RESERVE_MODES) it.copy(initialTimeMs = sec(5, 60), moveTimeMs = sec(2, 15)) else it
    }
    return ChessClockSettings(
        main = s,
        flagBehavior = FlagBehavior.entries.random(r),
        numberOfPlayers = if (r.nextInt(3) == 0) r.nextInt(3, 5) else 2,
        forcedMoveCounter = r.nextBoolean(),
        isOneForAll = r.nextBoolean(),
        fischerFideFirstMove = r.nextBoolean(),
        loopPhases = r.nextBoolean(),
        allowPhaseSkip = r.nextBoolean(),
        pauseBetweenPhasesMs = if (r.nextBoolean()) sec(1, 5) else 0,
        pauseUntilTap = r.nextInt(4) == 0,
    )
}

private val RESERVE_MODES = setOf(TimerMode.MOVE_TIMER_GLOBAL, TimerMode.MOVE_TIMER_GLOBAL_SHARED, TimerMode.MOVE_TIMER_OVERTIME)
private val TICKS = longArrayOf(10, 100, 100, 100, 100, 1_000, 3_000, 10_000)
private val ARBITER_AMOUNTS = longArrayOf(1_000, -1_000, 10_000, -10_000, 60_000, -60_000)

/** The next action: mostly time passing and the player on the move pressing, sometimes the arbiter. */
internal fun randomSimAction(r: Random, sim: ClockSim): SimAction {
    val n = sim.settings.numberOfPlayers.coerceAtLeast(1)
    val roll = r.nextInt(100)
    return when {
        roll < 50 -> SimAction.Tick(TICKS[r.nextInt(TICKS.size)])
        roll < 72 -> SimAction.Press(sim.state.activePlayer ?: r.nextInt(1, n + 1))
        roll < 76 -> SimAction.Press(r.nextInt(1, n + 1))
        roll < 79 -> SimAction.Pause
        roll < 82 -> SimAction.Resume
        roll < 94 -> SimAction.ArbiterTime(r.nextInt(1, n + 1), ARBITER_AMOUNTS[r.nextInt(ARBITER_AMOUNTS.size)])
        else -> SimAction.ArbiterMoves(r.nextInt(1, n + 1), if (r.nextBoolean()) 1 else -1)
    }
}
