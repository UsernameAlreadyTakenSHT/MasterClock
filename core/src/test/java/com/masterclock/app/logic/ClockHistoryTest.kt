package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Covers how much of the history is read and kept -- [historyReadLimit], [historyTrimLimit],
 * [historyCutoff] -- and what an import leaves: [settingsAfterImport], [importedLogToStore].
 *
 * The database is not here: [Shelf] stands for it, its three statements written again in Kotlin
 * beside the SQL they stand for. What is asked of it is what the rules ask of the database, so a
 * statement changed in GameDatabase.kt is not seen by this test; the connected tests run the real one.
 */
class ClockHistoryTest {

    @Test
    fun `a read asks for the limit, and for ten thousand where there is none or none that makes sense`() {
        assertEquals(50, historyReadLimit(50))
        for (none in listOf(-1, 0, -2, Int.MIN_VALUE)) assertEquals("limit $none", MAX_UNLIMITED_HISTORY, historyReadLimit(none))
        assertEquals(MAX_UNLIMITED_HISTORY, historyReadLimit(Int.MAX_VALUE))
    }

    @Test
    fun `a trim never keeps fewer than one game, whatever was stored as the limit`() {
        assertNull("no limit, no trim", historyTrimLimit(-1))
        assertEquals(100, historyTrimLimit(100))
        assertEquals(1, historyTrimLimit(0))
        assertEquals(1, historyTrimLimit(-2))
        assertEquals(MAX_UNLIMITED_HISTORY, historyTrimLimit(Int.MAX_VALUE))
        val r = Random(7)
        repeat(10_000) {
            val limit = if (it % 2 == 0) r.nextInt() else r.nextInt(-5, 200)
            val kept = historyTrimLimit(limit)
            assertTrue("limit $limit keeps $kept", kept == null || kept in 1..MAX_UNLIMITED_HISTORY)
            assertEquals("limit $limit", limit == -1, kept == null)
        }
    }

    @Test
    fun `games are too old by the days the limit says, and never where it says none`() {
        val now = 1_800_000_000_000L
        val day = 24 * 3600 * 1000L
        assertNull(historyCutoff(now, LogDurationLimit.INFINITE))
        assertEquals(now - day, historyCutoff(now, LogDurationLimit.ONE_DAY))
        assertEquals(now - 7 * day, historyCutoff(now, LogDurationLimit.ONE_WEEK))
        assertEquals(now - 365 * day, historyCutoff(now, LogDurationLimit.ONE_YEAR))
        // In the order the settings list them: a longer limit never deletes what a shorter one keeps.
        val cutoffs = LogDurationLimit.entries.filter { it != LogDurationLimit.INFINITE }.map { historyCutoff(now, it)!! }
        assertEquals(cutoffs.sortedDescending(), cutoffs)
        assertTrue(cutoffs.all { it < now })
    }

    private val device = ChessClockSettings(
        main = PlayerSettings(mode = TimerMode.FISCHER, initialTimeMs = 300_000),
        logHistoryLimit = 500, logDurationLimit = LogDurationLimit.ONE_YEAR,
        notebookNotes = listOf(NotebookNote(id = "mine", title = "My opening")),
    )
    private val file = ChessClockSettings(
        main = PlayerSettings(mode = TimerMode.BRONSTEIN, initialTimeMs = 900_000),
        logHistoryLimit = 10, logDurationLimit = LogDurationLimit.ONE_DAY,
        notebookNotes = listOf(NotebookNote(id = "theirs", title = "Their trap")),
    )

    @Test
    fun `a configuration someone shared does not say how much of this device's history is kept`() {
        val after = settingsAfterImport(device, file, isRestore = false)
        assertEquals(500, after.logHistoryLimit)
        assertEquals(LogDurationLimit.ONE_YEAR, after.logDurationLimit)
        assertEquals("the time control is the file's", TimerMode.BRONSTEIN, after.main.mode)
        assertEquals(setOf("mine", "theirs"), after.notebookNotes.map { it.id }.toSet())
        // Nor one that would keep more: the choice is the device's either way.
        assertEquals(500, settingsAfterImport(device, file.copy(logHistoryLimit = -1), isRestore = false).logHistoryLimit)
    }

    @Test
    fun `a full backup keeps the longer of the two limits`() {
        val restored = settingsAfterImport(device, file, isRestore = true)
        assertEquals(500, restored.logHistoryLimit)
        assertEquals(LogDurationLimit.ONE_YEAR, restored.logDurationLimit)
        // A fresh install's hundred does not trim the history the backup brings.
        val fresh = device.copy(logHistoryLimit = 100, logDurationLimit = LogDurationLimit.ONE_MONTH)
        val backup = file.copy(logHistoryLimit = -1, logDurationLimit = LogDurationLimit.INFINITE)
        assertEquals(-1, settingsAfterImport(fresh, backup, isRestore = true).logHistoryLimit)
        assertEquals(LogDurationLimit.INFINITE, settingsAfterImport(fresh, backup, isRestore = true).logDurationLimit)
        assertEquals(setOf("mine", "theirs"), restored.notebookNotes.map { it.id }.toSet())
    }

    @Test
    fun `an imported game is stored as imported, and without a notebook`() {
        val log = GameLog(settings = file, events = listOf(GameEvent(eventType = "START"), GameEvent(eventType = "MOVE", playerIndex = 1)))
        val stored = importedLogToStore(log, log.settings)
        assertTrue(stored.imported)
        assertTrue(stored.settings.notebookNotes.isEmpty())
        assertEquals(log.id, stored.id)
        assertEquals(listOf("START", "MOVE"), stored.events.map { it.eventType })
        assertEquals("stored twice, the same game", stored, importedLogToStore(stored, stored.settings))
    }

    /** A game's row, as the three statements below read it. */
    private data class Row(val id: String, val startTime: Long, val imported: Boolean)

    /** The history's table, and what the view model does to it, with the numbers the rules give. */
    private class Shelf {
        val rows = mutableListOf<Row>()

        /** DELETE FROM game_logs WHERE id NOT IN (SELECT id FROM game_logs ORDER BY imported ASC, startTime DESC LIMIT :limit) */
        private fun trim(limit: Int) {
            // SQLite reads a negative LIMIT as none.
            val kept = rows.sortedWith(compareBy<Row> { it.imported }.thenByDescending { it.startTime }).let { if (limit < 0) it else it.take(limit) }.map { it.id }.toSet()
            rows.retainAll { it.id in kept }
        }

        /** DELETE FROM game_logs WHERE startTime < :timestamp AND id != :keepId */
        private fun deleteOlderThan(timestamp: Long, keepId: String) {
            rows.removeAll { it.startTime < timestamp && it.id != keepId }
        }

        /** HistoryWrite.Store, then HistoryWrite.Finish: a game played here, ended at [now]. */
        fun finish(game: Row, limit: Int, ageLimit: LogDurationLimit, now: Long) {
            rows.removeAll { it.id == game.id }
            rows += game
            historyTrimLimit(limit)?.let(::trim)
            historyCutoff(now, ageLimit)?.let { deleteOlderThan(it, keepId = game.id) }
        }

        /** updateSettings' logsToImport: a game already here stays as it is, and the rest go in. */
        fun import(games: List<Row>, limit: Int) {
            games.take(MAX_IMPORTED_LOGS).forEach { game -> if (rows.none { it.id == game.id }) rows += game.copy(imported = true) }
            historyTrimLimit(limit)?.let(::trim)
        }

        fun read(limit: Int) = rows.sortedByDescending { it.startTime }.take(historyReadLimit(limit))
    }

    @Test
    fun `whatever is imported and whatever limit is stored, the game just played is kept and an import takes none of the player's own`() {
        val day = 24 * 3600 * 1000L
        var finished = 0; var imports = 0; var trimmed = 0; var tooOld = 0
        for (seed in 0 until 300) {
            val r = Random(seed)
            val shelf = Shelf()
            // What a settings file could have left there before the bounds: nothing, and less.
            val limit = listOf(-1, 0, -3, 1, 2, 5, 20, 100).random(r)
            val ageLimit = LogDurationLimit.entries.random(r)
            var now = 1_800_000_000_000L
            var next = 0
            repeat(60) { step ->
                val where = "seed $seed, step $step, limit $limit, $ageLimit"
                now += r.nextLong(1, 3 * day)
                if (r.nextInt(4) != 0) {
                    // A game played here; now and then one begun long ago, paused, and ended today.
                    // Never before the game played before it: there is one clock, and a game on it
                    // ends the one that was there.
                    val lastBegun = shelf.rows.filter { !it.imported }.maxOfOrNull { it.startTime } ?: 0L
                    val began = maxOf(lastBegun + 1, if (r.nextInt(6) == 0) now - r.nextLong(2 * day, 400 * day) else now - r.nextLong(1, 3_600_000))
                    val game = Row("own-${next++}", began, imported = false)
                    val before = shelf.rows.size
                    shelf.finish(game, limit, ageLimit, now)
                    finished++
                    assertTrue("$where: the game just finished is gone", game in shelf.rows)
                    assertTrue("$where: nothing to read after a game", shelf.read(limit).isNotEmpty())
                    if (shelf.rows.size <= before) trimmed++
                    historyCutoff(now, ageLimit)?.let { cutoff ->
                        if (game.startTime < cutoff) tooOld++
                        assertTrue("$where: a game too old was kept", shelf.rows.all { it.startTime >= cutoff || it.id == game.id })
                    }
                    historyTrimLimit(limit)?.let { assertTrue("$where: ${shelf.rows.size} kept", shelf.rows.size <= it) }
                } else {
                    // A friend's games, newer and more of them than the limit; some are the player's own.
                    val own = shelf.rows.filter { !it.imported }
                    // A game is the same game in every file it comes in: its start goes with its id.
                    val theirs = List(r.nextInt(1, 40)) { r.nextInt(200) }.distinct().map { Row("theirs-$it", 1_800_000_000_000L + it * 7 * day / 10, imported = false) }
                    val batch = (theirs + own.shuffled(r).take(r.nextInt(0, 3)).map { it.copy(startTime = it.startTime + 5) }).shuffled(r)
                    shelf.import(batch, limit)
                    imports++
                    val ownAfter = shelf.rows.filter { !it.imported }
                    val room = historyTrimLimit(limit) ?: Int.MAX_VALUE
                    assertEquals("$where: an import took the player's own games", own.sortedByDescending { it.startTime }.take(room), ownAfter.sortedByDescending { it.startTime })
                    assertFalse("$where: a game came in as the player's own", ownAfter.any { it.id.startsWith("theirs") })
                    // The same games, in whatever order the table holds them: those the trim took
                    // the first time come in again and are taken again.
                    val once = shelf.rows.toSet()
                    shelf.import(batch, limit)
                    assertEquals("$where: the same file a second time", once, shelf.rows.toSet())
                }
                assertEquals("$where: a game twice", shelf.rows.size, shelf.rows.map { it.id }.toSet().size)
            }
        }
        assertTrue("games finished: $finished", finished > 10_000)
        assertTrue("imports: $imports", imports > 3_000)
        assertTrue("finishes that trimmed: $trimmed", trimmed > 2_000)
        assertTrue("games older than the limit when they ended: $tooOld", tooOld > 300)
    }
}
