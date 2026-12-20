package com.masterclock.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.masterclock.app.R
import com.masterclock.app.logic.AppColors
import com.masterclock.app.logic.AppFont
import com.masterclock.app.logic.AppThemeMode
import com.masterclock.app.logic.ClockAnnouncement
import com.masterclock.app.logic.DigitSize
import com.masterclock.app.logic.FlagBehavior
import com.masterclock.app.logic.GameType
import com.masterclock.app.logic.PlayerOrderType
import com.masterclock.app.logic.TimePadding
import com.masterclock.app.logic.spokenDuration

/**
 * Turns the screen-reader data that core reports into a sentence.
 *
 * core deliberately has no resources of its own, so the arithmetic lives there and the wording
 * lives here. That split is what lets the announcement logic stay covered by plain unit tests, and
 * what makes these strings translatable at all.
 */

/** "5 minutes 3 seconds", dropping the components that are zero. */
@Composable
fun spokenDurationText(ms: Long): String {
    val duration = spokenDuration(ms)
    if (duration.isExpired) return stringResource(R.string.a11y_no_time_left)

    val parts = mutableListOf<String>()
    if (duration.hours > 0) {
        parts += pluralStringResource(R.plurals.a11y_hours, duration.hours.toInt(), duration.hours)
    }
    if (duration.minutes > 0) {
        parts += pluralStringResource(R.plurals.a11y_minutes, duration.minutes.toInt(), duration.minutes)
    }
    // Always say something, so a clock under a minute does not read as silence.
    if (duration.seconds > 0 || parts.isEmpty()) {
        parts += pluralStringResource(R.plurals.a11y_seconds, duration.seconds.toInt(), duration.seconds)
    }
    return parts.joinToString(" ")
}

@Composable
fun clockAnnouncementText(announcement: ClockAnnouncement): String = when (announcement) {
    is ClockAnnouncement.OutOfTime ->
        stringResource(R.string.a11y_announce_out_of_time, announcement.playerIndex)

    ClockAnnouncement.Finished -> stringResource(R.string.a11y_announce_finished)

    ClockAnnouncement.Paused -> stringResource(R.string.a11y_announce_paused)

    is ClockAnnouncement.ToMove -> {
        val base = stringResource(R.string.a11y_announce_to_move, announcement.playerIndex)
        val periods = announcement.byoyomiPeriodsRemaining
        when {
            periods == null -> base
            periods > 0 -> stringResource(
                R.string.a11y_announce_byoyomi_periods,
                base,
                pluralStringResource(R.plurals.a11y_periods_left, periods, periods),
            )
            else -> stringResource(R.string.a11y_announce_byoyomi, base)
        }
    }
}

/**
 * Labels for the enum-backed option rows.
 *
 * These used to be derived with `name.lowercase().replaceFirstChar { it.uppercase() }`, which put
 * user-visible English in places where no string literal existed -- invisible to any search for
 * quoted text, and impossible to translate.
 */
@Composable
fun FlagBehavior.label(): String = when (this) {
    FlagBehavior.FREEZE -> stringResource(R.string.flag_freeze)
    FlagBehavior.FLAG -> stringResource(R.string.flag_flag)
    FlagBehavior.NEGATIVE -> stringResource(R.string.flag_negative)
    FlagBehavior.REVERSE -> stringResource(R.string.flag_reverse)
}

/** Labelled by the shape produced rather than by the word, so the choice reads at a glance. */
@Composable
fun TimePadding.label(): String = when (this) {
    TimePadding.FULL -> stringResource(R.string.padding_full)
    TimePadding.STANDARD -> stringResource(R.string.padding_standard)
    TimePadding.MINIMAL -> stringResource(R.string.padding_minimal)
}

@Composable
fun AppFont.label(): String = when (this) {
    AppFont.SYSTEM -> stringResource(R.string.font_system)
    // Names, the same in every language.
    AppFont.NOTO_SANS -> "Noto Sans"
    AppFont.NOTO_SANS_MONO -> "Noto Sans Mono"
}

@Composable
fun AppColors.label(): String = when (this) {
    AppColors.BLUE -> stringResource(R.string.colors_blue)
    AppColors.VIOLET -> stringResource(R.string.colors_violet)
    AppColors.DYNAMIC -> stringResource(R.string.colors_dynamic)
}

@Composable
fun DigitSize.label(): String = when (this) {
    DigitSize.SMALL -> stringResource(R.string.digit_size_small)
    DigitSize.LARGE -> stringResource(R.string.digit_size_large)
    DigitSize.FIT -> stringResource(R.string.digit_size_fit)
}

@Composable
fun AppThemeMode.label(): String = when (this) {
    AppThemeMode.LIGHT -> stringResource(R.string.theme_light)
    AppThemeMode.DARK -> stringResource(R.string.theme_dark)
    AppThemeMode.BLACK -> stringResource(R.string.theme_black)
    AppThemeMode.AUTO -> stringResource(R.string.theme_auto)
}

@Composable
fun GameType.label(): String = when (this) {
    GameType.CHESS -> stringResource(R.string.game_chess)
    GameType.DRAUGHTS -> stringResource(R.string.game_draughts)
    GameType.SHOGI -> stringResource(R.string.game_shogi)
}

@Composable
fun PlayerOrderType.label(): String = when (this) {
    PlayerOrderType.LINEAR -> stringResource(R.string.order_linear)
    PlayerOrderType.SNAKE -> stringResource(R.string.order_snake)
    PlayerOrderType.ROTATE -> stringResource(R.string.order_rotate)
    PlayerOrderType.RANDOM -> stringResource(R.string.order_random)
}
