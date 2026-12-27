package com.masterclock.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.masterclock.app.data.GameDatabase
import com.masterclock.app.logic.ChessClockSettings
import com.masterclock.app.logic.NotebookNote
import com.masterclock.app.logic.PlayerSettings
import com.masterclock.app.logic.TimerMode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The history of an install from before version 4 of the database, opened by this one. The file is
 * written as version 3 wrote it -- its schema is `core/schemas/.../3.json` -- and read through the
 * app's own database, so the migration that runs is the one a player's phone runs at the update.
 * A step without a migration empties the history without a word, which is what this is here to catch.
 */
class DatabaseMigrationTest {

    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The database is one object for the process, and an earlier class may have opened it: it is
     * closed and forgotten, so that the next read opens the file this test wrote.
     */
    private fun forgetTheOpenDatabase() {
        val field = GameDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }
        (field.get(null) as GameDatabase?)?.close()
        field.set(null, null)
    }

    private fun writeVersionThree(rows: List<Triple<String, Long, String>>) {
        app.deleteDatabase(NAME)
        SQLiteDatabase.openOrCreateDatabase(app.getDatabasePath(NAME).apply { parentFile?.mkdirs() }, null).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS `game_logs` (`id` TEXT NOT NULL, `startTime` INTEGER NOT NULL, `settingsJson` TEXT NOT NULL, `eventsJson` TEXT NOT NULL, `initialStatesJson` TEXT, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `saved_clocks` (`id` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL, `settingsJson` TEXT NOT NULL, `stateJson` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'a5f81f7a30bfab208a8004d02b1d618e')")
            for ((id, start, settings) in rows) {
                db.insert("game_logs", null, ContentValues().apply {
                    put("id", id); put("startTime", start); put("settingsJson", settings); put("eventsJson", "[]")
                })
            }
            db.version = 3
        }
    }

    @Before
    fun startFromNoOpenDatabase() = forgetTheOpenDatabase()

    /** The classes after this one get an empty history, as each of them expects to make its own. */
    @After
    fun leaveAnEmptyHistory() {
        runBlocking { GameDatabase.getDatabase(app).gameLogDao().clearAllLogs() }
    }

    @Test
    fun theHistoryOfVersionThreeIsKeptAndItsNotebooksAreTakenOut() {
        val plain = ChessClockSettings(main = PlayerSettings(mode = TimerMode.FISCHER, initialTimeMs = 180_000, incrementMs = 2_000))
        val withNotebook = plain.copy(notebookNotes = listOf(NotebookNote(title = "Opening ideas", content = "x".repeat(5_000))))
        val unreadable = "{\"notebookNotes\": this is not what a version wrote"
        writeVersionThree(
            listOf(
                Triple("plain", 3_000L, json.encodeToString(plain)),
                Triple("notebook", 2_000L, json.encodeToString(withNotebook)),
                Triple("unreadable", 1_000L, unreadable),
            ),
        )

        val dao = GameDatabase.getDatabase(app).gameLogDao()
        val logs = runBlocking { dao.getRecentLogs(10) }

        assertEquals("a game was lost at the update", listOf("plain", "notebook", "unreadable"), logs.map { it.id })
        assertTrue("a game played here came out marked as imported", logs.none { it.imported })

        val kept = json.decodeFromString<ChessClockSettings>(logs[1].settingsJson)
        assertTrue("the game still carries the notebook", kept.notebookNotes.isEmpty())
        assertFalse("the note's text is still in the row", logs[1].settingsJson.contains("Opening ideas"))
        assertEquals("the game's own clock was changed with it", plain.main, kept.main)
        assertEquals(json.encodeToString(plain), logs[0].settingsJson)
        // A row the migration cannot read is left as it was, and does not stop the others.
        assertEquals(unreadable, logs[2].settingsJson)

        // The file is a version 4 one from here on.
        assertNotNull(runBlocking { dao.getLog("plain") })
        assertEquals(4, SQLiteDatabase.openDatabase(app.getDatabasePath(NAME).path, null, SQLiteDatabase.OPEN_READONLY).use { it.version })
    }

    private companion object {
        const val NAME = "game_database"
    }
}
