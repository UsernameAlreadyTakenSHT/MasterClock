package com.masterclock.app.logic

import com.masterclock.app.data.storedJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * What earlier versions wrote, read by this one: a settings file, a backup, a game left running and
 * an Omni session, as 0.8.0, 0.8.13, 0.8.30, 0.8.46 and 0.8.54 had them.
 *
 * Every other test writes and reads with the same build, so none of them can see a file stop being
 * read: a field renamed, a type changed, a part moved. Someone's backup is from the version they had
 * when they made it.
 *
 * The files are in `core/src/test/resources/exports`, one per version, each holding the three under
 * `package`, `savedGame` and `omniSession`. That of 0.8.54 was read off that build's own
 * serializers, with every field written, those a real file leaves out for being at their default
 * among them. The others are the same values, cut down to the fields and the enum values each
 * version's source declares -- not written by those builds, which would have to be built again. A new file is worth adding when a release changes what is
 * stored; the old ones are never regenerated, which is the point of them.
 */
class OldExportsTest {

    @get:Rule val folder = TemporaryFolder()

    /** Since the first release whose names are today's. 0.8.0 is apart, below. */
    private val versions = listOf("v0.8.13", "v0.8.30", "v0.8.46", "v0.8.54")

    private val everyField = Json { encodeDefaults = true }

    private fun written(version: String): JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/exports/$version.json")!!.readText()).jsonObject

    /**
     * Fails unless [read] says everything [written] does. What [read] has besides is what the
     * version did not have yet, at its default.
     */
    private fun assertKept(path: String, written: JsonElement, read: JsonElement?) {
        when (written) {
            is JsonObject -> {
                assertTrue("$path is no longer an object", read is JsonObject)
                written.forEach { (key, value) ->
                    assertTrue("$path.$key is no longer read", key in (read as JsonObject))
                    assertKept("$path.$key", value, read[key])
                }
            }
            is JsonArray -> {
                assertTrue("$path is no longer a list", read is JsonArray)
                assertEquals("$path: elements read", written.size, (read as JsonArray).size)
                written.forEachIndexed { i, value -> assertKept("$path[$i]", value, read[i]) }
            }
            is JsonNull -> assertEquals(path, written, read)
            is JsonPrimitive -> {
                assertTrue("$path is no longer a single value", read is JsonPrimitive && read !is JsonNull)
                read as JsonPrimitive
                assertEquals("$path: text or not", written.isString, read.isString)
                // A number by its value: 12 and 12.0 are the same one.
                val number = written.content.toDoubleOrNull()
                if (number != null && !written.isString) assertEquals(path, number, read.content.toDouble(), 0.0)
                else assertEquals(path, written.content, read.content)
            }
        }
    }

    private fun assertPackageKept(version: String, written: JsonElement, read: SharePackage) =
        assertKept(version, written, everyField.encodeToJsonElement(SharePackage.serializer(), read))

    /** The archive a full backup is: each part of [pkg] under the name it has always had. */
    private fun backupOf(pkg: JsonObject): File {
        val file = folder.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            mapOf(
                "settings.json" to "settings", "logs.json" to "logs", "scoreboard.json" to "scoreboard",
                "presets.json" to "customPresets", "omni.json" to "omniSettings",
            ).forEach { (entry, part) ->
                val content = pkg[part] ?: return@forEach
                zip.putNextEntry(ZipEntry(entry))
                zip.write(content.toString().toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    @Test
    fun `each file holds what it is read for`() {
        // The checks below go through what a file says: one that said nothing would pass them all.
        for (version in versions + "v0.8.0") {
            val file = written(version)
            val pkg = file.getValue("package").jsonObject
            assertTrue("$version: settings", pkg.getValue("settings").jsonObject.size >= 60)
            assertTrue("$version: a game with its moves", (pkg.getValue("logs") as JsonArray).first().jsonObject.getValue("events") is JsonArray)
            assertTrue("$version: a scoreboard", pkg.getValue("scoreboard").jsonObject.getValue("games") is JsonArray)
            assertTrue("$version: a note", pkg.getValue("settings").jsonObject.getValue("notebookNotes") is JsonArray)
            assertTrue("$version: a game left running", file.getValue("savedGame").jsonObject.getValue("players") is JsonArray)
            assertTrue("$version: an Omni session", file.getValue("omniSession").jsonObject.size >= 15)
        }
        // And the newest holds every part there is, the presets and Omni a backup carries among them.
        val newest = written(versions.last()).getValue("package").jsonObject
        assertEquals(SharePackage.serializer().descriptor.elementsCount, newest.size)
        assertTrue(newest.getValue("settings").jsonObject.size >= 71)
    }

    @Test
    fun `a settings file of each version is read whole`() {
        for (version in versions) {
            val pkg = written(version).getValue("package")
            assertPackageKept(version, pkg, decodeSharePackage(pkg.toString()))
        }
    }

    @Test
    fun `a backup of each version is read whole`() {
        for (version in versions) {
            val pkg = written(version).getValue("package").jsonObject
            assertPackageKept(version, pkg, ZipBackupManager.extractBackup(backupOf(pkg)))
        }
    }

    @Test
    fun `a game left running by each version is read whole`() {
        for (version in versions) {
            val game = written(version).getValue("savedGame")
            val read = storedJson.decodeFromString(ChessClockStateProxy.serializer(), game.toString())
            assertKept(version, game, everyField.encodeToJsonElement(ChessClockStateProxy.serializer(), read))
        }
    }

    @Test
    fun `an Omni session left by each version is read whole`() {
        for (version in versions) {
            val session = written(version).getValue("omniSession")
            val read = storedJson.decodeFromString(OmniState.serializer(), session.toString())
            assertKept(version, session, everyField.encodeToJsonElement(OmniState.serializer(), read))
        }
    }

    @Test
    fun `what the import keeps of each version is kept the same a second time`() {
        // The stored settings go through the same pass at every launch: one that moved a value again
        // would move it at each start.
        for (version in versions) {
            val pkg = decodeSharePackage(written(version).getValue("package").toString())
            val once = sanitizeSettingsIn(folder.root, pkg.settings, freshNoteIds = false, grants = emptySet())
            assertEquals(version, once, sanitizeSettingsIn(folder.root, once, freshNoteIds = false, grants = emptySet()))
            assertEquals(playerCountKept(pkg.settings.numberOfPlayers), once.numberOfPlayers)
            val omni = sanitizeImportedOmniSettings(pkg.omniSettings ?: continue)
            assertEquals(version, omni, sanitizeImportedOmniSettings(omni))
        }
    }

    /**
     * 0.8.0 is read, with the two things it named otherwise lost: its `actionColor`, which nothing
     * reads any more, and Fischer, which it spelled `FISHER` and which is read as the default mode.
     * Written down rather than hidden: it is the one rename there has been, and what one costs.
     */
    @Test
    fun `the first version's file is read, but for the two names it had alone`() {
        val pkg = written("v0.8.0").getValue("package").jsonObject
        val settings = pkg.getValue("settings").jsonObject
        assertEquals("FISHER", (settings.getValue("main").jsonObject.getValue("mode") as JsonPrimitive).content)
        assertTrue("actionColor" in settings)

        val read = decodeSharePackage(pkg.toString())
        assertEquals(PlayerSettings().mode, read.settings.main.mode)

        val known = JsonObject(pkg + ("settings" to JsonObject(
            settings - "actionColor" + ("main" to JsonObject(settings.getValue("main").jsonObject - "mode"))
        )))
        assertPackageKept("v0.8.0", known, read)
        assertPackageKept("v0.8.0 backup", known, ZipBackupManager.extractBackup(backupOf(pkg)))
    }
}
