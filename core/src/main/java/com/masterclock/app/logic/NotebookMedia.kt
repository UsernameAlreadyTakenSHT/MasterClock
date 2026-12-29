package com.masterclock.app.logic

import java.io.File

/**
 * Where a new take for [target] is captured before it replaces it.
 *
 * The camera and the recorder used to write straight into the note's own file. They open it for
 * writing as they start, which empties it, so a retake that was cancelled, failed, or -- for a
 * recording -- lasted under a second had already destroyed the take it was meant to replace, and
 * the note went on pointing at an empty file. A take now goes here first, and only a finished one
 * is moved over the original by [commitPendingMedia].
 *
 * Same directory as [target], so the move is a rename and never a copy. The name keeps the note's
 * id in it, which is what deleting a note sweeps by, and does not match the media name patterns,
 * so neither a backup nor a restore ever takes it for a note's media.
 */
fun pendingMediaFile(target: File): File = File(target.parentFile, target.name + ".pending")

/**
 * Puts a finished take in [pending] in place of [target], and hands the take it replaces to
 * [shred]. Returns false, leaving [target] as it was and [pending] gone, when there is no take to
 * commit or the move fails.
 *
 * The old take is set aside before the new one moves in and is only shredded once that has
 * worked, so there is no moment at which a failure leaves the note with neither.
 */
fun commitPendingMedia(pending: File, target: File, shred: (File) -> Unit): Boolean {
    if (!pending.isFile || pending.length() == 0L) {
        pending.delete()
        return false
    }
    val aside = File(target.parentFile, target.name + ".replaced")
    // Left behind by a commit that was interrupted between the two renames.
    if (aside.exists()) shred(aside)

    val hadOld = target.exists()
    if (hadOld && !target.renameTo(aside)) {
        pending.delete()
        return false
    }
    if (!pending.renameTo(target)) {
        if (hadOld) aside.renameTo(target)
        pending.delete()
        return false
    }
    if (hadOld) shred(aside)
    return true
}

/**
 * Whether [name] is one of the files the note with [noteId] owns: its audio, image or video, or a
 * take of one still pending or set aside.
 *
 * Deleting a note swept every file whose name *contained* its id, and the ids of stored notes are
 * not checked: a note carrying a short id from an import made before ids were regenerated -- "a" --
 * shredded every recording and photo whose name held that letter.
 */
fun isNoteMediaFile(name: String, noteId: String): Boolean =
    noteId.isNotBlank() && listOf("audio_", "image_", "video_").any { name.startsWith("$it$noteId.") }

/**
 * Whether [file] is the audio, image or video of a note other than [noteId].
 *
 * A file is named after the note that took it, and a note restored from a backup gets a fresh id
 * and keeps its files' names. So a photo deleted from a note, then brought back by restoring the
 * backup, comes back as another note's, under the first note's id -- and everything that went by
 * the id alone took it for the first note's: deleting that note, now empty, shredded the photo
 * just restored, and a new photo in it replaced the restored one in both.
 */
fun isHeldByAnotherNote(file: File, notes: List<NotebookNote>, noteId: String): Boolean {
    fun canonical(f: File) = runCatching { f.canonicalPath }.getOrDefault(f.path)
    val wanted = canonical(file)
    return notes.any { other ->
        other.id != noteId && listOfNotNull(other.audioPath, other.imagePath, other.videoPath).any { canonical(File(it)) == wanted }
    }
}

/**
 * The file a take for the note [noteId] is written to: [prefix], its id and [extension] in [dir],
 * unless that file is another note's (see [isHeldByAnotherNote]), and then the first free name
 * beside it. The suffix stays within what the media name patterns of an import admit, so a backup
 * carries the file like any other.
 */
fun noteMediaTarget(dir: File, prefix: String, extension: String, noteId: String, notes: List<NotebookNote>): File =
    (sequenceOf("") + generateSequence(2) { it + 1 }.map { "-$it" })
        .map { File(dir, "$prefix$noteId$it.$extension") }
        .first { !isHeldByAnotherNote(it, notes, noteId) }

/**
 * What deleting [note] shreds: its media, and whatever in [dirs] is named after its id -- a take
 * pending or set aside -- except a file one of [others], the notes that stay, holds.
 */
fun noteFilesToShred(note: NotebookNote, others: List<NotebookNote>, dirs: List<File>): List<File> =
    (listOfNotNull(note.audioPath, note.imagePath, note.videoPath).map { File(it) } +
        dirs.flatMap { dir -> dir.listFiles()?.filter { isNoteMediaFile(it.name, note.id) }.orEmpty() })
        .distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.path) }
        .filterNot { isHeldByAnotherNote(it, others, note.id) }

/**
 * [file] under a name of its own, to be shredded from there; [file] itself where it cannot be moved.
 *
 * Shredding a video takes seconds, and it ended by deleting the path it was given. A new take
 * accepted meanwhile is moved to that same path, so the shred of the old one deleted the new. Moved
 * aside first, what is shredded is no longer where a take lands. The name keeps the note's id at
 * its head, so deleting the note still sweeps one left by a process that died, and matches no media
 * name pattern, so no backup takes it for a note's media.
 */
fun setAsideToShred(file: File): File {
    val aside = generateSequence(1) { it + 1 }.map { File(file.parentFile, "${file.name}.deleted$it") }.first { !it.exists() }
    return if (file.renameTo(aside)) aside else file
}
