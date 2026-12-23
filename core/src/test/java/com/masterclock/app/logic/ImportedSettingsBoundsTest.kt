package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

/**
 * The bounds a settings file from outside is held to, and that the same pass, run at every launch
 * over what the app itself stored, changes nothing a user could have set.
 *
 * None of these had a test: the function took a Context, and what it kept out -- a clock that
 * overflows on its first increment, a history limit that empties the history, a player count the
 * screen cannot draw -- was kept out on the strength of a reading.
 */
class ImportedSettingsBoundsTest {

    @get:Rule val folder = TemporaryFolder()

    private val huge = Long.MAX_VALUE - 1
    private fun imported(settings: ChessClockSettings, grants: Set<String> = emptySet()) =
        sanitizeSettingsIn(folder.root, settings, freshNoteIds = true, grants = grants)
    private fun stored(settings: ChessClockSettings) =
        sanitizeSettingsIn(folder.root, settings, freshNoteIds = false, grants = emptySet())

    @Test
    fun `a player's durations and counts are held between nothing and the most there is`() {
        val wild = PlayerSettings(
            initialTimeMs = huge, moveTimeMs = -5, incrementMs = huge, timeCapMs = -1,
            byoyomiPeriods = Int.MAX_VALUE, byoyomiTimeMs = huge, byoyomiProgression = -3, maxMoves = Int.MAX_VALUE,
            gongReflectionMs = huge, gongMoveMs = -1,
            fastMoveGracePeriodMs = huge, fastMoveFastPeriodMs = -1,
            fastMoveAccelRate = Float.MAX_VALUE, fastMoveFullAccelRate = -2f,
            fastMoveShrinkDecrementMs = huge, fastMoveShrinkFloorMs = -1,
        )
        val kept = imported(ChessClockSettings(main = wild)).main

        assertEquals(MAX_IMPORTED_DURATION_MS, kept.initialTimeMs)
        assertEquals(0, kept.moveTimeMs)
        assertEquals(MAX_IMPORTED_DURATION_MS, kept.incrementMs)
        assertEquals(0, kept.timeCapMs)
        assertEquals(MAX_BYOYOMI_COUNT, kept.byoyomiPeriods)
        assertEquals(MAX_IMPORTED_DURATION_MS, kept.byoyomiTimeMs)
        assertEquals(0, kept.byoyomiProgression)
        assertEquals(MAX_FIDE_MOVES, kept.maxMoves)
        assertEquals(MAX_IMPORTED_DURATION_MS, kept.gongReflectionMs)
        assertEquals(0, kept.gongMoveMs)
        assertEquals(MAX_IMPORTED_DURATION_MS, kept.fastMoveGracePeriodMs)
        assertEquals(0, kept.fastMoveFastPeriodMs)
        assertEquals(MAX_FAST_MOVE_RATE, kept.fastMoveAccelRate, 0f)
        assertEquals(0f, kept.fastMoveFullAccelRate, 0f)
        assertEquals(MAX_IMPORTED_DURATION_MS, kept.fastMoveShrinkDecrementMs)
        assertEquals(0, kept.fastMoveShrinkFloorMs)
    }

    @Test
    fun `every player's settings are held, not the table's alone`() {
        val wild = PlayerSettings(initialTimeMs = huge)
        val kept = imported(ChessClockSettings(main = wild, p1Custom = wild, p2Custom = wild, p3Custom = wild, p4Custom = wild))
        listOf(kept.main, kept.p1Custom, kept.p2Custom, kept.p3Custom, kept.p4Custom).forEach {
            assertEquals(MAX_IMPORTED_DURATION_MS, it.initialTimeMs)
        }
    }

    @Test
    fun `a random range is put in order and held, so that a draw from it cannot fail`() {
        val kept = imported(ChessClockSettings(main = PlayerSettings(
            randomMinTimeMs = 90_000, randomMaxTimeMs = 30_000, randomMinIncMs = huge, randomMaxIncMs = -4,
        ))).main

        assertEquals(30_000, kept.randomMinTimeMs)
        assertEquals(90_000, kept.randomMaxTimeMs)
        assertTrue(kept.randomMinIncMs in 0..kept.randomMaxIncMs)
        assertTrue(kept.randomMaxIncMs <= MAX_IMPORTED_DURATION_MS)
    }

    @Test
    fun `phases and periods are counted, timed, and never none`() {
        val kept = imported(ChessClockSettings(main = PlayerSettings(
            phases = List(500) { GamePhase(timeMs = huge, name = "x".repeat(100_000)) },
            fidePeriods = List(500) { FidePeriod(timeMs = huge, incrementMs = -1, movesToNext = Int.MAX_VALUE) },
        ))).main

        assertEquals(MAX_IMPORTED_PERIODS, kept.phases.size)
        assertEquals(MAX_IMPORTED_PERIODS, kept.fidePeriods.size)
        assertTrue(kept.phases.all { it.timeMs == MAX_IMPORTED_DURATION_MS && it.name.length < 100_000 })
        assertTrue(kept.fidePeriods.all { it.timeMs == MAX_IMPORTED_DURATION_MS && it.incrementMs == 0L && it.movesToNext == MAX_FIDE_MOVES })

        val none = imported(ChessClockSettings(main = PlayerSettings(phases = emptyList(), fidePeriods = emptyList()))).main
        assertEquals(1, none.phases.size)
        assertEquals(1, none.fidePeriods.size)
    }

    @Test
    fun `the table is two to four players, seated one to four`() {
        assertEquals(2, imported(ChessClockSettings(numberOfPlayers = 0)).numberOfPlayers)
        assertEquals(2, imported(ChessClockSettings(numberOfPlayers = -7)).numberOfPlayers)
        assertEquals(4, imported(ChessClockSettings(numberOfPlayers = 99)).numberOfPlayers)

        val seats = listOf(1, 2, 3, 4)
        assertEquals(seats, imported(ChessClockSettings(playerMapping = listOf(1, 2))).playerMapping)
        assertEquals(seats, imported(ChessClockSettings(playerMapping = listOf(0, 2, 3, 9))).playerMapping)
        assertEquals(listOf(4, 3, 2, 1), imported(ChessClockSettings(playerMapping = listOf(4, 3, 2, 1))).playerMapping)

        // Each player's own settings are offered to two players and no more.
        assertTrue(imported(ChessClockSettings(numberOfPlayers = 2, differentSettingsPerPlayer = true)).differentSettingsPerPlayer)
        assertFalse(imported(ChessClockSettings(numberOfPlayers = 3, differentSettingsPerPlayer = true)).differentSettingsPerPlayer)
    }

    @Test
    fun `the others play the first player's mode`() {
        val kept = imported(ChessClockSettings(
            differentSettingsPerPlayer = true,
            p1Custom = PlayerSettings(mode = TimerMode.FISCHER),
            p2Custom = PlayerSettings(mode = TimerMode.RANDOM),
        ))
        assertEquals(TimerMode.FISCHER, kept.p2Custom.mode)
    }

    @Test
    fun `a history limit is one the app offers, never one that empties the history`() {
        // 0 deleted every game at the end of the next one, and a negative other than -1 is no limit to SQLite.
        assertEquals(1, imported(ChessClockSettings(logHistoryLimit = 0)).logHistoryLimit)
        assertEquals(1, imported(ChessClockSettings(logHistoryLimit = -2)).logHistoryLimit)
        assertEquals(-1, imported(ChessClockSettings(logHistoryLimit = -1)).logHistoryLimit)
        assertEquals(50, imported(ChessClockSettings(logHistoryLimit = 50)).logHistoryLimit)
        assertTrue(imported(ChessClockSettings(logHistoryLimit = Int.MAX_VALUE)).logHistoryLimit < Int.MAX_VALUE)
    }

    @Test
    fun `volumes are fractions, and the other durations are held as a player's are`() {
        val kept = imported(ChessClockSettings(soundsVolume = 40f, voiceVolume = -1f, flagCapMs = huge, pauseBetweenPhasesMs = -1))
        assertEquals(1f, kept.soundsVolume, 0f)
        assertEquals(0f, kept.voiceVolume, 0f)
        assertEquals(MAX_IMPORTED_DURATION_MS, kept.flagCapMs)
        assertEquals(0, kept.pauseBetweenPhasesMs)
    }

    @Test
    fun `a custom sound is one this device was given leave to read`() {
        val granted = "content://media/external/audio/media/12"
        val kept = imported(
            ChessClockSettings(
                customBeepUri = granted,
                customGongUri = "content://media/external/audio/media/13",
                customFinalBeepUri = "file:///data/data/x/files/datastore/settings.preferences_pb",
                customSwitchUri = "/sdcard/beep.mp3",
            ),
            grants = setOf(granted),
        )
        assertEquals(granted, kept.customBeepUri)
        assertNull(kept.customGongUri)
        assertNull(kept.customFinalBeepUri)
        assertNull(kept.customSwitchUri)
    }

    @Test
    fun `an imported note takes a new id, and a stored one keeps its own`() {
        val note = NotebookNote(id = "mine", title = "t")
        assertNotEquals("mine", imported(ChessClockSettings(notebookNotes = listOf(note))).notebookNotes.single().id)
        assertEquals("mine", stored(ChessClockSettings(notebookNotes = listOf(note))).notebookNotes.single().id)
    }

    @Test
    fun `settings the app's own screens can make are left as they are at every launch`() {
        val random = Random(20261223)
        repeat(500) {
            val table = randomSimSettings(random)
            val settings = when (it % 3) {
                0 -> table
                1 -> table.copy(numberOfPlayers = 3 + it % 2, playerMapping = listOf(2, 1, 4, 3))
                // One mode for the table, as the modes page writes it into every player's settings.
                else -> table.copy(
                    numberOfPlayers = 2, differentSettingsPerPlayer = true, p1Custom = table.main, p2Custom = table.main.copy(initialTimeMs = 45_000),
                    p3Custom = table.p3Custom.followingModeOf(table.main), p4Custom = table.p4Custom.followingModeOf(table.main),
                )
            }
            val kept = stored(settings)
            // By part first: a whole table of settings printed twice says nothing of where they differ.
            assertEquals(settings.main, kept.main)
            assertEquals(listOf(settings.p1Custom, settings.p2Custom, settings.p3Custom, settings.p4Custom), listOf(kept.p1Custom, kept.p2Custom, kept.p3Custom, kept.p4Custom))
            assertEquals(settings, kept)
        }
        // The defaults, and what the pass made of something wild: once is enough.
        assertEquals(ChessClockSettings(), stored(ChessClockSettings()))
        val wild = ChessClockSettings(numberOfPlayers = 9, logHistoryLimit = 0, main = PlayerSettings(initialTimeMs = huge, phases = emptyList()))
        assertEquals(stored(wild), stored(stored(wild)))
    }

    // ---- Presets

    private fun presets(list: List<SavedPreset>, cap: Int = 500) = sanitizeImportedPresetsIn(folder.root, emptySet(), list, cap)

    @Test
    fun `a preset with no name goes, and the newest are the ones kept`() {
        val named = List(6) { SavedPreset(id = "id$it", name = "Preset $it", createdAt = it.toLong(), settings = ChessClockSettings()) }
        val blank = SavedPreset(id = "b", name = "   ", settings = ChessClockSettings())

        assertEquals(named.map { it.id }, presets(named + blank).map { it.id })
        assertEquals(listOf("id3", "id4", "id5"), presets(named, cap = 3).map { it.id })
    }

    @Test
    fun `a preset's name, id and settings are held, and it carries no notebook`() {
        val wild = SavedPreset(
            id = "x".repeat(5_000), name = "  " + "n".repeat(5_000), createdAt = 7,
            settings = ChessClockSettings(numberOfPlayers = 50, notebookNotes = listOf(NotebookNote()), main = PlayerSettings(initialTimeMs = huge)),
        )
        val kept = presets(listOf(wild)).single()

        assertEquals(MAX_PRESET_NAME_CHARS, kept.name.length)
        assertTrue(kept.id.length < 100)
        assertEquals(4, kept.settings.numberOfPlayers)
        assertEquals(MAX_IMPORTED_DURATION_MS, kept.settings.main.initialTimeMs)
        assertTrue(kept.settings.notebookNotes.isEmpty())
        // The id it is given is the same at every launch: a pinned shortcut goes by it.
        assertEquals(kept.id, presets(listOf(wild)).single().id)
        assertEquals("kept", presets(listOf(wild.copy(id = "kept"))).single().id)
    }

    // ---- Omni

    @Test
    fun `an Omni setup from outside is held, and still has a game and a round`() {
        val wild = OmniSettings(
            numberOfPlayers = 1_000_000, playerColors = List(500) { 0xFF000000 },
            globalDurationMs = huge, gameDurationMs = -1,
            interTurnPauseMs = huge, interRoundPauseMs = -1, interGamePauseMs = huge, launchCountdownMs = -1,
            games = List(500) { OmniGameSettings(name = "g".repeat(100_000), durationMs = huge, rounds = List(500) { OmniRoundSettings(durationMs = huge, turnDurationMs = -1) }) },
        )
        val kept = sanitizeImportedOmniSettings(wild)

        assertEquals(20, kept.numberOfPlayers)
        assertEquals(20, kept.playerColors.size)
        assertEquals(MAX_IMPORTED_DURATION_MS, kept.globalDurationMs)
        assertEquals(0, kept.gameDurationMs)
        assertEquals(MAX_IMPORTED_DURATION_MS, kept.interTurnPauseMs)
        assertEquals(0, kept.interRoundPauseMs)
        assertEquals(MAX_IMPORTED_DURATION_MS, kept.interGamePauseMs)
        assertEquals(0, kept.launchCountdownMs)
        assertEquals(MAX_IMPORTED_PERIODS, kept.games.size)
        kept.games.forEach { game ->
            assertTrue(game.name.length < 100_000)
            assertEquals(MAX_IMPORTED_DURATION_MS, game.durationMs)
            assertEquals(MAX_IMPORTED_PERIODS, game.rounds.size)
            assertTrue(game.rounds.all { it.durationMs == MAX_IMPORTED_DURATION_MS && it.turnDurationMs == 0L })
        }
        assertEquals(1, sanitizeImportedOmniSettings(OmniSettings(numberOfPlayers = -3)).numberOfPlayers)
        // What is left plays: a long tick through it ends somewhere, and throws nothing.
        val state = OmniState(isRunning = true)
        computeOmniTicks(state, 3_600_000, kept)
    }

    // ---- The log's last places

    @Test
    fun `a game at its event cap still has room for how it ended`() {
        fun event(type: String, detail: String? = null) = GameEvent(eventType = type, detail = detail)
        val nearlyFull = MAX_IMPORTED_EVENTS_PER_LOG - ENDING_EVENTS_HEADROOM

        assertTrue(eventFitsLog(nearlyFull - 1, event("MOVE")))
        assertFalse(eventFitsLog(nearlyFull, event("MOVE")))
        assertFalse(eventFitsLog(nearlyFull, event("PHASE", "Opening")))
        listOf(event("FLAG"), event("RESET"), event("PHASE", "Finished")).forEach {
            assertTrue(eventFitsLog(nearlyFull, it))
            assertTrue(eventFitsLog(MAX_IMPORTED_EVENTS_PER_LOG - 1, it))
            assertFalse(eventFitsLog(MAX_IMPORTED_EVENTS_PER_LOG, it))
        }
    }
}
