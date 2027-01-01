package com.masterclock.app

import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.masterclock.app.logic.BUILTIN_SHORTCUT_PRESETS
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.FlavorConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * The app opened by a launcher shortcut while a game waits to be taken up again, where it is taken
 * up by itself at launch: Mini. The shortcut asks for its own game and gets it. The resume read its
 * save off the main thread and installed it moments later, over the shortcut's game or under it as
 * the timing fell.
 */
class ShortcutAtLaunchFlowTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun viewModelOf(scenario: ActivityScenario<MainActivity>): ChessTimerViewModel {
        lateinit var found: ChessTimerViewModel
        scenario.onActivity { found = ViewModelProvider(it)[ChessTimerViewModel::class.java] }
        return found
    }

    @Test
    fun aShortcutStartsItsOwnGameOverTheOneWaiting() {
        val first = ActivityScenario.launch(MainActivity::class.java)
        // Asked once the activity is up: it is the activity that says which build this is, and asked
        // before it the answer was Complete's, and the test skipped itself on the one build it is for.
        if (!FlavorConfig.resumesSavedGameAtLaunch()) first.close()
        assumeTrue(FlavorConfig.resumesSavedGameAtLaunch())
        val before = viewModelOf(first)
        rule.waitUntil(TIMEOUT_MS) { before.isReady.value }
        first.onActivity {
            before.resetAllSettings()
            before.reset()
        }
        // A game under way, a move played, left as the app is closed: the save Mini takes up.
        first.onActivity { before.startOrSwitch(1) }
        rule.waitUntil(TIMEOUT_MS) { before.uiState.value.activePlayer != null }
        val mover = before.uiState.value.activePlayer!!
        first.onActivity { before.startOrSwitch(mover) }
        rule.waitUntil(TIMEOUT_MS) { before.uiState.value.activePlayer != mover }
        first.close()

        // A time control the waiting game does not have, so that the two cannot be mistaken.
        val waiting = before.settings.value.main
        val shortcut = BUILTIN_SHORTCUT_PRESETS.first { it.settings.main.initialTimeMs != waiting.initialTimeMs || it.settings.main.incrementMs != waiting.incrementMs }
        val intent = PresetShortcuts.intentFor(app, shortcut.id)
        val second = ActivityScenario.launch<MainActivity>(intent)
        val after = viewModelOf(second)
        rule.waitUntil(TIMEOUT_MS) { after.isReady.value }
        rule.waitUntil(TIMEOUT_MS) { after.settings.value.main.initialTimeMs == shortcut.settings.main.initialTimeMs }
        // And still there once anything a resume had in hand has landed.
        Thread.sleep(SETTLE_MS)
        assertEquals("the shortcut's time", shortcut.settings.main.initialTimeMs, after.settings.value.main.initialTimeMs)
        assertEquals("the shortcut's increment", shortcut.settings.main.incrementMs, after.settings.value.main.incrementMs)
        assertNull("a new game, nobody on the move yet", after.uiState.value.activePlayer)
        assertEquals(shortcut.settings.main.initialTimeMs, after.uiState.value.players[0].timeRemainingMs)
        // The game left waiting goes with the test: Mini would take it up at the next launch.
        second.onActivity {
            after.resetAllSettings()
            after.reset()
        }
        second.close()
    }

    /**
     * The activity a shortcut opens is the launcher's, which any app can start, and one that named
     * a shortcut in the asking had its time control applied over the player's. A shortcut's own
     * intent carries a key no other app has; a launch without it opens the app and nothing more.
     */
    @Test
    fun aLaunchThatNamesAShortcutWithoutItsKeyChangesNothing() {
        val first = ActivityScenario.launch(MainActivity::class.java)
        val before = viewModelOf(first)
        rule.waitUntil(TIMEOUT_MS) { before.isReady.value }
        first.onActivity {
            before.resetAllSettings()
            before.reset()
        }
        // From the first publish on, which is what gives the shortcuts their key.
        rule.waitUntil(TIMEOUT_MS) { PresetShortcuts.keysAreOut(app) }
        val mine = before.settings.value.main
        first.close()

        val shortcut = BUILTIN_SHORTCUT_PRESETS.first { it.settings.main.initialTimeMs != mine.initialTimeMs || it.settings.main.incrementMs != mine.incrementMs }
        val intent = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(PresetShortcuts.EXTRA_SHORTCUT_ID, shortcut.id)
        val second = ActivityScenario.launch<MainActivity>(intent)
        val after = viewModelOf(second)
        rule.waitUntil(TIMEOUT_MS) { after.isReady.value }
        Thread.sleep(SETTLE_MS)
        assertEquals("the player's own time", mine.initialTimeMs, after.settings.value.main.initialTimeMs)
        assertEquals("the player's own increment", mine.incrementMs, after.settings.value.main.incrementMs)
        second.close()

        // And with its key, the same launch is the shortcut's.
        val third = ActivityScenario.launch<MainActivity>(PresetShortcuts.intentFor(app, shortcut.id))
        val last = viewModelOf(third)
        rule.waitUntil(TIMEOUT_MS) { last.isReady.value }
        rule.waitUntil(TIMEOUT_MS) { last.settings.value.main.initialTimeMs == shortcut.settings.main.initialTimeMs }
        third.onActivity {
            last.resetAllSettings()
            last.reset()
        }
        third.close()
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val SETTLE_MS = 2_000L
    }
}
