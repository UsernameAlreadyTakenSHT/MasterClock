package com.masterclock.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import com.masterclock.app.logic.AppColors
import com.masterclock.app.logic.AppFont
import com.masterclock.app.logic.ChessTimerViewModel
import com.masterclock.app.logic.ClockOrientation
import com.masterclock.app.logic.DigitSize
import com.masterclock.app.logic.FlavorConfig
import com.masterclock.app.logic.PlayerSettings
import com.masterclock.app.logic.TimerMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.Collections
import kotlin.math.abs

/**
 * A Display or Audio setting reaching the clock as the players meet it: its colours, the size of
 * each side, which way its digits face, their font, and its sounds. core pins what each setting
 * means; nothing there can see the screen, nor hear it, and a setting that stopped at the settings
 * page would pass every test it has.
 *
 * What is on screen is read from the pixels, captured as drawn; what is heard, from
 * listenToTheSounds, which names every sound the clock asks for. They reset the app's settings.
 */
class ClockSettingsFlowTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val viewModel get() = ViewModelProvider(rule.activity)[ChessTimerViewModel::class.java]
    private val settings get() = viewModel.settings.value
    private val state get() = viewModel.uiState.value

    private val heard: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private fun say(id: Int, vararg args: Any) = rule.activity.getString(id, *args)

    private fun exists(matcher: SemanticsMatcher) = rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun await(matcher: SemanticsMatcher) = rule.waitUntil(TIMEOUT_MS) { exists(matcher) }

    private fun control(id: Int) = rule.onNode(hasContentDescription(say(id)) and hasClickAction())

    private fun player(number: Int) = rule.onNode(hasContentDescription(say(R.string.a11y_player_clock, number, ""), substring = true))

    private fun switch(label: Int) = rule.onNode(hasText(say(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))

    private fun change(edit: (com.masterclock.app.logic.ChessClockSettings) -> com.masterclock.app.logic.ChessClockSettings) =
        rule.runOnUiThread { viewModel.updateSettings(edit(settings)); viewModel.reset() }

    /** Into the settings, on [tab]; back to the clock is [backToTheClock]. */
    private fun openSettingsOn(tab: Int) {
        control(R.string.timer_settings).performClick()
        await(hasText(say(tab)))
        rule.onAllNodes(hasText(say(tab)) and hasClickAction())[0].performClick()
    }

    private fun backToTheClock() {
        control(R.string.common_back).performClick()
        await(hasContentDescription(say(R.string.timer_start)))
    }

    /** The game ended, so that the clock comes back from the settings reading Start. */
    private fun clearTheClock() {
        rule.runOnUiThread { viewModel.reset() }
        await(hasContentDescription(say(R.string.timer_start)))
    }

    private fun start() {
        control(R.string.timer_start).performClick()
        rule.waitUntil(TIMEOUT_MS) { state.activePlayer == 1 }
    }

    private fun height(number: Int) = player(number).fetchSemanticsNode().boundsInRoot.height

    private fun picture(number: Int): Bitmap = player(number).captureToImage().asAndroidBitmap()

    /** The colour of a side away from its digits: a tenth in from its left edge, half way down. */
    private fun backgroundOf(number: Int): Int = picture(number).let { it.getPixel(it.width / 10, it.height / 2) }

    private fun near(a: Int, b: Int) =
        abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b)) < 30

    /**
     * Where player 2's face ends for a reading: above the navigation bar. The face runs under the
     * bar, and on Android 8.0 to 9 the bar is not see-through: its scrim is painted in the app's own
     * window, a pale band across the whole foot of the capture, which read as ink as wide as the
     * screen. Every reading there measured wider than tall, turned or not, and nothing was wrong on
     * the screen.
     */
    private fun footOf(p: Bitmap): Int =
        p.height - (ViewCompat.getRootWindowInsets(rule.activity.window.decorView)?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0)

    /**
     * Width and height of what is drawn on player 2's background: its digits and labels. Read below
     * the top quarter, where the control bar lies over the side and is in the capture: a wide pale
     * bar, counted as ink, made every reading wider than tall, turned or not. And above the
     * navigation bar, for the same reason; see [footOf].
     */
    private fun ink(number: Int): Pair<Int, Int> {
        val p = picture(number)
        val bg = p.getPixel(p.width / 10, p.height / 2)
        var left = p.width; var right = -1; var top = p.height; var bottom = -1
        for (y in p.height / 4 until footOf(p) step 2) for (x in 0 until p.width step 2) {
            val c = p.getPixel(x, y)
            if (Color.alpha(c) > 200 && !near(c, bg) &&
                abs(Color.red(c) - Color.red(bg)) + abs(Color.green(c) - Color.green(bg)) + abs(Color.blue(c) - Color.blue(bg)) > 120) {
                if (x < left) left = x; if (x > right) right = x; if (y < top) top = y; if (y > bottom) bottom = y
            }
        }
        return (right - left) to (bottom - top)
    }

    @Before
    fun startFromTheDefaults() {
        rule.waitUntil(TIMEOUT_MS) { viewModel.isReady.value }
        // Display and Audio are tabs of the full settings only.
        assumeTrue(FlavorConfig.hasFullSettingsTabs())
        rule.runOnUiThread {
            viewModel.resetAllSettings()
            viewModel.reset()
            viewModel.listenToTheSounds { heard += it }
        }
        await(hasContentDescription(say(R.string.timer_start)))
    }

    @After
    fun leaveNothingBehind() {
        if (!FlavorConfig.hasFullSettingsTabs()) return
        rule.runOnUiThread {
            viewModel.listenToTheSounds(null)
            viewModel.reset()
            viewModel.resetAllSettings()
        }
    }

    // --- Display ---

    @Test
    fun theColoursChosenAreTheColoursOfEachSide() {
        change { it.copy(activeColor = MAGENTA, inactiveColor = CYAN) }
        start()

        // The colour fades in over 300ms.
        rule.waitUntil(TIMEOUT_MS) { near(backgroundOf(1), MAGENTA.toInt()) }
        rule.waitUntil(TIMEOUT_MS) { near(backgroundOf(2), CYAN.toInt()) }

        player(1).performClick()
        rule.waitUntil(TIMEOUT_MS) { near(backgroundOf(2), MAGENTA.toInt()) && near(backgroundOf(1), CYAN.toInt()) }
    }

    @Test
    fun activeSideBiggerGrowsWhoeverIsOnTheMove() {
        start()
        Thread.sleep(1_000)
        rule.waitForIdle()
        // Off by default: the two halves alike, whoever is on the move.
        assertEquals(height(1), height(2), 2f)
        clearTheClock()

        openSettingsOn(R.string.settings_tab_display)
        switch(R.string.settings_active_side_bigger).performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { settings.activePlayerSideBigger }
        backToTheClock()

        start()
        // Half as big again, after a spring that takes its time.
        rule.waitUntil(TIMEOUT_MS) { height(1) > height(2) * 1.3f }
        player(1).performClick()
        rule.waitUntil(TIMEOUT_MS) { height(2) > height(1) * 1.3f }
    }

    @Test
    fun anOrientationTurnsTheDigitsOnTheSide() {
        // Upright, the reading is wider than it is tall.
        val (w, h) = ink(2)
        assertTrue("upright ink ${w}x$h", w > h)

        openSettingsOn(R.string.settings_tab_display)
        rule.onNode(hasText(say(R.string.settings_horiz_left)) and hasClickAction()).performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { settings.clockOrientation == ClockOrientation.HORIZONTAL_LEFT }
        backToTheClock()

        // Turned a quarter, for players sitting at the ends of the table: taller than it is wide.
        rule.waitUntil(TIMEOUT_MS) { ink(2).let { (tw, th) -> th > tw } }
    }

    /**
     * Where player 2's reading lies between the head and the foot of its face, turned a quarter: it
     * starts under the control bar, which lies 38dp over the head of this face, and ends short of the
     * foot of the screen.
     */
    private fun assertTheReadingIsOnItsFace(what: String) {
        rule.waitUntil(TIMEOUT_MS) { ink(2).let { (w, h) -> h > w } }
        rule.waitForIdle()

        val p = picture(2)
        val dp = rule.activity.resources.displayMetrics.density
        val bg = p.getPixel(p.width / 10, p.height / 2)
        val from = (44 * dp).toInt()
        var top = p.height; var bottom = -1
        for (y in from until footOf(p)) for (x in p.width / 4 until p.width * 3 / 4 step 2) {
            val c = p.getPixel(x, y)
            if (Color.alpha(c) > 200 && abs(Color.red(c) - Color.red(bg)) + abs(Color.green(c) - Color.green(bg)) + abs(Color.blue(c) - Color.blue(bg)) > 120) {
                if (y < top) top = y; if (y > bottom) bottom = y
            }
        }
        assertTrue("$what: the reading starts at $top of ${p.height}, under the control bar", top >= from + (4 * dp).toInt())
        assertTrue("$what: the reading ends at $bottom of ${p.height}, at the foot of the screen", bottom <= p.height - (40 * dp).toInt())
    }

    /**
     * Fit, the longest reading there is, turned a quarter: it ends short of the control bar above it
     * and of the foot of the screen. It was sized for the screen's width and laid along half its
     * height, so this says the most on a 16:9 screen (`wm size 1080x1920`), where that half is the
     * shorter of the two.
     */
    @Test
    fun aReadingTurnedOnItsSideStaysOnItsFace() {
        change { it.copy(clockOrientation = ClockOrientation.HORIZONTAL_LEFT, digitSize = DigitSize.FIT) }
        assertTheReadingIsOnItsFace("Left, Fit")
    }

    /** The same of every size, turned either way: Fit turned to the left was the one case looked at. */
    @Test
    fun aReadingOfAnySizeTurnedEitherWayStaysOnItsFace() {
        for (orientation in listOf(ClockOrientation.HORIZONTAL_LEFT, ClockOrientation.HORIZONTAL_RIGHT)) {
            for (size in DigitSize.entries) {
                change { it.copy(clockOrientation = orientation, digitSize = size) }
                rule.waitUntil(TIMEOUT_MS) { settings.clockOrientation == orientation && settings.digitSize == size }
                assertTheReadingIsOnItsFace("$orientation, $size")
            }
        }
    }

    /**
     * And on the smaller of two faces: with Active side bigger the player waiting has two fifths of
     * the screen, a shorter half still than the one the reading was fitted to.
     */
    @Test
    fun aReadingTurnedOnItsSideStaysOnTheSmallerFace() {
        for (size in DigitSize.entries) {
            change { it.copy(clockOrientation = ClockOrientation.HORIZONTAL_LEFT, digitSize = size, activePlayerSideBigger = true) }
            start()
            // Player 1 on the move: player 2's is the smaller face, once the spring has settled.
            rule.waitUntil(TIMEOUT_MS) { height(1) > height(2) * 1.3f }
            Thread.sleep(SPRING_MS)
            assertTheReadingIsOnItsFace("the smaller face, $size")
            clearTheClock()
        }
    }

    @Test
    fun theDigitSizeChosenIsTheSizeDrawn() {
        // Large by default; Small is narrower, and Fit fills the face from one margin to the other.
        val large = ink(2).first

        openSettingsOn(R.string.settings_tab_display)
        rule.onNode(hasText(say(R.string.digit_size_small)) and hasClickAction()).performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { settings.digitSize == DigitSize.SMALL }
        backToTheClock()
        rule.waitUntil(TIMEOUT_MS) { ink(2).first < large * 0.8f }

        openSettingsOn(R.string.settings_tab_display)
        rule.onNode(hasText(say(R.string.digit_size_fit)) and hasClickAction()).performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { settings.digitSize == DigitSize.FIT }
        backToTheClock()
        // Not "wider than Large by so much": on a 360dp phone Large is already three quarters of the
        // face, and Fit has little left to add. What Fit promises is the width itself, at any size.
        rule.waitUntil(TIMEOUT_MS) { ink(2).first.let { it >= large && it > picture(2).width * 0.8f } }
    }

    @Test
    fun theFontChosenIsTheFaceOfTheDigits() {
        val system = picture(2)

        change { it.copy(appFont = AppFont.NOTO_SANS_MONO) }

        rule.waitUntil(TIMEOUT_MS) { settings.appFont == AppFont.NOTO_SANS_MONO && !picture(2).sameAs(system) }
    }

    @Test
    fun theColoursChosenInDisplayReachTheSettings() {
        assertEquals(AppColors.BLUE, settings.appColors)

        openSettingsOn(R.string.settings_tab_display)
        rule.onNode(hasText(say(R.string.colors_violet)) and hasClickAction()).performScrollTo().performClick()

        rule.waitUntil(TIMEOUT_MS) { settings.appColors == AppColors.VIOLET }
    }

    // --- Audio ---

    @Test
    fun theSwitchSoundIsHeardOnlyOnceSwitchedOn() {
        start()
        player(1).performClick()
        rule.waitUntil(TIMEOUT_MS) { state.activePlayer == 2 }
        rule.waitForIdle()
        // Off by default.
        assertFalse(heard.contains("switch"))
        clearTheClock()

        openSettingsOn(R.string.settings_tab_audio)
        switch(R.string.settings_play_switch_sound).performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { settings.playSwitchSound }
        backToTheClock()

        heard.clear()
        start()
        player(1).performClick()
        rule.waitUntil(TIMEOUT_MS) { heard.contains("switch") }
    }

    /** The preview's button: named as the switch is, and told from it by not being one. */
    private fun tickTockPreview() = rule.onNode(
        hasText(say(R.string.settings_ticking_clock)) and hasClickAction() and
            !SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState)
    )

    @Test
    fun theTickTockPreviewIsATickThenATockWithItsSwitchOff() {
        openSettingsOn(R.string.settings_tab_audio)
        assertFalse(settings.tickTock)
        heard.clear()

        tickTockPreview().performScrollTo().performClick()

        rule.waitUntil(TIMEOUT_MS) { heard.size >= 2 }
        assertEquals(listOf("tick", "tock"), heard.toList())
    }

    @Test
    fun theTickTockPreviewLeftBehindDoesNotTockOnTheClock() {
        openSettingsOn(R.string.settings_tab_audio)
        heard.clear()
        tickTockPreview().performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { heard.contains("tick") }

        backToTheClock()
        // The page fades out over the clock for most of a second and is the preview's until it has
        // gone. On an emulator late in a long series the tock, due a second after the tick, fell
        // within that fade: from the page still, and this counted it as heard on the clock.
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodes(hasText(say(R.string.settings_ticking_clock))).fetchSemanticsNodes().isEmpty() }
        assumeTrue("the tock fell before the page had gone: too slow a device to tell", heard.toList() == listOf("tick"))

        // Past the second at which the tock was due.
        Thread.sleep(1_800)
        rule.waitForIdle()
        assertEquals(listOf("tick"), heard.toList())
    }

    @Test
    fun theTickTockPreviewDoesNotTockOnceTheAppIsLeft() {
        openSettingsOn(R.string.settings_tab_audio)
        heard.clear()
        tickTockPreview().performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { heard.contains("tick") }

        // Home: the page stays where it is, stopped and out of sight.
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        try {
            // The tock is due a second after the tick, and an emulator twenty minutes into a series
            // can take longer than that to leave the app: the tock then fell before it was left,
            // which is the preview doing what it should, and this counted it as heard after.
            val heardOnLeaving = heard.toList()
            assumeTrue("the tock fell before the app was left: too slow a device to tell", heardOnLeaving == listOf("tick"))
            Thread.sleep(1_800)
            assertEquals(listOf("tick"), heard.toList())
        } finally {
            rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        }
    }

    @Test
    fun theTickTockIsHeardOnceASecondOnceSwitchedOn() {
        start()
        Thread.sleep(2_500)
        rule.waitForIdle()
        // Off by default.
        assertFalse(heard.any { it == "tick" || it == "tock" })
        clearTheClock()

        openSettingsOn(R.string.settings_tab_audio)
        switch(R.string.settings_ticking_clock).performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { settings.tickTock }
        backToTheClock()

        heard.clear()
        start()
        Thread.sleep(4_500)
        rule.waitForIdle()
        val ticking = heard.filter { it == "tick" || it == "tock" }
        // One a second, not one a frame: four or five in four and a half seconds.
        assertTrue("heard $ticking", ticking.size in 4..6)
        // Alternating, as a mechanical clock does.
        assertTrue("heard $ticking", ticking.zipWithNext().all { (a, b) -> a != b })
    }

    @Test
    fun theTickTockKeepsItsRhythmAcrossAMove() {
        change { it.copy(tickTock = true, playSwitchSound = true) }
        val timeline: MutableList<Pair<Long, String>> = Collections.synchronizedList(mutableListOf())
        rule.runOnUiThread { viewModel.listenToTheSounds { timeline += android.os.SystemClock.elapsedRealtime() to it } }
        start()
        Thread.sleep(2_600)
        player(1).performClick()
        rule.waitUntil(TIMEOUT_MS) { state.activePlayer == 2 }
        Thread.sleep(3_300)
        player(2).performClick()
        rule.waitUntil(TIMEOUT_MS) { state.activePlayer == 1 }
        Thread.sleep(3_300)
        rule.waitForIdle()

        val events = synchronized(timeline) { timeline.toList() }
        val t0 = events.first().first
        val told = events.joinToString { (t, s) -> "${t - t0} $s" }
        android.util.Log.i("TickTockRhythm", told)
        // A second apart, moves or not. Ticks that followed the clock on the move were a second apart
        // within one clock, and anything from nothing to a second across a move.
        val ticks = events.filter { it.second == "tick" || it.second == "tock" }.map { it.first }
        assertTrue("heard $told", ticks.size >= 8)
        for ((a, b) in ticks.zipWithNext()) {
            assertTrue("${b - a} ms between two ticks: $told", b - a in 850L..1_150L)
        }
        assertTrue("two moves: $told", events.count { it.second == "switch" } == 2)
    }

    @Test
    fun theTripleBeepIsHeardWhenTimeRunsOutOnceSwitchedOn() {
        openSettingsOn(R.string.settings_tab_audio)
        switch(R.string.settings_triple_beep).performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { settings.tripleBeepTimeUp }
        backToTheClock()

        val second = PlayerSettings(mode = TimerMode.SUDDEN_DEATH, initialTimeMs = 1_000)
        change { it.copy(main = second, p1Custom = second, p2Custom = second) }
        heard.clear()
        start()

        rule.waitUntil(TIMEOUT_MS) { state.players[0].isOutOfTime }
        rule.waitUntil(TIMEOUT_MS) { heard.contains("triple") }
    }

    @Test
    fun noTripleBeepWhenItIsSwitchedOff() {
        val second = PlayerSettings(mode = TimerMode.SUDDEN_DEATH, initialTimeMs = 1_000)
        change { it.copy(main = second, p1Custom = second, p2Custom = second, tripleBeepTimeUp = false) }
        heard.clear()
        start()

        rule.waitUntil(TIMEOUT_MS) { state.players[0].isOutOfTime }
        Thread.sleep(1_000)
        assertFalse(heard.contains("triple"))
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        /** For the spring that grows the side on the move to come to rest. */
        const val SPRING_MS = 1_500L
        const val MAGENTA = 0xFFFF00FFL
        const val CYAN = 0xFF00FFFFL
    }
}
