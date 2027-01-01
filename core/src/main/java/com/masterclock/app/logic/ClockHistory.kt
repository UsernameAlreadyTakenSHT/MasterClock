package com.masterclock.app.logic

/*
 * The history of games played: how much of it is read and kept, and what an import adds to it and
 * to the settings.
 *
 * The view model reads and writes the database; the numbers it asks for and the games it hands
 * over are decided here. These rules delete, and were each found where they sat in the class: a
 * stored limit of 0 emptied the history at the end of every game, a friend's file with a limit of
 * ten trimmed hundreds of the user's own games, and a game paused overnight was deleted the moment
 * it was saved.
 */

/**
 * How many games a read asks for under a history limit of [limit].
 *
 * Any non-positive value, not just -1: SQLite reads every negative LIMIT as no limit at all, so
 * testing for -1 alone left -2 free to load the entire table. "Unlimited" is
 * [MAX_UNLIMITED_HISTORY], on every path.
 */
internal fun historyReadLimit(limit: Int): Int = if (limit <= 0) MAX_UNLIMITED_HISTORY else limit.coerceAtMost(MAX_UNLIMITED_HISTORY)

/**
 * How many games a trim keeps under a history limit of [limit], or null for no trim: -1.
 *
 * Never fewer than one. `DELETE ... WHERE id NOT IN (SELECT id ... LIMIT 0)` has a subquery that
 * selects nothing, so every row matches: a stored limit of 0 deleted the whole history at the end
 * of every game, while the clamp on the read side hid the symptom. A trim is destructive and a
 * read is not, so if either of the two was going to be the unguarded one, it should not have been
 * this.
 */
internal fun historyTrimLimit(limit: Int): Int? = if (limit == -1) null else limit.coerceIn(1, MAX_UNLIMITED_HISTORY)

/** How many days of games [limit] keeps, or null for all of them. */
internal fun historyDaysKept(limit: LogDurationLimit): Int? = when (limit) {
    LogDurationLimit.ONE_DAY -> 1
    LogDurationLimit.ONE_WEEK -> 7
    LogDurationLimit.ONE_MONTH -> 30
    LogDurationLimit.SIX_MONTHS -> 180
    LogDurationLimit.ONE_YEAR -> 365
    LogDurationLimit.INFINITE -> null
}

/**
 * The start time before which a game is too old to keep under [limit] at [now], or null where
 * none is. The game just finished is spared by its id and not by this: rows carry only their start
 * time, and with "1 day" one paused overnight and ended 26 hours after it began was deleted the
 * moment it was saved.
 */
internal fun historyCutoff(now: Long, limit: LogDurationLimit): Long? = historyDaysKept(limit)?.let { now - it * 24 * 3600 * 1000L }

/**
 * The settings an import leaves, from the device's own and the file's, sanitized.
 *
 * The notebook is merged, not replaced. And how much history to keep decides what is deleted from
 * this device, so it is this device's choice: taken from the file, a friend's configuration with a
 * limit of 10 trimmed hundreds of the user's own games to ten -- at once when the file carried
 * logs, otherwise at the end of the next game. A full backup, [isRestore], keeps the longer of the
 * two, so that a fresh install's 100 does not trim the history it brings.
 */
internal fun settingsAfterImport(device: ChessClockSettings, imported: ChessClockSettings, isRestore: Boolean): ChessClockSettings = imported.copy(
    notebookNotes = mergeImportedNotes(device.notebookNotes, imported.notebookNotes),
    logHistoryLimit = if (isRestore) longerHistoryLimit(device.logHistoryLimit, imported.logHistoryLimit) else device.logHistoryLimit,
    logDurationLimit = if (isRestore) maxOf(device.logDurationLimit, imported.logDurationLimit) else device.logDurationLimit,
)

/**
 * An imported game as it is stored, with [sanitizedSettings] its own settings once sanitized.
 *
 * Without a notebook: a game's settings become the live ones the moment it is picked from Last
 * Games, and a crafted note would come in by that door. And marked imported, first to go when the
 * history is trimmed: taken as the user's own, a backup's newer games pushed the user's own older
 * ones out.
 */
internal fun importedLogToStore(log: GameLog, sanitizedSettings: ChessClockSettings): GameLog =
    sanitizeImportedLog(log.copy(settings = sanitizedSettings.copy(notebookNotes = emptyList()), imported = true))
