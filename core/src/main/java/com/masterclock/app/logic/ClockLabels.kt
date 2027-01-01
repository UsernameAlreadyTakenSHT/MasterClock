package com.masterclock.app.logic

/*
 * What the clock calls things and how it writes a time: the names of the modes, the digits of a
 * reading and their size, the words for a duration said aloud, a time control's label, and the
 * presets and launcher shortcuts built from those. It all lived in ChessTimerViewModel.kt until
 * that file was 6,000 lines.
 */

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
 * Whether a launch that names a shortcut is one of this app's own shortcuts. The activity a shortcut
 * opens is the launcher's, so any app on the phone can start it and name a shortcut in the asking:
 * that applied the shortcut's time control over the player's, with nothing to say who had asked.
 * So each shortcut carries [ourKey], drawn on this phone and known to no other app, and a launch
 * without it opens the app and changes nothing.
 *
 * Until the shortcuts have been published with it ([keysAreOut]), the ones on the home screen are an
 * earlier version's and carry none: they are taken as they are, once, rather than have every
 * shortcut do nothing at the first launch after an update.
 */
fun shortcutIsOurs(givenKey: String?, ourKey: String, keysAreOut: Boolean): Boolean =
    !keysAreOut || (ourKey.isNotEmpty() && givenKey == ourKey)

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
