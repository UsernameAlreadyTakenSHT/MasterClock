package com.masterclock.app

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.masterclock.app.logic.AppThemeMode
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.FlavorConfig
import com.masterclock.app.logic.LOW_BATTERY_PERCENT
import com.masterclock.app.logic.PlayerSettings
import com.masterclock.app.logic.TimerMode
import com.masterclock.app.logic.withThemeMode
import com.masterclock.app.ui.theme.navigationBarScrim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The clock screen as a player and a screen reader meet it: real touches on the real activity, and
 * what TalkBack is handed, which is the semantics tree.
 *
 * The logic is pinned in `core`, and nothing there can see that a press reaches it, that a dialog
 * stands between Reset and the game, or that a turn reaches the live region. These cover the paths
 * where that would cost a game. Run with `connectedCompleteDebugAndroidTest`, on a device or
 * emulator; they reset the app's settings.
 */
class ClockFlowsTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]

    private fun say(id: Int, vararg args: Any) = rule.activity.getString(id, *args)

    private fun exists(matcher: SemanticsMatcher, merged: Boolean = true) =
        rule.onAllNodes(matcher, useUnmergedTree = !merged).fetchSemanticsNodes().isNotEmpty()

    private fun await(matcher: SemanticsMatcher, merged: Boolean = true) =
        rule.waitUntil(TIMEOUT_MS) { exists(matcher, merged) }

    /** The question before a Berserk, to whichever player the first button belongs to. */
    private fun awaitBerserkQuestion() =
        rule.waitUntil(TIMEOUT_MS) { (1..2).any { exists(hasText(say(R.string.timer_berserk_title, it))) } }

    private fun described(text: String) = hasContentDescription(text, substring = true)

    /** The live region, which is what TalkBack speaks without being asked. */
    private fun announced(text: String) = hasContentDescription(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    private fun control(id: Int) = rule.onNode(hasContentDescription(say(id)) and hasClickAction())

    private fun player(number: Int) = rule.onNode(described(say(R.string.a11y_player_clock, number, "")))

    private fun playerOnTheMove(number: Int) = described(say(R.string.a11y_player_clock, number, "")) and described(YOUR_TURN)

    @Before
    fun startFromTheDefaults() {
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            viewModel.reset()
        }
        await(hasContentDescription(say(R.string.timer_start)))
    }

    @Test
    fun startGivesTheClockToPlayerOneAndSaysSo() {
        control(R.string.timer_start).performClick()

        await(playerOnTheMove(1))
        await(announced(say(R.string.a11y_announce_to_move, 1)), merged = false)
        assertEquals(1, viewModel.uiState.value.activePlayer)
    }

    @Test
    fun aPressPassesTheTurnAndSaysSo() {
        control(R.string.timer_start).performClick()
        await(playerOnTheMove(1))

        player(1).performClick()

        await(playerOnTheMove(2))
        await(announced(say(R.string.a11y_announce_to_move, 2)), merged = false)
        assertEquals(2, viewModel.uiState.value.activePlayer)
    }

    /**
     * A long game on a low battery is warned of when Play starts it, as when a press does: the
     * warning was asked for after a press alone. What is waited for is the Toast itself, in the
     * system's own queue of them: nothing in the app's tree shows one, and a Toast the system draws
     * is not announced to a test as an accessibility event. Its words are there from Android 11;
     * before that the queue names the app alone, and the test settles for that.
     *
     * The battery is the device's, and `dumpsys battery` moves what the system broadcasts, not the
     * charge the app reads. So this skips itself unless the battery is low and unplugged, and says
     * how an emulator is put there.
     */
    @Test
    fun aLongGameStartedByPlayOnALowBatteryIsWarnedOf() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun shell(command: String) =
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes().decodeToString() }
        fun toasts() = shell("dumpsys notification").substringAfter("Toast Queue:", "").substringBefore("Notification List:")
        val percent = (rule.activity.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val plugged = rule.activity.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        assumeTrue(
            "needs a battery unplugged and at $LOW_BATTERY_PERCENT% or less, and reads $percent%, plugged $plugged: " +
                "`adb emu power capacity 10` and `adb emu power ac off`",
            !plugged && percent in 0..LOW_BATTERY_PERCENT,
        )
        rule.runOnUiThread {
            viewModel.updateSettings(viewModel.settings.value.copy(main = PlayerSettings(initialTimeMs = 90 * 60_000L)))
            viewModel.reset()
        }
        await(hasContentDescription(say(R.string.timer_start)))
        assertFalse("a warning before the game has started", rule.activity.packageName in toasts())

        control(R.string.timer_start).performClick()

        await(playerOnTheMove(1))
        val warning = say(R.string.toast_low_battery, percent)
        rule.waitUntil(TIMEOUT_MS) {
            toasts().let { rule.activity.packageName in it && (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || warning in it) }
        }
    }

    /**
     * On Android 8.0 to 9 the navigation bar is not see-through, and its scrim is the app's to set:
     * it stayed light under a Dark or Black app on a light system, the buttons white on it.
     */
    @Test
    fun onAndroid8And9TheNavigationBarFollowsTheAppsTheme() {
        assumeTrue(Build.VERSION.SDK_INT in Build.VERSION_CODES.O..Build.VERSION_CODES.P)

        for ((mode, light) in listOf(AppThemeMode.DARK to false, AppThemeMode.LIGHT to true, AppThemeMode.BLACK to false)) {
            rule.runOnUiThread { viewModel.updateSettings(viewModel.settings.value.withThemeMode(mode)) }
            @Suppress("DEPRECATION")
            rule.waitUntil(TIMEOUT_MS) { rule.activity.window.navigationBarColor == navigationBarScrim(light) }
        }
    }

    @Test
    fun aPressOnTheClockThatIsNotRunningDoesNothing() {
        control(R.string.timer_start).performClick()
        await(playerOnTheMove(1))

        player(2).performClick()
        rule.waitForIdle()

        assertEquals(1, viewModel.uiState.value.activePlayer)
    }

    @Test
    fun pauseStopsTheClockAndResumeStartsIt() {
        control(R.string.timer_start).performClick()
        await(playerOnTheMove(1))

        control(R.string.timer_pause).performClick()

        await(hasContentDescription(say(R.string.timer_resume)))
        await(announced(say(R.string.a11y_announce_paused)), merged = false)
        val stopped = viewModel.uiState.value.players[0].timeRemainingMs
        Thread.sleep(300)
        rule.waitForIdle()
        assertEquals(stopped, viewModel.uiState.value.players[0].timeRemainingMs)

        control(R.string.timer_resume).performClick()

        await(hasContentDescription(say(R.string.timer_pause)))
        await(announced(say(R.string.a11y_announce_to_move, 1)), merged = false)
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.players[0].timeRemainingMs < stopped }
    }

    @Test
    fun resetAsksFirstAndCancelKeepsTheGame() {
        control(R.string.timer_start).performClick()
        await(playerOnTheMove(1))

        control(R.string.common_reset).performClick()

        await(hasText(say(R.string.timer_reset_title)))
        rule.onNode(hasText(say(R.string.common_cancel))).performClick()

        rule.waitUntil(TIMEOUT_MS) { !exists(hasText(say(R.string.timer_reset_title))) }
        assertNotNull(viewModel.uiState.value.activePlayer)
    }

    @Test
    fun resetConfirmedEndsTheGame() {
        control(R.string.timer_start).performClick()
        await(playerOnTheMove(1))

        control(R.string.common_reset).performClick()
        await(hasText(say(R.string.timer_reset_title)))
        rule.onNode(hasText(say(R.string.common_reset)) and hasClickAction()).performClick()

        await(hasContentDescription(say(R.string.timer_start)))
        assertNull(viewModel.uiState.value.activePlayer)
    }

    @Test
    fun resetWithNoGameRunningAsksNothing() {
        control(R.string.common_reset).performClick()
        rule.waitForIdle()

        assertFalse(exists(hasText(say(R.string.timer_reset_title))))
    }

    @Test
    fun aRunningClockIsDescribedByStepsAndAStoppedOneExactly() {
        control(R.string.timer_start).performClick()

        // Whole minutes while it runs: exact seconds kept TalkBack reading a focused clock aloud.
        await(playerOnTheMove(1))
        // The words in the device's language: "minute" is not in "Minuten", and this failed in German.
        fun unit(id: Int) = rule.activity.resources.getQuantityString(id, 2, 2).replace("2", "").trim()
        val minutes = unit(R.plurals.a11y_minutes)
        val seconds = unit(R.plurals.a11y_seconds)
        val running = playerDescription(1)
        assertTrue(running, running.contains(minutes))
        assertFalse(running, running.contains(seconds))

        control(R.string.timer_pause).performClick()
        await(hasContentDescription(say(R.string.timer_resume)))

        rule.waitUntil(TIMEOUT_MS) { playerDescription(1).contains(seconds) }
    }

    @Test
    fun berserkHalvesOneClockAndPassesNoTurn() {
        // Lite and Mini have no Behaviour tab, where Berserk is allowed, and no import to bring it in.
        assumeTrue(FlavorConfig.hasFullSettingsTabs())
        rule.runOnUiThread { viewModel.updateSettings(viewModel.settings.value.copy(allowBerserk = true)) }
        val button = hasText(say(R.string.timer_berserk)) and hasClickAction()
        await(button)

        // A press on the face passes the turn on its way down, which a button inside it would too.
        rule.onAllNodes(button)[0].performClick()
        // Nothing yet: it is asked first, and the clock is out of reach behind the question.
        awaitBerserkQuestion()
        assertTrue(viewModel.uiState.value.players.none { it.hasBerserked })
        rule.onNode(button).performClick()

        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.players.any { it.hasBerserked } }
        val players = viewModel.uiState.value.players
        assertNull(viewModel.uiState.value.activePlayer)
        assertEquals(listOf(300_000L, 600_000L), players.map { it.timeRemainingMs }.sorted())
    }

    @Test
    fun berserkCancelledLeavesTheClockWhole() {
        assumeTrue(FlavorConfig.hasFullSettingsTabs())
        rule.runOnUiThread { viewModel.updateSettings(viewModel.settings.value.copy(allowBerserk = true)) }
        val button = hasText(say(R.string.timer_berserk)) and hasClickAction()
        await(button)
        // Each player's button says whose it is.
        await(hasContentDescription(say(R.string.a11y_berserk_player, 2)))
        rule.onAllNodes(button)[0].performClick()
        awaitBerserkQuestion()
        rule.onNode(hasText(say(R.string.common_cancel)) and hasClickAction()).performClick()
        rule.waitForIdle()
        assertTrue(viewModel.uiState.value.players.none { it.hasBerserked })
        assertEquals(listOf(600_000L, 600_000L), viewModel.uiState.value.players.map { it.timeRemainingMs })
    }

    @Test
    fun aBerserkBeforeTheFirstPressGoesInTheLog() {
        // Lite and Mini have no Behaviour tab, where Berserk is allowed, and no import to bring it in.
        assumeTrue(FlavorConfig.hasFullSettingsTabs())
        // The game looked for is the one played here: a previous run's Berserk game, newest in the
        // history, would otherwise answer for it.
        rule.waitUntil(TIMEOUT_MS) { viewModel.isHistoryLoaded.value }
        rule.runOnUiThread { viewModel.clearAllLogs() }
        rule.waitUntil(TIMEOUT_MS) { viewModel.gameHistory.value.isEmpty() }
        rule.runOnUiThread { viewModel.updateSettings(viewModel.settings.value.copy(allowBerserk = true)) }
        val button = hasText(say(R.string.timer_berserk)) and hasClickAction()
        await(button)
        rule.onAllNodes(button)[0].performClick()
        awaitBerserkQuestion()
        rule.onNode(button).performClick()
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.players.any { it.hasBerserked } }

        control(R.string.timer_start).performClick()
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer != null }
        // One move, so that the game is one Last Games keeps: an empty one is dropped, and this passed
        // only on a device whose history some earlier game had already filled.
        rule.runOnUiThread { viewModel.startOrSwitch(viewModel.uiState.value.activePlayer!!) }
        rule.runOnUiThread { viewModel.reset() }

        rule.waitUntil(TIMEOUT_MS) { viewModel.gameHistory.value.firstOrNull()?.events.orEmpty().any { it.eventType == "BERSERK" } }
    }

    @Test
    fun aRunningGameGoesOnThroughARecreation() {
        // Pause when in background is on by default, and a recreation is not the background: a
        // tablet or a foldable ignores the portrait lock, and turning one paused the game.
        assertTrue(viewModel.settings.value.pauseOnBackground)
        control(R.string.timer_start).performClick()
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer != null && !viewModel.uiState.value.isPaused }
        rule.activityRule.scenario.recreate()
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        rule.waitForIdle()
        assertFalse(viewModel.uiState.value.isPaused)
    }

    @Test
    fun underTheArbitersPanelTheBarIsOutOfReachAndTheClockStaysStopped() {
        assumeTrue(FlavorConfig.hasArbitre())
        control(R.string.timer_start).performClick()
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.activePlayer != null }
        rule.runOnUiThread { viewModel.pause() }
        rule.waitUntil(TIMEOUT_MS) { viewModel.uiState.value.isPaused }
        rule.runOnUiThread { viewModel.toggleArbitreMode() }
        await(hasText(say(R.string.timer_arbitre_control)))

        // TalkBack went through the panel to Play: the clock ran with the panel open and nothing closed it.
        assertFalse(exists(hasContentDescription(say(R.string.timer_settings)) and hasClickAction()))
        assertFalse(exists(hasContentDescription(say(R.string.timer_resume)) and hasClickAction()))
        rule.runOnUiThread { viewModel.resume() }
        rule.waitForIdle()
        assertTrue(viewModel.uiState.value.isPaused)
    }

    @Test
    fun aClockOffersTalkBackTheSwitchByName() {
        val action = player(1).fetchSemanticsNode().config[SemanticsActions.OnClick]
        assertEquals(say(R.string.timer_switch_turn), action.label)
    }

    @Test
    fun theControlsAreOnScreen() {
        control(R.string.timer_start).assertIsDisplayed()
        control(R.string.common_reset).assertIsDisplayed()
    }

    private fun playerDescription(number: Int) =
        player(number).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()

    @Test
    fun nothingBeneathTheArbitersPanelTakesATouch() {
        assumeTrue(FlavorConfig.hasArbitre())
        // PHASES: the bar sits low on the screen, clear of the panel, under the dimmed area alone.
        // With two clocks the bar is in the middle, and the panel itself would be what stopped it.
        rule.runOnUiThread {
            val settings = viewModel.settings.value
            viewModel.updateSettings(settings.copy(main = settings.main.copy(mode = TimerMode.PHASES)))
        }
        await(hasContentDescription(say(R.string.timer_start)))
        control(R.string.timer_start).performClick()
        await(hasContentDescription(say(R.string.timer_pause)))
        control(R.string.timer_pause).performClick()
        await(hasContentDescription(say(R.string.timer_resume)))
        // Where Resume is, taken before the panel opens: under it the bar is out of a screen
        // reader's reach, so there is no node left to click, and it is the finger this is about.
        val resume = control(R.string.timer_resume).fetchSemanticsNode().boundsInRoot.center
        control(R.string.timer_arbitre).performClick()
        await(hasText(say(R.string.timer_arbitre_control)))

        rule.onRoot().performTouchInput { click(resume) }
        rule.waitForIdle()

        assertTrue(viewModel.uiState.value.isPaused)
        assertTrue(viewModel.uiState.value.isArbitreMode)
    }

    private val YOUR_TURN get() = say(R.string.a11y_player_clock_active, 1, "").substringAfterLast(",").trim()

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
