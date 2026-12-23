package com.masterclock.app.logic

/**
 * Time-usage analysis over recorded games.
 *
 * Everything here is pure and Android-free so it can be unit tested directly. Logs are stored as
 * opaque JSON blobs rather than queryable columns (see GameDatabase), so aggregation has to happen
 * in Kotlin over the deserialized [GameLog]s -- there is no SQL path to take instead.
 */

/** One completed move, with how long the player actually spent on it. */
data class MoveDuration(
    val playerIndex: Int,
    /** 1-based, counted per player. */
    val moveNumber: Int,
    val durationMs: Long,
    /**
     * Clock left when the move was made, *before* any increment was applied; null for a move the
     * clock made on its own -- Gong's, Shared (Auto)'s -- where there is nothing left to judge.
     */
    val timeRemainingMs: Long?,
    /** SAN/USI/PDN notation when the game type records one. */
    val moveNotation: String? = null,
)

data class ModeTally(val mode: TimerMode, val games: Int, val staircase: Boolean = false) {
    /** The mode as the settings name it: Staircase is stored as Fast Move's SHRINK and has its own name. */
    val name: String get() = if (staircase) "Staircase" else mode.displayName()
}

data class GameStatistics(
    val gamesPlayed: Int,
    val totalMoves: Int,
    val totalThinkTimeMs: Long,
    val averageMoveMs: Long,
    val medianMoveMs: Long,
    val slowestMoveMs: Long,
    val slowestMoveGameStart: Long?,
    /** Share of moves made with under 10% of the starting clock left, 0f..1f. */
    val timePressureShare: Float,
    val perMode: List<ModeTally>,
) {
    /**
     * No game at all. It was no move at all, and a history of PHASES or CHRONO games -- which log no
     * moves -- showed the empty screen, hiding the games played and the modes it had counted.
     */
    val isEmpty: Boolean get() = gamesPlayed == 0
}

/**
 * Per-move durations for one game.
 *
 * Prefers [GameEvent.timeSpentMs], which games recorded from v0.8.13 onwards carry. Older logs
 * predate that field, so their durations are reconstructed from the gap between consecutive move
 * events with any PAUSE..RESUME span removed -- otherwise a game left paused overnight would report
 * a single eight-hour move.
 *
 * Note the first press logs INITIAL_PRESS rather than MOVE, so it opens the first turn without
 * being counted as one; per-player move numbering starts at the first real move.
 */
/** A month: past it a move's duration is not a slow player but a clock change or a crafted log. */
private const val MAX_MOVE_DURATION_MS = 30L * 24 * 60 * 60 * 1000

fun moveDurations(log: GameLog): List<MoveDuration> {
    val result = mutableListOf<MoveDuration>()
    val moveNumbers = mutableMapOf<Int, Int>()

    var turnStart: Long? = null
    var pausedAt: Long? = null
    var pausedMs = 0L

    for (event in log.events.sortedBy { it.timestamp }) {
        when (event.eventType) {
            "START", "INITIAL_PRESS", "RESET" -> {
                turnStart = event.timestamp
                pausedMs = 0L
                pausedAt = null
            }
            "PAUSE" -> pausedAt = event.timestamp
            "RESUME" -> {
                pausedAt?.let { pausedMs += (event.timestamp - it).coerceAtLeast(0L) }
                pausedAt = null
            }
            "MOVE" -> {
                val player = event.playerIndex ?: continue
                val number = (moveNumbers[player] ?: 0) + 1
                moveNumbers[player] = number

                val reconstructed = turnStart
                    ?.let { (event.timestamp - it - pausedMs).coerceAtLeast(0L) }
                    ?: 0L

                result += MoveDuration(
                    playerIndex = player,
                    moveNumber = number,
                    // Bounded: an imported log may carry any timestamps, and gaps near Long.MAX_VALUE
                    // overflowed the total and the average into negative numbers.
                    durationMs = (event.timeSpentMs ?: reconstructed).coerceIn(0L, MAX_MOVE_DURATION_MS),
                    timeRemainingMs = event.timeRemainingMs,
                    moveNotation = event.moveNotation,
                )

                turnStart = event.timestamp
                pausedMs = 0L
                pausedAt = null
            }
        }
    }
    return result
}

/** Starting clock for [playerIndex] (1-based), used to judge time pressure. */
private fun startingTimeMs(log: GameLog, playerIndex: Int): Long =
    log.initialPlayerStates.getOrNull(playerIndex - 1)?.timeRemainingMs ?: 0L

fun computeStatistics(history: List<GameLog>): GameStatistics {
    val durations = history.flatMap { log -> moveDurations(log).map { log to it } }
    val allMs = durations.map { it.second.durationMs }.sorted()

    if (allMs.isEmpty()) {
        return GameStatistics(
            gamesPlayed = history.size,
            totalMoves = 0,
            totalThinkTimeMs = 0,
            averageMoveMs = 0,
            medianMoveMs = 0,
            slowestMoveMs = 0,
            slowestMoveGameStart = null,
            timePressureShare = 0f,
            perMode = modeTallies(history),
        )
    }

    val slowest = durations.maxByOrNull { it.second.durationMs }

    // A move counts as played under pressure when less than a tenth of the starting clock is left.
    // Games with no recorded starting time (imported logs) are excluded from the denominator rather
    // than silently counted as unpressured, and so are the moves the clock makes on its own, which
    // were logged as made with nothing left: a Gong history read 100% under pressure.
    val judgeable = durations.filter { (log, move) -> move.timeRemainingMs != null && startingTimeMs(log, move.playerIndex) > 0 }
    val pressured = judgeable.count { (log, move) ->
        (move.timeRemainingMs ?: 0L) < startingTimeMs(log, move.playerIndex) / 10
    }

    return GameStatistics(
        gamesPlayed = history.size,
        totalMoves = allMs.size,
        totalThinkTimeMs = allMs.sum(),
        averageMoveMs = allMs.sum() / allMs.size,
        medianMoveMs = median(allMs),
        slowestMoveMs = slowest?.second?.durationMs ?: 0L,
        slowestMoveGameStart = slowest?.first?.startTime,
        timePressureShare = if (judgeable.isEmpty()) 0f else pressured.toFloat() / judgeable.size,
        perMode = modeTallies(history),
    )
}

private fun median(sorted: List<Long>): Long {
    if (sorted.isEmpty()) return 0
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
}

private fun modeTallies(history: List<GameLog>): List<ModeTally> = history
    // Staircase apart from Fast Move: stored as one of its variants, its games were counted, and
    // named, as Fast Move's.
    .groupingBy { log ->
        val played = if (log.settings.differentSettingsPerPlayer) log.settings.p1Custom else log.settings.main
        played.mode to played.isStaircase
    }
    .eachCount()
    .map { ModeTally(it.key.first, it.value, staircase = it.key.second) }
    .sortedByDescending { it.games }
