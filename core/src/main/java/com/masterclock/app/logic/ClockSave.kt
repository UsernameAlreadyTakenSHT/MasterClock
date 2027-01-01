package com.masterclock.app.logic

/*
 * The save of a game in play: what it holds, and when one is due.
 *
 * The view model takes the save and sends it to the disk; what goes in it and the moments that
 * call for one are decided here, where a game played without a device can be asked both. Two of
 * its rules were found broken on an emulator after the unit tests had passed -- a clock started
 * from a pause had no save for ten seconds, and a new game's first press wrote over the game still
 * on offer -- because they were written in the class, which no unit test builds.
 */

/** A game as it is saved: its time control and its clocks, with where its log and its move stood. */
internal class ClockSnapshot(val settings: ChessClockSettings, val state: ChessClockStateProxy)

/**
 * How far into the move a save is taken. Up to the pause on a paused clock, which is where Save is
 * pressed and where a correction is made; and nothing where nobody is on the move.
 */
internal fun moveElapsedToSave(hasPlayerOnTheMove: Boolean, moveStartedAt: Long, pausedAt: Long?, now: Long): Long =
    if (hasPlayerOnTheMove) ((pausedAt ?: now) - moveStartedAt).coerceAtLeast(0) else 0L

/**
 * What is saved of [state] at [savedAtElapsedMs].
 *
 * Without the notebook, which resuming does not take from here and which made every save encode
 * every note and every stroke. With the log's id and its length: a resume cuts the log back to the
 * events it held at the save, by their number and not by the wall clock.
 */
internal fun clockSnapshot(settings: ChessClockSettings, state: ChessClockState, log: GameLog?, moveElapsedMs: Long, savedAtElapsedMs: Long) = ClockSnapshot(
    settings = settings.copy(notebookNotes = emptyList()),
    state = state.toProxy().copy(gameLogId = log?.id, moveElapsedMs = moveElapsedMs, savedAtElapsedMs = savedAtElapsedMs, logEventCount = log?.events?.size),
)

/**
 * The save the alive mark is written against, or 0 for none: a running clock is marked alive from
 * its save on, and a paused one, or one nobody has started, has nothing to run on to.
 */
internal fun aliveSaveIdOf(saved: ChessClockStateProxy, savedAt: Long): Long = if (saved.isPaused || saved.activePlayer == null) 0L else savedAt

/** Whether the save that backs the alive mark up is due: every [SAFETY_SAVE_EVERY_MS] of a clock running. */
internal fun safetySaveIsDue(now: Long, lastSaveAt: Long): Boolean = now - lastSaveAt >= SAFETY_SAVE_EVERY_MS

/**
 * Where a new game sets its last save, so that its first comes [NEW_GAME_FIRST_SAVE_MS] in and not
 * at its first press: until then the game interrupted before it is still the one on offer.
 */
internal fun lastSaveAtForNewGame(startedAt: Long): Long = startedAt - (SAFETY_SAVE_EVERY_MS - NEW_GAME_FIRST_SAVE_MS)

/** What a correction by the arbiter does to the save; see [saveAfterCorrection]. */
internal enum class CorrectionSave { SAVE, CLEAR, NOTHING }

/**
 * The save after the arbiter has changed a clock: written at once, since a paused clock has no
 * ticker to write it; cleared where the correction ended the game, as every other ending clears
 * it; and left alone before the game has begun, when the save on disk is another game's.
 */
internal fun saveAfterCorrection(state: ChessClockState, settings: ChessClockSettings): CorrectionSave = when {
    state.activePlayer == null -> CorrectionSave.NOTHING
    isGameOver(state, settings.flagBehavior, settings.numberOfPlayers) -> CorrectionSave.CLEAR
    else -> CorrectionSave.SAVE
}

/*
 * And the way back: what a save, and the mark of how long its clock ran on, bring a game back to.
 * The view model reads both from the disk and puts the result in place; what comes back is decided
 * here.
 */

/**
 * [log] as the game comes back to it: cut back to the save and what the clock ran on after it, or
 * [log] itself where nothing is cut.
 *
 * The moves played after the save stayed in the log, and played again from the restored clock were
 * logged twice -- four moves in the PGN and the statistics for two played. The moment is the
 * save's and what the clock ran on after it: cut at the save alone, a flag that fell or a period
 * that went in between left the log while the clock, run on past it, still showed it.
 */
internal fun logCutBackToSave(log: GameLog, saved: ChessClockStateProxy, savedAt: Long, ranOnMs: Long): GameLog {
    val upToSave = eventsUpToSave(log.events, saved.logEventCount, savedAt, ranOnMs)
    return if (upToSave.size == log.events.size) log else log.copy(events = upToSave)
}

/** A clock as it comes back from its save; see [resumedClock]. */
internal class ResumedClock(
    /** The clocks, paused: the wait until Resume is pressed is a pause like any other. */
    val state: ChessClockState,
    /** How far into its move the player on the move is. */
    val moveElapsedMs: Long,
    /**
     * The flags that fell while the clock ran on and are not in the log yet, each by the player the
     * log names for it: nobody for a table's countdown, as [clockChangeEvent] writes it in play.
     */
    val flagsToLog: List<Int?>,
    /** The roll Reset replays, for RANDOM and HIDDEN: the resumed game's own. */
    val randomRoll: Pair<Long, Long>?,
    /** The game ended while it ran on: it comes back finished, to be seen, and its save goes. */
    val isOver: Boolean,
)

/**
 * The clock [saved] comes back to under [settings], having run on [ranOnMs] after the save taken at
 * [savedAt] on the wall clock, with [log] the game's log as [logCutBackToSave] left it.
 *
 * Paused, whatever it was saved as. A save taken from a tick is of a running clock, and installed
 * as it was it looked like one counting -- active side lit, pause icon showing -- with no ticker
 * behind it, and its first press charged the mover the device's uptime.
 */
internal fun resumedClock(saved: ChessClockStateProxy, savedAt: Long, ranOnMs: Long, settings: ChessClockSettings, log: GameLog?): ResumedClock {
    // On from the save to the moment the clock was last known running: the save is up to ten
    // seconds old, its mark a fifth of a second.
    val savedState = saved.toState()
    val back = advanceClock(savedState, ranOnMs, settings)
    // A flag that fell in the last of it, after the tick that would have logged it: the clock
    // shows it, so the record has it. The one on the move's alone: a table's clock running out
    // puts every player out at once, and each was given a flag of their own where play records one.
    // Named as play names it. A table's countdown is nobody's flag there, and was the player on
    // the move's here: the same game read differently in its log for having been closed.
    val flags = flaggedWhileRunningOn(savedState, back).filter { it == back.activePlayer }
        .map { player -> player.takeUnless { settings.playerSettings(player).mode == TimerMode.CHRONO_COUNTDOWN } }
        .filter { player -> log?.events?.any { it.eventType == "FLAG" && it.playerIndex == player && it.timestamp > savedAt } != true }
    val s1 = settings.playerSettings(1)
    val first = saved.players.firstOrNull()
    return ResumedClock(
        state = back.copy(isPaused = true),
        moveElapsedMs = saved.moveElapsedMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS) + ranOnMs,
        flagsToLog = flags,
        randomRoll = if ((s1.mode == TimerMode.RANDOM || s1.mode == TimerMode.HIDDEN) && first != null) first.initialTotalTimeMs to first.secondaryTimeMs else null,
        isOver = clockIsOver(back, settings),
    )
}
