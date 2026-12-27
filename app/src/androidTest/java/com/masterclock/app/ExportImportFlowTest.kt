package com.masterclock.app

import android.net.Uri
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.encodeSharePackage
import com.masterclock.app.logic.sharePackageOf
import com.masterclock.app.logic.TimerMode
import com.masterclock.app.logic.decodeSharePackage
import com.masterclock.app.logic.readImportText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import androidx.compose.ui.test.performScrollTo
import com.masterclock.app.logic.FlavorConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * A settings file out and back in, through the same calls MainActivity makes -- sharePackageOf and
 * encodeSharePackage, in core -- against the real storage. Everything but the system's file picker, which is another app and out of Compose's reach:
 * the file here is opened through the content resolver as the picked one is.
 */
class ExportImportFlowTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun startFromTheDefaults() {
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            viewModel.reset()
            // Reset settings keeps the scoreboard, as it keeps the notebook, and the game this test
            // leaves there made the next run from Android Studio, which does not uninstall, import two.
            viewModel.resetScoreboard()
        }
        rule.waitUntil(TIMEOUT_MS) { viewModel.scoreboard.value.games.isEmpty() }
    }

    @Test
    fun aSettingsFileComesBackAsItWent() {
        val chosen = viewModel.settings.value.let { it.copy(main = it.main.copy(mode = TimerMode.FISCHER, initialTimeMs = 180_000, incrementMs = 2_000)) }
        assumeTrue(com.masterclock.app.logic.FlavorConfig.isModeAllowed(TimerMode.FISCHER))
        rule.runOnUiThread {
            viewModel.updateSettings(chosen)
            viewModel.addScoreboardGame("1 - 0")
        }
        rule.waitUntil(TIMEOUT_MS) { viewModel.settings.value.main.initialTimeMs == 180_000L && viewModel.scoreboard.value.games.isNotEmpty() }

        // A game in the history, which an export with the games carries: one move, so that it is kept.
        val keepsGames = com.masterclock.app.logic.FlavorConfig.keepsGameHistory()
        if (keepsGames) {
            rule.waitUntil(TIMEOUT_MS) { viewModel.isHistoryLoaded.value }
            rule.runOnUiThread { viewModel.clearAllLogs() }
            // The clear is queued: until it lands, the game the last run imported is still there, and
            // a history of one was that game rather than this one.
            rule.waitUntil(TIMEOUT_MS) { viewModel.gameHistory.value.isEmpty() }
            rule.runOnUiThread { viewModel.startOrSwitch(1) }
            rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer != null }
            rule.runOnUiThread { viewModel.startOrSwitch(viewModel.uiState.value.activePlayer!!) }
            rule.runOnUiThread { viewModel.reset() }
            rule.waitUntil(TIMEOUT_MS) { viewModel.gameHistory.value.size == 1 }
        }
        val played = viewModel.gameHistory.value.map { it.id }

        // What MainActivity writes, by the same two calls.
        val snapshot = runBlocking { viewModel.exportSnapshot() }
        val file = File(rule.activity.cacheDir, "round_trip.json")
        file.writeBytes(encodeSharePackage(sharePackageOf(snapshot, includeLogs = true)))

        rule.runOnUiThread {
            viewModel.resetAllSettings()
            viewModel.resetScoreboard()
            viewModel.clearAllLogs()
        }
        rule.waitUntil(TIMEOUT_MS) { viewModel.gameHistory.value.isEmpty() }
        rule.waitUntil(TIMEOUT_MS) { viewModel.settings.value.main.initialTimeMs != 180_000L }
        assertNotEquals(TimerMode.FISCHER, viewModel.settings.value.main.mode)

        val text = rule.activity.contentResolver.openInputStream(Uri.fromFile(file))!!.use { readImportText(it) }
        val pkg = decodeSharePackage(text)
        rule.runOnUiThread {
            viewModel.updateSettings(pkg.settings, logsToImport = pkg.logs, scoreboardToImport = pkg.scoreboard, isImport = true)
        }

        rule.waitUntil(TIMEOUT_MS) { viewModel.settings.value.main.initialTimeMs == 180_000L }
        assertEquals(TimerMode.FISCHER, viewModel.settings.value.main.mode)
        assertEquals(2_000, viewModel.settings.value.main.incrementMs)
        rule.waitUntil(TIMEOUT_MS) { viewModel.scoreboard.value.games.map { it.result } == listOf("1 - 0") }
        if (keepsGames) rule.waitUntil(TIMEOUT_MS) { viewModel.gameHistory.value.map { it.id } == played }
        file.delete()
    }

    /**
     * Settings shared as a code: the defaults fit one, and a setup too long for one says so. The
     * square was left empty for good where the content did not fit, with nothing to tell the player
     * that no code was coming.
     */
    @Test
    fun aCodeIsDrawnAndASetupTooLongForOneSaysSo() {
        assumeTrue(FlavorConfig.hasMoreTab())
        // The code's screen and its strings are Complete's alone: named, so that the builds without
        // them still compile this class.
        @android.annotation.SuppressLint("DiscouragedApi")
        fun complete(name: String) = rule.activity.getString(rule.activity.resources.getIdentifier(name, "string", rule.activity.packageName))
        fun said(name: String) = rule.onAllNodes(androidx.compose.ui.test.hasText(complete(name))).fetchSemanticsNodes().isNotEmpty()
        fun openTheCode() {
            rule.onNode(androidx.compose.ui.test.hasContentDescription(rule.activity.getString(R.string.timer_settings)) and androidx.compose.ui.test.hasClickAction()).performClick()
            rule.waitUntil(TIMEOUT_MS) { shown(R.string.settings_tab_more) }
            rule.onAllNodes(androidx.compose.ui.test.hasText(rule.activity.getString(R.string.settings_tab_more)))[0].performClick()
            rule.waitUntil(TIMEOUT_MS) { shown(R.string.settings_more_export) }
            rule.onNode(androidx.compose.ui.test.hasText(rule.activity.getString(R.string.settings_more_export)) and androidx.compose.ui.test.hasClickAction())
                .performScrollTo().performClick()
            rule.waitUntil(TIMEOUT_MS) { shown(R.string.share_qr) }
            press(R.string.share_qr)
            rule.waitUntil(TIMEOUT_MS) { said("qr_share_hint") }
        }
        fun drawn() = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(complete("qr_code"))).fetchSemanticsNodes().isNotEmpty()

        openTheCode()
        rule.waitUntil(TIMEOUT_MS) { drawn() }
        assertFalse("the defaults were refused a code", said("qr_too_large"))

        // Back to the clock, and a setup no code holds: two hundred phases, each with a long name.
        repeat(2) { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() } ; rule.waitForIdle() }
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(rule.activity.getString(R.string.timer_settings))).fetchSemanticsNodes().isNotEmpty() }
        val long = viewModel.settings.value.main.copy(
            mode = com.masterclock.app.logic.TimerMode.PHASES,
            phases = List(200) { com.masterclock.app.logic.GamePhase(name = "Phase number $it of a very long evening at the club") },
        )
        rule.runOnUiThread { viewModel.updateSettings(viewModel.settings.value.copy(main = long)) }
        rule.waitUntil(TIMEOUT_MS) { viewModel.settings.value.main.phases.size >= 64 }
        openTheCode()
        rule.waitUntil(TIMEOUT_MS) { said("qr_too_large") }
        assertFalse("a code was drawn of what does not fit one", drawn())
    }

    private fun shown(id: Int) =
        rule.onAllNodes(androidx.compose.ui.test.hasText(rule.activity.getString(id))).fetchSemanticsNodes().isNotEmpty()

    private fun press(id: Int) {
        rule.onNode(androidx.compose.ui.test.hasText(rule.activity.getString(id)) and androidx.compose.ui.test.hasClickAction()).performClick()
    }

    /** A file picked, or a code scanned, as MainActivity holds it once read: [put] sets it waiting. */
    private fun anImportAsksFirst(title: Int, confirm: Int, put: (PendingImports, com.masterclock.app.logic.SharePackage) -> Unit) {
        assumeTrue(com.masterclock.app.logic.FlavorConfig.isModeAllowed(TimerMode.FISCHER))
        val before = viewModel.settings.value
        assertNotEquals(TimerMode.FISCHER, before.main.mode)
        val pkg = com.masterclock.app.logic.SharePackage(
            settings = before.copy(main = before.main.copy(mode = TimerMode.FISCHER)), logs = null, scoreboard = null,
        )
        val pending = ViewModelProvider(rule.activity)[PendingImports::class.java]

        // The question, and nothing applied behind it: an import that applied itself as the picker
        // closed replaced the settings on a mis-tap, with no way back.
        rule.runOnUiThread { put(pending, pkg) }
        rule.waitUntil(TIMEOUT_MS) { shown(title) }
        assertEquals(before.main.mode, viewModel.settings.value.main.mode)
        press(R.string.common_cancel)
        rule.waitUntil(TIMEOUT_MS) { !shown(title) }
        assertEquals(before.main.mode, viewModel.settings.value.main.mode)

        rule.runOnUiThread { put(pending, pkg) }
        rule.waitUntil(TIMEOUT_MS) { shown(title) }
        press(confirm)
        rule.waitUntil(TIMEOUT_MS) { viewModel.settings.value.main.mode == TimerMode.FISCHER }
    }

    @Test
    fun aPickedFileAsksBeforeItIsImported() =
        anImportAsksFirst(R.string.import_confirm_title, R.string.import_confirm_action) { pending, pkg -> pending.file = PendingFileImport(pkg, archive = null) }

    @Test
    fun aScannedCodeAsksBeforeItIsApplied() =
        anImportAsksFirst(R.string.qr_confirm_title, R.string.qr_confirm_apply) { pending, pkg -> pending.scan = pkg }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
