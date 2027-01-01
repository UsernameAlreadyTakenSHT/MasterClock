package com.masterclock.app.logic

/*
 * What a game writes in its log: which press opens it and with what, the event each press leaves,
 * and what a tick leaves by itself -- a flag, a period gone, a phase, the moves the clock passes on
 * its own. The view model holds the log and sends it to the history; what goes in it is decided
 * here, where a unit test can ask.
 */

/**
 * Whether a press on a face in [mode] starts no game: the two clocks that run for the whole table,
 * which only Play starts. Touched before Play, such a face opened the log all the same, and the game
 * kept that touch's time as its start and that face as the player who began it.
 */
internal fun pressStartsNoGame(mode: TimerMode, isOneForAll: Boolean): Boolean =
    mode == TimerMode.MOVE_TIMER_SHARED || (mode.name.startsWith("CHRONO") && isOneForAll)

/**
 * The log of a game as it opens, its START in it: at a first press and at Play alike.
 *
 * The time control, not the notebook: every game carried the whole notebook -- drawings, boards,
 * media paths -- into the history, out with every share "with games", and into a database row that a
 * large one could push past what Room reads.
 *
 * And a Berserk before the first press, which had no log to go into, after the START.
 */
internal fun openedGameLog(settings: ChessClockSettings, startStates: List<PlayerStateProxy>, startedBy: Int, players: List<PlayerState>): GameLog {
    val opened = GameLog(settings = settings.copy(notebookNotes = emptyList()), initialPlayerStates = startStates)
        .withEvent(GameEvent(eventType = "START", detail = "Game started by P$startedBy"))
    return players.foldIndexed(opened) { i, log, p -> if (p.hasBerserked) log.withEvent(GameEvent(eventType = "BERSERK", playerIndex = i + 1)) else log }
}

/**
 * This log with [event] at its end, or as it is where the event no longer fits.
 *
 * The same ceiling an imported log gets, applied to the game being played. A move read from a
 * connected board carries a string the board chose, and the board may be hostile or simply broken;
 * nothing else bounds how many events one game can produce. Past the cap the game keeps running and
 * the clock keeps working -- only the recording stops growing, which is the right thing to lose.
 *
 * The notation is truncated for the same reason it is on import: the longest real SAN, USI or PDN
 * move is far shorter, and the raw-capture protocol turns whatever arrives into hex.
 */
internal fun GameLog.withEvent(event: GameEvent): GameLog =
    if (!eventFitsLog(events.size, event)) this
    else copy(
        events = events + event.copy(
            moveNotation = event.moveNotation?.take(MAX_MOVE_NOTATION_CHARS),
            detail = event.detail?.take(MAX_IMPORTED_EVENT_DETAIL_CHARS),
        )
    )

/** The press that starts a game: [pressedBy] pressed, and it is [started]'s clock that runs. */
internal fun initialPressEvent(pressedBy: Int, started: Int): GameEvent =
    GameEvent(eventType = "INITIAL_PRESS", playerIndex = pressedBy, detail = "P$started clock started")

/**
 * The move [playerIndex] ends by pressing, read from [state] as it stands before the move is
 * counted; null where there is no such player.
 *
 * The time is the reading a move is logged with, see [loggedMoveTimeMs]: an overrun is stored as a
 * positive time, and was logged as time left -- a player two minutes over counted, in the
 * statistics, as one with two minutes to spare. The count is the one the move makes it: one more,
 * or one fewer where the moves are counted down.
 */
internal fun moveEvent(state: ChessClockState, playerIndex: Int, settings: ChessClockSettings, notation: String?, timeSpentMs: Long): GameEvent? {
    val p = state.players.getOrNull(playerIndex - 1) ?: return null
    val mode = settings.playerSettings(playerIndex).mode
    return GameEvent(
        eventType = "MOVE",
        playerIndex = playerIndex,
        timeRemainingMs = loggedMoveTimeMs(state, p, mode, settings.flagBehavior),
        moveCount = if (mode == TimerMode.MOVE_COUNTS_DOWN) (p.moveCount - 1).coerceAtLeast(0) else p.moveCount + 1,
        moveNotation = notation,
        timeSpentMs = timeSpentMs,
    )
}

/**
 * Where an arbiter's penalty is heard and logged from, or null where it took nothing that the time
 * running out would have: a FIDE period gone, a byoyomi period lost, a flag. Only the state was
 * stored -- a player dropped from five byoyomi periods to two left no PERIOD in the log, and one
 * flagged no FLAG.
 *
 * One that takes the main time and periods with it at once is read from byoyomi's start, as the
 * clock would have gone through it.
 */
internal fun penaltyHeardFrom(before: PlayerState, after: PlayerState): PlayerState? {
    val from = if (after.isInByoyomi && !before.isInByoyomi) before.copy(isInByoyomi = true) else before
    val tookSomething = after.currentPeriodIndex > from.currentPeriodIndex || byoyomiPeriodLost(from, after) || (after.isOutOfTime && !from.isOutOfTime)
    return from.takeIf { tookSomething }
}

/**
 * What one player's clock changing from [before] to [after] writes, for a tick, a move or a penalty:
 * a flag, a period gone, or nothing.
 *
 * Out of moves is not out of time: the last move allowed went down as "FLAG Time Up", on a player
 * who had lost nothing, and is a LIMIT. And a flag is nobody's when it is the table's clock that ran
 * out; it went down as "P1 FLAG". Once out of time there is nothing more to write: the overrun
 * under NEGATIVE and REVERSE is not a second flag.
 *
 * A FIDE period that ran out on its time -- the move count ends one in a press, never here: the
 * screen marked it PERIOD FLAG and nothing else did, no trace in the log of a flag an arbiter may
 * need to know fell. And a Japanese byoyomi period run out, the clock starting the next: it changed
 * with no trace, and the player learned of it only by the clock jumping back.
 */
internal fun clockChangeEvent(before: PlayerState, after: PlayerState, settings: ChessClockSettings, playerIndex: Int): GameEvent? {
    val mode = settings.playerSettings(playerIndex).mode
    return when {
        after.isOutOfTime && !before.isOutOfTime ->
            if (mode == TimerMode.MOVE_COUNTS_DOWN) GameEvent(eventType = "LIMIT", playerIndex = playerIndex, detail = "Moves done")
            else GameEvent(eventType = "FLAG", playerIndex = playerIndex.takeUnless { mode == TimerMode.CHRONO_COUNTDOWN }, detail = "Time Up")
        after.isOutOfTime -> null
        after.currentPeriodIndex > before.currentPeriodIndex ->
            GameEvent(eventType = "PERIOD", playerIndex = playerIndex, detail = "Period ${before.currentPeriodIndex + 1} ran out")
        byoyomiPeriodLost(before, after) ->
            GameEvent(eventType = "PERIOD", playerIndex = playerIndex, detail = "Byoyomi period lost, ${after.byoyomiPeriodsRemaining} left")
        else -> null
    }
}

/**
 * What a PHASES game going from [before] to [afterState] writes (player 1's state, which carries the
 * phase): every change of stage is a PHASE event. A game that never flagged logged nothing but its
 * start, pauses and reset, so it was taken for a game that went nowhere and deleted: an hour of
 * looping phases left no trace in the history.
 *
 * The last phase run out is the end of the game, not a flag: it was logged FLAG "Time Up", so the
 * export read "P1: FLAG Time Up" for a game nobody lost. A phase that does flag is logged as any
 * flag is.
 */
internal fun phaseEvent(before: PlayerState, afterState: ChessClockState, settings: ChessClockSettings): GameEvent? {
    val after = afterState.players.firstOrNull() ?: return null
    fun phase(detail: String) = GameEvent(eventType = "PHASE", playerIndex = 1, detail = detail)
    return when {
        after.isOutOfTime -> when {
            before.isOutOfTime -> null
            afterState.phasesFinished -> phase("Finished")
            else -> clockChangeEvent(before, after, settings, 1)
        }
        after.isPhaseAwaitingTap -> if (before.isPhaseAwaitingTap) null else phase("Phase ${after.currentPhaseIndex + 1} over")
        after.isInInterPhasePause -> if (before.isInInterPhasePause) null else phase("Pause")
        else -> phase("Phase ${after.currentPhaseIndex + 1}")
    }
}

/**
 * The moves a coupled clock made by itself on one tick: in Gong the players whose move phase ended,
 * with the time each move took, and in Shared (Auto) the player whose move the clock has just ended,
 * who spent the whole of the move time. No time left is written: the clock is the table's.
 */
internal fun coupledMoveEvents(coupled: CoupledTick, settings: ChessClockSettings): List<GameEvent> {
    fun move(mover: Int, spent: Long) =
        GameEvent(eventType = "MOVE", playerIndex = mover, timeRemainingMs = null, moveCount = coupled.state.players[mover - 1].moveCount, timeSpentMs = spent)
    return coupled.gongMoves.map { (mover, spent) -> move(mover, spent) } +
        listOfNotNull(coupled.handedOverBy?.let { move(it, settings.playerSettings(it).moveTimeMs) })
}

/** Everything one tick writes, in the order it is written: the clock on the move, the phase, the moves passed. */
internal fun tickEvents(tick: ClockTick, settings: ChessClockSettings): List<GameEvent> =
    listOfNotNull(
        tick.cue?.let { clockChangeEvent(it.before, it.after, settings, it.playerIndex) },
        tick.phaseChangedFrom?.let { phaseEvent(it, tick.state, settings) },
    ) + (tick.coupled?.let { coupledMoveEvents(it, settings) } ?: emptyList())
