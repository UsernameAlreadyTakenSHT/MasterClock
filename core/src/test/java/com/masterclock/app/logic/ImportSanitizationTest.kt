package com.masterclock.app.logic

import org.junit.Test
import org.junit.Assert.*
import java.io.ByteArrayInputStream

/**
 * Covers the bounds put on an imported [GameLog] and on the raw bytes of a settings file.
 *
 * Nothing here defends the sandbox -- [GameEvent] carries no path or URI, and the file-path and
 * note-id sanitisation lives with the settings. These limits exist because the values flow into the
 * statistics screen and the log detail table, which renders one Row per move without a lazy list.
 */
class ImportSanitizationTest {

    private fun log(events: List<GameEvent>, states: List<PlayerStateProxy> = emptyList()) = GameLog(
        settings = ChessClockSettings(),
        events = events,
        initialPlayerStates = states,
    )

    private fun move(player: Int? = 1, spent: Long? = null, remaining: Long? = null, notation: String? = null) =
        GameEvent(
            eventType = "MOVE",
            playerIndex = player,
            timeSpentMs = spent,
            timeRemainingMs = remaining,
            moveNotation = notation,
        )

    // --- sanitizeImportedLog ---

    @Test
    fun `caps the number of events`() {
        val huge = log(List(MAX_IMPORTED_EVENTS_PER_LOG * 5) { move() })
        assertEquals(MAX_IMPORTED_EVENTS_PER_LOG, sanitizeImportedLog(huge).events.size)
    }

    @Test
    fun `keeps a normal game untouched`() {
        val normal = log(List(120) { move(player = it % 2 + 1, spent = 4_000, notation = "e2e4") })
        assertEquals(normal, sanitizeImportedLog(normal))
    }

    @Test
    fun `drops a player index outside the supported range`() {
        val events = listOf(move(player = 0), move(player = 5), move(player = -1), move(player = 3))
        val out = sanitizeImportedLog(log(events)).events
        assertNull(out[0].playerIndex)
        assertNull(out[1].playerIndex)
        assertNull(out[2].playerIndex)
        assertEquals(3, out[3].playerIndex)
    }

    @Test
    fun `clamps negative and absurd durations`() {
        val events = listOf(move(spent = -5_000, remaining = -1), move(spent = Long.MAX_VALUE))
        val out = sanitizeImportedLog(log(events)).events
        assertEquals(0L, out[0].timeSpentMs)
        assertEquals(0L, out[0].timeRemainingMs)
        assertTrue("expected a bounded duration", out[1].timeSpentMs!! < Long.MAX_VALUE)
    }

    @Test
    fun `truncates an overlong move notation`() {
        val out = sanitizeImportedLog(log(listOf(move(notation = "a".repeat(5_000))))).events
        assertEquals(32, out[0].moveNotation!!.length)
    }

    @Test
    fun `brings a log dated in the future back to the present`() {
        // The count trim keeps the newest rows by startTime, so future-dated imports would outrank
        // every game played afterwards and get each one deleted as it was stored.
        val before = System.currentTimeMillis()
        val out = sanitizeImportedLog(log(emptyList()).copy(startTime = 4_102_444_800_000L)) // 2100
        assertTrue(out.startTime in before..System.currentTimeMillis())
    }

    @Test
    fun `keeps a past start time and refuses a negative one`() {
        assertEquals(1_700_000_000_000L, sanitizeImportedLog(log(emptyList()).copy(startTime = 1_700_000_000_000L)).startTime)
        assertEquals(0L, sanitizeImportedLog(log(emptyList()).copy(startTime = -5L)).startTime)
    }

    @Test
    fun `caps initial player states at four`() {
        val states = List(50) { PlayerStateProxy(timeRemainingMs = 600_000) }
        val four = log(emptyList(), states).copy(settings = ChessClockSettings(numberOfPlayers = 4))
        assertEquals(4, sanitizeImportedLog(four).initialPlayerStates.size)
    }

    @Test
    fun `player states that do not match the player count are dropped`() {
        // One state under four players built a one-player clock from Last Games.
        val one = log(emptyList(), listOf(PlayerStateProxy(600_000))).copy(settings = ChessClockSettings(numberOfPlayers = 4))
        assertTrue(sanitizeImportedLog(one).initialPlayerStates.isEmpty())
    }

    @Test
    fun `a player count below two is brought up to two, and above four down to four`() {
        assertEquals(listOf(2, 2, 2, 2, 3, 4, 4), listOf(-3, 0, 1, 2, 3, 4, 9).map(::playerCountKept))
    }

    @Test
    fun `a log's player states are matched against the count its settings are kept with`() {
        // One state under one player matched, and the settings were then kept with two: a clock of
        // one player's state for a game of two.
        val one = log(emptyList(), listOf(PlayerStateProxy(600_000))).copy(settings = ChessClockSettings(numberOfPlayers = 1))
        assertTrue(sanitizeImportedLog(one).initialPlayerStates.isEmpty())
        val two = log(emptyList(), List(2) { PlayerStateProxy(600_000) }).copy(settings = ChessClockSettings(numberOfPlayers = 2))
        assertEquals(2, sanitizeImportedLog(two).initialPlayerStates.size)
    }

    @Test
    fun `phase and period indices are held to the game's lists`() {
        val phases = ChessClockSettings(main = PlayerSettings(mode = TimerMode.PHASES, phases = listOf(GamePhase(), GamePhase())))
        val states = List(2) { PlayerStateProxy(600_000, currentPhaseIndex = -3, currentPeriodIndex = 99) }
        val sanitized = sanitizeImportedLog(log(emptyList(), states).copy(settings = phases)).initialPlayerStates
        assertEquals(0, sanitized[0].currentPhaseIndex)
        assertEquals(0, sanitized[0].currentPeriodIndex)
        val last = sanitizeImportedLog(log(emptyList(), List(2) { PlayerStateProxy(600_000, currentPhaseIndex = 7) }).copy(settings = phases)).initialPlayerStates
        assertEquals(1, last[0].currentPhaseIndex)
    }

    @Test
    fun `indices are held to the list the game will play, not one the sanitiser dropped`() {
        // Per-player settings are off with three players, so everyone plays main's single phase; the
        // index used to be held to player 1's ten, and the face read "Phase 10" of one.
        val settings = ChessClockSettings(
            numberOfPlayers = 3,
            differentSettingsPerPlayer = false,
            main = PlayerSettings(mode = TimerMode.PHASES, phases = listOf(GamePhase())),
            p1Custom = PlayerSettings(mode = TimerMode.PHASES, phases = List(10) { GamePhase() }),
        )
        val states = List(3) { PlayerStateProxy(600_000, currentPhaseIndex = 9) }
        assertEquals(0, sanitizeImportedLog(log(emptyList(), states).copy(settings = settings)).initialPlayerStates[0].currentPhaseIndex)
    }

    @Test
    fun `a move taken back with a period index past the list does not close the app`() {
        val periods = listOf(FidePeriod(movesToNext = 40), FidePeriod(movesToNext = 0))
        val s = PlayerSettings(mode = TimerMode.FIDE_PERIODS, fidePeriods = periods)
        val p = PlayerState(timeRemainingMs = 60_000, moveCount = 41, currentPeriodIndex = 2)
        assertEquals(40, adjustFideMoveCount(p, -1, s, ChessClockSettings(main = s)).moveCount)
    }

    @Test
    fun `an imported scoreboard adds its games to the local one`() {
        val local = ScoreboardSession(player1Name = "Me", games = listOf(ScoreboardGame(result = "1-0", timestamp = 10)))
        val imported = ScoreboardSession(player1Name = "Friend", games = listOf(ScoreboardGame(result = "1-0", timestamp = 10), ScoreboardGame(result = "0-1", timestamp = 20)))
        val merged = mergeImportedScoreboard(local, imported)
        assertEquals("Me", merged.player1Name)
        assertEquals(listOf(10L, 20L), merged.games.map { it.timestamp })
    }

    @Test
    fun `a null player index no longer desynchronises the move table`() {
        // moveDurations() skips a MOVE with no player, so the detail screen must not build its rows
        // from a separately filtered list. Sanitising to null and reading durations alone keeps the
        // two in step by construction.
        val events = listOf(move(player = 1), move(player = 99), move(player = 2))
        val durations = moveDurations(sanitizeImportedLog(log(events)))
        assertEquals(2, durations.size)
        assertEquals(listOf(1, 2), durations.map { it.playerIndex })
    }

    @Test
    fun `move notation travels with the duration`() {
        val durations = moveDurations(log(listOf(move(player = 1, notation = "Nf3"))))
        assertEquals("Nf3", durations.single().moveNotation)
    }

    // --- readImportText ---

    @Test
    fun `reads a normal file back verbatim`() {
        val text = """{"settings":{"player1Name":"Zoë"}}"""
        assertEquals(text, readImportText(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8))))
    }

    @Test
    fun `decodes multi-byte characters split across chunk boundaries`() {
        // The reader works in 8 KB chunks; padding pushes an accented character onto the seam so a
        // per-chunk decode would corrupt it.
        val text = "é".repeat(9_000)
        assertEquals(text, readImportText(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8))))
    }

    @Test(expected = ImportTooLargeException::class)
    fun `refuses a file past the limit`() {
        val big = ByteArray((MAX_IMPORT_TEXT_BYTES + 1).toInt()) { 'x'.code.toByte() }
        readImportText(ByteArrayInputStream(big))
    }

    @Test
    fun `counts bytes actually read rather than a declared size`() {
        val text = "y".repeat(100)
        assertEquals(text, readImportText(ByteArrayInputStream(text.toByteArray()), maxBytes = 100))
    }

    // --- sanitizeImportedScoreboard ---
    //
    // The scoreboard list is keyed on game id and Compose throws on a duplicate key, so an import
    // carrying two games with the same id used to crash the screen on open. Unlike GameLog, whose
    // id is a Room primary key, nothing else makes these unique.

    private fun session(vararg ids: String) = ScoreboardSession(
        id = "session-from-the-file",
        games = ids.map { ScoreboardGame(id = it, result = "1-0") },
    )

    @Test
    fun `gives every imported scoreboard game a distinct id`() {
        val out = sanitizeImportedScoreboard(session("same", "same", "same"))
        assertEquals(3, out.games.size)
        assertEquals(3, out.games.map { it.id }.toSet().size)
    }

    @Test
    fun `does not keep the ids the file supplied`() {
        val out = sanitizeImportedScoreboard(session("a", "b"))
        assertTrue(out.games.none { it.id == "a" || it.id == "b" })
        assertNotEquals("session-from-the-file", out.id)
    }

    @Test
    fun `leaves everything else about the session alone`() {
        val incoming = ScoreboardSession(
            player1Name = "Ada",
            player2Name = "Bob",
            games = listOf(ScoreboardGame(id = "x", result = "0-1", timestamp = 42L)),
        )
        val out = sanitizeImportedScoreboard(incoming)
        assertEquals("Ada", out.player1Name)
        assertEquals("Bob", out.player2Name)
        assertEquals("0-1", out.games.single().result)
        // Timestamps are shown to the user as the game's time; only the key had to change.
        assertEquals(42L, out.games.single().timestamp)
    }

    @Test
    fun `handles an empty scoreboard`() {
        assertEquals(emptyList<ScoreboardGame>(), sanitizeImportedScoreboard(ScoreboardSession()).games)
    }

    @Test
    fun `bounds the scoreboard's games, results and names`() {
        val huge = ScoreboardSession(
            player1Name = "a".repeat(10_000),
            games = List(MAX_SCOREBOARD_GAMES + 50) { ScoreboardGame(result = "r".repeat(10_000), timestamp = it.toLong()) },
        )
        val out = sanitizeImportedScoreboard(huge)
        assertEquals(MAX_SCOREBOARD_GAMES, out.games.size)
        assertTrue(out.player1Name.length <= 100)
        assertTrue(out.games.all { it.result.length <= 100 })
        // A merge stays within the cap too, the device's own games kept.
        val local = ScoreboardSession(games = List(MAX_SCOREBOARD_GAMES - 1) { ScoreboardGame(result = "1-0", timestamp = -it.toLong() - 1) })
        assertEquals(MAX_SCOREBOARD_GAMES, mergeImportedScoreboard(local, out).games.size)
    }

    @Test
    fun `keeps a log's own id and replaces one no app could have made`() {
        val log = log(emptyList())
        assertEquals(log.id, sanitizeImportedLog(log).id)
        val forged = log.copy(id = "x".repeat(100_000))
        assertTrue(sanitizeImportedLog(forged).id.length <= 64)
    }
}
