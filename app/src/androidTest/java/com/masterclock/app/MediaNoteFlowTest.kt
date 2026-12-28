package com.masterclock.app

import android.annotation.SuppressLint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.FlavorConfig
import com.masterclock.app.logic.NotebookNote
import com.masterclock.app.logic.NotebookNoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * The photo, voice and video notes, around what they capture: the camera and the microphone are
 * another app and the hardware, out of a test's reach. What is left is theirs: the title kept, the
 * button that captures, and Delete, which asks, lets go of the media and shreds its file.
 */
class MediaNoteFlowTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]

    private fun say(id: Int) = rule.activity.getString(id)

    @SuppressLint("DiscouragedApi")
    private fun complete(name: String): String =
        rule.activity.getString(rule.activity.resources.getIdentifier(name, "string", rule.activity.packageName))

    private fun await(matcher: SemanticsMatcher) =
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForTheNote(what: String, done: (NotebookNote) -> Boolean) {
        try {
            rule.waitUntil(TIMEOUT_MS) { viewModel.settings.value.notebookNotes.singleOrNull()?.let(done) == true }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("$what: the note is ${viewModel.settings.value.notebookNotes.singleOrNull()}", e)
        }
    }

    @Before
    fun ready() {
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        assumeTrue(FlavorConfig.hasMoreTab())
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            // A game an earlier class left saved is offered at the launch, over the clock and its buttons:
            // ended here, so that the screen under it is the one these tests start from.
            viewModel.reset()
        }
    }

    private fun open(note: NotebookNote) {
        rule.runOnUiThread { viewModel.updateSettings(viewModel.settings.value.copy(notebookNotes = listOf(note))) }
        await(hasContentDescription(say(R.string.timer_settings)))
        rule.onNode(hasContentDescription(say(R.string.timer_settings)) and hasClickAction()).performClick()
        await(hasText(say(R.string.settings_tab_more)))
        rule.onAllNodesWithText(say(R.string.settings_tab_more))[0].performClick()
        await(hasText(say(R.string.settings_more_notebook)))
        rule.onNode(hasText(say(R.string.settings_more_notebook)) and hasClickAction()).performScrollTo().performClick()
        await(hasText(note.title))
        rule.onNode(hasText(note.title) and hasClickAction()).performClick()
        await(hasSetTextAction())
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        val bitmap = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(rule.activity.filesDir, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** A small photo where the camera would have put one. */
    private fun aPhoto(id: String): File = File(File(rule.activity.filesDir, "shares").apply { mkdirs() }, "image_$id.jpg").apply {
        // A board, of a photo's shape: wider than it is tall.
        val bitmap = android.graphics.Bitmap.createBitmap(640, 480, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint()
        for (file in 0 until 8) for (rank in 0 until 6) {
            paint.color = if ((file + rank) % 2 == 0) android.graphics.Color.rgb(240, 217, 181) else android.graphics.Color.rgb(181, 136, 99)
            canvas.drawRect(file * 80f, rank * 80f, file * 80f + 80f, rank * 80f + 80f, paint)
            // Its squares named small, as a scoresheet's writing is: what a zoom is for.
            paint.color = android.graphics.Color.rgb(60, 40, 20)
            paint.textSize = 14f
            canvas.drawText("${'a' + file}${6 - rank}", file * 80f + 6f, rank * 80f + 20f, paint)
        }
        outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
    }

    /** Deletes the note's media through its button and the question it asks. */
    /** Scrolled to: on a short screen, or with the keyboard still open, the button lies below the fold. */
    private fun deleteTheMedia(label: String) {
        rule.onNode(hasText(complete(label)) and hasClickAction()).performScrollTo().performClick()
        await(hasText(say(R.string.common_delete)))
        rule.onNode(hasText(say(R.string.common_delete)) and hasClickAction()).performClick()
    }

    @Test
    fun aPhotoNoteKeepsItsTitleAndDeletesItsPhoto() {
        val note = NotebookNote(title = "Scoresheet", type = NotebookNoteType.IMAGE)
        val photo = aPhoto(note.id)
        open(note.copy(imagePath = photo.absolutePath))
        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("Scoresheet round 3")
        waitForTheNote("the title") { it.title == "Scoresheet round 3" }
        // The caption, under the photo, kept as the note's content.
        rule.onAllNodes(hasSetTextAction())[1].performTextReplacement("Lost on time, move 41")
        waitForTheNote("the caption") { it.content == "Lost on time, move 41" }
        await(hasText(complete("tools_retake_photo")))
        shot("media_photo")
        deleteTheMedia("tools_delete_photo")
        // The photo goes; what was said about it stays.
        waitForTheNote("the delete") { it.imagePath == null && it.content == "Lost on time, move 41" }
        shot("media_photo_empty")
        await(hasText(complete("tools_take_photo")))
        await(hasText(complete("tools_no_photo")))
        rule.waitUntil(TIMEOUT_MS) { !photo.exists() }
        assertFalse(photo.exists())
    }

    /** A double tap enlarges the photo where it is, a pinch more, and a double tap shows it whole. */
    @Test
    fun aPhotoIsZoomedAndShownWholeAgain() {
        val note = NotebookNote(title = "Zoomed", type = NotebookNoteType.IMAGE)
        open(note.copy(imagePath = aPhoto(note.id).absolutePath))
        val photo = rule.onNode(hasContentDescription(complete("tools_note_image")))
        // By its name: the key is Complete's, and this file compiles for every build.
        fun zoom() = photo.fetchSemanticsNode().config.first { it.key.name == "PhotoZoomScale" }.value as Float
        rule.waitForIdle()
        shot("zoom_whole")
        org.junit.Assert.assertEquals(1f, zoom(), 0.001f)
        photo.performTouchInput { doubleClick(Offset(width * 0.2f, height * 0.4f)) }
        rule.waitForIdle()
        shot("zoom_double_tap")
        val tapped = zoom()
        org.junit.Assert.assertTrue("double tap: $tapped", tapped > 1.2f)
        photo.performTouchInput {
            pinch(center - Offset(60f, 0f), center + Offset(60f, 0f), center - Offset(200f, 0f), center + Offset(200f, 0f), durationMillis = 400)
        }
        rule.waitForIdle()
        shot("zoom_pinched")
        org.junit.Assert.assertTrue("pinch: ${zoom()} after $tapped", zoom() > tapped)
        photo.performTouchInput { doubleClick(center) }
        rule.waitForIdle()
        shot("zoom_whole_again")
        org.junit.Assert.assertEquals(1f, zoom(), 0.001f)
    }

    @Test
    fun aVoiceNoteOffersPlayAndDeletesItsRecording() {
        val note = NotebookNote(title = "Analysis", type = NotebookNoteType.VOICE)
        val recording = File(rule.activity.filesDir, "audio_${note.id}.mp4").apply { writeBytes(ByteArray(256) { it.toByte() }) }
        open(note.copy(audioPath = recording.absolutePath, audioDurationMs = 12_000, content = "The plan after 12...Nf6"))
        await(hasText(complete("tools_play")))
        await(hasText(complete("tools_record_again")))
        await(hasText("00:12"))
        shot("media_voice")
        deleteTheMedia("tools_delete_recording")
        waitForTheNote("the delete") { it.audioPath == null && it.audioDurationMs == 0L }
        await(hasText(complete("tools_record")))
        rule.waitUntil(TIMEOUT_MS) { !recording.exists() }
    }

    /**
     * On a screen 640dp tall the keyboard left a voice note's caption no height at all, nor Record
     * under it, and flattened a photo's and a film's button. A taller screen holds all of it either
     * way, so these say something at 360x640dp only (`wm size 1080x1920`, `wm density 480`).
     */
    private fun theCaptionAndItsButtonOutliveTheKeyboard(type: NotebookNoteType, button: String) {
        open(NotebookNote(title = "Analysis", type = type))
        val caption = hasSetTextAction() and hasText(complete("tools_caption"))
        await(caption)
        val whole = rule.onNode(hasText(complete(button)) and hasClickAction()).fetchSemanticsNode().size.height
        // In view with the keyboard shut, on a screen as short as that.
        rule.onNode(caption).performClick()
        fun keyboardOpen() = ViewCompat.getRootWindowInsets(rule.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        assumeTrue("no keyboard came up on this device", runCatching { rule.waitUntil(TIMEOUT_MS) { keyboardOpen() } }.isSuccess)
        rule.waitForIdle()
        rule.onNode(caption).assertIsDisplayed()
        rule.onNode(caption).performTextReplacement("The plan after 12...Nf6")
        waitForTheNote("the caption") { it.content == "The plan after 12...Nf6" }
        // And what it is a caption to can still be reached, at its full height.
        val reached = rule.onNode(hasText(complete(button)) and hasClickAction())
        // Scrolled to where there is something to scroll: said of the button, not of the column.
        runCatching { reached.performScrollTo() }
        reached.assertIsDisplayed()
        assertEquals("the button was flattened", whole, reached.fetchSemanticsNode().size.height)
    }

    @Test
    fun aVoiceNotesCaptionIsStillThereOnceItsKeyboardIsOpen() = theCaptionAndItsButtonOutliveTheKeyboard(NotebookNoteType.VOICE, "tools_record")

    @Test
    fun aPhotoNotesButtonKeepsItsHeightOnceTheKeyboardIsOpen() = theCaptionAndItsButtonOutliveTheKeyboard(NotebookNoteType.IMAGE, "tools_take_photo")

    @Test
    fun aVideoNotesButtonKeepsItsHeightOnceTheKeyboardIsOpen() = theCaptionAndItsButtonOutliveTheKeyboard(NotebookNoteType.VIDEO, "tools_record_video")

    /**
     * A take recorded through the emulator's microphone: what the recorder and the player went
     * through before they had a class of their own, VoiceSession, and still go through.
     */
    @Test
    fun aVoiceNoteRecordsATakeAndPlaysIt() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(rule.activity.packageName, android.Manifest.permission.RECORD_AUDIO)
        open(NotebookNote(title = "Spoken", type = NotebookNoteType.VOICE))
        rule.onNode(hasText(complete("tools_record")) and hasClickAction()).performClick()
        await(hasText(complete("tools_stop")))
        Thread.sleep(2_000)
        rule.onNode(hasText(complete("tools_stop")) and hasClickAction()).performClick()
        waitForTheNote("the take") { it.audioPath != null && it.audioDurationMs >= 1_000 }
        val take = File(note().audioPath!!)
        rule.waitUntil(TIMEOUT_MS) { take.length() > 0 }
        // Played, it can be stopped; the button comes back.
        await(hasText(complete("tools_play")))
        rule.onNode(hasText(complete("tools_play")) and hasClickAction()).performClick()
        await(hasText(complete("tools_stop")))
        rule.onNode(hasText(complete("tools_stop")) and hasClickAction()).performClick()
        await(hasText(complete("tools_play")))
    }

    private fun note(): NotebookNote = viewModel.settings.value.notebookNotes.single()

    @Test
    fun anEmptyVideoNoteOffersToRecord() {
        open(NotebookNote(title = "Blitz", type = NotebookNoteType.VIDEO))
        await(hasText(complete("tools_record_video")))
        await(hasText(complete("tools_no_video")))
        shot("media_video")
        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("Blitz final")
        waitForTheNote("the title") { it.title == "Blitz final" }
    }

    /**
     * The camera is told it may write the file it is asked to fill. Android has granted that by
     * itself on seeing EXTRA_OUTPUT, and has announced that it will stop: without the flags and the
     * ClipData the camera opens and cannot save. The camera is out of reach here, so this reads the
     * intent it would be started with, which is where the grant is or is not.
     */
    @Test
    fun theCameraIsGrantedTheFileItWritesInto() {
        val output = android.net.Uri.parse("content://${rule.activity.packageName}.fileprovider/shares/pending_take")
        val grant = android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
        // By its name: the contracts are Complete's, and this file compiles for every build.
        @Suppress("UNCHECKED_CAST")
        fun asked(contract: String): android.content.Intent {
            val made = Class.forName("com.masterclock.app.ui.screens.$contract").getDeclaredConstructor().newInstance()
            return (made as androidx.activity.result.contract.ActivityResultContract<android.net.Uri, Boolean>).createIntent(rule.activity, output)
        }
        @Suppress("DEPRECATION")
        fun whereToWrite(intent: android.content.Intent): android.net.Uri? = intent.getParcelableExtra(android.provider.MediaStore.EXTRA_OUTPUT)
        for ((contract, action) in listOf(
            "TakePictureIntoTheNote" to android.provider.MediaStore.ACTION_IMAGE_CAPTURE,
            "CaptureVideoUpToAMinute" to android.provider.MediaStore.ACTION_VIDEO_CAPTURE,
        )) {
            val intent = asked(contract)
            assertEquals(contract, action, intent.action)
            assertEquals("$contract: where to write", output, whereToWrite(intent))
            assertEquals("$contract: the flags", grant, intent.flags and grant)
            assertEquals("$contract: one URI granted", 1, intent.clipData?.itemCount)
            assertEquals("$contract: the URI granted", output, intent.clipData?.getItemAt(0)?.uri)
        }
        // The minute a video is held to goes in by the same override, and is still there.
        assertEquals(60, asked("CaptureVideoUpToAMinute").getIntExtra(android.provider.MediaStore.EXTRA_DURATION_LIMIT, 0))
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
