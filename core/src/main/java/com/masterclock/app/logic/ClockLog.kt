package com.masterclock.app.logic

/*
 * What a game writes in its log, as a press makes it: which press opens the log, with what, and the
 * event each press leaves. The view model holds the log and sends it to the history; what goes in it
 * is decided here, where a unit test can ask.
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
