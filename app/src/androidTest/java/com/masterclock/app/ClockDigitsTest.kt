package com.masterclock.app

import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.masterclock.app.logic.ChessClockSettings
import com.masterclock.app.logic.FlavorConfig
import com.masterclock.app.logic.TimePadding
import com.masterclock.app.ui.screens.TimerDisplay
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.Rule

/**
 * The digits a clock face is given, read off the screen: the face draws each unit, each colon, the
 * sign and the fraction as a text of its own, so what a time reads as exists nowhere but there.
 * `core` pins how one unit is padded; which units are shown, when the tenths appear and where the
 * sign goes are decided in the composable.
 */
class ClockDigitsTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private class Reading(val timeMs: Long, val settings: ChessClockSettings, val negative: Boolean)

    private var shown by mutableStateOf(Reading(0, ChessClockSettings(), false))

    /** What the face reads, its texts joined from left to right. */
    private fun read(timeMs: Long, settings: ChessClockSettings = plain, negative: Boolean = false): String {
        shown = Reading(timeMs, settings, negative)
        rule.waitForIdle()
        return rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .sortedBy { it.boundsInRoot.left }
            .joinToString("") { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text } }
    }

    private val plain = ChessClockSettings(timePadding = TimePadding.STANDARD, alwaysShowMinutes = true, showTenthsThresholdMs = 10_000)

    @Test
    fun aTimeReadsAsItsUnitsItsSignAndItsFraction() {
        // The padding is a choice only where the Display tab offers it; elsewhere every unit has two digits.
        assumeTrue(FlavorConfig.hasFullSettingsTabs())
        rule.runOnUiThread {
            rule.activity.setContent { TimerDisplay(shown.timeMs, TextStyle(fontSize = 30.sp), shown.settings, shown.negative) }
        }

        assertEquals("1:02:03", read(3_723_400))
        assertEquals("1:05", read(65_900))
        assertEquals("the hour that has just gone", "59:59", read(3_599_999))
        assertEquals("1:00:00", read(3_600_000))

        // Tenths under the threshold, and not on it.
        assertEquals("0:10", read(10_000))
        assertEquals("0:09.9", read(9_940))
        assertEquals("0:00.0", read(40))
        assertEquals("0:05", read(5_000, plain.copy(showTenthsThresholdMs = 0)))
        assertEquals("2:05.3", read(125_300, plain.copy(showTenthsThresholdMs = Long.MAX_VALUE)))
        assertEquals("0:09.94", read(9_940, plain.copy(showHundredths = true)))
        assertEquals("0:12.3", read(12_340, plain.copy(showTenthsThresholdMs = 20_000, showHundredths = true, showHundredthsOnlyUnder10s = true)))

        // Without the minutes kept, the seconds lead and lose their zero.
        assertEquals("9.9", read(9_940, plain.copy(alwaysShowMinutes = false)))
        assertEquals("45", read(45_000, plain.copy(alwaysShowMinutes = false)))
        assertEquals("0:01:05", read(65_000, plain.copy(alwaysShowHours = true)))
        assertEquals("00:01:05", read(65_000, plain.copy(alwaysShowHours = true, timePadding = TimePadding.FULL)))
        assertEquals("01:05", read(65_000, plain.copy(timePadding = TimePadding.FULL)))

        // An overrun: the sign once, before everything, whichever way the time is stored.
        assertEquals("-1:15", read(75_000, negative = true))
        assertEquals("-1:15", read(-75_000, negative = true))
        assertEquals("-0:03.5", read(3_500, negative = true))
    }
}
