package com.masterclock.app.logic

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Covers [commitPendingMedia]: a retake replaces the old take only once there is a new one. */
class NotebookMediaTest {

    @get:Rule val dir = TemporaryFolder()

    private val shredded = mutableListOf<String>()
    private val shred: (File) -> Unit = { shredded += it.readText(); it.delete() }

    private fun target() = File(dir.root, "image_abc.jpg")

    @Test
    fun `a finished retake replaces the old take, which is shredded`() {
        val target = target().apply { writeText("old") }
        val pending = pendingMediaFile(target).apply { writeText("new") }

        assertTrue(commitPendingMedia(pending, target, shred))
        assertEquals("new", target.readText())
        assertFalse(pending.exists())
        assertEquals(listOf("old"), shredded)
        assertEquals(listOf("image_abc.jpg"), dir.root.list()!!.toList())
    }

    @Test
    fun `a cancelled retake leaves the old take as it was`() {
        val target = target().apply { writeText("old") }
        val pending = pendingMediaFile(target)

        assertFalse(commitPendingMedia(pending, target, shred))
        assertEquals("old", target.readText())
        assertTrue(shredded.isEmpty())
    }

    @Test
    fun `an empty take does not replace anything and is cleaned up`() {
        val target = target().apply { writeText("old") }
        val pending = pendingMediaFile(target).apply { writeText("") }

        assertFalse(commitPendingMedia(pending, target, shred))
        assertEquals("old", target.readText())
        assertFalse(pending.exists())
    }

    @Test
    fun `a first take is committed with nothing to shred`() {
        val target = target()
        val pending = pendingMediaFile(target).apply { writeText("first") }

        assertTrue(commitPendingMedia(pending, target, shred))
        assertEquals("first", target.readText())
        assertTrue(shredded.isEmpty())
    }

    @Test
    fun `a take left aside by an interrupted commit is shredded on the next one`() {
        val target = target().apply { writeText("current") }
        File(dir.root, "image_abc.jpg.replaced").writeText("stale")
        val pending = pendingMediaFile(target).apply { writeText("new") }

        assertTrue(commitPendingMedia(pending, target, shred))
        assertEquals("new", target.readText())
        assertEquals(listOf("stale", "current"), shredded)
    }

    @Test
    fun `the pending file keeps the note id and does not look like note media`() {
        val pending = pendingMediaFile(File(dir.root, "video_0f3c-11.mp4"))

        assertTrue(pending.name.contains("0f3c-11"))
        assertFalse(Regex("""video_[A-Za-z0-9-]{1,64}\.mp4""").matches(pending.name))
    }

    @Test
    fun `a note owns its own media and the takes of it, and nothing else`() {
        val id = "9f8e7d6c-1234"
        assertTrue(isNoteMediaFile("audio_$id.mp4", id))
        assertTrue(isNoteMediaFile("image_$id.jpg.pending", id))
        assertTrue(isNoteMediaFile("video_$id.mp4.replaced", id))
        assertFalse(isNoteMediaFile("audio_${id}0.mp4", id))
        assertFalse(isNoteMediaFile("settings_$id.json", id))
    }

    @Test
    fun `a short id owns only the files named after it`() {
        assertTrue(isNoteMediaFile("audio_a.mp4", "a"))
        assertFalse(isNoteMediaFile("audio_9a8b.mp4", "a"))
        assertFalse(isNoteMediaFile("game_database", "a"))
        assertFalse(isNoteMediaFile("audio_.mp4", ""))
    }

    // A photo deleted from the note "abc", then brought back by restoring the backup: it comes
    // back as another note's, under the first note's id.
    private fun restoredOver(): Pair<NotebookNote, NotebookNote> {
        val emptied = NotebookNote(id = "abc", type = NotebookNoteType.IMAGE)
        val restored = NotebookNote(id = "fresh", type = NotebookNoteType.IMAGE, imagePath = target().apply { writeText("restored") }.path)
        return emptied to restored
    }

    @Test
    fun `deleting a note spares the file another note holds under its id`() {
        val (emptied, restored) = restoredOver()
        val pending = pendingMediaFile(target()).apply { writeText("a take never finished") }

        assertEquals(listOf(pending), noteFilesToShred(emptied, listOf(restored), listOf(dir.root)))
        // The note that holds it does lose it.
        assertEquals(listOf(target()), noteFilesToShred(restored, listOf(emptied), listOf(dir.root)))
    }

    @Test
    fun `deleting a note shreds its media and what is named after it, each once`() {
        val own = target().apply { writeText("photo") }
        val elsewhere = File(dir.newFolder("old"), "image_before.jpg").apply { writeText("restored under another id") }
        File(dir.root, "image_abcd.jpg").writeText("another note's")
        val note = NotebookNote(id = "abc", type = NotebookNoteType.IMAGE, imagePath = own.path, audioPath = elsewhere.path)

        assertEquals(setOf(own, elsewhere), noteFilesToShred(note, emptyList(), listOf(dir.root)).toSet())
        assertEquals(2, noteFilesToShred(note, emptyList(), listOf(dir.root, dir.root)).size)
    }

    @Test
    fun `a take goes under the note's id, or beside the file another note holds there`() {
        assertEquals(target(), noteMediaTarget(dir.root, "image_", "jpg", "abc", emptyList()))

        val (emptied, restored) = restoredOver()
        val beside = noteMediaTarget(dir.root, "image_", "jpg", "abc", listOf(emptied, restored))
        assertEquals(File(dir.root, "image_abc-2.jpg"), beside)
        // And stays there once the note holds it, with the next name left alone.
        val retaken = emptied.copy(imagePath = beside.path)
        assertEquals(beside, noteMediaTarget(dir.root, "image_", "jpg", "abc", listOf(retaken, restored)))
        // A name a backup carries: the import keeps the path.
        assertEquals(beside.name, File(sanitizeImportedMediaPath(dir.root, beside.path)!!).name)
        // The note that holds the first name writes under its own id, as any note does.
        assertEquals(File(dir.root, "image_fresh.jpg"), noteMediaTarget(dir.root, "image_", "jpg", "fresh", listOf(retaken, restored)))
    }

    @Test
    fun `a file to shred is moved off the path a new take lands on`() {
        val target = target().apply { writeText("old") }
        val aside = setAsideToShred(target)
        assertFalse(target.exists())
        assertEquals("old", aside.readText())
        // Still the note's to sweep, and nothing a backup would carry.
        assertTrue(isNoteMediaFile(aside.name, "abc"))
        assertNull(sanitizeImportedMediaPath(dir.root, aside.path))

        // A new take, deleted in its turn while the first is still being shredded: a name of its own.
        target.writeText("new")
        val second = setAsideToShred(target)
        assertNotEquals(aside, second)
        assertEquals("old", aside.readText())
        assertEquals("new", second.readText())
    }
}
