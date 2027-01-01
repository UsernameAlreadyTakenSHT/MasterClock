package com.masterclock.app.logic

import com.masterclock.app.data.decodeStoredNotebook
import com.masterclock.app.data.decodeStoredSettings
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.random.Random

/**
 * Files nobody wrote by hand: thousands of them, drawn by [wildJson] from the stored types, each
 * seeded so that a failure names the file that made it.
 *
 * The import's tests each aim a file at one bound, the one somebody thought of. These ask the
 * question the other way round: whatever the file says, is everything kept within every bound, and
 * does a clock run on it? A file is refused or it is read; being read, nothing in it is out of
 * range. An Error -- the heap, the stack -- is never caught here, so either one fails the test.
 */
class ImportFuzzTest {

    @get:Rule val folder = TemporaryFolder()

    private val files = 1_200
    private val durations = 0L..MAX_IMPORTED_DURATION_MS

    private fun wildPackage(seed: Int): JsonObject = wildJson(SharePackage.serializer().descriptor, Random(seed)).let {
        // A package is an object: the few that are not are refused at once, and say nothing.
        it as? JsonObject ?: JsonObject(emptyMap())
    }

    private fun assertPlayerKept(where: String, p: PlayerSettings) {
        listOf(
            p.initialTimeMs, p.moveTimeMs, p.incrementMs, p.timeCapMs, p.byoyomiTimeMs, p.randomMinTimeMs, p.randomMaxTimeMs,
            p.randomMinIncMs, p.randomMaxIncMs, p.gongReflectionMs, p.gongMoveMs, p.fastMoveGracePeriodMs, p.fastMoveFastPeriodMs,
            p.fastMoveShrinkDecrementMs, p.fastMoveShrinkFloorMs,
        ).forEachIndexed { i, ms -> assertTrue("$where: duration $i is $ms", ms in durations) }
        assertTrue("$where: random times", p.randomMinTimeMs <= p.randomMaxTimeMs)
        assertTrue("$where: random increments", p.randomMinIncMs <= p.randomMaxIncMs)
        assertTrue("$where: byoyomi periods", p.byoyomiPeriods in 0..MAX_BYOYOMI_COUNT)
        assertTrue("$where: byoyomi progression", p.byoyomiProgression in 0..MAX_BYOYOMI_COUNT)
        assertTrue("$where: max moves", p.maxMoves in 0..MAX_FIDE_MOVES)
        assertTrue("$where: rates", p.fastMoveAccelRate in 0f..MAX_FAST_MOVE_RATE && p.fastMoveFullAccelRate in 0f..MAX_FAST_MOVE_RATE)
        assertTrue("$where: phases", p.phases.size in 1..MAX_IMPORTED_PERIODS && p.phases.all { it.timeMs in durations && it.name.length <= MAX_NOTE_TITLE_CHARS })
        assertTrue("$where: periods", p.fidePeriods.size in 1..MAX_IMPORTED_PERIODS)
        assertTrue("$where: a period", p.fidePeriods.all { it.timeMs in durations && it.incrementMs in durations && it.movesToNext in 0..MAX_FIDE_MOVES })
    }

    private fun assertSettingsKept(where: String, s: ChessClockSettings) {
        assertTrue("$where: players", s.numberOfPlayers in 2..4)
        assertTrue("$where: own settings for more than two", !s.differentSettingsPerPlayer || s.numberOfPlayers == 2)
        assertTrue("$where: seats", s.playerMapping.size == 4 && s.playerMapping.all { it in 1..4 })
        assertTrue("$where: flag cap", s.flagCapMs in durations)
        assertTrue("$where: pause between phases", s.pauseBetweenPhasesMs in durations)
        assertTrue("$where: volumes", s.soundsVolume in 0f..1f && s.voiceVolume in 0f..1f)
        assertTrue("$where: history limit ${s.logHistoryLimit}", s.logHistoryLimit == -1 || s.logHistoryLimit in 1..MAX_UNLIMITED_HISTORY)
        // No grant was given, so no sound from outside is kept.
        listOf(s.customGongUri, s.customBeepUri, s.customFinalBeepUri, s.customSwitchUri).forEach { assertNull(where, it) }
        listOf(s.main, s.p1Custom, s.p2Custom, s.p3Custom, s.p4Custom).forEachIndexed { i, p -> assertPlayerKept("$where, player settings $i", p) }
        listOf(s.p2Custom, s.p3Custom, s.p4Custom).forEach { assertEquals("$where: one mode for the table", s.p1Custom.mode, it.mode) }

        assertTrue("$where: notes", s.notebookNotes.size <= MAX_NOTEBOOK_NOTES)
        val home = folder.root.canonicalPath
        s.notebookNotes.forEach { note ->
            assertTrue("$where: a title", note.title.length <= MAX_NOTE_TITLE_CHARS)
            assertTrue("$where: a text", note.content.length <= MAX_NOTE_CONTENT_CHARS)
            assertTrue("$where: formatting past the text", note.richSpans.all { it.start >= 0 && it.end <= note.content.length && it.start <= it.end })
            assertEquals("$where: a board", note.boardVariant.squareCount, note.boardPosition.size)
            listOf(note.audioPath, note.imagePath, note.videoPath).forEach { path ->
                assertTrue("$where: media at $path", path == null || path.startsWith(home))
            }
            assertTrue("$where: strokes", note.drawingPaths.size <= MAX_DRAWING_PATHS)
            assertTrue("$where: a canvas", note.drawingWidth.isFinite() && note.drawingHeight.isFinite() && note.drawingWidth >= 0f && note.drawingHeight >= 0f)
            note.drawingPaths.forEach { stroke ->
                assertTrue("$where: points", stroke.points.size <= MAX_DRAWING_POINTS)
                assertTrue("$where: a point", stroke.points.all { (x, y) -> x.isFinite() && y.isFinite() })
                assertTrue("$where: a width", stroke.strokeWidth in 0.5f..200f)
                assertTrue("$where: a shape", stroke.shape in DrawingShape.KNOWN)
            }
        }
    }

    private fun assertLogKept(where: String, log: GameLog) {
        assertTrue("$where: events", log.events.size <= MAX_IMPORTED_EVENTS_PER_LOG)
        assertTrue("$where: a start in the future", log.startTime in 0..System.currentTimeMillis())
        log.events.forEach { event ->
            assertTrue("$where: a player", event.playerIndex == null || event.playerIndex in 1..4)
            assertTrue("$where: a time", (event.timeRemainingMs ?: 0) in durations && (event.timeSpentMs ?: 0) in durations)
            assertTrue("$where: a move count", (event.moveCount ?: 0) in 0..MAX_IMPORTED_EVENTS_PER_LOG)
        }
        assertTrue("$where: starting clocks", log.initialPlayerStates.isEmpty() || log.initialPlayerStates.size == log.settings.numberOfPlayers)
        log.initialPlayerStates.forEachIndexed { i, state ->
            val own = log.settings.playerSettings(i + 1)
            assertTrue("$where: a phase that is not there", state.currentPhaseIndex in own.phases.indices)
            assertTrue("$where: a period that is not there", state.currentPeriodIndex in own.fidePeriods.indices)
            assertTrue("$where: a starting time", state.timeRemainingMs in durations && state.secondaryTimeMs in durations)
            assertTrue("$where: a game lost before it starts", !state.isOutOfTime && !state.hasFlagged && !state.isNegative)
        }
    }

    private fun assertOmniKept(where: String, omni: OmniSettings) {
        assertTrue("$where: players", omni.numberOfPlayers in 1..20)
        assertTrue("$where: games", omni.games.size in 1..MAX_IMPORTED_PERIODS)
        assertTrue("$where: rounds", omni.games.all { it.rounds.size in 1..MAX_IMPORTED_PERIODS })
        val times = listOf(omni.globalDurationMs, omni.gameDurationMs, omni.interTurnPauseMs, omni.interRoundPauseMs, omni.interGamePauseMs, omni.launchCountdownMs) +
            omni.games.flatMap { game ->
                listOf(game.durationMs) + game.rounds.flatMap { round ->
                    listOf(round.durationMs, round.turnDurationMs) + round.fixedTurnPhases.map { it.durationMs } +
                        round.customTurns.flatMap { turn -> listOf(turn.durationMs) + turn.phases.map { it.durationMs } }
                }
            }
        assertTrue("$where: a duration", times.all { it in durations })
    }

    private fun kept(settings: ChessClockSettings) = sanitizeSettingsIn(folder.root, settings, freshNoteIds = true, grants = emptySet())

    /** Every part of [pkg] as the import keeps it, each held to its bounds. */
    private fun assertPackageKept(where: String, pkg: SharePackage): ChessClockSettings {
        val settings = kept(pkg.settings)
        assertSettingsKept(where, settings)
        // The stored settings go through the pass again at every launch, and must come out as they went in.
        assertEquals("$where: kept differently a second time", settings, sanitizeSettingsIn(folder.root, settings, freshNoteIds = false, grants = emptySet()))

        pkg.logs?.forEachIndexed { i, log ->
            val game = sanitizeImportedLog(log.copy(settings = kept(log.settings).copy(notebookNotes = emptyList()), imported = true))
            assertSettingsKept("$where, game $i", game.settings)
            assertLogKept("$where, game $i", game)
        }
        pkg.scoreboard?.let { sanitizeImportedScoreboard(it) }?.let { board ->
            assertTrue("$where: scoreboard games", board.games.size <= MAX_SCOREBOARD_GAMES)
            assertTrue("$where: scoreboard text", (board.games.map { it.result } + board.player1Name + board.player2Name).all { it.length <= MAX_SCOREBOARD_TEXT_CHARS })
            assertEquals("$where: two scoreboard games under one id", board.games.size, board.games.map { it.id }.toSet().size)
        }
        pkg.customPresets?.let { sanitizeImportedPresetsIn(folder.root, emptySet(), it, cap = 500) }?.forEachIndexed { i, preset ->
            assertTrue("$where: preset $i's name", preset.name.isNotBlank() && preset.name.length <= MAX_PRESET_NAME_CHARS)
            assertTrue("$where: preset $i's notebook", preset.settings.notebookNotes.isEmpty())
            assertSettingsKept("$where, preset $i", preset.settings)
        }
        pkg.omniSettings?.let { sanitizeImportedOmniSettings(it) }?.let { omni ->
            assertOmniKept(where, omni)
            assertEquals("$where: Omni kept differently a second time", omni, sanitizeImportedOmniSettings(omni))
        }
        return settings
    }

    @Test
    fun `whatever a settings file says, what is kept is within bounds and a clock runs on it`() {
        var read = 0
        for (seed in 0 until files) {
            val where = "file $seed"
            val text = wildPackage(seed).toString()
            // Refused is an answer. An Error is not an Exception, and stops the test here.
            val pkg = try { decodeSharePackage(text) } catch (_: Exception) { continue }
            read++
            val settings = assertPackageKept(where, pkg)

            val sim = ClockSim(settings)
            val r = Random(seed)
            repeat(40) { randomSimAction(r, sim).applyTo(sim) }
            assertEquals("$where: clocks", settings.numberOfPlayers, sim.state.players.size)
            sim.state.players.forEach { assertTrue("$where: a clock at ${it.timeRemainingMs}", abs(it.timeRemainingMs) <= 100 * MAX_IMPORTED_DURATION_MS) }
        }
        // Most are read: were they nearly all refused, the bounds above would have been asked of nothing.
        assertTrue("only $read of $files files were read", read >= files / 2)
    }

    @Test
    fun `a file cut anywhere is refused or read, never more`() {
        val r = Random(7)
        repeat(300) { seed ->
            val whole = wildPackage(seed).toString()
            val text = whole.take(r.nextInt(whole.length + 1))
            val pkg = try { decodeSharePackage(text) } catch (_: Exception) { return@repeat }
            assertPackageKept("file $seed cut at ${text.length}", pkg)
        }
    }

    @Test
    fun `whatever a backup holds, it is refused or kept within bounds`() {
        var read = 0
        repeat(300) { seed ->
            val r = Random(seed)
            val pkg = wildPackage(seed)
            val bytes = ByteArrayOutputStream().also { out ->
                ZipOutputStream(out).use { zip ->
                    mapOf("settings.json" to "settings", "logs.json" to "logs", "scoreboard.json" to "scoreboard", "presets.json" to "customPresets", "omni.json" to "omniSettings")
                        .forEach { (entry, part) ->
                            val content = pkg[part]?.toString() ?: return@forEach
                            zip.putNextEntry(ZipEntry(entry))
                            // One part in ten cut short: the others are still to be read.
                            zip.write((if (r.nextInt(10) == 0) content.take(r.nextInt(content.length + 1)) else content).toByteArray())
                            zip.closeEntry()
                        }
                }
            }.toByteArray()
            // Every third archive damaged as well: a few bytes changed anywhere in it.
            if (seed % 3 == 0) repeat(r.nextInt(1, 6)) { bytes[r.nextInt(bytes.size)] = r.nextInt(256).toByte() }

            val restored = try { ZipBackupManager.extractBackup { bytes.inputStream() } } catch (_: Exception) { return@repeat }
            read++
            assertPackageKept("backup $seed", restored)
        }
        assertTrue("only $read of 300 backups were read", read >= 100)
    }

    @Test
    fun `whatever the store holds, the settings and the notebook are read`() {
        // These two never refuse: what cannot be read is left out and the rest kept, so that one
        // value a build does not know costs no one their notebook.
        val r = Random(11)
        repeat(600) { seed ->
            val settings = wildJson(ChessClockSettings.serializer().descriptor, Random(seed)).toString()
            val notes = wildJson(ListSerializer(NotebookNote.serializer()).descriptor, Random(seed)).toString()
            for (text in listOf(settings, settings.take(r.nextInt(settings.length + 1)), notes, notes.take(r.nextInt(notes.length + 1)), "", "null", "[]", "7")) {
                val stored = sanitizeSettingsIn(folder.root, decodeStoredSettings(text), freshNoteIds = false, grants = emptySet())
                assertSettingsKept("stored settings $seed", stored)
                assertTrue(decodeStoredNotebook(text).size <= 700)
            }
            // A setting that can be read is: the one beside it that cannot does not take it along.
            val fields = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(settings).jsonObject }.getOrNull() ?: return@repeat
            val players = (fields["numberOfPlayers"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: return@repeat
            val broken = JsonObject(fields + ("flagBehavior" to JsonObject(emptyMap()))).toString()
            assertEquals("stored settings $seed", players, decodeStoredSettings(broken).numberOfPlayers)
        }
    }
}
