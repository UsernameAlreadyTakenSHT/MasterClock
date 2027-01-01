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
