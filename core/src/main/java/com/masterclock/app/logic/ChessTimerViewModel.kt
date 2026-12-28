@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.masterclock.app.logic

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.masterclock.app.data.storedJson
import com.masterclock.core.R as CoreR
import com.masterclock.app.data.Converters
import com.masterclock.app.data.GameDatabase
import com.masterclock.app.data.MAX_READABLE_ROW_BYTES
import com.masterclock.app.data.SettingsRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.milliseconds

/**
 * A duration split into the parts a screen reader should say, for the same reason as
 * [ClockAnnouncement]: the words live in the UI, the arithmetic lives here.
 *
 * Clock faces are formatted as "05:03", which TalkBack reads out digit by digit -- hard to follow
 * when the number changes every second. Components that are zero are reported as such so the UI
 * can drop them and avoid opening with "0 hours".
 */
data class SpokenDuration(
    val hours: Long,
    val minutes: Long,
    val seconds: Long,
    /** True once the clock has run out, where there is no duration left to say. */
    val isExpired: Boolean,
)

fun spokenDuration(ms: Long): SpokenDuration {
    if (ms <= 0L) return SpokenDuration(0, 0, 0, isExpired = true)
    val totalSeconds = ms / 1000
    return SpokenDuration(
        hours = totalSeconds / 3600,
        minutes = (totalSeconds % 3600) / 60,
        seconds = totalSeconds % 60,
        isExpired = false,
    )
}

/**
 * A running clock as a screen reader should hear it: to the minute, then to ten seconds in the last
 * minute. Rounded down, so it never promises time that is not there, except under ten seconds, where
 * that would say the clock had run out.
 *
 * TalkBack reads the node it is on again whenever the description changes. Exact seconds kept it
 * talking for a whole turn, a new reading every three or four seconds, for a player whose finger was
 * simply left on their clock, which is where the double tap that ends a move leaves it.
 */
fun steppedForSpeech(ms: Long): Long = when {
    ms <= 0L -> ms
    ms >= 60_000L -> ms - ms % 60_000L
    else -> (ms - ms % 10_000L).coerceAtLeast(10_000L)
}

/** Where Android counts a screen as large, and stops honouring a lock to portrait. */
const val LARGE_SCREEN_DP = 600

/**
 * How much larger a clock's digits are drawn in a face of this size. Exactly 1 on a phone, whose
 * sizes were chosen by hand. On a tablet those sizes stood in the middle of a face four times too
 * big. It goes by the face's tighter side, so a landscape tablet, wide and short, is not cut off:
 * [referenceWidthDp] and [referenceHeightDp] are the space the unscaled digits are at home in.
 */
fun largeScreenDigitScale(smallestScreenDp: Int, faceWidthDp: Float, faceHeightDp: Float, referenceWidthDp: Float, referenceHeightDp: Float): Float =
    if (smallestScreenDp < LARGE_SCREEN_DP) 1f
    else minOf(faceWidthDp / referenceWidthDp, faceHeightDp / referenceHeightDp).coerceIn(1f, MAX_DIGIT_SCALE)

private const val MAX_DIGIT_SCALE = 3f

/**
 * The name to show players for a mode, as its card in the settings has it. Mode names are not
 * translated. They were made from the constant, and a tile read "Move timer save cap" for the mode
 * the settings call Save & Cap.
 */
fun TimerMode.displayName(): String = when (this) {
    TimerMode.SUDDEN_DEATH -> "Sudden Death"
    TimerMode.FISCHER -> "Fischer"
    TimerMode.BRONSTEIN -> "Bronstein"
    TimerMode.US_DELAY -> "US Delay"
    TimerMode.MOVE_TIMER_STANDARD -> "Move Timer"
    TimerMode.MOVE_TIMER_SAVE_CAP -> "Save & Cap"
    TimerMode.MOVE_TIMER_OVERTIME -> "Overtime"
    TimerMode.MOVE_TIMER_GLOBAL -> "Global"
    TimerMode.MOVE_TIMER_SHARED -> "Shared (Auto)"
    TimerMode.MOVE_TIMER_GLOBAL_SHARED -> "Global Shared"
    TimerMode.HOURGLASS -> "Hourglass"
    TimerMode.BYOYOMI_JAPANESE -> "Byoyomi (Japanese)"
    TimerMode.BYOYOMI_CANADIAN -> "Byoyomi (Canadian)"
    TimerMode.BYOYOMI_PROGRESSIVE -> "Byoyomi (Progressive)"
    TimerMode.CHRONO_COUNTDOWN -> "Chrono Countdown"
    TimerMode.CHRONO_COUNTUP -> "Chrono Countup"
    TimerMode.MOVE_COUNTS_UP -> "Move Counts Up"
    TimerMode.MOVE_COUNTS_DOWN -> "Move Counts Down"
    TimerMode.FIDE_PERIODS -> "FIDE Periods"
    TimerMode.PHASES -> "Phases"
    TimerMode.RANDOM -> "Random"
    TimerMode.HIDDEN -> "Hidden"
    TimerMode.GONG -> "Gong"
    TimerMode.FAST_MOVE -> "Fast Move"
}

/**
 * The padding a build actually renders with.
 *
 * Only Complete and Standard offer the choice; Lite, Mini and the E-Ink build are fixed on FULL,
 * which is what their clocks have always shown. Resolved here rather than by simply leaving the
 * setting out of their UI, because a settings file or QR share from another device carries the
 * stored value with it -- without this, importing one could put a Lite install into a format it
 * has no way to leave.
 */
fun ChessClockSettings.effectiveTimePadding(): TimePadding =
    if (FlavorConfig.hasFullSettingsTabs()) timePadding else TimePadding.FULL

/**
 * Whether a reading of [absTimeMs] is drawn with tenths.
 *
 * A threshold of [Long.MAX_VALUE] means always; zero means never, which is why it is checked
 * separately rather than left to the comparison.
 */
fun ChessClockSettings.showsTenthsAt(absTimeMs: Long): Boolean =
    showTenthsThresholdMs == Long.MAX_VALUE || (absTimeMs < showTenthsThresholdMs && showTenthsThresholdMs > 0)

/**
 * Whether a reading of [absTimeMs] is drawn with hundredths.
 *
 * Two callers, and they have to agree: TimerDisplay decides what to draw with it, and
 * [ChessTimerViewModel.tickIntervalMs] decides how often to redraw. Tick slower than the display
 * and the smallest digit moves in visible jumps.
 *
 * They used to be two conditions in two modules, kept in step by a comment. The tick's copy was the
 * looser of the two -- it ignored the tenths threshold entirely -- so a clock set to show hundredths
 * only near the end still ticked a hundred times a second from the first move, which is most of the
 * battery the coarser tick was meant to save. Erring that way was deliberate and safe to look at,
 * but one function means neither can drift from the other at all.
 */
fun ChessClockSettings.showsHundredthsAt(absTimeMs: Long): Boolean =
    showHundredths && (if (showHundredthsOnlyUnder10s) absTimeMs < 10_000L else showsTenthsAt(absTimeMs))

/**
 * Formats one unit of a clock reading under [padding].
 *
 * [isLeading] marks the largest unit actually being shown, which is the only one STANDARD and FULL
 * disagree about.
 */
fun padTimeUnit(value: Long, isLeading: Boolean, padding: TimePadding): String = when (padding) {
    TimePadding.MINIMAL -> value.toString()
    TimePadding.FULL -> value.toString().padStart(2, '0')
    TimePadding.STANDARD -> if (isLeading) value.toString() else value.toString().padStart(2, '0')
}

/**
 * A whole hours/minutes/seconds reading, joined by colons.
 *
 * [showHours] and [showMinutes] come from the caller because the two clocks decide them
 * differently: the main one honours the always-show settings, the log always shows minutes.
 */
fun formatClockReading(
    hours: Long,
    minutes: Long,
    seconds: Long,
    showHours: Boolean,
    showMinutes: Boolean,
    padding: TimePadding,
): String = buildString {
    if (showHours) append(padTimeUnit(hours, isLeading = true, padding = padding)).append(':')
    if (showMinutes) append(padTimeUnit(minutes, isLeading = !showHours, padding = padding)).append(':')
    append(padTimeUnit(seconds, isLeading = !showMinutes && !showHours, padding = padding))
}

/** The mode's name as the settings show it: Staircase apart from Fast Move, whose variant it is stored as. */
fun PlayerSettings.modeName(): String = if (isStaircase) "Staircase" else mode.displayName()

/**
 * Copies just the time control from [preset] onto [current], leaving colours, sounds, display and
 * behaviour alone.
 *
 * Presets describe *how long players get*, not how the app should look or sound. Applying the
 * stored settings wholesale would drag a snapshot of every preference along with them — which is
 * what the built-in presets used to do, each being a fresh ChessClockSettings() with two fields
 * overridden, silently resetting the user's colours and audio on every tap.
 */
/*
 * [keepFlagBehavior] and [keepFirstMoveBonus] are for the built-in presets, which are fresh
 * ChessClockSettings() carrying the defaults of those two choices: every tap on "5 min" put the
 * player's NEGATIVE back to FREEZE and turned their first-move bonus off. A built-in keeps the
 * player's own unless it is about one of them -- Scrabble is about counting back -- while a preset
 * the player saved, and a game from Last Games, bring back what was set when it was saved.
 *
 * [keepTable] is the same for the table: the game played, how many play and where they sit. Every
 * tap on a built-in turned a draughts player back to chess -- the export became PGN -- and a table
 * of four back to two. A built-in that sets each player's time (Armageddon) needs two players.
 */
/**
 * Whether a built-in leaves the player's flag behaviour alone: unless it is about it, and only in a
 * build where the player can set it. Lite has no Behavior tab, so "Scrabble 25'" put it on REVERSE
 * with nothing to take it off again; there the other built-ins bring their own, which is the default.
 */
fun builtInKeepsFlagBehavior(setsFlagBehavior: Boolean = false): Boolean = !setsFlagBehavior && FlavorConfig.hasFullSettingsTabs()

fun applyPresetTimeControl(
    current: ChessClockSettings,
    preset: ChessClockSettings,
    keepFlagBehavior: Boolean = false,
    keepFirstMoveBonus: Boolean = false,
    keepTable: Boolean = false,
): ChessClockSettings {
    val keepSeats = keepTable && !preset.differentSettingsPerPlayer
    return current.copy(
        gameType = if (keepTable) current.gameType else preset.gameType,
        main = preset.main,
        // A preset for everyone sets main alone, and the per-player copies kept the default sudden
        // death: turning on per-player settings after it threw the preset away -- a byoyomi preset
        // became 10 minutes sudden death, on both Modes tabs. Everyone starts from its settings.
        p1Custom = if (preset.differentSettingsPerPlayer) preset.p1Custom else preset.main,
        p2Custom = if (preset.differentSettingsPerPlayer) preset.p2Custom else preset.main,
        p3Custom = if (preset.differentSettingsPerPlayer) preset.p3Custom else preset.main,
        p4Custom = if (preset.differentSettingsPerPlayer) preset.p4Custom else preset.main,
        differentSettingsPerPlayer = preset.differentSettingsPerPlayer,
        numberOfPlayers = if (keepSeats) current.numberOfPlayers else preset.numberOfPlayers,
        playerMapping = if (keepSeats) current.playerMapping else preset.playerMapping,
        multiPlayerLayout = if (keepSeats) current.multiPlayerLayout else preset.multiPlayerLayout,
        isOneForAll = if (keepTable) current.isOneForAll else preset.isOneForAll,
        flagBehavior = if (keepFlagBehavior) current.flagBehavior else preset.flagBehavior,
        // The cap is part of what the flag does: kept or taken with it.
        flagCapMs = if (keepFlagBehavior) current.flagCapMs else preset.flagCapMs,
        fischerFideFirstMove = if (keepFirstMoveBonus) current.fischerFideFirstMove else preset.fischerFideFirstMove,
        // How a FIDE period ends is the game's rule as much as the bonus is. Left to the switch as it
        // stood, a game saved with the move counter came back without it: move 40 added nothing,
        // and 0:00 gave a PERIOD FLAG and the next period.
        // A FIDE control brings its own -- a built-in on with it, as "/40" in its name promises: under
        // the player's switch turned off, its move 40 added nothing. Any other control leaves the
        // switch alone; an old Fischer preset turned it off for the next FIDE game.
        forcedMoveCounter = if (preset.usesMode(TimerMode.FIDE_PERIODS)) preset.forcedMoveCounter else current.forcedMoveCounter,
        // PHASES keeps these beside the phases rather than in them, and they were left behind: a
        // looping preset with a pause between phases came back with neither.
        loopPhases = preset.loopPhases,
        allowPhaseSkip = preset.allowPhaseSkip,
        pauseBetweenPhasesMs = preset.pauseBetweenPhasesMs,
        pauseUntilTap = preset.pauseUntilTap,
    )
}

/** Whether any player's clock runs [mode]: player 1's for everyone, or each one's own. */
internal fun ChessClockSettings.usesMode(mode: TimerMode): Boolean =
    if (differentSettingsPerPlayer) listOf(p1Custom, p2Custom, p3Custom, p4Custom).take(numberOfPlayers.coerceIn(1, 4)).any { it.mode == mode }
    else main.mode == mode

/**
 * The settings a resumed clock runs under: the game's own time control and rules from [saved], and
 * everything else -- the notebook above all -- as it is now in [current].
 *
 * The autosave used to come back whole. Notes written since it were lost and their media orphaned,
 * deleted ones returned pointing at shredded files, and colours, sounds and history limits went
 * back to what they were. Unlike a preset, the per-player settings come back exactly as saved: this
 * is the same game, not a new one built from a time control.
 */
fun restoreSavedTimeControl(current: ChessClockSettings, saved: ChessClockSettings): ChessClockSettings =
    applyPresetTimeControl(current, saved).copy(
        p1Custom = saved.p1Custom,
        p2Custom = saved.p2Custom,
        p3Custom = saved.p3Custom,
        p4Custom = saved.p4Custom,
    )

/**
 * A time control reachable from a launcher shortcut.
 *
 * [id] carries its own source so the intent handler resolves one without guessing: "preset:<uuid>"
 * for the player's own presets, "game:<startTime>" for a recent game, "builtin:<key>" for the
 * blitz fallbacks below.
 */
data class ShortcutTarget(val id: String, val label: String, val settings: ChessClockSettings)

/**
 * Blitz fallbacks that pad the shortcut list on a fresh install, where there is neither a saved
 * preset nor any game history yet.
 *
 * These duplicate two of the 21 built-ins in PresetsScreen rather than reusing them, because those
 * are constructed inline in the composable and have no stable identity to key a shortcut on.
 */
val BUILTIN_SHORTCUT_PRESETS: List<ShortcutTarget> = listOf(
    ShortcutTarget(
        id = "builtin:fischer_3_2",
        label = "3 + 2",
        settings = ChessClockSettings(
            main = PlayerSettings(initialTimeMs = 180_000, incrementMs = 2_000, mode = TimerMode.FISCHER)
        ),
    ),
    ShortcutTarget(
        id = "builtin:fischer_15_10",
        label = "15 + 10",
        settings = ChessClockSettings(
            main = PlayerSettings(initialTimeMs = 900_000, incrementMs = 10_000, mode = TimerMode.FISCHER)
        ),
    ),
)

/**
 * The words in a time control's label, which the screens translate. Everything else in one is a
 * mode's name, which stays as on its card, or a time. They were English in every language, on the
 * Last Games tiles and on the launcher's shortcuts.
 */
data class TimeControlWords(val perMove: String = "/ move", val moves: String = "moves")

/** A time control in short, as a shortcut and a Last Games tile name it; see shortcutLabelFor. */
fun timeControlLabel(settings: ChessClockSettings, words: TimeControlWords = TimeControlWords()): String = shortcutLabelFor(settings, words)

/** Short "5 min" / "3 min + 2s" label for a shortcut, falling back to the mode name. */
private fun shortcutLabelFor(settings: ChessClockSettings, words: TimeControlWords): String {
    val s = if (settings.differentSettingsPerPlayer) settings.p1Custom else settings.main

    // A drawn mode gets a fresh roll on every launch, so naming its configured base time would
    // promise a number the player will not actually see.
    if (s.mode == TimerMode.RANDOM || s.mode == TimerMode.HIDDEN) {
        val name = if (s.mode == TimerMode.RANDOM) "Random" else "Hidden"
        val (low, high) = randomRangeOf(s.randomMinTimeMs, s.randomMaxTimeMs)
        // In seconds unless both are whole minutes: 30 to 90 seconds read "0-1 min".
        val range = if (low % 60_000 == 0L && high % 60_000 == 0L) "${low / 60_000}-${high / 60_000} min" else "${low / 1000}-${high / 1000}s"
        return if (high > 0) "$name $range" else name
    }

    // These move timers ignore initialTimeMs entirely; Save & Cap was labelled from its default,
    // "10 min". Global, Overtime and Global Shared do not -- it is the total, the reserve, the
    // table's reserve -- and are labelled with both below; the first two read "10 min" alone, as a
    // sudden death would.
    // With no move time they are named, not labelled "10 min" from the field they do not read.
    if (s.mode == TimerMode.MOVE_TIMER_STANDARD || s.mode == TimerMode.MOVE_TIMER_SHARED || s.mode == TimerMode.MOVE_TIMER_SAVE_CAP) {
        return if (s.moveTimeMs > 0) "${s.moveTimeMs / 1000}s ${words.perMove}" else s.mode.displayName()
    }

    // FIDE periods ignore initialTimeMs and incrementMs, and were labelled from them: a 90'/40 +
    // 30' + 30s game read "10 min + 10s", the defaults those fields keep. In the notation a
    // control is written in, with each period's moves counted within it.
    if (s.mode == TimerMode.FIDE_PERIODS && s.fidePeriods.isNotEmpty()) {
        val last = s.fidePeriods.lastIndex
        val totals = fideMoveTotals(s.fidePeriods)
        val parts = s.fidePeriods.mapIndexed { i, period ->
            // From the last period a move count ended: one that ends on its time has no total, and
            // 40, 0, 20 read "/60" for a third period of twenty moves.
            val movesBefore = totals.take(i).lastOrNull { it > 0 } ?: 0
            val moves = totals[i] - movesBefore
            // A period of 1:30 read 1'.
            val seconds = (period.timeMs % 60_000) / 1000
            "${period.timeMs / 60_000}'" + (if (seconds > 0) seconds.toString().padStart(2, '0') else "") + if (i < last && moves > 0) "/$moves" else ""
        }
        // The bonus of whichever period has one -- it was read off the first alone, so a bonus that
        // starts with a later period, "30 seconds from move 61", was left out -- and a delay, which
        // was never shown: the built-in US 80'/40 + 30' + 30s read "80'/40 + 30'".
        val bonus = s.fidePeriods.firstOrNull { it.isFischer && it.incrementMs > 0 }?.let { " + ${it.incrementMs / 1000}s" }
            ?: s.fidePeriods.firstOrNull { !it.isFischer && it.hasDelay && it.incrementMs > 0 }?.let { " d${it.incrementMs / 1000}s" }
            ?: ""
        return parts.joinToString(" + ") + bonus
    }

    fun duration(ms: Long): String {
        val minutes = ms / 60_000
        val seconds = (ms % 60_000) / 1000
        return when {
            minutes == 0L -> "${seconds}s"
            seconds == 0L -> "$minutes min"
            else -> "${minutes}m${seconds}s"
        }
    }

    // More modes that never read initialTimeMs, and read "10 min", its default, whatever was set:
    // a Gong of 30s and 5s, three phases of 20 minutes, a count of 40 moves, a stopwatch.
    when (s.mode) {
        TimerMode.GONG -> return "Gong ${duration(s.gongReflectionMs)} / ${duration(s.gongMoveMs)}"
        TimerMode.PHASES -> return "Phases (${s.phases.size}), ${duration(s.phases.sumOf { it.timeMs })}"
        TimerMode.MOVE_COUNTS_DOWN -> return "${s.maxMoves.coerceAtLeast(1)} ${words.moves}"
        TimerMode.MOVE_COUNTS_UP, TimerMode.CHRONO_COUNTUP -> return s.mode.displayName()
        TimerMode.FAST_MOVE -> if (s.fastMoveMode == FastMoveType.TRANSFER && s.moveTimeMs > 0) return "${duration(s.moveTimeMs)} ${words.perMove}"
        else -> {}
    }

    if (s.initialTimeMs <= 0L) {
        return s.mode.displayName()
    }
    val base = duration(s.initialTimeMs)
    if ((s.mode == TimerMode.MOVE_TIMER_GLOBAL_SHARED || s.mode == TimerMode.MOVE_TIMER_GLOBAL || s.mode == TimerMode.MOVE_TIMER_OVERTIME) && s.moveTimeMs > 0) return "${s.moveTimeMs / 1000}s ${words.perMove}, $base"
    // Byoyomi's own time was left out, so a 10-minute game with five 30-second periods read
    // "10 min" -- and, with the increment field's default, "10 min + 10s".
    val byoyomi = s.byoyomiTimeMs.let { if (it % 60_000 == 0L && it > 0) "${it / 60_000}min" else "${it / 1000}s" }
    when (s.mode) {
        TimerMode.BYOYOMI_JAPANESE -> if (s.byoyomiPeriods > 0) return "$base + ${s.byoyomiPeriods}×$byoyomi"
        TimerMode.BYOYOMI_CANADIAN, TimerMode.BYOYOMI_PROGRESSIVE -> return "$base + ${s.byoyomiPeriods.coerceAtLeast(1)}/$byoyomi"
        else -> {}
    }
    // Clocks that do not run down as a sudden death does, which is what the time alone reads as.
    val named = when {
        s.mode == TimerMode.HOURGLASS || s.mode == TimerMode.CHRONO_COUNTDOWN -> s.mode.displayName()
        s.mode == TimerMode.FAST_MOVE && s.fastMoveMode == FastMoveType.ACCELERATE -> "Accelerate"
        s.isStaircase -> if (s.fastMoveShrinkGrows) "Staircase Up" else "Staircase Down"
        else -> null
    }
    if (named != null) return "$named $base"
    // Only the modes that have one. incrementMs keeps its default of ten seconds in every other
    // mode, so a plain 10-minute sudden death read "10 min + 10s".
    val increment = if (s.mode == TimerMode.FISCHER || s.mode == TimerMode.BRONSTEIN || s.mode == TimerMode.US_DELAY) s.incrementMs / 1000 else 0
    return if (increment > 0) "$base + ${increment}s" else base
}

/** The first [n] characters at most, never half of an emoji: take(18) could end on half of a pair. */
fun String.takeWholeChars(n: Int): String =
    if (length > n && n > 0 && this[n - 1].isHighSurrogate()) take(n - 1) else take(n)

/**
 * Picks the at most [max] time controls worth a launcher shortcut.
 *
 * Recent games come first because "same as last time" is the common case, the player's own presets
 * follow, and the blitz built-ins pad whatever is left so the list is never short. Recent games
 * contribute their settings only -- never their initialPlayerStates, which hold a pre-rolled RANDOM
 * time that would otherwise be replayed identically on every launch.
 */
fun buildShortcutTargets(
    history: List<GameLog>,
    presets: List<SavedPreset>,
    max: Int = 4,
    words: TimeControlWords = TimeControlWords(),
): List<ShortcutTarget> {
    val targets = mutableListOf<ShortcutTarget>()
    history.sortedByDescending { it.startTime }.take(2).forEach { log ->
        targets += ShortcutTarget("game:${log.startTime}", shortcutLabelFor(log.settings, words), log.settings)
    }
    presets.sortedByDescending { it.createdAt }.forEach { preset ->
        targets += ShortcutTarget("preset:${preset.id}", preset.name, preset.settings)
    }
    targets += BUILTIN_SHORTCUT_PRESETS
    // One slot per time control for the recent games and the built-ins, the first kept: two games
    // of 5+0 in a row took two of the four slots with "5 min", and a last game of 3+2 sat beside the
    // built-in 3 + 2. Compared by what the label says and by mode, since the label alone reads
    // Fischer, Bronstein and US delay alike. The player's own presets are all kept, each under the
    // name they gave it, but still count as taken for what comes after them.
    val seen = HashSet<Pair<String, TimerMode?>>()
    return targets.filter { it.label.isNotBlank() }.distinctBy { it.id }
        .filter { t ->
            val first = seen.add(shortcutLabelFor(t.settings, words) to t.settings.main.mode.takeUnless { t.settings.differentSettingsPerPlayer })
            first || t.id.startsWith("preset:")
        }
        .take(max)
}

/**
 * [this] with the theme [mode]. The waiting player's half is half the screen for the whole game, so it
 * is where an OLED screen saves most: choosing BLACK also makes it black, if it was still the default
 * grey, and leaving BLACK gives the grey back if it was black. A colour the player chose is theirs and
 * is left alone either way.
 */
fun ChessClockSettings.withThemeMode(mode: AppThemeMode): ChessClockSettings {
    val grey = ChessClockSettings().inactiveColor
    val black = mode == AppThemeMode.BLACK
    val inactive = when {
        black && inactiveColor == grey -> PURE_BLACK
        !black && themeMode == AppThemeMode.BLACK && inactiveColor == PURE_BLACK -> grey
        else -> inactiveColor
    }
    return copy(themeMode = mode, inactiveColor = inactive)
}

const val PURE_BLACK = 0xFF000000

/** Tick rate while the smallest digit on screen is hundredths of a second. */
private const val FAST_TICK_MS = 10L

/** Tick rate the rest of the time: enough for tenths, and ten times cheaper. */
private const val SLOW_TICK_MS = 100L

/**
 * How often a running game is saved whole, besides at each move and each pause. It was the
 * player's to set, from ten seconds down to one, when it was all a game closed by surprise could
 * come back from; the alive mark now carries the clock on from the save to within a fifth of a
 * second, so this is only what backs the mark up -- what is lost should the mark not be there.
 */
const val SAFETY_SAVE_EVERY_MS = 10_000L

/** How long a new game runs before its first save, when no move comes sooner; see startClock. */
const val NEW_GAME_FIRST_SAVE_MS = 2_000L

/**
 * What "unlimited" history actually means when reading it back.
 *
 * A ceiling has to exist somewhere: every row is decoded into memory, so the alternative is a
 * startup cost that grows without bound for as long as someone keeps playing.
 */
internal const val MAX_UNLIMITED_HISTORY = 10_000

class ChessTimerViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsRepo = SettingsRepository(application)
    private val gameDao = GameDatabase.getDatabase(application).gameLogDao()
    private val converters = Converters()

    /**
     * One instance, because a Json builds and caches a serializer lookup and the saved clock was
     * constructing a fresh one every fifteen seconds to throw it away again.
     */
    // storedJson, as the settings are read: a saved clock from a newer build, or one using an enum
    // since retired, could not be resumed for the sake of one value.
    private val json = storedJson

    private val _settings = MutableStateFlow(ChessClockSettings())
    val settings: StateFlow<ChessClockSettings> = _settings.asStateFlow()
    private val _uiState = MutableStateFlow(createInitialState(_settings.value))
    val uiState: StateFlow<ChessClockState> = _uiState.asStateFlow()
    private var timerJob: Job? = null

    /**
     * Both are [SystemClock.elapsedRealtime], never wall-clock time.
     *
     * A clock measures how much time has passed, and wall-clock time does not answer that question:
     * it can be corrected by NTP, changed by the user, or adjusted by the phone at any moment. A
     * correction backwards makes the difference between two readings negative -- which would hand
     * the player on move however much time the phone had drifted -- and one forwards deducts it in
     * a single tick, which can flag someone who had minutes left.
     *
     * elapsedRealtime counts from boot, cannot be set, and keeps counting through sleep, so the
     * difference between two readings is the time that actually elapsed and nothing else. The
     * timestamps recorded in game logs stay on wall-clock time, because those really are dates.
     */
    private var lastTickTime: Long = 0
    private var moveStartTime: Long = 0

    /**
     * When the clock was paused, or null while it runs. resume() moves [moveStartTime] forward by
     * the length of the pause, so a move's duration is the time the clock actually ran for it.
     *
     * Nothing ever adjusted moveStartTime for a pause, so a paused span counted as thinking time:
     * Bronstein gave back up to its whole increment for time never used -- think 1s, pause a
     * minute, press, and gain 2s of a 3s increment -- FAST_MOVE TRANSFER handed the pause to the
     * opponent, and every log, chart and statistic since v0.8.13 counted it as the move.
     */
    private var pausedAt: Long? = null

    /**
     * Notation reported by a linked board that no MOVE event has claimed yet. See
     * [BoardMoveOutcome]; the next clock press consumes it. Only ever holds the most recent one --
     * if the board reports twice before the player presses, the first is stale.
     */
    private var pendingBoardNotation: String? = null

    /** The last notation a board reported, for a castle's king to rename; see recordBoardMove. */
    private var lastBoardNotation: String? = null

    /** When it was reported, by [SystemClock.elapsedRealtime]; see [SLIDE_WINDOW_MS]. */
    private var lastBoardMoveAt = 0L
    private val soundManager = SoundManager(application)
    private val aliveMark = AliveMark(java.io.File(application.filesDir, "alive_mark"))

    /**
     * The save a running clock's alive mark is written for, by its timestamp; zero for none, a
     * clock saved paused or not saved yet. Set where the save is taken and read by the marker.
     */
    @Volatile private var aliveSaveId = 0L
    // The device turned out to have no voice to speak with. The message for it stood on the volume
    // test alone, and only when the engine had already answered: announcements switched on, or on
    // since a launch before, were simply never heard, and nothing said why. Conflated and kept until
    // read, since the engine can answer before a screen is there to show it.
    private val voiceMissing = Channel<Unit>(Channel.CONFLATED)
    /** Emits when the announcements are wanted and there is no text-to-speech voice to say them. */
    val voiceUnavailable: Flow<Unit> = voiceMissing.receiveAsFlow()
    private val voiceManager = VoiceManager(application) { voiceMissing.trySend(Unit) }
    // A long game started on a low battery, unplugged: the charge, for the screen to say so. See
    // warnsOfLowBattery. Conflated: one game starts at a time.
    private val lowBattery = Channel<Int>(Channel.CONFLATED)
    /** Emits the battery's charge, in percent, when a long game starts on a low battery, unplugged. */
    val lowBatteryAtStart: Flow<Int> = lowBattery.receiveAsFlow()
    // Built on first use, not on construction.
    //
    // Every consumer of this ViewModel creates it on first composition -- all four app flavours and
    // paper -- and these three were eager fields whose flows were combined in init, so nothing could
    // avoid them. That meant Mini, Lite, Standard and paper each resolved a BluetoothAdapter,
    // obtained a UsbManager and registered a USB broadcast receiver at every launch, for hardware
    // whose permissions their manifests remove outright and which they ship no screen to reach.
    // BluetoothBoardScreen in app/src/complete is the only file in either module that touches them.
    //
    // The delegates are kept so onCleared can ask whether there is anything to release rather than
    // constructing all three in order to shut them down.
    /**
     * What the connected board and the app have said to each other, to be shared from the board's
     * screen; see [BoardFrameLog]. One log for the three links, since only one board is connected
     * at a time.
     */
    val boardFrameLog = BoardFrameLog()
    private val bluetoothManagerDelegate = lazy { BluetoothBoardManager(application).also { it.frameLog = boardFrameLog } }
    private val usbBoardManagerDelegate = lazy { UsbBoardManager(application).also { it.frameLog = boardFrameLog } }
    private val bluetoothSerialBoardManagerDelegate = lazy { BluetoothSerialBoardManager(application).also { it.frameLog = boardFrameLog } }
    val bluetoothManager: BluetoothBoardManager by bluetoothManagerDelegate
    val usbBoardManager: UsbBoardManager by usbBoardManagerDelegate
    val bluetoothSerialBoardManager: BluetoothSerialBoardManager by bluetoothSerialBoardManagerDelegate
    private var lastBeepSecond: Long = -1
    // The game's running time, for the tick-tock's metronome; see metronomeSound. From the first press
    // of a game, standing still in a pause.
    private var metronomeMs = 0L
    private var lastAutoSaveTime: Long = 0
    

    private val _gameHistory = MutableStateFlow<List<GameLog>>(emptyList())
    val gameHistory: StateFlow<List<GameLog>> = _gameHistory.asStateFlow()
    private var currentLog: GameLog? = null
    private var lastRandomRoll: Pair<Long, Long>? = null

    /**
     * Writes to the game history, applied one at a time in the order they were asked for.
     *
     * The game being played used to exist only in memory until someone pressed Reset, so a game
     * that ended any other way -- a flag and then the app swiped away, the system reclaiming the
     * process overnight, a crash -- was never stored at all. It is now written again after every
     * event, so what is lost is at most the time since the last press.
     *
     * One consumer, because the writes are launched from the main thread and encoded off it: two
     * launches could finish in either order and leave an older copy of the log on top of a newer
     * one, or let the trim that ends a game run before that game's last write.
     */
    private sealed interface HistoryWrite {
        class Store(val log: GameLog) : HistoryWrite
        class Finish(val limit: Int, val durationLimit: LogDurationLimit, val finishedLogId: String, val discard: Boolean = false) : HistoryWrite
        // The saved clock goes through the same queue so that a save and a clear land in the
        // order they were asked for; see savedClockGeneration.
        class SaveClock(val entity: com.masterclock.app.data.SavedClockEntity) : HistoryWrite
        object ClearClock : HistoryWrite
        object ClearAll : HistoryWrite
    }

    /**
     * Bumped whenever the saved clock is cleared or resumed, so that an autosave taken before it is
     * dropped instead of written after it. The autosave encodes off the main thread, and a Reset
     * landing in that window used to clear the clock first and then have the stale snapshot
     * written over the clear -- "Resume" came back for the game just reset. Read and written on
     * the main thread only.
     */
    private var savedClockGeneration = 0
    private val historyWrites = Channel<HistoryWrite>(Channel.UNLIMITED)

    /**
     * Runs everything meant to reach storage, and outlives this ViewModel for as long as that takes.
     *
     * viewModelScope is cancelled as the screen closes, which is when the last writes are queued: the
     * end of a game, the autosave taken on leaving and a settings change made on the way out were
     * dropped with whatever else was waiting. [onCleared] closes the queue, so this drains it and
     * lets go of the ViewModel. Main, as viewModelScope is: the queue's order is the point of it, and
     * the writes publish to the flows.
     */
    // With a handler. The history's queue catches what its writes throw; the settings, the presets,
    // the scoreboard and the saved clock were launched bare, and a full disk -- an IOException out
    // of the store -- went to the thread's uncaught handler: the app closed, and again at each
    // change after. The write is lost and said so in the log; what is on screen stays.
    private val writerScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> Log.e("ChessTimerViewModel", "A write to storage failed", e) }
    )
    private var autosaveEncoding: Job? = null

    private val _hasSavedClock = MutableStateFlow(false)
    val hasSavedClock: StateFlow<Boolean> = _hasSavedClock.asStateFlow()

    /**
     * Whether the game the app was closed on is to be offered at this launch, where it does not come
     * back by itself. It waited behind the arbiter's Resume alone: the app opened on fresh clocks and
     * Start, and a player who never opens that panel took the game for lost. Asked once; declined,
     * the game stays where it was, behind that Resume.
     */
    private val _savedGameOffered = MutableStateFlow(false)
    val savedGameOffered: StateFlow<Boolean> = _savedGameOffered.asStateFlow()

    fun declineSavedGame() {
        _savedGameOffered.value = false
    }

    /**
     * Whether a change that ends the game has one to end: the game in play, or the one the app was
     * closed on, which waits behind the arbiter's Resume with no player's clock running. Only the
     * first was asked about, and a setting changed before resuming deleted the second in silence.
     */
    fun hasGameAtStake(): Boolean = _uiState.value.activePlayer != null ||
        // Only where a game is saved to be taken up again. The E-Ink app saves none and offers
        // none, but one left by a version that still saved is read at every launch: the first
        // change of mode asked about a game nobody could see or resume.
        (FlavorConfig.savesGameInPlay() && _hasSavedClock.value)

    /**
     * Whether putting [incoming] in place of the settings would end a game, for the questions that
     * replace them whole -- a file imported, a code scanned, the settings reset. They asked about
     * the settings alone, "nothing of yours is deleted", and a game in play or waiting went with
     * the answer, where the same change made by hand asks "End the current game?".
     */
    fun wouldEndAGame(incoming: ChessClockSettings): Boolean = hasGameAtStake() && settingsEndTheGame(_settings.value, incoming)

    /** The same for [resetAllSettings]. */
    fun resetWouldEndAGame(): Boolean = wouldEndAGame(settingsAfterReset(_settings.value))

    private val _scoreboard = MutableStateFlow(ScoreboardSession())
    val scoreboard: StateFlow<ScoreboardSession> = _scoreboard.asStateFlow()

    private val _customPresets = MutableStateFlow<List<SavedPreset>>(emptyList())
    val customPresets: StateFlow<List<SavedPreset>> = _customPresets.asStateFlow()

    /**
     * The limit to pass to `trimLogs`, or null when the history is unlimited and nothing is trimmed.
     *
     * [loadHistory] clamps the same number for reads and this path did not, which is what let a
     * stored `logHistoryLimit` of 0 delete the whole history at the end of every game while the
     * clamp on the read side hid the symptom: `DELETE ... WHERE id NOT IN (SELECT id ... LIMIT 0)`
     * has a subquery that selects nothing, so every row matches. A trim is destructive and a read is
     * not, so if either of the two was going to be the unguarded one, it should not have been this.
     */
    private fun trimLimitFor(limit: Int): Int? =
        if (limit == -1) null else limit.coerceIn(1, MAX_UNLIMITED_HISTORY)

    /**
     * Reads the game history back and decodes it, off the main thread.
     *
     * viewModelScope runs on Dispatchers.Main and [Converters.toGameLog] parses three JSON columns
     * per row, so decoding where the rows arrived meant deserialising the entire history on the UI
     * thread. At startup that is precisely when the first frame is due.
     *
     * The unlimited case is clamped here as well. SQLite reads a negative LIMIT as no limit at all,
     * so passing logHistoryLimit through unchanged made "unlimited" mean every game ever played --
     * on the one path that did it, while the two others had already settled on ten thousand. One
     * function now, so the three cannot drift again.
     */
    private suspend fun loadHistory(limit: Int): List<GameLog> {
        // Any non-positive value, not just -1: SQLite reads every negative LIMIT as no limit at
        // all, so testing for -1 alone left -2 free to load the entire table. sanitizeImportedSettings
        // now refuses such a value on the way in as well, and this is the backstop.
        val effective = if (limit <= 0) MAX_UNLIMITED_HISTORY else limit.coerceAtMost(MAX_UNLIMITED_HISTORY)
        // One row too large for Room to read fails the whole list, at every launch and straight after
        // the import that stored it. Such a row is left out and left alone: fitEventsToRow keeps new
        // ones from being written, and the games around it are what the player came for.
        val entities = try {
            gameDao.getRecentLogs(effective)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ChessTimerViewModel", "History has a row too large to read", e)
            gameDao.getRecentLogsUpTo(effective, MAX_READABLE_ROW_BYTES)
        }
        return withContext(Dispatchers.Default) {
            // A game already decoded is taken as it is, if its row has not changed. The history is
            // read again at the end of every game, and every game in it was decoded again each time:
            // three JSON columns a row, up to ten thousand rows with the limit off.
            val known = decodedHistory
            val decoded = entities.associate { entity ->
                val mark = RowMark(entity)
                val kept = known[entity.id]?.takeIf { it.first == mark }
                entity.id to (kept ?: (mark to converters.toGameLog(entity)))
            }
            decodedHistory = decoded
            entities.map { decoded.getValue(it.id).second }
        }
    }

    /**
     * The rows last read with the games decoded from them; see [loadHistory]. Replaced whole, never
     * changed in place: two reads at once each leave a complete map, and the later one stays.
     */
    @Volatile
    private var decodedHistory: Map<String, Pair<RowMark, GameLog>> = emptyMap()

    /**
     * What tells a row from the one decoded before, without keeping the row: its text is as large as
     * the game, and kept beside each game it doubled what the history holds in memory.
     */
    private data class RowMark(val startTime: Long, val imported: Boolean, val settings: Int, val events: Int, val eventsLength: Int, val initialStates: Int) {
        constructor(entity: com.masterclock.app.data.GameLogEntity) : this(
            entity.startTime, entity.imported, entity.settingsJson.hashCode(), entity.eventsJson.hashCode(),
            entity.eventsJson.length, entity.initialStatesJson.hashCode(),
        )
    }

    /**
     * True once everything a screen can change has been read back: settings, presets, scoreboard,
     * and whether a clock is saved. Both activities show nothing interactive before it.
     *
     * The screens used to be live on default settings for as long as the load took, and every
     * tap in that window acted on the defaults and was then lost or worse when the load landed
     * on top of it: the arbitre panel opened and shut again; a press started a game the load
     * wiped, while its log lived on and claimed the next game; a settings change was written to
     * disk built on the defaults; and saving a preset stored a list of one over every preset the
     * user had, since the list had not been read yet. The game history comes after this flag --
     * it can be large, nothing on the clock screen waits for it, and the screens that show it fill
     * in when it arrives.
     */
    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    /** True once [gameHistory] holds the stored games, which it does some time after [isReady]. */
    private val _isHistoryLoaded = MutableStateFlow(false)
    val isHistoryLoaded: StateFlow<Boolean> = _isHistoryLoaded.asStateFlow()

    /** Set once the init block below has finished, history included; see [applyShortcut]. */
    private var isLoaded = false
    private var pendingShortcutId: String? = null

    // These four were declared far below, after the init block, and Kotlin initialises a class in
    // the order it is written: the init block's launch can reach resumeSavedClock, which writes
    // them, before their own initialisers have run. On Mini, which resumes a saved game by itself,
    // a ViewModel built off the main thread (as a test can) met a null _hasKeptClocks and threw,
    // and resumeGeneration, once counted, would have been set back to 0 by its initialiser. Above
    // the init block, they exist before anything can touch them.
    //
    // So the rule: a property anything in the init block can reach, its launch included, is
    // declared above it. Nothing checks this but ClockFlowsTest on Mini, and only by chance.

    /**
     * The arbiter's own save, apart from the one a game is resumed from after the app closed. Save
     * wrote that one, which every move, pause, correction and ten seconds write again: Resume, pressed
     * to take a correction back, read the save the correction itself had just written, and nothing
     * came back. Held for the game in play and in memory alone -- it is a way back within a sitting,
     * and the game that survives the app is the other save's.
     */
    private var keptClocks: KeptClocks? = null
    private val _hasKeptClocks = MutableStateFlow(false)
    val hasKeptClocks: StateFlow<Boolean> = _hasKeptClocks.asStateFlow()

    /**
     * Counts what starts a game: a resume, a shortcut, a first press. A resume reads its save off
     * the main thread and installs it some moments later; a game started in those moments was
     * replaced by the old one. On Mini, which resumes by itself at launch, a launcher shortcut
     * gave the shortcut's game or the interrupted one as the timing fell. A resume that finds the
     * count moved on leaves what started since alone.
     */
    private var resumeGeneration = 0

    init {
        // A notation waiting for a press must not outlive the board that supplied it. Held while
        // auto-switch is off, it is claimed by the player's next press -- and if the board goes out
        // of range or is unplugged in between, that press might be minutes later, or in another
        // game entirely. The move recorded would name something nobody played, in an exported PGN,
        // with nothing on screen to suggest anything had gone wrong.
        //
        // Reading the three flows is what used to force all three transports into existence on
        // every launch of every build, so the collector only starts where a board can be connected
        // in the first place. In a build with no board screen there is never a pending notation to
        // drop.
        if (FlavorConfig.hasBoards()) {
            viewModelScope.launch {
                combine(
                    bluetoothManager.connectionState,
                    usbBoardManager.connectionState,
                    bluetoothSerialBoardManager.connectionState,
                ) { states -> states.any { it is ConnectionState.Connected } }
                    .distinctUntilChanged()
                    .collect { anyBoardConnected -> if (!anyBoardConnected) { pendingBoardNotation = null; lastBoardNotation = null } }
            }
        }

        writerScope.launch {
            for (write in historyWrites) {
                try {
                    applyHistoryWrite(write)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // One failed write must not stop the ones queued behind it.
                    Log.w("ChessTimerViewModel", "Failed to write game history", e)
                }
            }
        }

        viewModelScope.launch {
            // DataStore is where an import writes, so what comes back out of it is exactly as
            // untrusted as what went in -- and until now nothing looked at it again on the way
            // back. Anything a pre-0.8.29 import left behind is repaired here, once, and written
            // back so the repair sticks and so the next export carries the repaired values rather
            // than the poisoned ones. Decoding and checking both happen off the main thread: the
            // decode is settingsFlow's map, which runs in whatever context collects it, so reading
            // it from viewModelScope parsed the whole notebook on the UI thread at every launch.
            val (storedSettings, savedSettings) = withContext(Dispatchers.Default) {
                val stored = settingsRepo.settingsFlow.first()
                stored to sanitizeStoredSettings(getApplication(), stored).wholeTableSettings().withSeatsForPlayers()
            }
            if (savedSettings != storedSettings) {
                Log.i("ChessTimerViewModel", "Repaired stored settings that failed validation")
                settingsRepo.saveSettings(savedSettings)
            }
            _settings.value = savedSettings
            soundManager.loadSounds(savedSettings)
            // Ahead of the first announcement, where there will be some; see VoiceManager.
            if (savedSettings.speaks()) voiceManager.start()
            _uiState.value = createInitialState(savedSettings)
            // Sanitised like an import: it is the same shape of data, and a backup restore is what
            // usually put it there.
            _scoreboard.value = sanitizeImportedScoreboard(settingsRepo.scoreboardFlow.first())
            _hasSavedClock.value = gameDao.getSavedClock() != null
            // With no arbiter's panel to ask for it, the game Android closed comes back by itself,
            // paused: see FlavorConfig.resumesSavedGameAtLaunch.
            // Not under a shortcut waiting to be applied: it asks for its own game, and applied
            // below it would be over the one just resumed.
            if (_hasSavedClock.value && FlavorConfig.resumesSavedGameAtLaunch() && pendingShortcutId == null) resumeSavedClock()
            // Where the panel can ask for it, the launch asks first; see savedGameOffered. Not on
            // the E-Ink app, which saves none and may still hold one from a version that did.
            else if (_hasSavedClock.value && FlavorConfig.savesGameInPlay() && pendingShortcutId == null) _savedGameOffered.value = true
            // Sanitised like the settings and the scoreboard above: a restore is what usually wrote
            // them, and a preset is applied to the clock as it stands.
            // Not held to an import's count: saving has no cap, so past 500 presets the newest was
            // dropped at each launch, and the next edit wrote the shortened list back for good.
            _customPresets.value = sanitizeImportedPresets(getApplication(), settingsRepo.customPresetsFlow.first(), cap = Int.MAX_VALUE)
            _isReady.value = true

            _gameHistory.value = loadHistory(savedSettings.logHistoryLimit)
            _isHistoryLoaded.value = true

            isLoaded = true
            pendingShortcutId?.let { id ->
                pendingShortcutId = null
                applyShortcutNow(id)
            }
        }
    }

    /**
     * Applies the time control behind a launcher shortcut.
     *
     * The init block above loads settings, history and presets asynchronously, so a shortcut
     * arriving at startup would be applied against defaults and then
     * silently overwritten when DataStore resolves. Holding the id until the load finishes makes
     * that ordering explicit rather than leaving it to composition timing.
     */
    fun applyShortcut(id: String) {
        // Here and not only once it is applied: the id may arrive after the load has made its offer
        // and wait for the history, and a Resume pressed in between was replaced by the shortcut's
        // game, its save cleared with it.
        _savedGameOffered.value = false
        if (!isLoaded) {
            pendingShortcutId = id
            return
        }
        applyShortcutNow(id)
    }

    private fun applyShortcutNow(id: String) {
        // A shortcut asks for its own game, and has its own question about the one waiting.
        _savedGameOffered.value = false
        val target = resolveShortcut(id) ?: return
        resumeGeneration++
        // A built-in keeps the player's flag behaviour and first-move bonus, as on the presets
        // screen; and a shortcut always starts a game, even one matching the clock's.
        val builtIn = !id.startsWith("preset:") && !id.startsWith("game:")
        // A shortcut that starts the app finds no game running here, only the autosave of one
        // interrupted -- the process killed, the app closed mid-game -- and it cleared that, with
        // no way back. It is kept, so Resume offers that game until the new one is first autosaved
        // over it, at its first save. A game running in this process ends with the
        // shortcut, as with a preset.
        updateSettings(
            applyPresetTimeControl(_settings.value, target, keepFlagBehavior = builtIn && builtInKeepsFlagBehavior(), keepFirstMoveBonus = builtIn, keepTable = builtIn),
            newGame = true,
            keepSavedClock = _uiState.value.activePlayer == null,
        )
    }

    /** A shortcut can outlive the preset or game it points at, hence the nullable result. */
    private fun resolveShortcut(id: String): ChessClockSettings? = when {
        id.startsWith("preset:") -> _customPresets.value.firstOrNull { "preset:${it.id}" == id }?.settings
        id.startsWith("game:") -> _gameHistory.value.firstOrNull { "game:${it.startTime}" == id }?.settings
        else -> BUILTIN_SHORTCUT_PRESETS.firstOrNull { it.id == id }?.settings
    }

    private fun persistCustomPresets(presets: List<SavedPreset>) {
        _customPresets.value = presets
        writerScope.launch { settingsRepo.saveCustomPresets(presets) }
    }

    /**
     * Snapshots the current time control under [name].
     *
     * notebookNotes holds paths to media in the app sandbox and the custom*Uri fields are content
     * URI grants -- neither means anything in a preset, and both would be dead weight to carry
     * around, so they are dropped here the same way the share path drops them.
     */
    fun saveCurrentAsPreset(name: String) {
        val snapshot = _settings.value.copy(
            notebookNotes = emptyList(),
            customGongUri = null,
            customBeepUri = null,
            customFinalBeepUri = null,
            customSwitchUri = null,
        )
        persistCustomPresets(_customPresets.value + SavedPreset(name = name.trim().take(MAX_PRESET_NAME_CHARS), settings = snapshot))
    }

    fun renamePreset(id: String, name: String) {
        persistCustomPresets(_customPresets.value.map { if (it.id == id) it.copy(name = name.trim().take(MAX_PRESET_NAME_CHARS)) else it })
    }

    fun deletePreset(id: String) {
        persistCustomPresets(_customPresets.value.filterNot { it.id == id })
    }

    private fun createInitialState(settings: ChessClockSettings, reuseRandomRoll: Boolean = false): ChessClockState {
        val sharedRandomBase: Long
        val sharedRandomInc: Long
        val s1 = if (settings.differentSettingsPerPlayer) settings.p1Custom else settings.main

        if (((s1.mode == TimerMode.RANDOM) || (s1.mode == TimerMode.HIDDEN))) {
            val reused = lastRandomRoll
            if (reuseRandomRoll && reused != null) {
                sharedRandomBase = reused.first
                sharedRandomInc = reused.second
            } else {
                val (base, inc) = drawRandomTimeControl(s1)
                sharedRandomBase = base
                sharedRandomInc = inc
                lastRandomRoll = sharedRandomBase to sharedRandomInc
            }
        } else {
            sharedRandomBase = 0
            sharedRandomInc = 0
            lastRandomRoll = null
        }

        return initialClockState(settings, sharedRandomBase to sharedRandomInc)
    }

    /**
     * Charges the running clock up to this instant, before a press or a pause stops it.
     *
     * The clock is charged a tick at a time, and stopping it used to cancel the ticker and move
     * on: whatever had passed since the last tick -- up to 100ms, 10ms with hundredths showing --
     * was charged to no one. About three seconds a player over a sixty-move game, and in Bronstein
     * the credit, measured by wall time, could exceed what had been charged. A player with 80ms
     * left who pressed before the next tick never flagged; now the flag lands first, and under
     * FREEZE the press is refused, as it would be on a board.
     */
    private fun settleRunningClock() {
        if (timerJob != null && !_uiState.value.isPaused) tick()
    }

    /**
     * A press on [playerIndex]'s side. Returns whether it did anything, for the screen to answer it:
     * the side not on the move buzzed under the finger like a move made.
     */
    fun startOrSwitch(playerIndex: Int, boardNotation: String? = null): Boolean {
        val before = _uiState.value
        press(playerIndex, boardNotation)
        warnOfLowBatteryIfStarted(before)
        return pressTook(before, _uiState.value)
    }

    /**
     * Nobody was on the move in [before] and now someone is: a new game has just started (a paused
     * one keeps its player). Its clocks as they stood are what the game has to last. Asked after a
     * press and after Play alike: it was after a press alone, and a game started by the Play button
     * -- the only way a Chrono for everyone starts -- was never warned of.
     */
    private fun warnOfLowBatteryIfStarted(before: ChessClockState) {
        if (before.activePlayer == null && _uiState.value.activePlayer != null) warnOfLowBattery(startingClockMs(before, settings.value))
    }

    private fun warnOfLowBattery(startingClockMs: Long) {
        val battery = runCatching {
            getApplication<Application>().getSystemService(android.content.Context.BATTERY_SERVICE) as android.os.BatteryManager
        }.getOrNull() ?: return
        val percent = runCatching { battery.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) }.getOrDefault(Int.MIN_VALUE)
        // Plugged in, not "charging": BatteryManager.isCharging() answers true only once the level is
        // seen to rise, so a phone just put on its charger, or on a weak one with the screen lit, read
        // as unplugged and was warned. The last battery broadcast, kept by the system, says the plug.
        val plugged = runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                getApplication(), null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        }.getOrDefault(0) != 0
        if (warnsOfLowBattery(startingClockMs, percent, plugged)) lowBattery.trySend(percent)
    }

    private fun press(playerIndex: Int, boardNotation: String?) {
        val beforeSettle = _uiState.value
        settleRunningClock()
        val currentState = _uiState.value
        if (currentState.isArbitreMode) return

        val s = getPlayerSettings(playerIndex)

        // With no log, addEvent and finishCurrentLog have nothing to act on, so a build that keeps
        // no history records nothing at all.
        if (currentLog == null && FlavorConfig.keepsGameHistory()) {
            val playersInitialStates = gameStartStates()
            currentLog = GameLog(
                // The time control, not the notebook: every game carried the whole notebook --
                // drawings, boards, media paths -- into the history, out with every share "with
                // games", and into a database row that a large one could push past what Room reads.
                settings = settings.value.copy(notebookNotes = emptyList()),
                initialPlayerStates = playersInitialStates
            )
            addEvent(GameEvent(eventType = "START", detail = "Game started by P$playerIndex"))
            onGameLogOpened()
        }

        // The clock runs itself once it is going, so a press only resumes it. The first press is the
        // one that matters, and it starts the game as in every other mode: the player across the
        // table moves first. It went to resume(), which always started player 1.
        if (s.mode == TimerMode.GONG && currentState.activePlayer != null) {
            if (currentState.isPaused) resumeClock()
            return
        }

        if (s.mode == TimerMode.PHASES) {
            val p1 = currentState.players[0]
            // Over -- finished, or flagged by its phase. A tap used to resume a flagged game, and the
            // next one to flag it again.
            if (p1.isOutOfTime) return
            if (currentState.isPaused) { resumeClock(); return }
            // The tick settleRunningClock ran just now ended the pause or the phase this tap was
            // meant for. Acting on it as well skipped the phase that had only just begun.
            val beforeTap = _uiState.value
            _uiState.update { st -> phaseTap(st, beforeSettle.players[0], settings.value)?.also { onPhaseTransition(st.players[0], it) } ?: st }
            // A tap that took is saved, as a move is: the last save still said "waiting for a tap",
            // and a game closed in the ten seconds after came back with the phase not begun.
            if (_uiState.value != beforeTap && FlavorConfig.savesGameInPlay()) saveClockForLater()
            return
        }

        val playerCount = settings.value.numberOfPlayers.coerceAtLeast(1)
        // Over, by isGameOver's whole reading: a table CHRONO run out under NEGATIVE or REVERSE is
        // over though no flag ends it, and a press there logged a move and restarted the ticker.
        if (isGameOver(currentState, settings.value.flagBehavior, playerCount)) return

        if (s.mode == TimerMode.MOVE_TIMER_SHARED) return
        if (s.mode.name.startsWith("CHRONO") && settings.value.isOneForAll) return
        if (currentState.activePlayer != null && currentState.activePlayer != playerIndex) return

        if (currentState.isPaused && currentState.activePlayer != null) { resumeClock(); return }
        
        val nextPlayer = nextPlayerInTurn(playerIndex, currentState.players, playerCount, settings.value.flagBehavior)
        
        if (currentState.activePlayer == null) {
            moveStartTime = SystemClock.elapsedRealtime(); pausedAt = null; startClock(nextPlayer, newGame = true)
            if (settings.value.playSwitchSound) soundManager.playSwitch()
            addEvent(GameEvent(eventType = "INITIAL_PRESS", playerIndex = playerIndex, detail = "P$nextPlayer clock started"))
        } else {
            val p = currentState.players.getOrNull(playerIndex - 1) ?: return
            val timeSpentOnMove = SystemClock.elapsedRealtime() - moveStartTime
            // A press with no notation of its own claims whatever the board reported since the last
            // move, which is how the notation reaches the PGN when auto-switch is off.
            val notation = boardNotation ?: pendingBoardNotation
            pendingBoardNotation = null
            // An overrun is stored as a positive time, and was logged as time left: a player two
            // minutes over counted, in the statistics, as one with two minutes to spare.
            addEvent(GameEvent(eventType = "MOVE", playerIndex = playerIndex, timeRemainingMs = loggedMoveTimeMs(currentState, p, s.mode, settings.value.flagBehavior), moveCount = if (s.mode == TimerMode.MOVE_COUNTS_DOWN) (p.moveCount - 1).coerceAtLeast(0) else p.moveCount + 1, moveNotation = notation, timeSpentMs = timeSpentOnMove))
            val flaggedByMove = applyPostMoveLogic(playerIndex, timeSpentOnMove)
            // A flag that ends the game stops it, exactly as tick() stops one on the clock: under
            // FREEZE any flag, under FLAG the one that puts the last player out. Only FREEZE did, so
            // the last move of a Move Count Down game under FLAG started the next player's clock,
            // played the switch sound and ticked once before the game was found to be over.
            if (flaggedByMove && isGameOver(_uiState.value, settings.value.flagBehavior, playerCount)) {
                timerJob?.cancel()
                timerJob = null
                _uiState.update { it.copy(isPaused = true) }
                // As stopIfGameOver ends the autosave of a game the clock ended.
                clearSavedClock()
                return
            }
            moveStartTime = SystemClock.elapsedRealtime(); startClock(nextPlayer)
            if (settings.value.playSwitchSound) soundManager.playSwitch()
            // The move is written down as it is played, by startClock: closed a second later, the
            // game came back with the mover's clock still running and the move missing from it.
        }
    }

    /**
     * The same ceiling an imported log gets, applied to the game being played.
     *
     * A move read from a connected board carries a string the board chose, and the board may be
     * hostile or simply broken; nothing else here bounds how many events one game can produce.
     * Past the cap the game keeps running and the clock keeps working -- only the recording stops
     * growing, which is the right thing to lose.
     *
     * The notation is truncated for the same reason it is on import: the longest real SAN, USI or
     * PDN move is far shorter, and the raw-capture protocol turns whatever arrives into hex.
     */
    private fun addEvent(event: GameEvent) {
        val log = currentLog ?: return
        if (!eventFitsLog(log.events.size, event)) return
        val updated = log.copy(
            events = log.events + event.copy(
                moveNotation = event.moveNotation?.take(MAX_MOVE_NOTATION_CHARS),
                detail = event.detail?.take(MAX_IMPORTED_EVENT_DETAIL_CHARS),
            )
        )
        currentLog = updated
        // Not written until something has happened in it. START went to the database at the first
        // press, and only finishCurrentLog took an empty game back out: one closed in its first
        // seconds -- Play, then the app swiped away -- stayed as a "0 moves" game for good.
        if (updated.isWorthKeeping()) historyWrites.trySend(HistoryWrite.Store(updated))
    }

    /**
     * Starts the clock for [playerIndex].
     *
     * [armDelay] is what separates a turn beginning from a clock merely being restarted. US Delay
     * grants its delay once per move, and this function refilled it unconditionally -- while
     * resume() calls it too. So pausing and pressing play handed the mover back a delay they had
     * already spent, as often as they cared to, and with pauseOnBackground on, locking the screen
     * did the same. Only a real turn change arms it now; resume() puts the clock back exactly as it
     * was found.
     */
    private fun startClock(playerIndex: Int, armDelay: Boolean = true, newGame: Boolean = false) {
        timerJob?.cancel()
        timerJob = null
        lastBeepSecond = -1
        // A game starting; a paused one keeps its player, and its metronome where it stood.
        if (newGame || _uiState.value.activePlayer == null) metronomeMs = 0
        _uiState.update { state ->
            val s = getPlayerSettings(playerIndex)
            val newPlayers = state.players.mapIndexed { idx, p ->
                if (armDelay && idx + 1 == playerIndex && turnStartsWithDelay(s.mode, p, _settings.value.flagBehavior)) p.copy(delayRemainingMs = s.incrementMs) else p
            }
            state.copy(activePlayer = playerIndex, isPaused = false, players = newPlayers)
        }
        lastTickTime = SystemClock.elapsedRealtime()
        // Saved as it starts running, whatever started it: a move, Play after a pause, Resume. A
        // move was, and a clock started from a pause was not until the next ten-second save came
        // round -- its alive mark, which is written for a save of a running clock, had none to be
        // written for, and a game closed in those seconds came back to the pause.
        // Not the first press of a new game: the game interrupted before it may still be on offer,
        // and stays so until this one's first save, at its first move or two seconds in; see
        // applyShortcutNow. Two seconds, as it was before the save went to every ten: left to that
        // interval, a game closed in its first ten seconds before any move did not come back. And
        // set here for every build -- it was set where the game's log opens, which Mini has none
        // of, so there the first tick saved at once.
        if (newGame) {
            resumeGeneration++
            lastAutoSaveTime = lastTickTime - (SAFETY_SAVE_EVERY_MS - NEW_GAME_FIRST_SAVE_MS)
        }
        if (FlavorConfig.savesGameInPlay() && !newGame) {
            lastAutoSaveTime = lastTickTime
            saveClockForLater()
        }
        timerJob = viewModelScope.launch {
            // The alive mark, on its own thread and its own beat: the ticker wakes once a second
            // where the face shows seconds, and a mark that old would give back what the save's
            // interval did. A child of the ticker, so it stops wherever the clock does.
            if (FlavorConfig.savesGameInPlay()) launch(Dispatchers.IO) {
                while (isActive) {
                    val id = aliveSaveId
                    if (id != 0L) aliveMark.write(id, SystemClock.elapsedRealtime())
                    delay(aliveMarkEveryMs(tickerRunsInTenths()))
                }
            }
            while (isActive) {
                try {
                    delay(nextTickMs().milliseconds)
                    tick()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.e("ChessTimerViewModel", "tick() threw, clock may appear stuck", e)
                    yield()
                }
            } 
        }
    }

    /**
     * Whether the ticker is running in tenths or faster rather than on the second's edge, as
     * [tickIntervalMs] decides it: what the alive mark keeps pace with.
     */
    private fun tickerRunsInTenths(): Boolean {
        val state = _uiState.value
        val active = state.activePlayer ?: return false
        val player = state.players.getOrNull(active - 1) ?: return false
        val mode = getPlayerSettings(active).mode
        return !ticksOnTheSecond(mode, player, _settings.value, displayedTimeMs(state, player, mode))
    }

    /**
     * How often to tick, which is how often the screen is asked to redraw.
     *
     * Every tick publishes a new state, so ticking at 10ms recomposes the timer a hundred times a
     * second for the whole game -- most of it spent redrawing digits that did not change. The
     * accounting does not care: time is taken from the difference between two readings, so a
     * coarser tick is just as accurate, only later.
     *
     * The display does care, but only when it shows hundredths. Tenths change every 100ms and
     * seconds every 1000, so 100ms keeps both exact -- and where the face shows whole seconds
     * alone, the second's edge is enough: see [ticksOnTheSecond].
     *
     * Whether hundredths are on screen is [showsHundredthsAt]'s question, and asking it there is
     * what keeps this from being a second copy of the display's condition.
     */
    /**
     * [tickIntervalMs], or sooner if the tick-tock's next beat falls first. The ticker wakes on the
     * second's edge of the clock on the move, and a beat could only sound on a wake: so it fell on
     * that clock's seconds after all, and after a move the beat due went unheard until the new clock
     * turned its own second -- measured at 1.7 seconds between two beats. See metronomeSound.
     */
    private fun nextTickMs(): Long {
        val interval = tickIntervalMs()
        if (!_settings.value.tickTock) return interval
        return minOf(interval, 1000L - metronomeMs % 1000L)
    }

    private fun tickIntervalMs(): Long {
        val settings = _settings.value
        val state = _uiState.value
        if (FlavorConfig.isEInk()) {
            val active = state.activePlayer ?: return SLOW_TICK_MS
            val player = state.players.getOrNull(active - 1) ?: return SLOW_TICK_MS
            return wholeSecondTickMs(displayedTimeMs(state, player, getPlayerSettings(active).mode), roundsUp = true)
        }
        val active = state.activePlayer ?: return SLOW_TICK_MS
        val player = state.players.getOrNull(active - 1) ?: return SLOW_TICK_MS
        val mode = getPlayerSettings(active).mode
        val remaining = displayedTimeMs(state, player, mode)
        if (settings.showHundredths && settings.showsHundredthsAt(kotlin.math.abs(remaining))) return FAST_TICK_MS
        return if (ticksOnTheSecond(mode, player, settings, remaining)) wholeSecondTickMs(remaining) else SLOW_TICK_MS
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime(); val delta = now - lastTickTime; lastTickTime = now

        _uiState.update { state ->
            if (state.isPaused) return@update state
            val settings = _settings.value
            // In steps, for the clocks that pass the turn by themselves; see catchUpStepMs. Every
            // other clock takes the whole of it at once, as before.
            var current = state
            var left = delta
            var steps = 0
            val sounds = mutableListOf<ClockSound>()
            while (true) {
                val step = if (steps++ < MAX_CATCH_UP_STEPS) catchUpStepMs(current, left, settings) else left
                val result = tickClock(current, step, settings)
                // Read before handleAudio moves lastBeepSecond on.
                sounds += tickSounds(result, settings, lastBeepSecond)
                result.cue?.let { cue ->
                    handleAudio(cue.before, cue.after, settings, cue.playerIndex, sound = false)
                    handleVoice(cue.before, cue.after, settings, cue.playerIndex, cue.timeLeft)
                }
                result.phaseChangedFrom?.let { onPhaseTransition(it, result.state, sound = false) }
                result.coupled?.let { coupled ->
                    for ((mover, spent) in coupled.gongMoves) {
                        addEvent(GameEvent(eventType = "MOVE", playerIndex = mover, timeRemainingMs = null, moveCount = coupled.state.players[mover - 1].moveCount, timeSpentMs = spent))
                        moveStartTime = now
                    }
                    coupled.handedOverBy?.let { mover ->
                        // Nothing spoken, and its beep is tickSounds': the turn passing is the ordinary
                        // course of this mode.
                        addEvent(GameEvent(eventType = "MOVE", playerIndex = mover, timeRemainingMs = null, moveCount = coupled.state.players[mover - 1].moveCount, timeSpentMs = settings.playerSettings(mover).moveTimeMs))
                        moveStartTime = now
                    }
                }
                current = result.state
                left -= step
                if (left <= 0 || current.isPaused || clockIsOver(current, settings)) break
            }
            // Each sound once: the turns a sleep ran through are not beeped one after the other.
            sounds.distinct().forEach(::play)
            current
        }
        // The metronome, outside the update, which may run its block more than once.
        _uiState.value.let { state ->
            val active = state.activePlayer ?: return@let
            if (state.isPaused) return@let
            val was = metronomeMs
            metronomeMs += delta
            play(metronomeSound(was, metronomeMs, state, state.players[active - 1], getPlayerSettings(active).mode, _settings.value))
        }
        // Saved so a game survives the app being killed: here every ten seconds, and at each move,
        // each pause and each correction where they happen. Between saves the alive mark says how
        // far the clock went on, so the interval is no longer what a crash costs; see AliveMark.
        // Not where nothing can bring a save back: the E-Ink build wrote one every fifteen seconds
        // all the same. Mini did too, and was then cut off with it; it takes its save up at launch.
        if (FlavorConfig.savesGameInPlay() && now - lastAutoSaveTime >= SAFETY_SAVE_EVERY_MS) {
            lastAutoSaveTime = now
            saveClockForLater()
        }
        // After the tick, not before it: taken first, the save held the clock as the tick before had
        // left it, a tenth of a second old when the clock ticked ten times a second and a whole
        // second old once it ticked on the second -- a game killed came back that much earlier.
        // Before the game is found over, which clears the save this would otherwise leave behind.
        stopIfGameOver(now)
    }

    /**
     * Ends the ticking once the game is over. Only FREEZE marked it paused, and nothing stopped the
     * ticker under any behaviour: a game lost on the flag under FLAG, or by three of four players,
     * or a PHASES game run to its end went on ticking up to a hundred times a second, kept the
     * screen awake, showed Pause, and was autosaved every fifteen seconds -- so the arbitre went on
     * offering to resume a game that was over. Its autosave ends with it, as Reset clears it.
     *
     * An arbiter who gives a flagged player time back puts the game in play again (adjustTime), and
     * Resume then starts the ticker as after any pause.
     */
    private fun stopIfGameOver(now: Long) {
        val state = _uiState.value
        if (state.activePlayer == null || timerJob == null) return
        val s = _settings.value
        if (!clockIsOver(state, s)) return
        timerJob?.cancel()
        timerJob = null
        if (pausedAt == null) pausedAt = now
        if (!state.isPaused) _uiState.update { it.copy(isPaused = true) }
        clearSavedClock()
    }

    /** The log and the countdown's place for a clock changing; and its sound, unless [sound] is false because tickSounds has it. */
    private fun handleAudio(oldState: PlayerState, newState: PlayerState, settings: ChessClockSettings, playerIdx: Int, sound: Boolean = true) {
        if (sound) play(cueSound(oldState, newState, settings, getPlayerSettings(playerIdx).mode, lastBeepSecond))
        if (newState.isOutOfTime && !oldState.isOutOfTime) {
            // Nobody's, when it is the table's clock that ran out; it went down as "P1 FLAG".
            // Out of moves is not out of time: the last move allowed went down as "FLAG Time Up",
            // on a player who had lost nothing.
            if (settings.playerSettings(playerIdx).mode == TimerMode.MOVE_COUNTS_DOWN) {
                addEvent(GameEvent(eventType = "LIMIT", playerIndex = playerIdx, detail = "Moves done"))
                return
            }
            val flagged = playerIdx.takeUnless { settings.playerSettings(it).mode == TimerMode.CHRONO_COUNTDOWN }
            addEvent(GameEvent(eventType = "FLAG", playerIndex = flagged, detail = "Time Up"))
            return
        }
        // The overrun under NEGATIVE and REVERSE: nothing more to log, and nothing to count down.
        if (newState.isOutOfTime) return

        // A FIDE period that ran out on its time -- the move count ends one in a press, never here.
        // The screen marked it PERIOD FLAG and nothing else did: no trace in the log of a flag an
        // arbiter may need to know fell. Its beep is cueSound's.
        if (newState.currentPeriodIndex > oldState.currentPeriodIndex) {
            addEvent(GameEvent(eventType = "PERIOD", playerIndex = playerIdx, detail = "Period ${oldState.currentPeriodIndex + 1} ran out"))
            lastBeepSecond = -1
            return
        }
        // A Japanese byoyomi period run out, the clock starting the next: it changed in silence,
        // with no trace in the log, and the player learned of it only by the clock jumping back.
        if (byoyomiPeriodLost(oldState, newState)) {
            addEvent(GameEvent(eventType = "PERIOD", playerIndex = playerIdx, detail = "Byoyomi period lost, ${newState.byoyomiPeriodsRemaining} left"))
            lastBeepSecond = -1
            return
        }

        // Hidden mode counts no second down; see cueSound.
        if (getPlayerSettings(playerIdx).mode == TimerMode.HIDDEN) return
        lastBeepSecond = newState.timeRemainingMs / 1000
    }

    private fun play(sound: ClockSound?) {
        when (sound) {
            ClockSound.SHORT_BEEP -> soundManager.playShortBeep()
            ClockSound.TRIPLE_BEEP -> soundManager.playTripleBeep()
            ClockSound.GONG -> soundManager.playGong()
            ClockSound.TICK -> soundManager.playTick()
            ClockSound.TOCK -> soundManager.playTock()
            null -> {}
        }
    }

    /**
     * Sound and voice for a PHASES transition, from [before] to [after] (both Player 1's state, which
     * carries the phase).
     *
     * Transitions never went through tick()'s audio: a phase that advanced on its own changed in
     * silence, the end of a non-looping game sounded no flag and logged no FLAG event, and the
     * voice line naming the next phase could never fire -- handleVoice was only ever handed two
     * states of the same phase. Now: the end of the game sounds and is logged like any flag; the
     * start of a pause between phases sounds the gong; and a new phase sounds the gong (unless a
     * pause already did) and has its name spoken.
     *
     * A game that ran out of phases rather than flagged ([ChessClockState.phasesFinished]) sounds
     * and is logged the same, but the voice says it is over instead of that time is up.
     *
     * The cue between phases is a single beep. It was the gong, which belongs to the Gong mode and
     * only there. A phase whose time is up and that waits for a tap sounds the beep as it stops; the
     * tap that moves on then only names the next phase, as the end of a pause does.
     *
     * Every phase change is logged as a PHASE event. A game that never flagged logged nothing but
     * its start, pauses and reset, so finishCurrentLog took it for a game that went nowhere and
     * deleted it: an hour of looping phases left no trace in the history.
     *
     * The countdown beeps start afresh with each phase: the last second beeped in one phase could
     * otherwise be taken for the same second of the next and stay silent.
     */
    private fun onPhaseTransition(before: PlayerState, afterState: ChessClockState, sound: Boolean = true) {
        val settings = _settings.value
        val after = afterState.players[0]
        lastBeepSecond = -1
        if (sound) phaseTransitionSounds(before, afterState, settings).forEach(::play)
        when {
            after.isOutOfTime -> if (!before.isOutOfTime) {
                if (afterState.phasesFinished) {
                    // The last phase run out is the end of the game, not a flag: it went through
                    // handleAudio and was logged FLAG "Time Up", so the export read "P1: FLAG Time
                    // Up" for a game nobody lost.
                    addEvent(GameEvent(eventType = "PHASE", playerIndex = 1, detail = "Finished"))
                    if (settings.voiceAnnouncementsEnabled) voiceManager.speak(CoreR.string.voice_finished, settings.voiceVolume)
                } else {
                    handleAudio(before, after, settings, 1, sound = false)
                    handleVoice(before, after, settings, 1)
                }
            }
            after.isPhaseAwaitingTap -> if (!before.isPhaseAwaitingTap) {
                addEvent(GameEvent(eventType = "PHASE", playerIndex = 1, detail = "Phase ${after.currentPhaseIndex + 1} over"))
            }
            after.isInInterPhasePause -> if (!before.isInInterPhasePause) {
                addEvent(GameEvent(eventType = "PHASE", playerIndex = 1, detail = "Pause"))
            }
            else -> {
                addEvent(GameEvent(eventType = "PHASE", playerIndex = 1, detail = "Phase ${after.currentPhaseIndex + 1}"))
                speakPhase(after.currentPhaseIndex, settings)
            }
        }
    }

    /** The name the user gave the phase, as typed; a numbered one in the voice's language. */
    private fun speakPhase(index: Int, settings: ChessClockSettings) {
        if (!settings.voiceAnnouncementsEnabled) return
        val name = getPlayerSettings(1).phases.getOrNull(index)?.name?.takeIf { it.isNotBlank() }
        if (name != null) voiceManager.speak(name, settings.voiceVolume)
        else voiceManager.speak(CoreR.string.voice_phase, settings.voiceVolume, index + 1)
    }

    private fun speakByoyomiPassage(oldState: PlayerState, newState: PlayerState, vol: Float) {
        when (val passage = byoyomiPassage(oldState, newState)) {
            ByoyomiPassage.Entered -> voiceManager.speak(CoreR.string.voice_byoyomi, vol)
            is ByoyomiPassage.PeriodsLeft -> voiceManager.speak(CoreR.string.voice_byoyomi_periods_left, vol, passage.left)
            null -> Unit
        }
    }

    private fun handleVoice(oldState: PlayerState, newState: PlayerState, settings: ChessClockSettings, playerIdx: Int, timeLeft: Pair<Long, Long>? = null, afterPress: Boolean = false) {
        val vol = settings.voiceVolume
        // The byoyomi read aloud, a switch of its own: the count without "one minute remaining".
        // Japanese byoyomi alone, where each move has its period; a Canadian block is so many moves
        // in a time, which no timekeeper reads this way. Within a period only: the tick that enters
        // byoyomi, loses a period or flags is not a second of one.
        val player = getPlayerSettings(playerIdx)
        val readsByoyomi = settings.spokenByoyomi && player.mode == TimerMode.BYOYOMI_JAPANESE && !afterPress &&
            oldState.isInByoyomi && newState.isInByoyomi && !newState.isOutOfTime &&
            newState.byoyomiPeriodsRemaining == oldState.byoyomiPeriodsRemaining
        if (readsByoyomi) {
            when (val call = byoyomiCall(player.byoyomiTimeMs, oldState.timeRemainingMs, newState.timeRemainingMs)) {
                is ByoyomiCall.Seconds -> voiceManager.speak(CoreR.string.voice_byoyomi_seconds, vol, call.elapsed)
                // A bare number, which the voice reads in its own language. "One" comes a second
                // after the last of the tens, which takes a little over a second to say: it waits
                // for it, the only call that does, rather than cut "twenty seconds" short.
                is ByoyomiCall.Count -> voiceManager.speak(call.number.toString(), vol, afterTheLast = call.number == 1)
                null -> Unit
            }
        }
        if (!settings.voiceAnnouncementsEnabled) {
            // Its own switch says where the byoyomi stands as well as reading it: that it has begun,
            // and how many periods are left when one goes. Both were the announcements' alone, and
            // the count came out of nowhere, with nothing to say a period had just been lost.
            if (settings.spokenByoyomi && player.mode == TimerMode.BYOYOMI_JAPANESE) speakByoyomiPassage(oldState, newState, vol)
            return
        }

        // 1. Time's Up -- or, the table's CHRONO countdown running out, the end of the game.
        if (newState.isOutOfTime && !oldState.isOutOfTime) {
            // PHASES too, a phase that flags on its end: one clock for the table, and "time is up for
            // player 1" named a player nobody is.
            val mode = getPlayerSettings(playerIdx).mode
            // A count of moves used up is no flag either, and nothing is said of one player's: the
            // game is finished when the table's are, and "Finished" is said then.
            if (mode == TimerMode.MOVE_COUNTS_DOWN) {
                if (isGameOver(_uiState.value, settings.flagBehavior, settings.numberOfPlayers)) voiceManager.speak(CoreR.string.voice_finished, vol)
                return
            }
            if (mode == TimerMode.CHRONO_COUNTDOWN || mode == TimerMode.PHASES) voiceManager.speak(CoreR.string.voice_finished, vol)
            else voiceManager.speak(CoreR.string.voice_time_up, vol, playerIdx)
            return
        }

        // 2. Thresholds (1m, 30s, 10s) -- never in Hidden mode, where "1 minute remaining" is the
        // very thing the clock face replaces with ??:??.
        //
        // Announced every time the clock comes down through one. A threshold can only be crossed on
        // the way down, so each crossing is new; the per-player "last announced" memory that used to
        // sit here only ever suppressed real ones -- in a move timer, after a Fischer increment or in
        // each byoyomi period the clock comes down through the same threshold again, and from the
        // second time on it said nothing. Several crossed in one tick speak the lowest, as the
        // flushing queue keeps only the last.
        // Not either side of a flag: an overrun is stored as a positive time, and an increment taking
        // 1:01.5 over down to 0:59.5 over read as coming down through a minute -- "one minute left"
        // to a player a minute past their time.
        val previous = timeLeft?.first ?: oldState.timeRemainingMs
        val time = timeLeft?.second ?: newState.timeRemainingMs
        // Nor over a byoyomi being read aloud: "thirty seconds remaining" on top of "thirty seconds".
        val thresholds = if (afterPress || readsByoyomi || getPlayerSettings(playerIdx).mode == TimerMode.HIDDEN || oldState.isOutOfTime || newState.isOutOfTime) emptyList()
            else listOf(60000L to CoreR.string.voice_one_minute_left, 30000L to CoreR.string.voice_thirty_seconds_left, 10000L to CoreR.string.voice_ten_seconds_left)
        for ((t, words) in thresholds) {
            if (previous > t && time <= t) voiceManager.speak(words, vol)
        }

        // 3. FIDE Periods
        if (newState.currentPeriodIndex > oldState.currentPeriodIndex) {
            voiceManager.speak(CoreR.string.voice_period, vol, newState.currentPeriodIndex + 1)
        }

        // 4. Byoyomi entry, or a period lost; see handleAudio.
        speakByoyomiPassage(oldState, newState, vol)

        // Phase names are announced by onPhaseTransition: this function is only ever handed two
        // states of the same phase, and the check that stood here could never fire.

        // 5. Gong Mode
        if (getPlayerSettings(playerIdx).mode == TimerMode.GONG) {
            if (oldState.isGongReflectionPhase && !newState.isGongReflectionPhase) {
                voiceManager.speak(CoreR.string.voice_move, vol)
            } else if (!oldState.isGongReflectionPhase && newState.isGongReflectionPhase) {
                voiceManager.speak(CoreR.string.voice_reflect, vol)
            }
        }
    }

    override fun onCleared() {
        soundManager.release()
        voiceManager.release()
        aliveMark.close()
        // Asked through the delegates, so shutting down does not construct the very transports this
        // build went out of its way never to build.
        if (bluetoothManagerDelegate.isInitialized()) bluetoothManager.disconnect()
        // release(), not disconnect(): the USB manager also holds a registered broadcast receiver,
        // and both it and the serial one own a coroutine scope.
        if (usbBoardManagerDelegate.isInitialized()) usbBoardManager.release()
        if (bluetoothSerialBoardManagerDelegate.isInitialized()) bluetoothSerialBoardManager.release()
        // After the autosave in progress, which still has to queue its write.
        val encoding = autosaveEncoding
        writerScope.launch {
            encoding?.join()
            historyWrites.close()
        }
    }

    /**
     * Returns whether the move itself put the mover out -- which only MOVE_COUNTS_DOWN does, on
     * its last allowed move. That flag is raised here, outside tick(), so it used to go through
     * none of what tick() does for one: no triple beep, no voice, no FLAG event in the log and no
     * loss colour, while the clock went on to start the opponent's turn as if nothing had happened.
     */
    private fun applyPostMoveLogic(playerIndex: Int, timeSpentOnMove: Long): Boolean {
        val before = _uiState.value.players.getOrNull(playerIndex - 1)
        _uiState.update { state ->
            val s = getPlayerSettings(playerIndex)
            computePostMoveState(state, playerIndex, timeSpentOnMove, _settings.value, s)
        }
        val after = _uiState.value.players.getOrNull(playerIndex - 1)
        if (before == null || after == null) return false
        if (before.isOutOfTime || !after.isOutOfTime) {
            // What the move itself changed is announced too. A FIDE period reached by move count --
            // forcedMoveCounter, the default -- advances here and not in tick(), so "Period 2"
            // was never said for it. Not the time left: a move can lower a clock, in Shrink and in a
            // Transfer that resets it, and "thirty seconds" was said to a player who had just moved.
            handleVoice(before, after, _settings.value, playerIndex, afterPress = true)
            return false
        }
        handleAudio(before, after, _settings.value, playerIndex)
        handleVoice(before, after, _settings.value, playerIndex)
        // Nobody is first to flag where nobody flagged: it marked as the loser whoever played their
        // last move first, the other still having one to play.
        if (getPlayerSettings(playerIndex).mode != TimerMode.MOVE_COUNTS_DOWN) {
            _uiState.update { if (it.firstToFlag == null) it.copy(firstToFlag = playerIndex) else it }
        }
        return true
    }

    fun pause() {
        // Already paused, there is nothing to stop and nothing to record. Backgrounding the app
        // with pause-on-background calls this on a clock that is often paused already, and every
        // call logged another PAUSE -- which the reconstruction of older logs' move durations
        // reads as the start of a pause span.
        if (_uiState.value.isPaused && timerJob == null) return
        val wasRunning = timerJob != null
        settleRunningClock()
        // The settling tick can end the game, which stops the ticker and clears the saved clock.
        val stillInPlay = timerJob != null
        timerJob?.cancel()
        timerJob = null
        if (pausedAt == null) pausedAt = SystemClock.elapsedRealtime()
        _uiState.update { it.copy(isPaused = true) }
        // Not for a game that tick has just ended: a PAUSE was logged after its FLAG.
        if (!(wasRunning && !stillInPlay)) addEvent(GameEvent(eventType = "PAUSE"))
        // The autosave ran from tick() alone, so a game paused and then killed -- which is what
        // leaving the app does, with pause-on-background on -- went back to the last save, up to
        // fifteen seconds earlier, and resuming cut the moves played since out of the history. A
        // paused clock has nothing left to lose by being written down now.
        if (stillInPlay && FlavorConfig.savesGameInPlay()) {
            lastAutoSaveTime = SystemClock.elapsedRealtime()
            saveClockForLater()
        }
    }
    /** Play. A press that resumes goes to [resumeClock] itself, and is answered in [startOrSwitch]. */
    fun resume() {
        val before = _uiState.value
        resumeClock()
        warnOfLowBatteryIfStarted(before)
    }

    private fun resumeClock() {
        val starting = _uiState.value
        // Not under the arbiter's panel, which is for a stopped clock: started behind it -- TalkBack
        // reached Play through it -- the clock ran with the panel open, Close and Back doing nothing
        // off a pause, and no player able to press.
        if (starting.isArbitreMode) return
        // A PHASES game that is over -- finished, or flagged by its phase -- has nothing to restart.
        if (getPlayerSettings(1).mode == TimerMode.PHASES && starting.players.firstOrNull()?.isOutOfTime == true) return
        // Nor has any other game that is over. Play on one logged a RESUME, and the check further
        // down then refused to start it; a finished game now shows Play, so it is pressed.
        val st = _settings.value
        // One that has not started can be over too: a penalty can run the table's clock out first.
        if (isGameOver(starting, st.flagBehavior, st.numberOfPlayers)) return
        // Shared (Auto) with no move time has nothing to run (tickCoupled): Play lit every box,
        // showed Pause over 0:00, and ticked and autosaved for ever with nothing happening.
        if (getPlayerSettings(1).mode == TimerMode.MOVE_TIMER_SHARED && getPlayerSettings(1).moveTimeMs <= 0) return
        pausedAt?.let { moveStartTime += SystemClock.elapsedRealtime() - it }
        pausedAt = null
        // Play on a game that has never run starts its first move, as a first press does. The move
        // timer was left wherever the last game put it -- zero on a fresh process -- so that move
        // lasted the device's uptime: in the statistics, in Bronstein's refund, in what Fast Move
        // Transfer handed the opponent. And US Delay granted no delay to a move started this way.
        val freshStart = starting.activePlayer == null
        if (freshStart) moveStartTime = SystemClock.elapsedRealtime()
        val active = starting.activePlayer ?: 1
        if (currentLog == null && FlavorConfig.keepsGameHistory()) {
            val playersInitialStates = gameStartStates()
            currentLog = GameLog(
                // The time control, not the notebook: every game carried the whole notebook --
                // drawings, boards, media paths -- into the history, out with every share "with
                // games", and into a database row that a large one could push past what Room reads.
                settings = settings.value.copy(notebookNotes = emptyList()),
                initialPlayerStates = playersInitialStates
            )
            addEvent(GameEvent(eventType = "START", detail = "Game started by P$active"))
            onGameLogOpened()
        }
        addEvent(GameEvent(eventType = "RESUME"))
        val s = _settings.value
        val mode = getPlayerSettings(active).mode
        if (mode == TimerMode.PHASES) {
            startClock(active, armDelay = false, newGame = freshStart)
            // The first phase is named as it starts, as every later one is; the game used to begin
            // in silence. Only a game that has never run: a resume mid-phase says nothing.
            if (starting.activePlayer == null) {
                val p1 = _uiState.value.players[0]
                if (!p1.isInInterPhasePause && !p1.isPhaseAwaitingTap) speakPhase(p1.currentPhaseIndex, s)
            }
            return
        }
        // Past the flag check like every other mode: a CHRONO countdown that had run out under FREEZE
        // was started again, logged a RESUME and lit up, until the next tick stopped it.
        if (mode == TimerMode.MOVE_TIMER_SHARED || (mode.name.startsWith("CHRONO") && s.isOneForAll)) {
            if (!flagsEndGame(_uiState.value.players, s.flagBehavior, s.numberOfPlayers.coerceAtLeast(1))) startClock(active, armDelay = false, newGame = freshStart)
            return
        }
        // The same rule a press goes by. This used to refuse to restart while anyone at all was out
        // of time, so under NEGATIVE -- or FLAG with three or four players, where play goes on
        // after a flag -- a single pause stopped the game for good: Resume did nothing, and the
        // active player's button, which resumes a paused clock, did nothing either.
        if (!flagsEndGame(_uiState.value.players, s.flagBehavior, s.numberOfPlayers.coerceAtLeast(1))) startClock(active, armDelay = freshStart, newGame = freshStart)
    }
    fun reset() {
        timerJob?.cancel()
        timerJob = null
        pausedAt = null
        // Anything the board reported but no press claimed belongs to the game being ended, not to
        // the next one.
        pendingBoardNotation = null
        lastBoardNotation = null
        // The autosave belongs to the game being ended too. Nothing but resumeSavedClock ever
        // cleared it, so the arbitre overlay went on offering "Resume" for a game that had been
        // reset -- indefinitely, and long after its snapshot had stopped resembling anything the
        // user would recognise.
        clearSavedClock()
        finishCurrentLog()
        _uiState.update { createInitialState(_settings.value, reuseRandomRoll = true) }
    }

    /**
     * Stores the game being played, if there is one, and ends it.
     *
     * reset() was the only way a game reached the history, so every other way of ending one lost
     * it or worse. Changing the time control mid-game rebuilt the clock and left [currentLog] in
     * place: the next game's events went on being appended to the old one, under the old one's
     * settings and starting times, and the first game never appeared as a game of its own.
     */
    private fun finishCurrentLog() {
        val log = currentLog ?: return
        val s = _settings.value
        // Nothing happened: Play and then Reset, or a stray press. It is taken back out, should it
        // have been written, rather than left as a "0 moves" tile in Last Games and one more game
        // played in the statistics; see isWorthKeeping.
        if (!log.isWorthKeeping()) {
            currentLog = null
            historyWrites.trySend(HistoryWrite.Finish(s.logHistoryLimit, s.logDurationLimit, log.id, discard = true))
            return
        }
        // Queues the final write. The log used to be captured before this event was added, so no
        // stored game ever carried its RESET.
        addEvent(GameEvent(eventType = "RESET"))
        currentLog = null
        historyWrites.trySend(HistoryWrite.Finish(s.logHistoryLimit, s.logDurationLimit, log.id))
    }

    private suspend fun applyHistoryWrite(write: HistoryWrite) {
        when (write) {
            is HistoryWrite.Store -> {
                val entity = withContext(Dispatchers.Default) { converters.fromGameLog(write.log) }
                gameDao.insertLog(entity)
            }
            is HistoryWrite.SaveClock -> {
                gameDao.saveClock(write.entity)
                _hasSavedClock.value = true
            }
            HistoryWrite.ClearClock -> {
                gameDao.clearSavedClock()
                _hasSavedClock.value = false
            }
            HistoryWrite.ClearAll -> {
                gameDao.clearAllLogs()
                _gameHistory.value = emptyList()
            }
            is HistoryWrite.Finish -> {
                if (write.discard) gameDao.deleteLog(write.finishedLogId)

                // 1. Cleanup by count (skip if infinite)
                trimLimitFor(write.limit)?.let { gameDao.trimLogs(it) }

                // 2. Cleanup by duration
                if (write.durationLimit != LogDurationLimit.INFINITE) {
                    val days = when (write.durationLimit) {
                        LogDurationLimit.ONE_DAY -> 1
                        LogDurationLimit.ONE_WEEK -> 7
                        LogDurationLimit.ONE_MONTH -> 30
                        LogDurationLimit.SIX_MONTHS -> 180
                        LogDurationLimit.ONE_YEAR -> 365
                    }
                    if (days > 0) {
                        val threshold = System.currentTimeMillis() - (days * 24 * 3600 * 1000L)
                        // Rows carry only their start time, so the game just finished is spared by
                        // id: with "1 day", one paused overnight and ended 26 hours after it began
                        // was deleted the moment it was saved.
                        gameDao.deleteLogsOlderThan(threshold, keepId = write.finishedLogId)
                    }
                }

                _gameHistory.value = loadHistory(write.limit)
            }
        }
    }

    /**
     * Resets with a brand new random time, for RANDOM/HIDDEN.
     *
     * [reset] deliberately reuses the roll so restarting a game does not change the time under the
     * players; that left no way at all to get a fresh one short of toggling a setting to invalidate
     * the cache. Dropping [lastRandomRoll] first makes createInitialState draw again.
     *
     * Everything else is a reset, and goes through reset(). This used to rebuild the clock itself
     * and simply drop [currentLog], so a game ended by a re-roll was never stored, and the autosave
     * survived it -- the arbitre panel went on offering "Resume" for the game just thrown away.
     */
    fun rerollRandomTime() {
        lastRandomRoll = null
        reset()
    }

    fun updateSettings(
        newSettings: ChessClockSettings,
        initialStates: List<PlayerStateProxy>? = null,
        logsToImport: List<GameLog>? = null,
        scoreboardToImport: ScoreboardSession? = null,
        presetsToImport: List<SavedPreset>? = null,
        isImport: Boolean = false,
        /**
         * A full backup, rather than a configuration someone shared. It keeps the longer of the two
         * history limits, so a fresh install's 100 does not trim the history it brings. Its games
         * stay marked imported, first to go when the history is trimmed: a backup someone else sent
         * is opened the same way, and taken as the user's own its newer games pushed the user's
         * own older ones out.
         */
        isRestore: Boolean = false,
        /**
         * A preset or a launcher shortcut: a new game, whatever the clock holds. One whose time
         * control matched the current one changed nothing the comparison below looks at, so the
         * game went on and its log was never finished.
         */
        newGame: Boolean = false,
        /** Leaves the autosave alone when this starts a new game; see applyShortcutNow. */
        keepSavedClock: Boolean = false,
    ) {
        // A game started by a preset or from Last Games while a resume is being read stands, as
        // one started by a press does; see resumeGeneration.
        if (newGame) resumeGeneration++
        val oldSettings = _settings.value
        // Shadow the parameter so every use below this line sees the sanitized value; the named
        // argument at call sites still binds by the original parameter name, so this is transparent
        // to callers.
        @Suppress("NAME_SHADOWING")
        val newSettings = (if (isImport) {
            sanitizeImportedSettings(getApplication(), newSettings).let { imported ->
                imported.copy(
                    notebookNotes = mergeImportedNotes(oldSettings.notebookNotes, imported.notebookNotes),
                    // How much history to keep decides what is deleted from this device, so it is
                    // this device's choice. Taken from the file, a friend's configuration with a
                    // limit of 10 trimmed hundreds of the user's own games to ten -- at once when
                    // the file carried logs, otherwise at the end of the next game.
                    logHistoryLimit = if (isRestore) longerHistoryLimit(oldSettings.logHistoryLimit, imported.logHistoryLimit) else oldSettings.logHistoryLimit,
                    logDurationLimit = if (isRestore) maxOf(oldSettings.logDurationLimit, imported.logDurationLimit) else oldSettings.logDurationLimit,
                )
            }
        } else newSettings).wholeTableSettings().withSeatsForPlayers()
        _settings.value = newSettings
        
        // isImport guards this for the same reason it guards newSettings above: the scoreboard
        // arrives from the same untrusted QR/JSON/ZIP payload.
        scoreboardToImport?.let { setScoreboard(if (isImport) mergeImportedScoreboard(_scoreboard.value, sanitizeImportedScoreboard(it)) else it) }
        presetsToImport?.let { presets ->
            val imported = if (isImport) sanitizeImportedPresets(getApplication(), presets) else presets
            persistCustomPresets(mergeImportedPresets(_customPresets.value, imported))
        }
        // Volume changes only need the play() volume updated, not a full sample reload:
        // the Slider fires per drag-frame, and reloading on every frame accumulated
        // duplicate samples in the SoundPool until load() started failing silently.
        // (voiceVolume needs nothing at all — it's passed per-speak call.)
        if (oldSettings.customBeepUri != newSettings.customBeepUri ||
            oldSettings.customGongUri != newSettings.customGongUri ||
            oldSettings.customFinalBeepUri != newSettings.customFinalBeepUri ||
            oldSettings.customSwitchUri != newSettings.customSwitchUri ||
            oldSettings.audioOutputMedia != newSettings.audioOutputMedia) {
            soundManager.loadSounds(newSettings)
        } else if (oldSettings.soundsVolume != newSettings.soundsVolume) {
            soundManager.setVolume(newSettings.soundsVolume)
        }

        if (newSettings.speaks() && !oldSettings.speaks()) {
            // Asked afresh, the switch being the user's own doing: a voice installed since the
            // engine last said it had none is found, and one still missing is said so again.
            voiceManager.askAgain()
        }

        val coreChanged = settingsEndTheGame(oldSettings, newSettings) || initialStates != null || newGame

        if (coreChanged) {
            timerJob?.cancel()
            timerJob = null
            pausedAt = null
            // A notation held for a press belongs to this game, and went into the next one's PGN.
            pendingBoardNotation = null
            lastBoardNotation = null
            // The clock below is a new game, so the one being played ends here, the same way Reset
            // ends it. Saved with the settings it was played under: _settings has moved on, but
            // the log carries its own copy from the first press.
            finishCurrentLog()
            // Its autosave ends with it, as Reset clears it. Left behind, the arbitre's Resume
            // brought back the ended game, and new moves were logged after its RESET.
            if (!keepSavedClock) clearSavedClock()
            if (initialStates != null) {
                // A "Last Games" preset carries its own already-rolled RANDOM/HIDDEN time in
                // initialStates -- without updating the cache reset() reuses, Reset would silently
                // revert to whatever RANDOM/HIDDEN roll was cached from an earlier, unrelated game.
                val s1 = if (newSettings.differentSettingsPerPlayer) newSettings.p1Custom else newSettings.main
                if ((s1.mode == TimerMode.RANDOM || s1.mode == TimerMode.HIDDEN) && initialStates.isNotEmpty()) {
                    val first = initialStates.first()
                    lastRandomRoll = first.initialTotalTimeMs to first.secondaryTimeMs
                }
                // The players' states carry no table clock, and it took the default of zero: a
                // PHASES game ended its first phase on the first tick -- a one-phase game was over
                // before it began -- and a CHRONO countdown flagged at once.
                _uiState.value = ChessClockState(players = initialStates.map { it.toState() }, globalTimeMs = initialGlobalTimeMs(s1))
            } else {
                _uiState.value = createInitialState(newSettings)
            }
        }

        logsToImport?.let { logs ->
            writerScope.launch {
                // logsToImport only ever originates from a QR/JSON/ZIP import (see call sites), so each
                // log's embedded settings are just as untrusted as the top-level `newSettings` above and
                // must go through the same sanitization before being persisted. Without this, a crafted
                // GameLog.settings.notebookNotes/custom*Uri survives unsanitized in Room and later becomes
                // the live settings verbatim the moment the user picks it from PresetsScreen's "Last
                // Games" tab (onPresetSelected -> updateSettings(set, states), isImport defaults to
                // false there) -- silently reopening the path-sanitisation hole this guards against.
                val app = getApplication<Application>()
                // Capped, unlike a game the user actually played: that path goes through
                // saveLogWithTrim, which enforces logHistoryLimit, while this one inserts whatever
                // arrives. A backup is allowed to be large, but not unbounded.
                //
                // Sanitised and encoded off the main thread, where all of it ran: for ten thousand
                // games, that and a system call per custom sound per game were an ANR.
                val grants = withContext(Dispatchers.Default) { persistedReadGrants(app) }
                // In batches: every game prepared at once held the whole history twice over --
                // decoded, then encoded for Room -- and a large restore ran out of memory, either
                // closing the app or, caught below as an ordinary failure, dropping games one by one
                // under "Import successful".
                logs.take(MAX_IMPORTED_LOGS).chunked(IMPORT_BATCH).forEach { batch ->
                    val prepared = withContext(Dispatchers.Default) {
                        batch.mapNotNull { log ->
                            // One that cannot be prepared is skipped, not the rest with it. An
                            // Exception only: running out of memory is no reason to go on.
                            try {
                                val sanitizedLog = sanitizeImportedLog(
                                    log.copy(settings = sanitizeImportedSettings(app, log.settings, grants).copy(notebookNotes = emptyList()), imported = true)
                                )
                                sanitizedLog.id to converters.fromImportedGameLog(sanitizedLog)
                            } catch (e: Exception) {
                                Log.w("ChessTimerViewModel", "Skipped an imported game log", e)
                                null
                            }
                        }
                    }
                    prepared.forEach { (id, entity) ->
                        // One that will not go in is skipped, not the rest of the import with it: an
                        // insert throwing here ended the coroutine half-way, under a toast that had
                        // already said the import succeeded.
                        try {
                            // A game already here is the player's, and stays theirs: REPLACE turned it
                            // into an imported one, first in line for the trim.
                            if (gameDao.getLog(id) != null) return@forEach
                            gameDao.insertLog(entity)
                        } catch (e: Exception) {
                            Log.w("ChessTimerViewModel", "Skipped an imported game log", e)
                        }
                    }
                }
                trimLimitFor(_settings.value.logHistoryLimit)?.let { gameDao.trimLogs(it) }
                _gameHistory.value = loadHistory(_settings.value.logHistoryLimit)
            }
        }

        writerScope.launch { settingsRepo.saveSettings(newSettings) }
    }
    /**
     * What an export writes, read once the stored state is in.
     *
     * The exports read the screen's copies, which hold the defaults and empty lists until the load
     * finishes: a picker result delivered to an activity recreated after the process was killed
     * wrote default settings, no notes, no games and no presets -- as "Backup successful". The
     * history is read from the database, since [isReady] comes before it is loaded.
     */
    suspend fun exportSnapshot(): ExportSnapshot {
        isReady.first { it }
        val settings = _settings.value
        return ExportSnapshot(settings, loadHistory(settings.logHistoryLimit), _scoreboard.value, _customPresets.value)
    }

    /**
     * Changes one note, on the settings as they are now.
     *
     * The notebook's editors rebuilt the whole list from the settings the screen last collected, and
     * picked the note by an id read when the save ran. Leaving a text note clears that id first, so
     * the save on the way out matched nothing and wrote the settings back unchanged: what was typed
     * in the last moment before Back was lost.
     */
    fun updateNote(id: String, transform: (NotebookNote) -> NotebookNote) {
        val current = _settings.value
        if (current.notebookNotes.none { it.id == id }) return
        updateSettings(current.copy(notebookNotes = current.notebookNotes.map { if (it.id == id) transform(it) else it }))
    }

    /** Removes one note, on the settings as they are now; see [updateNote]. Its media is the caller's. */
    fun removeNote(id: String) {
        val current = _settings.value
        updateSettings(current.copy(notebookNotes = current.notebookNotes.filter { it.id != id }))
    }

    fun toggleArbitreMode() { if (_uiState.value.isPaused) _uiState.update { it.copy(isArbitreMode = !it.isArbitreMode) } }
    
    /** For a test to hear the game by; see VoiceManager.heard. */
    fun listenToTheVoice(listener: ((what: String, with: List<Any>, afterTheLast: Boolean) -> Unit)?) {
        voiceManager.heard = listener
    }

    /** For a test to hear the clock's sounds by name; see SoundManager.heard. */
    fun listenToTheSounds(listener: ((String) -> Unit)?) {
        soundManager.heard = listener
    }

    fun previewSwitchSound() = soundManager.playSwitch()
    fun previewBeep() = soundManager.playShortBeep()
    fun previewFinalBeep() = soundManager.playTripleBeep()
    fun previewGong() = soundManager.playGong()

    private var tickTockPreview: Job? = null

    /**
     * The tick-tock, to be heard before a game is started with it: every other sound had a preview
     * and this one had none. It plays whether the switch is on or off, as the others do -- hearing
     * it is how one decides. Asked again while it plays, it starts over rather than doubling up.
     */
    fun previewTickTock() {
        stopTickTockPreview()
        tickTockPreview = viewModelScope.launch {
            TICK_TOCK_PREVIEW.forEachIndexed { i, sound ->
                if (i > 0) delay(TICK_TOCK_PREVIEW_GAP_MS)
                play(sound)
            }
        }
    }

    /** For the page to call as it is left: the tock would otherwise fall a second later, on the clock. */
    fun stopTickTockPreview() {
        tickTockPreview?.cancel()
        tickTockPreview = null
    }
    /**
     * Plays the volume test, and returns whether there was a voice to play it with -- false when
     * the device has no text-to-speech voice in its language or in English, which used to look
     * exactly like a test that worked at zero volume.
     */
    fun previewVoice(): Boolean {
        // The test button is how a voice just installed is tried: the engine is asked again.
        voiceManager.askAgain()
        voiceManager.speak(CoreR.string.voice_test, settings.value.voiceVolume)
        // Known to be missing, that is: an engine still starting says the test as soon as it is up.
        return !voiceManager.hasNoVoice
    }

    /**
     * Empties the history, the game on the clock included. The delete ran beside the write queue and
     * left that game's log in place: a write already queued could land after it, and the next move
     * wrote the whole game back, earlier moves and all. Through the queue it lands after whatever was
     * asked before it, and the game being played starts a fresh record at its next press, without
     * the moves before the clear.
     */
    fun clearAllLogs() {
        currentLog = null
        // What the arbiter kept is this game's still, whichever log it is given next: tied to the
        // log just deleted, Resume asked its question and then did nothing, and its button went.
        keptClocks = keptClocks?.let { KeptClocks(it.state, it.moveElapsedMs, logId = null, at = it.at, eventCount = 0) }
        historyWrites.trySend(HistoryWrite.ClearAll)
    }

    /**
     * Settings back to their defaults, the notebook kept. It lives in the settings for storage's
     * sake only, and went with them: one confirmation that spoke of settings deleted every note, and
     * left its photos, recordings and videos on disk with nothing pointing at them.
     */
    fun resetAllSettings() {
        val before = _settings.value
        updateSettings(settingsAfterReset(before))
        // The custom sounds are forgotten, and the leave to read them with them: kept, each reset
        // left four more grants held for files the app no longer names, towards the limit Android
        // sets on them.
        val resolver = getApplication<Application>().contentResolver
        listOfNotNull(before.customBeepUri, before.customGongUri, before.customFinalBeepUri, before.customSwitchUri).distinct().forEach { uri ->
            runCatching { resolver.releasePersistableUriPermission(uri.toUri(), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    fun adjustTime(playerIndex: Int, amountMs: Long) {
        if (!_uiState.value.isArbitreMode) return
        val settings = _settings.value
        val stateBefore = _uiState.value
        val before = stateBefore.players.getOrNull(playerIndex - 1)
        _uiState.update { state -> arbiterAdjustTime(state, playerIndex, amountMs, settings) }
        // One that changed nothing is not one: a clock that cannot go lower, a correction refused.
        // It was written down all the same, as time taken that was not.
        // The whole state, and not the player's own: a table clock's time is the table's, and a
        // correction to a Chrono or to a running phase leaves every player as they were. Asked of
        // the player, it read as nothing changed -- no line in the log, and no save, so that a
        // minute given under the panel was gone if the app closed before Play.
        if (_uiState.value == stateBefore) return
        // Every correction, as the manual says: only one that cost a period or a flag left a trace,
        // and two minutes given back after a dispute left none in the record an arbiter is asked for.
        val sign = if (amountMs < 0) "-" else "+"
        // The reading a move is logged with, not the player's own field: that field is the move
        // clock where the correction went to a reserve, an overrun's length under NEGATIVE -- "+60s
        // at 01:00" for a clock a minute over -- and never moves at all for a table clock.
        val after = _uiState.value
        val corrected = after.players.getOrNull(playerIndex - 1)?.let { loggedMoveTimeMs(after, it, getPlayerSettings(playerIndex).mode, settings.flagBehavior) }
        addEvent(GameEvent(eventType = "ARBITER", playerIndex = playerIndex, timeRemainingMs = corrected, detail = "$sign${kotlin.math.abs(amountMs) / 1000}s"))
        logPenalty(before, playerIndex, settings)
        // After what it logged: a save taken first had a time before the PERIOD or the FLAG, and
        // resuming keeps only the events up to the save's time -- the penalty stood, its trace went.
        saveCorrection()
    }

    private fun logPenalty(before: PlayerState?, playerIndex: Int, settings: ChessClockSettings) {
        val after = _uiState.value.players.getOrNull(playerIndex - 1) ?: return
        if (before == null) return
        // A penalty goes where the time running out would, and is heard and logged as that is: a
        // FIDE period gone, a byoyomi period lost, a flag. Only the state was stored -- a player
        // dropped from five byoyomi periods to two left no PERIOD in the log, and one flagged no FLAG.
        // One that takes the main time and periods with it at once is read from byoyomi's start, as
        // the clock would have gone through it. A countdown it reaches is not counted down: nobody
        // is on the clock while the arbiter is.
        val from = if (after.isInByoyomi && !before.isInByoyomi) before.copy(isInByoyomi = true) else before
        if (after.currentPeriodIndex > from.currentPeriodIndex || byoyomiPeriodLost(from, after) || (after.isOutOfTime && !from.isOutOfTime)) {
            handleAudio(from, after, settings, playerIndex)
            handleVoice(before, after, settings, playerIndex, afterPress = true)
        }
    }

    /**
     * The arbiter's correction written down at once. The panel opens only on a paused clock, and the
     * save ran from the ticker and from pause(): a penalty given and the app then closed -- pause() has
     * nothing to do on a clock already paused -- came back from the save before it, the penalty gone.
     *
     * A correction that ends the game -- a penalty that flags the player -- clears the save instead, as
     * every other ending does: the one pause() wrote stayed, and the panel offered to resume the game as
     * it stood before the penalty, the flag undone.
     */
    private fun saveCorrection() {
        val state = _uiState.value
        if (!FlavorConfig.hasArbitre() || state.activePlayer == null) return
        if (isGameOver(state, _settings.value.flagBehavior, _settings.value.numberOfPlayers)) {
            // What the arbiter kept stays: a penalty given to the wrong player that flagged them is
            // the very thing Save is pressed against.
            val kept = keptClocks
            clearSavedClock()
            keptClocks = kept
            _hasKeptClocks.value = kept != null
            return
        }
        lastAutoSaveTime = SystemClock.elapsedRealtime()
        saveClockForLater()
    }

    /** Whether the arbiter's ±1 move means anything for this player: FIDE periods ended by moves. */
    fun isMoveCountAdjustable(playerIndex: Int): Boolean =
        getPlayerSettings(playerIndex).mode == TimerMode.FIDE_PERIODS && _settings.value.forcedMoveCounter

    /** The arbiter's correction to a player's move count; see [adjustFideMoveCount]. */
    fun adjustMoveCount(playerIndex: Int, delta: Int) {
        if (!_uiState.value.isArbitreMode || !isMoveCountAdjustable(playerIndex)) return
        val settings = _settings.value
        val before = _uiState.value.players.getOrNull(playerIndex - 1) ?: return
        _uiState.update { state -> arbiterAdjustMoveCount(state, playerIndex, delta, settings) }
        val after = _uiState.value.players.getOrNull(playerIndex - 1)
        if (after != null && after.moveCount != before.moveCount) {
            addEvent(GameEvent(eventType = "ARBITER", playerIndex = playerIndex, moveCount = after.moveCount, detail = "moves ${if (delta < 0) "" else "+"}$delta"))
        }
        // A period the arbiter starts or undoes is in the log and announced, as one a press reaches.
        if (after != null && after.currentPeriodIndex != before.currentPeriodIndex) {
            addEvent(GameEvent(eventType = "PERIOD", playerIndex = playerIndex, moveCount = after.moveCount, detail = "Arbiter: period ${after.currentPeriodIndex + 1} at move ${after.moveCount}"))
            if (settings.voiceAnnouncementsEnabled) voiceManager.speak(CoreR.string.voice_period, settings.voiceVolume, after.currentPeriodIndex + 1)
        }
        // After the PERIOD it logged; see adjustTime.
        saveCorrection()
    }

    /** Whether the game runs one clock for the table, which the arbiter's time goes to whoever it is given to. */
    fun isTableClock(): Boolean = getPlayerSettings(1).mode.let { it == TimerMode.PHASES || it == TimerMode.MOVE_TIMER_SHARED || it.name.startsWith("CHRONO") }

    /** Whether the arbiter's ±1m/±1s means anything for this player: a move count is not a time. */
    fun isTimeAdjustable(playerIndex: Int): Boolean = isTimeAdjustableMode(getPlayerSettings(playerIndex).mode)

    /** The mode [playerIndex] plays in, their own when each player has theirs: what [displayedTimeMs] asks for. */
    fun playerMode(playerIndex: Int): TimerMode = getPlayerSettings(playerIndex).mode

    /**
     * Called on the main thread -- from [tick], and where a move, a pause or a correction is made
     * -- so nothing here may encode on the caller.
     *
     * It used to. Both encodeToString calls sat outside the launch, and what they encode is the
     * whole of [ChessClockSettings] -- every notebook note and every drawing stroke ride along in
     * it. Every fifteen seconds, for the length of a game, the clock stopped to serialise a
     * notebook.
     *
     * The two values are read here rather than inside the coroutine on purpose: this is what the
     * clock looked like at the moment the save was due, not whenever the encode happens to run.
     */
    fun saveClockForLater() {
        // Without the notebook, which resuming no longer takes from here; see restoreSavedTimeControl.
        val settingsSnapshot = settings.value.copy(notebookNotes = emptyList())
        // Up to the pause, if paused: the Save button is pressed on a paused clock.
        val moveElapsed = if (uiState.value.activePlayer != null) ((pausedAt ?: SystemClock.elapsedRealtime()) - moveStartTime).coerceAtLeast(0) else 0L
        val savedAtElapsed = SystemClock.elapsedRealtime()
        val stateSnapshot = uiState.value.toProxy().copy(gameLogId = currentLog?.id, moveElapsedMs = moveElapsed, savedAtElapsedMs = savedAtElapsed, logEventCount = currentLog?.events?.size)
        // Now, with the clock: resuming keeps the moves logged up to this time. Taken when the
        // encode finished, a move played meanwhile stayed in the log and was played again.
        val savedAt = System.currentTimeMillis()
        // A running clock is marked alive from here on, against this save; a paused one has nothing
        // to run on to.
        aliveSaveId = if (stateSnapshot.isPaused || stateSnapshot.activePlayer == null) 0L else savedAt

        val generation = savedClockGeneration
        // Written in the order taken: each encodes on its own thread and was sent as it finished, so
        // a correction's save could land before the one taken a tap earlier, which then replaced it.
        val previous = autosaveEncoding
        autosaveEncoding = writerScope.launch {
            val entity = withContext(Dispatchers.Default) {
                com.masterclock.app.data.SavedClockEntity(
                    timestamp = savedAt,
                    settingsJson = json.encodeToString(ChessClockSettings.serializer(), settingsSnapshot),
                    stateJson = json.encodeToString(ChessClockStateProxy.serializer(), stateSnapshot),
                )
            }
            previous?.join()
            // Back on the main thread: a clear since the snapshot was taken means this game was
            // reset or resumed while it encoded, and the snapshot no longer belongs anywhere.
            if (generation == savedClockGeneration) historyWrites.trySend(HistoryWrite.SaveClock(entity))
        }
    }

    /** What the arbiter's Save kept: the clocks, how far into the move, the game they are of, when, and how much of its log. */
    private class KeptClocks(val state: ChessClockState, val moveElapsedMs: Long, val logId: String?, val at: Long, val eventCount: Int)

    /** The arbiter's Save: the clocks as they stand, to come back to with [restoreKeptClocks]. */
    fun keepClocks() {
        val state = _uiState.value
        if (state.activePlayer == null) return
        val moveElapsed = ((pausedAt ?: SystemClock.elapsedRealtime()) - moveStartTime).coerceAtLeast(0)
        keptClocks = KeptClocks(state, moveElapsed, currentLog?.id, System.currentTimeMillis(), currentLog?.events?.size ?: 0)
        _hasKeptClocks.value = true
        // And the save a closed app comes back to, as it stood: Save has always written it.
        saveClockForLater()
    }

    /** The arbiter's Resume: the clocks [keepClocks] kept, paused, and the log cut back to them. */
    fun restoreKeptClocks() {
        val kept = keptClocks ?: return
        // Another game's: there is nothing of this one to go back to. A game with no log yet when
        // Save was pressed -- resumed from a save whose log was gone -- is the one that has since
        // been given one, and was refused here after the question had been answered.
        if (kept.logId != null && kept.logId != currentLog?.id) {
            dropKeptClocks()
            return
        }
        timerJob?.cancel()
        timerJob = null
        aliveSaveId = 0L
        val now = SystemClock.elapsedRealtime()
        lastTickTime = now
        moveStartTime = now - kept.moveElapsedMs
        pausedAt = now
        _uiState.value = kept.state.copy(isPaused = true, isArbitreMode = _uiState.value.isArbitreMode)
        // The moves played since go from the log with the clocks they were played on, as they do
        // when a game is resumed: left there, played again they were logged twice.
        currentLog?.let { log ->
            // By position: the events logged when Save was pressed. By the wall clock, a phone's time
            // set back since cut real moves, or left the ones played after Save; see eventsUpToSave.
            val upToThen = log.events.take(kept.eventCount)
            if (upToThen.size != log.events.size) currentLog = log.copy(events = upToThen).also { historyWrites.trySend(HistoryWrite.Store(it)) }
        }
        pendingBoardNotation = null
        lastBoardNotation = null
        lastAutoSaveTime = now
        saveClockForLater()
    }

    private fun dropKeptClocks() {
        keptClocks = null
        _hasKeptClocks.value = false
    }

    private fun clearSavedClock() {
        // A game ended, reset or replaced: what the arbiter kept of it goes with it.
        dropKeptClocks()
        savedClockGeneration++
        // No save, so nothing for a mark to be written for.
        aliveSaveId = 0L
        historyWrites.trySend(HistoryWrite.ClearClock)
    }

    fun resumeSavedClock() {
        _savedGameOffered.value = false
        // The game on the clock is about to be replaced, and what the arbiter kept was of it.
        dropKeptClocks()
        pendingBoardNotation = null
        lastBoardNotation = null
        val asked = ++resumeGeneration
        viewModelScope.launch {
            val saved = gameDao.getSavedClock() ?: return@launch
            try {
                // The mirror of saveClockForLater, which was moved off the main thread in v0.8.28
                // while this side was left on it. A save from before v0.8.35 carries the notebook;
                // only its time control is used.
                val resumed = withContext(Dispatchers.Default) {
                    json.decodeFromString(ChessClockSettings.serializer(), saved.settingsJson) to
                        json.decodeFromString(ChessClockStateProxy.serializer(), saved.stateJson)
                }
                // Through the whole-table rule, as every other way in is: a clock saved before it
                // (per-player settings with a shared mode) came back with them on, and was stored so.
                val resumedSettings = restoreSavedTimeControl(_settings.value, resumed.first).wholeTableSettings().withSeatsForPlayers()
                // Something else has started a game while this was being read -- a shortcut, a first
                // press: that game stands, and this one stays on offer; see resumeGeneration.
                if (asked != resumeGeneration) return@launch

                // How far the clock ran on after its save, by its alive mark. A clock saved paused, or
                // one whose mark is another save's, ran on nothing; see aliveGapMs.
                val wasRunning = !resumed.second.isPaused && resumed.second.activePlayer != null
                val mark = withContext(Dispatchers.IO) { aliveMark.read() }
                val ranOnMs = aliveGapMs(saved.timestamp, resumed.second.savedAtElapsedMs, wasRunning, mark)

                // The game the clock belongs to, read back from the history it has been written to
                // as it was played. Resuming used to leave currentLog null, so the next press opened
                // a new game whose starting times were the mid-game ones: every move from before the
                // interruption was lost, and the Last Games tile offered a 5-minute game as 3:12.
                // A log that cannot be found (trimmed since) or read back resumes as before.
                val savedLogId = resumed.second.gameLogId
                val resumedLog = when {
                    savedLogId == null -> null
                    currentLog?.id == savedLogId -> currentLog
                    else -> gameDao.getLog(savedLogId)
                        ?.let { entity -> withContext(Dispatchers.Default) { converters.toGameLog(entity) } }
                        // toGameLog degrades an unreadable row to an empty log rather than throwing.
                        ?.takeIf { it.events.isNotEmpty() }
                }?.let { log ->
                    // Back to the moment the clock comes back to: the moves played after it
                    // stayed in the log, and played again from the restored clock were logged
                    // twice -- four moves in the PGN and the statistics for two played.
                    // That moment is the save's, and what the clock ran on after it: cut at the
                    // save alone, a flag that fell or a period that went in between left the log
                    // while the clock, run on past it, still showed it -- a game overrun with no
                    // flag in its record, and none to come, since it is logged as it falls.
                    val upToSave = eventsUpToSave(log.events, resumed.second.logEventCount, saved.timestamp, ranOnMs)
                    if (upToSave.size == log.events.size) log
                    else log.copy(events = upToSave).also { historyWrites.trySend(HistoryWrite.Store(it)) }
                }
                if (asked != resumeGeneration) return@launch
                // Whatever was on screen is replaced, so it ends here like any other game -- unless
                // it is the very game being resumed.
                if (resumedLog == null || resumedLog.id != currentLog?.id) finishCurrentLog()
                currentLog = resumedLog

                // From here to the clock being in place nothing waits, so nothing can start a game in
                // between. The settings were written to disk at this point and the resume given up
                // after it if a game had started meanwhile: the settings were then the saved game's
                // and the clock still the old one's -- a press in that moment ran a game on a state
                // built for other settings, with another count of players if they differed. They are
                // written at the end, once the game is whole.
                _settings.value = resumedSettings
                soundManager.loadSounds(resumedSettings)

                // A save taken from tick() is of a *running* clock; those taken at a pause, a
                // correction or the arbiter's Save are of a paused one. Installing a running one as-is produced a clock that looked like it was counting --
                // active side lit, pause icon showing -- with no timerJob behind it, so it never
                // moved. And because isPaused was false, the first press did not take
                // startOrSwitch's resume() branch either: it went straight to the switch and
                // charged the mover elapsedRealtime() minus a moveStartTime this process had never
                // set, i.e. the device's uptime.
                timerJob?.cancel()
                timerJob = null
                aliveSaveId = 0L
                // On from the save to the moment the clock was last known running: the save is up to
                // ten seconds old, its mark a fifth of a second.
                val savedState = resumed.second.toState()
                val resumedState = advanceClock(savedState, ranOnMs, resumedSettings)
                val now = SystemClock.elapsedRealtime()
                lastTickTime = now
                moveStartTime = now - (resumed.second.moveElapsedMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS) + ranOnMs)
                // Installed paused, so the wait until Resume is pressed is a pause like any other.
                pausedAt = now
                // The panel as it stands, as restoreKeptClocks keeps it. A save taken under it --
                // a correction, the arbiter's Save -- stored it open and brought it back open, where
                // one taken at a pause brought it back closed: the same Resume did either.
                _uiState.value = resumedState.copy(isPaused = true, isArbitreMode = _uiState.value.isArbitreMode)
                // A flag that fell in the last of it, after the tick that would have logged it: the
                // clock shows it, so the record has it.
                // The one on the move's alone: a table's clock running out puts every player out at
                // once, and each was given a flag of their own where play records one.
                for (player in flaggedWhileRunningOn(savedState, resumedState).filter { it == resumedState.activePlayer }) {
                    val logged = currentLog?.events?.any { it.eventType == "FLAG" && it.playerIndex == player && it.timestamp > saved.timestamp } == true
                    if (!logged) addEvent(GameEvent(eventType = "FLAG", playerIndex = player, detail = "Time Up"))
                }
                // The roll Reset replays is the resumed game's, as for a game started from Last
                // Games. It was whatever this launch had drawn on its way up, so Reset after resuming
                // a 7:00 + 3s Random game started a 4:20 + 1s one.
                val s1 = if (resumedSettings.differentSettingsPerPlayer) resumedSettings.p1Custom else resumedSettings.main
                val first = resumed.second.players.firstOrNull()
                if ((s1.mode == TimerMode.RANDOM || s1.mode == TimerMode.HIDDEN) && first != null) {
                    lastRandomRoll = first.initialTotalTimeMs to first.secondaryTimeMs
                }

                // The save stays until the next one replaces it. It was cleared here, with the clock
                // installed paused and no tick to write another: killed before Resume was pressed, or
                // within fifteen seconds of it, the game had nothing left to come back to. What may
                // still be encoding is older than this and is dropped; see savedClockGeneration.
                savedClockGeneration++
                // Unless the game ended while it ran on: a flag under Freeze, the last period gone.
                // It comes back finished, to be seen, and is not kept to come back again -- Mini,
                // which takes its save up by itself, opened on the same finished game at every launch.
                val phasesOver = s1.mode == TimerMode.PHASES && resumedState.players.firstOrNull()?.isOutOfTime == true
                if (phasesOver || isGameOver(resumedState, resumedSettings.flagBehavior, resumedSettings.numberOfPlayers)) clearSavedClock()
                // Persisted, not merely held. Restoring into memory alone left DataStore holding
                // whatever the user had configured since the autosave, so the next settings edit
                // wrote this older snapshot back over all of it.
                // Its failure is not the save's: the game is on screen by now, read whole. A disk
                // too full for this write reached the catch below, which is for a save that cannot
                // be read, and the save of the game being played was discarded.
                try {
                    settingsRepo.saveSettings(resumedSettings)
                } catch (e: java.io.IOException) {
                    Log.w("ChessTimerViewModel", "Resumed, but its settings could not be stored", e)
                }
            } catch (e: Exception) {
                // The screen closing while this read is not a save that cannot be read: it was
                // discarded all the same.
                if (e is CancellationException) throw e
                Log.w("ChessTimerViewModel", "Failed to resume saved clock, discarding it", e)
                clearSavedClock()
            }
        }
    }

    fun recordBoardMove(notation: String) {
        // The king of a castle whose rook went first: the rook's move, already noted and maybe
        // already pressed for, is renamed after the king, and nothing else happens.
        val rookHalf = lastBoardNotation
        val now = SystemClock.elapsedRealtime()
        // A piece slid across a square on its way: the board read two moves, the first has been
        // noted and maybe pressed for, and this is the rest of it. It is renamed as the castle is,
        // and nothing else happens -- it passed the turn a second time, back to whoever had just
        // moved. Only while it is still the same gesture; see SLIDE_WINDOW_MS.
        val slide = BoardDiffer.slideOf(rookHalf, notation)?.takeIf { now - lastBoardMoveAt <= SLIDE_WINDOW_MS }
        lastBoardMoveAt = now
        if (slide != null && rookHalf != null) {
            lastBoardNotation = slide
            if (pendingBoardNotation == rookHalf) pendingBoardNotation = slide
            renameLastBoardMove(rookHalf, slide)
            return
        }
        lastBoardNotation = notation
        if (BoardDiffer.completesCastle(rookHalf, notation) && rookHalf != null) {
            if (pendingBoardNotation == rookHalf) pendingBoardNotation = notation
            renameLastBoardMove(rookHalf, notation)
            return
        }
        val currentState = _uiState.value
        val outcome = boardMoveOutcome(
            notation = notation,
            // Nobody's move once the game is over, though the last to move is still the active
            // player: pieces put back in the box went into the log as that player's moves.
            activePlayer = currentState.activePlayer.takeUnless {
                isGameOver(currentState, settings.value.flagBehavior, settings.value.numberOfPlayers)
            },
            isPaused = currentState.isPaused,
            autoSwitchOnBoardMove = settings.value.autoSwitchOnBoardMove,
            takesPresses = currentState.activePlayer?.let { settings.value.takesMovePresses(it) } != false,
        )
        when (outcome) {
            // The MOVE event this raises carries the notation, so a separate BOARD_MOVE alongside it
            // would be the same move logged twice.
            is BoardMoveOutcome.SwitchNow -> startOrSwitch(outcome.playerIndex, boardNotation = outcome.notation)

            is BoardMoveOutcome.NoteOnly -> addEvent(GameEvent(
                eventType = "BOARD_MOVE",
                playerIndex = outcome.playerIndex,
                moveNotation = outcome.notation,
                detail = "Move from board: ${outcome.notation}",
            ))

            is BoardMoveOutcome.HoldForNextPress -> {
                pendingBoardNotation = outcome.notation
                val p = currentState.players[outcome.playerIndex - 1]
                addEvent(GameEvent(
                    eventType = "BOARD_MOVE",
                    playerIndex = outcome.playerIndex,
                    timeRemainingMs = p.timeRemainingMs,
                    moveCount = p.moveCount,
                    moveNotation = outcome.notation,
                    detail = "Move from board: ${outcome.notation}",
                ))
            }

            is BoardMoveOutcome.NoGameRunning ->
                addEvent(GameEvent(eventType = "BOARD_DATA", detail = "Data with no clock running: ${outcome.notation}"))
        }
    }

    private fun renameLastBoardMove(from: String, to: String) {
        val log = currentLog ?: return
        val updated = log.copy(events = log.events.withLastNotationRenamed(from, to))
        if (updated == log) return
        currentLog = updated
        if (updated.isWorthKeeping()) historyWrites.trySend(HistoryWrite.Store(updated))
    }

    private fun getPlayerSettings(playerIndex: Int): PlayerSettings = settings.value.playerSettings(playerIndex)

    /**
     * The game's starting clocks as its time control set them. A player can go Berserk before the
     * first press, and the log, opened by that press, took the halved clock for the start: the game
     * replayed from Last Games came back with that player Berserk, and nobody had chosen that.
     */
    private fun gameStartStates(): List<PlayerStateProxy> =
        gameStartPlayers(_uiState.value, settings.value) { createInitialState(_settings.value, reuseRandomRoll = true) }.map { it.toProxy() }

    /**
     * What a log opening has to catch up on. A Berserk before the first press had no log to go into.
     *
     * And the autosave's interval starts here. Left at 0 it had always elapsed, so in a new process
     * the first tick of a new game overwrote the interrupted one still on offer, sooner than
     * [applyShortcutNow] promises.
     */
    private fun onGameLogOpened() {
        _uiState.value.players.forEachIndexed { i, p ->
            if (p.hasBerserked) addEvent(GameEvent(eventType = "BERSERK", playerIndex = i + 1))
        }
        lastAutoSaveTime = SystemClock.elapsedRealtime()
    }

    /** See [goBerserk]. In the log, since the clock cannot tell who won and the extra point is the players' to count. */
    fun berserk(playerIndex: Int) {
        val before = _uiState.value
        if (!canBerserk(before, playerIndex, settings.value)) return
        _uiState.update { goBerserk(it, playerIndex, settings.value) }
        addEvent(GameEvent(eventType = "BERSERK", playerIndex = playerIndex))
        // Saved now, as a move is. The alive mark goes on being written against the last save, and
        // a resume replays only time from it: closed within ten seconds, the game came back with
        // the clock whole and the Berserk gone from the log.
        // Once the game has begun, that is. Before the first press there is no game to save yet,
        // and the save written here replaced the interrupted one still on offer -- for a clock
        // nobody had started. The first press saves, Berserk and all; see onGameLogOpened.
        if (FlavorConfig.savesGameInPlay() && currentLog != null) saveClockForLater()
    }

    fun updateScoreboardNames(p1: String, p2: String) {
        setScoreboard(_scoreboard.value.copy(player1Name = p1, player2Name = p2))
    }

    fun addScoreboardGame(result: String) {
        val current = _scoreboard.value
        // Held to the cap as the launch holds it, the oldest going first, so that nothing is kept in
        // memory that the next launch would drop.
        setScoreboard(current.copy(games = (current.games + ScoreboardGame(result = result)).takeLast(MAX_SCOREBOARD_GAMES)))
    }

    fun resetScoreboard() {
        setScoreboard(ScoreboardSession())
    }

    /**
     * The scoreboard was a plain in-memory flow that nothing ever wrote down, so closing the app
     * threw away an evening's results; only a backup export ever read it. Every change is
     * persisted now, the same way settings edits are.
     */
    private fun setScoreboard(session: ScoreboardSession) {
        _scoreboard.value = session
        writerScope.launch { settingsRepo.saveScoreboard(session) }
    }
}
