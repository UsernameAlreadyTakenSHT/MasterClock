package com.masterclock.app.logic

import android.util.Log
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.ZipInputStream

/** A backup archive violated one of [ZipBackupManager]'s size/entry-count limits. */
class ZipBackupTooLargeException(message: String) : IOException(message)

object ZipBackupManager {
    private const val STAGING_PREFIX = "restore_staging"
    private const val STALE_STAGING_MS = 60 * 60 * 1000L

    // The import decoder, written with as well: one configuration both ways.
    private val json = importJson

    private const val SETTINGS_ENTRY = "settings.json"
    private const val LOGS_ENTRY = "logs.json"
    private const val SCOREBOARD_ENTRY = "scoreboard.json"
    private const val PRESETS_ENTRY = "presets.json"
    private const val OMNI_ENTRY = "omni.json"

    /**
     * Where the notebook's own media files sit in the archive, under their own file names.
     *
     * The backup used to hold the three JSON entries and nothing else, while the screen offering it
     * said it held the audio and image files too. Restored onto a new phone, every photo, recording
     * and video note came back pointing at a file that did not exist.
     */
    private const val MEDIA_PREFIX = "media/"

    /**
     * The only JSON entries a backup carries; an archive's other entries are skipped unread.
     *
     * The name used to be examined only after the entry had already been buffered in full, so an
     * archive padded with entries this parser was never going to look at still cost the heap in
     * full -- and at the per-entry ceiling, decoding one of those buffers into a String could
     * exhaust it outright.
     */
    private val KNOWN_ENTRIES = setOf(SETTINGS_ENTRY, LOGS_ENTRY, SCOREBOARD_ENTRY, PRESETS_ENTRY, OMNI_ENTRY)

    /**
     * The game history past its first part: logs-1.json, logs-2.json and on. It was one entry, and
     * one entry is held to [MAX_ENTRY_SIZE_BYTES]: about a thousand games filled it, and the backup
     * was written -- "Backup successful" -- and then refused whole by its own import. Parts of at
     * most [LOGS_CHUNK_BYTES] each keep any history inside the per-entry limit. An older version
     * reads logs.json alone, and restores the first part.
     */
    private val LOGS_PART = Regex("""logs-[0-9]{1,4}\.json""")
    const val LOGS_CHUNK_BYTES = 8L * 1024 * 1024

    // Defends against zip bombs: a small compressed file can decompress to gigabytes. entry.size
    // (the declared uncompressed size in the zip header) is attacker-controlled and not trustworthy,
    // so these limits are enforced by counting actual bytes read during decompression.
    //
    // They stay deliberately generous. A legitimate backup has no principled ceiling -- with
    // logHistoryLimit set to -1 the game history is unlimited, and notebook drawings ride along in
    // settings.json -- so a tighter limit would start refusing long-running users their own
    // backups, which is a worse failure than the one being defended against here.
    private const val MAX_ENTRY_SIZE_BYTES = 20L * 1024 * 1024 // 20 MB per entry
    // Across the whole archive. 50 MB, before the history was split into parts, which then had to
    // fit in it too: ten thousand games -- the most an import takes -- run to a couple of hundred.
    private const val MAX_TOTAL_SIZE_BYTES = 256L * 1024 * 1024

    // Media has budgets of its own, kept apart from the ones above so that a notebook's videos
    // cannot make room for a bomb hidden in the JSON. Media is never held in memory -- it is
    // streamed to disk -- so these bound disk use and decompression time rather than the heap, and
    // the export refuses a notebook beyond them rather than writing a backup this would refuse.
    const val MAX_MEDIA_ENTRY_BYTES = 1024L * 1024 * 1024 // 1 GB per file
    const val MAX_MEDIA_TOTAL_BYTES = 4L * 1024 * 1024 * 1024 // 4 GB across the archive

    // Five JSON entries, the history's further parts, and up to three media files for each of the
    // notebook's 500 notes.
    internal const val MAX_ENTRIES = 1600

    /**
     * Writes a full backup to [output].
     *
     * Straight to the destination, where it used to be built in the cache and copied: with the
     * media in it, that doubled the space a backup needed, and a provider handing back no stream
     * at all was reported as "Backup successful!".
     */
    fun writeFullBackup(
        output: OutputStream,
        settings: ChessClockSettings,
        logs: List<GameLog>,
        scoreboard: ScoreboardSession,
        presets: List<SavedPreset>,
        omniSettings: OmniSettings,
        mediaFiles: List<File>,
        logsChunkBytes: Long = LOGS_CHUNK_BYTES,
    ) {
        // Checked before a byte is written, so a notebook too large to restore fails the export
        // outright instead of producing an archive the import would refuse.
        if (mediaFiles.any { it.length() > MAX_MEDIA_ENTRY_BYTES } || mediaFiles.sumOf { it.length() } > MAX_MEDIA_TOTAL_BYTES) {
            throw ZipBackupTooLargeException("The notebook's media exceeds what a backup can restore")
        }
        try {
            ZipOutputStream(output).use { zos ->
                // Each JSON entry is held to the limits the import applies, as the media is above:
                // only the media used to be, so settings.json grown past 20 MB with drawings, or a
                // long history, was written as a backup that could never be restored.
                var total = 0L
                fun put(name: String, bytes: ByteArray) {
                    if (bytes.size > MAX_ENTRY_SIZE_BYTES) throw ZipBackupTooLargeException("$name would be too large to restore")
                    total += bytes.size
                    if (total > MAX_TOTAL_SIZE_BYTES) throw ZipBackupTooLargeException("The backup would be too large to restore")
                    addToZip(zos, name, bytes)
                }
                put(SETTINGS_ENTRY, json.encodeToString(settings).toByteArray())
                logParts(logs, logsChunkBytes).forEachIndexed { i, part -> put(if (i == 0) LOGS_ENTRY else "logs-$i.json", part) }
                put(SCOREBOARD_ENTRY, json.encodeToString(scoreboard).toByteArray())
                put(PRESETS_ENTRY, json.encodeToString(presets).toByteArray())
                put(OMNI_ENTRY, json.encodeToString(omniSettings).toByteArray())
                mediaFiles.forEach { file ->
                    zos.putNextEntry(ZipEntry(MEDIA_PREFIX + file.name))
                    file.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        } catch (e: OutOfMemoryError) {
            // The history was encoded into one String; an Error went past every catch (Exception)
            // that reports a failed export, and closed the app.
            throw ZipBackupTooLargeException("The backup did not fit in memory: ${e.message}")
        }
    }

    /**
     * The history as JSON arrays of at most [maxBytes] each, one game at a time -- never the whole
     * history in one String. There is always a first part, empty for no games, which is logs.json.
     */
    internal fun logParts(logs: List<GameLog>, maxBytes: Long): Sequence<ByteArray> = sequence {
        val part = ByteArrayOutputStream()
        var count = 0
        part.write('['.code)
        for (log in logs) {
            val bytes = json.encodeToString(GameLog.serializer(), log).toByteArray()
            if (count > 0 && part.size() + bytes.size + 2 > maxBytes) {
                part.write(']'.code)
                yield(part.toByteArray())
                part.reset()
                part.write('['.code)
                count = 0
            }
            if (count > 0) part.write(','.code)
            part.write(bytes)
            count++
        }
        part.write(']'.code)
        yield(part.toByteArray())
    }

    /**
     * The notebook's media files that exist on this device, for [writeFullBackup].
     *
     * Each path goes through [sanitizeImportedMediaPath] first, so a backup can only ever carry the
     * notebook's own files -- never, whatever a note says, the settings store or anything else in
     * the sandbox.
     */
    fun mediaFilesToBackUp(filesDir: File, notes: List<NotebookNote>): List<File> =
        notes.asSequence()
            .flatMap { sequenceOf(it.audioPath, it.imagePath, it.videoPath) }
            .mapNotNull { sanitizeImportedMediaPath(filesDir, it) }
            .map { File(it) }
            .filter { it.isFile }
            .distinctBy { it.name }
            .toList()

    /**
     * Where each media entry of a backup is restored to, keyed by its file name.
     *
     * Only names some imported note refers to, and only at the place [sanitizeImportedMediaPath]
     * accepts for it -- the same check the note's path itself must pass to be kept -- so an entry
     * can neither choose its destination nor land anywhere a note could not have pointed already.
     */
    fun mediaDestinations(filesDir: File, notes: List<NotebookNote>): Map<String, File> =
        notes.asSequence()
            .flatMap { sequenceOf(it.audioPath, it.imagePath, it.videoPath) }
            .mapNotNull { sanitizeImportedMediaPath(filesDir, it) }
            .map { File(it) }
            .associateBy { it.name }

    /**
     * Where a restore writes its media: only for the imported notes the notebook will keep.
     *
     * The merge on import stops the notebook at its ceiling and leaves out notes already there, and
     * the media was restored for every note in the backup all the same: past the ceiling, those
     * files stayed on disk with nothing pointing at them.
     */
    fun restoreDestinations(filesDir: File, local: List<NotebookNote>, imported: List<NotebookNote>): Map<String, File> {
        // Merged as the import merges them, each note as the import keeps it (sanitizeNote): its
        // media paths rebuilt for this device -- the device's own notes hold theirs that way -- and
        // bounded as the import bounds it. Merged on the backup's raw notes, a note from another
        // sandbox never matched the copy already here, so its file was restored over the local one,
        // and one the import cut short could be counted as new.
        val here = imported.take(MAX_IMPORTED_NOTES).map { sanitizeNote(filesDir, it, freshId = false) }
        return mediaDestinations(filesDir, mergeImportedNotes(local, here).drop(local.size))
    }

    fun extractBackup(zipFile: File): SharePackage = extractBackup { zipFile.inputStream() }

    /**
     * Reads the JSON entries of a backup. Writes nothing: media entries are measured and skipped,
     * and only [restoreMedia] -- run once this has accepted the whole archive -- ever writes one.
     */
    fun extractBackup(open: () -> InputStream): SharePackage {
        var settings: ChessClockSettings? = null
        var logs: List<GameLog>? = null
        var scoreboard: ScoreboardSession? = null
        var presets: List<SavedPreset>? = null
        var omniSettings: OmniSettings? = null

        var totalBytesRead = 0L
        var mediaBytesRead = 0L
        var entryCount = 0
        val collected = mutableSetOf<String>()

        try {
            ZipInputStream(open()).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    entryCount++
                    if (entryCount > MAX_ENTRIES) {
                        throw ZipBackupTooLargeException("Backup archive has more than $MAX_ENTRIES entries")
                    }

                    val name = entry.name
                    // collected.add() is what makes this first-one-wins: a second settings.json is
                    // skipped rather than left free to overwrite the one already parsed.
                    val keep = !entry.isDirectory && (name in KNOWN_ENTRIES || LOGS_PART.matches(name)) && collected.add(name)
                    val buffer = if (keep) ByteArrayOutputStream() else null

                    // A skipped entry is still measured. Not reading one means not holding it in
                    // memory, not trusting it: a bomb hidden in an entry nobody parses has to count
                    // against the archive's budget like every other. Media counts against the media
                    // budget, everything else against the JSON one.
                    if (!entry.isDirectory && name.startsWith(MEDIA_PREFIX)) {
                        mediaBytesRead += consumeEntryBounded(zis, MAX_MEDIA_ENTRY_BYTES) { _, _ -> }
                        if (mediaBytesRead > MAX_MEDIA_TOTAL_BYTES) {
                            throw ZipBackupTooLargeException("Backup archive exceeds the $MAX_MEDIA_TOTAL_BYTES byte media limit")
                        }
                    } else {
                        totalBytesRead += consumeEntryBounded(zis, MAX_ENTRY_SIZE_BYTES) { chunk, length ->
                            buffer?.write(chunk, 0, length)
                        }
                        if (totalBytesRead > MAX_TOTAL_SIZE_BYTES) {
                            throw ZipBackupTooLargeException("Backup archive exceeds the $MAX_TOTAL_SIZE_BYTES byte total size limit")
                        }
                    }

                    if (buffer != null) {
                        val content = buffer.toString(Charsets.UTF_8.name())
                        when {
                            // settings.json is the point of the backup, so a malformed one fails the
                            // whole import rather than degrading; the others are extras and are
                            // allowed to drop out on their own -- the games and presets one at a
                            // time, since one this version cannot read took every other with it.
                            // And one that is another app's is refused, as decodeSharePackage
                            // refuses it: every field has a default, so any object decoded, and a
                            // backup of something else restored as factory settings. Empty is this
                            // app's own, for settings left as they come.
                            name == SETTINGS_ENTRY -> {
                                val fields = json.parseToJsonElement(content) as? kotlinx.serialization.json.JsonObject
                                if (fields == null || (fields.isNotEmpty() && fields.keys.none { it in settingsFieldNames })) {
                                    throw NotASettingsFileException("Backup holds no MasterClock settings")
                                }
                                settings = json.decodeFromString(content)
                            }
                            // No further than an import keeps: the first MAX_IMPORTED_LOGS. Every
                            // game was decoded and held at once, and a history of thousands of long
                            // games ran the heap out -- the backup refused, the app's own.
                            (name == LOGS_ENTRY || LOGS_PART.matches(name)) && logs.orEmpty().size < MAX_IMPORTED_LOGS -> try {
                                val room = MAX_IMPORTED_LOGS - logs.orEmpty().size
                                logs = logs.orEmpty() + decodeEach(GameLog.serializer(), json.parseToJsonElement(content)).orEmpty().take(room)
                            } catch (e: Exception) {
                                Log.w("ZipBackupManager", "Failed to parse $name from backup, skipping", e)
                            }
                            name == SCOREBOARD_ENTRY -> try { scoreboard = json.decodeFromString(content) } catch (e: Exception) {
                                Log.w("ZipBackupManager", "Failed to parse scoreboard.json from backup, skipping", e)
                            }
                            name == PRESETS_ENTRY -> try { presets = decodeEach(SavedPreset.serializer(), json.parseToJsonElement(content)) } catch (e: Exception) {
                                Log.w("ZipBackupManager", "Failed to parse presets.json from backup, skipping", e)
                            }
                            name == OMNI_ENTRY -> try { omniSettings = json.decodeFromString(content) } catch (e: Exception) {
                                Log.w("ZipBackupManager", "Failed to parse omni.json from backup, skipping", e)
                            }
                        }
                    }

                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } catch (e: OutOfMemoryError) {
            // Every buffer above is bounded and unreachable by the time this runs, so the heap
            // recovers. Letting the Error through would sail straight past the `catch (e: Exception)`
            // that both import screens rely on, turning a refused backup into a crash.
            throw ZipBackupTooLargeException("Backup archive did not fit in memory: ${e.message}")
        } catch (e: StackOverflowError) {
            // The same argument, for the other Error a hostile archive can raise: kotlinx
            // .serialization parses by recursive descent, so a settings.json nested a few thousand
            // arrays deep exhausts the stack rather than the heap. Size limits do not catch it --
            // the file is tiny -- and it was the one Error left that could reach a screen.
            throw ZipBackupTooLargeException("Backup archive is nested too deeply to parse")
        }

        // No settings.json means this archive is not one of ours. Substituting a default here read
        // as "restore an empty configuration": any zip at all -- a photo archive, an empty one, any
        // file renamed .zip, since ZipInputStream returns null for a bad signature rather than
        // throwing -- came back as factory settings, which the caller then persisted while
        // reporting success. The notebook lives inside ChessClockSettings, so that silently
        // destroyed every note and drawing the user had. The same argument the malformed case
        // already makes above: settings.json is the point of the backup.
        val restored = settings ?: throw NotASettingsFileException(
            "Archive has no $SETTINGS_ENTRY, so it is not a MasterClock backup"
        )

        return SharePackage(
            settings = restored,
            logs = logs,
            scoreboard = scoreboard,
            customPresets = presets,
            omniSettings = omniSettings,
        )
    }

    /**
     * A staging folder for one restore. It was one fixed folder: a second restore confirmed while the
     * first still ran deleted the folder under it, and the first went on to report success with its
     * media missing.
     */
    fun newStagingDir(filesDir: File): File = File(filesDir, "$STAGING_PREFIX-${java.util.UUID.randomUUID()}")

    /**
     * Deletes what a restore killed part-way left behind, up to 4 GB of it that only a later restore
     * ever removed. By age, since the activity is recreated while a restore goes on: a folder in use
     * has a file added to it far more often than this.
     */
    fun clearStaleStaging(filesDir: File, now: Long = System.currentTimeMillis()) {
        filesDir.listFiles { file -> file.isDirectory && file.name.startsWith(STAGING_PREFIX) }
            ?.filter { now - it.lastModified() > STALE_STAGING_MS }
            ?.forEach { it.deleteRecursively() }
    }

    /**
     * Writes the media entries named in [destinations] to their destinations, and returns how many
     * it wrote.
     *
     * Second pass, for an archive [extractBackup] has already accepted in full. Every file is
     * written under [stagingDir] first and moved into place only once the whole archive has been
     * read within its limits, so an archive refused halfway leaves nothing behind. A destination
     * that already exists is never overwritten: on the device the backup came from it is the same
     * file, and anywhere else it is the user's own.
     *
     * The entry name only selects which destination to use; the destination itself comes from the
     * notes, through [mediaDestinations]. A name with a directory in it cannot match one.
     */
    fun restoreMedia(open: () -> InputStream, destinations: Map<String, File>, stagingDir: File): Int {
        if (destinations.isEmpty()) return 0
        stagingDir.deleteRecursively()
        if (!stagingDir.mkdirs()) throw IOException("Could not create $stagingDir")
        try {
            val staged = mutableMapOf<File, File>()
            var mediaBytesRead = 0L
            var entryCount = 0
            ZipInputStream(open()).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    entryCount++
                    if (entryCount > MAX_ENTRIES) {
                        throw ZipBackupTooLargeException("Backup archive has more than $MAX_ENTRIES entries")
                    }
                    val name = entry.name
                    if (!entry.isDirectory && name.startsWith(MEDIA_PREFIX)) {
                        val destination = destinations[name.removePrefix(MEDIA_PREFIX)]
                        val wanted = destination != null && !destination.exists() && staged.values.none { it == destination }
                        val stagedFile = if (wanted) File(stagingDir, "${staged.size}.part") else null
                        val out = stagedFile?.outputStream()
                        try {
                            mediaBytesRead += consumeEntryBounded(zis, MAX_MEDIA_ENTRY_BYTES) { chunk, length ->
                                out?.write(chunk, 0, length)
                            }
                        } finally {
                            out?.close()
                        }
                        if (mediaBytesRead > MAX_MEDIA_TOTAL_BYTES) {
                            throw ZipBackupTooLargeException("Backup archive exceeds the $MAX_MEDIA_TOTAL_BYTES byte media limit")
                        }
                        if (stagedFile != null && destination != null) staged[stagedFile] = destination
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            var restored = 0
            staged.forEach { (stagedFile, destination) ->
                destination.parentFile?.mkdirs()
                if (!destination.exists() && stagedFile.renameTo(destination)) restored++
            }
            return restored
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    /**
     * Streams [zis]'s current entry through [onChunk] and returns how many bytes it held, aborting
     * once more than [maxBytes] have been decompressed.
     *
     * The bytes are counted whether or not [onChunk] keeps them, which is what lets the caller skip
     * an entry without letting it slip out of the size limits.
     */
    private inline fun consumeEntryBounded(
        zis: ZipInputStream,
        maxBytes: Long,
        onChunk: (ByteArray, Int) -> Unit,
    ): Long {
        val chunk = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = zis.read(chunk)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw ZipBackupTooLargeException("A backup archive entry exceeds the $maxBytes byte size limit")
            }
            onChunk(chunk, read)
        }
        return total
    }

    private fun addToZip(zos: ZipOutputStream, fileName: String, content: ByteArray) {
        zos.putNextEntry(ZipEntry(fileName))
        zos.write(content)
        zos.closeEntry()
    }
}
