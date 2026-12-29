package com.masterclock.app.logic

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** A settings/share file was larger than [MAX_IMPORT_TEXT_BYTES]. */
class ImportTooLargeException(message: String) : IOException(message)

/**
 * Ceiling for a settings or share JSON file.
 *
 * A real export is a few kilobytes; 10 MB is far past any legitimate one while staying well under
 * what the heap can hold. The ZIP path has had its own limits since the zip-bomb fix, but the plain
 * JSON path read the whole stream with readText() and no bound at all, so picking a large file was
 * an out-of-memory crash.
 */
const val MAX_IMPORT_TEXT_BYTES = 10L * 1024 * 1024

/**
 * Reads [input] as UTF-8 text, refusing anything past [maxBytes].
 *
 * Counts bytes actually read rather than asking the stream how long it is: a content:// provider
 * reports whatever size it likes, and that number is exactly as untrusted as the data behind it.
 */
fun readImportText(input: InputStream, maxBytes: Long = MAX_IMPORT_TEXT_BYTES): String {
    // Bytes are collected first and decoded once at the end. Decoding each chunk as it arrives
    // would corrupt any multi-byte character that straddles a chunk boundary, which player names
    // and note text can easily contain.
    val buffer = ByteArrayOutputStream()
    val chunk = ByteArray(8192)
    var total = 0L
    while (true) {
        val read = input.read(chunk)
        if (read == -1) break
        total += read
        if (total > maxBytes) {
            throw ImportTooLargeException("Import file exceeds the $maxBytes byte limit")
        }
        buffer.write(chunk, 0, read)
    }
    return buffer.toString(Charsets.UTF_8.name())
}

/** A file was valid JSON but held nothing this app recognises, so it is not a MasterClock export. */
class NotASettingsFileException(message: String) : IOException(message)

/**
 * The decoder every import reads with: a settings file, a QR code, a backup.
 *
 * coerceInputValues, as the store already reads with: a file from a newer version can carry an
 * enum value this one does not know -- a new mode, a new kind of note -- and without it that one
 * value failed the whole file. A field that has a default takes it instead.
 */
internal val importJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

/**
 * Each element of a JSON array that decodes, the others left out; null when there is no array.
 *
 * A list decoded whole is lost whole: one game or preset this version cannot read took every other
 * one with it -- in a backup, under "Import successful".
 */
internal fun <T> decodeEach(serializer: KSerializer<T>, element: JsonElement?): List<T>? =
    (element as? JsonArray)?.mapNotNull { item -> runCatching { importJson.decodeFromJsonElement(serializer, item) }.getOrNull() }

/** One optional part of a package, or null when it is missing or cannot be read. */
private fun <T> decodeOptional(serializer: KSerializer<T>, element: JsonElement?): T? =
    element?.let { runCatching { importJson.decodeFromJsonElement(serializer, it) }.getOrNull() }

/**
 * A share package, its parts read one by one: the settings must decode, and the rest -- the games,
 * the scoreboard, the presets, Omni -- each drop out on their own, element by element for the lists.
 */
private fun decodeSharePackageObject(root: JsonObject): SharePackage = SharePackage(
    settings = importJson.decodeFromJsonElement(ChessClockSettings.serializer(), root.getValue("settings")),
    logs = decodeEach(GameLog.serializer(), root["logs"]),
    scoreboard = decodeOptional(ScoreboardSession.serializer(), root["scoreboard"]),
    customPresets = decodeEach(SavedPreset.serializer(), root["customPresets"]),
    omniSettings = decodeOptional(OmniSettings.serializer(), root["omniSettings"]),
)

/**
 * The property names [ChessClockSettings] actually declares, read off the serializer so the set
 * cannot drift as fields are added or renamed.
 */
@OptIn(ExperimentalSerializationApi::class)
internal val settingsFieldNames: Set<String> =
    ChessClockSettings.serializer().descriptor.elementNames.toSet()

/**
 * Decodes an imported settings file, in either the current or the legacy bare-settings format.
 *
 * The point of doing it here rather than at each call site is the second half. Every field of
 * [ChessClockSettings] has a default and the decoder ignores unknown keys, so decoding straight
 * into it accepted *any* JSON object: a package.json, an exported contacts file, `{"a":1}`. Each
 * import screen then persisted the resulting all-defaults settings and reported "Import
 * successful", and because the notebook lives inside [ChessClockSettings], the price of picking the
 * wrong file in the document picker was every note and drawing the user had.
 *
 * So a legacy file now has to carry at least one field this app knows. The import chain had been
 * hardened against hostile content and never against irrelevant content -- and irrelevant content
 * is the one an ordinary mis-tap reaches.
 */
fun decodeSharePackage(content: String): SharePackage {
    val root = importJson.parseToJsonElement(content) as? JsonObject
        ?: throw NotASettingsFileException("Import file is not a JSON object")

    // The current format, held to the same test as the legacy one below: any object under a
    // "settings" key decodes, every field having a default, so another app's {"settings": {...}}
    // used to come through as factory settings and "Import successful". Empty is allowed -- it is
    // what this app writes for settings left entirely at their defaults. A failure falls through
    // rather than aborting, so a legacy file that carries a "settings" field of its own is still
    // read below.
    val wrapped = root["settings"] as? JsonObject
    if (wrapped != null && (wrapped.isEmpty() || wrapped.keys.any { it in settingsFieldNames })) {
        runCatching { decodeSharePackageObject(root) }
            .onSuccess { return it }
    }

    if (root.keys.none { it in settingsFieldNames }) {
        throw NotASettingsFileException("Import file holds no MasterClock settings")
    }
    return SharePackage(settings = importJson.decodeFromJsonElement(ChessClockSettings.serializer(), root))
}

/**
 * What an export or a share holds. Photos and voice notes only travel in the media backup, so a
 * notebook goes as its text notes; without the games, nothing of the notebook or the scoreboard goes.
 *
 * It lived in MainActivity, out of reach of any test: the interface test built its own package, and
 * a change to what an export holds passed it unseen.
 */
fun sharePackageOf(snapshot: ExportSnapshot, includeLogs: Boolean): SharePackage =
    if (includeLogs) {
        SharePackage(
            settings = snapshot.settings.copy(
                notebookNotes = snapshot.settings.notebookNotes.filter { note -> note.type == NotebookNoteType.TEXT }
            ),
            logs = snapshot.logs,
            scoreboard = snapshot.scoreboard,
        )
    } else {
        SharePackage(settings = snapshot.settings.copy(notebookNotes = emptyList()), logs = null, scoreboard = null)
    }

private val exportJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

/**
 * [pkg] as the file an export or a share writes. Refused past what the import reads, which this wrote
 * whatever the history came to: some five hundred games made a file "Export successful" had produced
 * and the import then refused.
 */
fun encodeSharePackage(pkg: SharePackage): ByteArray {
    val bytes = exportJson.encodeToString(SharePackage.serializer(), pkg).toByteArray()
    if (bytes.size > MAX_IMPORT_TEXT_BYTES) throw ImportTooLargeException("Settings file would be too large to import")
    return bytes
}

/**
 * [this] for someone else's device: without the custom sounds. Each is a document URI, which
 * commonly spells out the folder and the file's name on the sender's storage, and the receiver can
 * do nothing with it, having no grant -- its import drops them. An export kept for oneself, and the
 * full backup, go on carrying them.
 *
 * In the games too. Each game keeps the settings it was played with, sounds included, and only the
 * package's own settings were cleared: a share with its games sent the locations all the same, once
 * a game, while the notes of 0.8.46 said no shared file carried them.
 */
fun SharePackage.forSomeoneElse(): SharePackage = copy(
    settings = settings.withoutCustomSounds(),
    logs = logs?.map { it.copy(settings = it.settings.withoutCustomSounds()) },
)

private fun ChessClockSettings.withoutCustomSounds(): ChessClockSettings =
    copy(customGongUri = null, customBeepUri = null, customFinalBeepUri = null, customSwitchUri = null)
