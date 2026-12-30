package com.masterclock.app.logic

/*
 * The clock's arithmetic: what a tick, a press, a phase, a flag, a berserk or an arbiter's correction
 * does to the state of a game, and what is to be heard or announced for it. Every function here
 * answers from what it is handed; none holds anything, starts anything or touches the disk. That is what
 * lets core's unit tests play whole games through them, and why they are apart from the view model
 * that calls them, in whose file they lived until it was 6,000 lines.
 */

/**
 * These settings with the game's mode taken from [p1]: the mode, and the choices that make it one
 * game rather than several -- Fast Move's variant and whether its transfer accumulates, and whether
 * Gong plays at once. Only the mode itself used to follow player 1, so player 2 could play Fast Move's
 * Accelerate against player 1's Transfer, and the time player 1 handed over was thrown away at
 * player 2's next move.
 */
fun PlayerSettings.followingModeOf(p1: PlayerSettings): PlayerSettings = copy(
    mode = p1.mode,
    fastMoveMode = p1.fastMoveMode,
    fastMoveTransferCumulative = p1.fastMoveTransferCumulative,
    fastMoveShrinkGrows = p1.fastMoveShrinkGrows,
    gongSimultaneous = p1.gongSimultaneous,
)

/**
 * The settings with a seat order that seats every player in play. The order is kept for four seats
 * and the first [ChessClockSettings.numberOfPlayers] are used, so an order set for four -- players 3
 * and 4 swapped -- read with three players put player 4 in the third seat and left player 3 with no
 * button: player 2's press started a clock nobody could stop. A count whose seats are not exactly
 * players 1 to n gets the plain order back.
 */
fun ChessClockSettings.withSeatsForPlayers(): ChessClockSettings {
    val n = numberOfPlayers.coerceIn(1, 4)
    val seated = playerMapping.take(n)
    return if (playerMapping.size == 4 && seated.sorted() == (1..n).toList()) this else copy(playerMapping = listOf(1, 2, 3, 4))
}

/**
 * The settings with per-player customisation turned off when the game's mode runs one clock for
 * the table ([TimerMode.isWholeTable]), Player 1's settings becoming everyone's. Applied to every
 * settings change and to what is read back from storage, so neither the settings screens, a
 * preset nor an import can combine the two.
 */
fun ChessClockSettings.wholeTableSettings(): ChessClockSettings = when {
    differentSettingsPerPlayer && p1Custom.mode.isWholeTable -> copy(differentSettingsPerPlayer = false, main = p1Custom, p2Custom = p1Custom, p3Custom = p1Custom, p4Custom = p1Custom)
    // With per-player settings on, the clock runs on player 1's and [main] is what turning them off
    // goes back to, which is player 1's too. It was left as it stood, and the screens that ask [main]
    // what the game is could be told another game: a file with PHASES there and Fischer for each
    // player drew one face for the table over a game of two.
    differentSettingsPerPlayer && main != p1Custom -> copy(main = p1Custom)
    else -> this
}

/**
 * What a screen reader should hear when the clock changes state.
 *
 * A description of the event rather than a sentence: core has no Context and therefore no
 * resources, so the wording belongs to whichever UI renders it. Keeping it structured also lets
 * the announcement logic stay covered by plain unit tests, with no Android on the classpath.
 */
sealed interface ClockAnnouncement {
    data class OutOfTime(val playerIndex: Int) : ClockAnnouncement
    /** A PHASES game run to its end with no flag on its last phase; see [ChessClockState.phasesFinished]. */
    data object Finished : ClockAnnouncement
    data object Paused : ClockAnnouncement
    /** [byoyomiPeriodsRemaining] is null outside byoyomi, and 0 when in it but out of periods. */
    data class ToMove(val playerIndex: Int, val byoyomiPeriodsRemaining: Int?) : ClockAnnouncement
}

/** What the table's clock starts a game at: CHRONO's countdown, or the first phase of PHASES. */
internal fun initialGlobalTimeMs(s1: PlayerSettings): Long = when (s1.mode) {
    TimerMode.CHRONO_COUNTDOWN -> s1.initialTimeMs
    TimerMode.PHASES -> s1.phases.firstOrNull()?.timeMs ?: 0
    else -> 0L
}

/**
 * Takes what a tick ran past the end of a phase or a pause off whatever comes next, the next
 * phase or the pause. Both clocks were floored at zero, and the overshoot -- up to a whole tick --
 * went nowhere at every boundary, the loss settleRunningClock exists to prevent for a press.
 */
internal fun ChessClockState.carryPhaseOvershoot(ms: Long): ChessClockState {
    val p1 = players.firstOrNull() ?: return this
    if (ms <= 0 || phasesFinished || isPaused || p1.isOutOfTime || p1.isPhaseAwaitingTap) return this
    return if (p1.isInInterPhasePause) copy(players = players.toMutableList().apply { this[0] = p1.copy(pauseTimeRemainingMs = (p1.pauseTimeRemainingMs - ms).coerceAtLeast(0)) })
    else copy(globalTimeMs = (globalTimeMs - ms).coerceAtLeast(0))
}

/**
 * Moves [playerIndex] on to the next of [phases], or ends the game after the last one unless
 * [loop]. Running out of phases is a finish, not a flag: it sets [ChessClockState.phasesFinished].
 * A phase that flags on its own end never gets here: [startPhaseTransition] stops the game first.
 */
internal fun nextPhaseState(state: ChessClockState, playerIndex: Int, phases: List<GamePhase>, loop: Boolean): ChessClockState {
    val p = state.players[playerIndex - 1]
    // With no phases at all there is nothing to advance to, and the loop branch below would
    // otherwise send phases[0] into an empty list. Settings are persisted, so a crafted import
    // reaching here once would crash the clock on every launch after it. Not a finish: there was
    // no game to finish.
    if (phases.isEmpty()) {
        val newList = state.players.toMutableList()
            .apply { this[playerIndex - 1] = p.copy(isOutOfTime = true, timeRemainingMs = 0) }
        return state.copy(players = newList, globalTimeMs = 0, firstToFlag = playerIndex)
    }
    var nextIdx = p.currentPhaseIndex + 1
    if (nextIdx >= phases.size) {
        // Phases that all last nothing would loop once a tick for ever -- a cue and a spoken name
        // ten times a second, with nothing on the clock to stop it. Looping them finishes instead.
        nextIdx = if (loop && phases.any { it.timeMs > 0 }) {
            0
        } else {
            val newList = state.players.toMutableList().apply { this[playerIndex - 1] = p.copy(isOutOfTime = true, timeRemainingMs = 0, isPhaseAwaitingTap = false, isInInterPhasePause = false) }
            return state.copy(players = newList, globalTimeMs = 0, phasesFinished = true)
        }
    }
    val nextPhase = phases[nextIdx]
    val advancedPlayer = p.copy(currentPhaseIndex = nextIdx, timeRemainingMs = nextPhase.timeMs, isOutOfTime = false, isInInterPhasePause = false, isPhaseAwaitingTap = false)
    val newList = state.players.toMutableList().apply { this[playerIndex - 1] = advancedPlayer }
    return state.copy(players = newList, globalTimeMs = nextPhase.timeMs, phasesFinished = false)
}

/**
 * A random time from [minMs]..[maxMs] that is a multiple of [stepMs], or of [fineStepMs] when no
 * multiple of [stepMs] falls in the range, or [minMs] itself when no multiple of either does.
 *
 * Both bounds used to be divided down, so the minimum was rounded *down* to a step: a 1:05-10:00
 * range could draw 1:00, and 12-15 seconds drew 10 every time -- below the minimum the player had
 * set. The minimum now rounds up and the maximum down, so the draw always stays inside the range.
 */
internal fun drawInRange(
    minMs: Long,
    maxMs: Long,
    stepMs: Long,
    fineStepMs: Long,
    random: kotlin.random.Random = kotlin.random.Random,
): Long {
    for (step in listOf(stepMs, fineStepMs)) {
        val low = Math.floorDiv(minMs + step - 1, step)
        val high = Math.floorDiv(maxMs, step)
        if (low <= high) return random.nextLong(low, high + 1) * step
    }
    return minMs
}

/**
 * The time and increment of a Random or Hidden game, drawn from [s] -- player 1's settings: one
 * draw for every player.
 *
 * The base time is never below a second. A range starting at 0 could draw 0:00 -- one chance in
 * sixty-one for 0 to 10 minutes, rounded -- and that player flagged on the first tick. An increment
 * of zero is a choice, and stays possible.
 */
internal fun drawRandomTimeControl(s: PlayerSettings, random: kotlin.random.Random = kotlin.random.Random): Pair<Long, Long> {
    val base = try {
        // The two bounds in either order: see randomRangeOf.
        val (low, high) = randomRangeOf(s.randomMinTimeMs, s.randomMaxTimeMs)
        val min = low.coerceAtLeast(MIN_RANDOM_BASE_MS)
        val max = high.coerceAtLeast(min)
        if (s.roundedTime) drawInRange(min, max, 10_000L, 1000L, random) else drawInRange(min, max, 1000L, 1000L, random)
    } catch (_: Exception) { 600_000L }
    val inc = try {
        val (low, high) = randomRangeOf(s.randomMinIncMs, s.randomMaxIncMs)
        if (s.roundedTime) drawInRange(low, high, 1000L, 100L, random) else drawInRange(low, high, 100L, 100L, random)
    } catch (_: Exception) { 0L }
    return base to inc
}

private const val MIN_RANDOM_BASE_MS = 1000L

/**
 * A drawn range's two bounds, the lower first, whichever field holds which. The settings screen
 * kept them in order by dragging one bound along with the other at every keystroke, and a field
 * being retyped passes through one digit and through none: making a maximum of 10 minutes 20 took
 * the minimum down to 1:00 and then to 0:00, and left it there. Now each field keeps what was typed
 * in it, and a range typed the wrong way round is the same range.
 */
internal fun randomRangeOf(a: Long, b: Long): Pair<Long, Long> = minOf(a, b) to maxOf(a, b)

/**
 * The state change worth announcing, or null when there is nothing to say yet.
 *
 * Deliberately a function of *state transitions only* -- whose turn it is, a flag, a pause, a
 * byoyomi period -- and never of the remaining time. A live region announces whenever its text
 * changes, so including the countdown would make the reader recite the seconds and drown out
 * everything else.
 *
 * What the live region says for [state]. [flagBehavior] is the game's: it alone says whether a player
 * out of time plays on, and the screens pass it. The default is the settings' own, for the tests where
 * no flag is in question.
 */
fun clockAnnouncement(state: ChessClockState, flagBehavior: FlagBehavior = FlagBehavior.FREEZE): ClockAnnouncement? {
    if (state.phasesFinished || tableClockRanOut(state)) return ClockAnnouncement.Finished
    // A flag falls on the clock that is running, so it is the player on the move who is out when it
    // is news. Any flag anywhere used to win for the rest of the game: once one player had flagged,
    // the live region said "Player 2, out of time" whoever was to move -- after a NEGATIVE overrun
    // was paid back, or with three or four players playing on after an elimination -- and no later
    // turn was ever announced.
    val active = state.activePlayer
        ?: return state.players.indexOfFirst { it.isOutOfTime }.takeIf { it >= 0 }?.let { ClockAnnouncement.OutOfTime(it + 1) }
    val player = state.players.getOrNull(active - 1) ?: return null
    // A player out of time and playing on, as NEGATIVE and REVERSE let them, has an overrun on the
    // clock, and can be paused like anyone. "Out of time" outranked it, as it must when the pause is
    // the end of the game, so their pause and their resume both said the same and neither was heard.
    // Time on the face was taken for an overrun, and in Global and Global Shared it is not one: a
    // reserve run out under FREEZE leaves the move clock's time showing, and that flag was announced
    // as Paused.
    val playingOn = player.isOverrun(flagBehavior)
    if (player.isOutOfTime && !(state.isPaused && playingOn)) return ClockAnnouncement.OutOfTime(active)
    if (state.isPaused) return ClockAnnouncement.Paused

    return ClockAnnouncement.ToMove(
        playerIndex = active,
        byoyomiPeriodsRemaining = if (player.isInByoyomi) player.byoyomiPeriodsRemaining else null,
    )
}

/**
 * The time a player's clock face shows. CHRONO and PHASES run one clock for everyone, kept in
 * [ChessClockState.globalTimeMs] (or, between phases, in the pause countdown), while each player's
 * own timeRemainingMs sits still. The tick rate, the haptic countdown, the low-time flash and the
 * TalkBack label all read timeRemainingMs regardless: hundredths stepped in tenths below ten
 * seconds, nothing vibrated or flashed, and TalkBack read out "5 minutes" for the whole game.
 * Everything that is about the time on screen asks here now, the screen included.
 */
fun displayedTimeMs(state: ChessClockState, player: PlayerState, mode: TimerMode): Long = when {
    mode == TimerMode.PHASES && player.isInInterPhasePause -> player.pauseTimeRemainingMs
    mode == TimerMode.PHASES || mode == TimerMode.CHRONO_COUNTDOWN || mode == TimerMode.CHRONO_COUNTUP -> state.globalTimeMs
    else -> player.timeRemainingMs
}

/**
 * Whether everyone is out at once with no one flagged first: the table's own clock ran out -- a
 * CHRONO countdown -- and the game is over with nobody to blame. It was the flag of whoever was on
 * the move, always player 1 in a CHRONO for everyone: their box alone in the loss colour, and
 * "Player 1, out of time" spoken and announced.
 */
fun tableClockRanOut(state: ChessClockState): Boolean =
    state.firstToFlag == null && state.players.size > 1 && state.players.all { it.isOutOfTime }

/**
 * The time that is running out, for what warns of it -- the countdown beeps and voice, the low-time
 * flash, the haptic countdown, TalkBack. It is what the face shows, except in Overtime once the move
 * clock is spent: the face then holds 0:00 while the reserve drains beside it, and everything read
 * the 0:00 -- no beep, no voice, no flash, "no time left" from TalkBack with two minutes of reserve
 * to go -- until the reserve flagged the player without a warning.
 */
fun alertTimeMs(state: ChessClockState, player: PlayerState, mode: TimerMode): Long =
    if (mode == TimerMode.MOVE_TIMER_OVERTIME) player.withOvertimeClock().timeRemainingMs else displayedTimeMs(state, player, mode)

/**
 * The time the countdown cues count down: [alertTimeMs], but in Global and Global Shared the clock
 * that runs out first, as the beeps and the voice take it (withBindingClock). The haptic countdown
 * read the move clock alone, so with the reserve below the move time it buzzed out of step with the
 * beeps, or not at all before the reserve flagged the player.
 */
fun countdownTimeMs(state: ChessClockState, player: PlayerState, mode: TimerMode): Long =
    if (mode == TimerMode.MOVE_TIMER_GLOBAL || mode == TimerMode.MOVE_TIMER_GLOBAL_SHARED) player.withBindingClock().timeRemainingMs
    else alertTimeMs(state, player, mode)

/**
 * Whether a game left running is kept alive in the background, by a foreground service and its
 * notification. Without one Android may close the app during a long absence, and the game then came
 * back only from its last autosave, in Complete, Standard and Lite, or not at all.
 *
 * Only with the pause off, since a game paused on leaving has nothing to keep running, and only where
 * the Behaviour tab can switch it, as it can the pause: Complete and Standard. Lite and Mini declare
 * neither the service nor its permissions.
 */
fun ChessClockSettings.runsInBackground(): Boolean =
    keepRunningInBackground && !pauseOnBackground && FlavorConfig.hasFullSettingsTabs()

/** Whether anything is to be said aloud, and so whether the speech engine is wanted at all. */
fun ChessClockSettings.speaks(): Boolean = voiceAnnouncementsEnabled || spokenByoyomi

/** One call of a byoyomi period read aloud: the seconds gone, "thirty seconds", or a bare count. */
sealed interface ByoyomiCall {
    data class Seconds(val elapsed: Int) : ByoyomiCall
    data class Count(val number: Int) : ByoyomiCall
}

/** A byoyomi beginning, or a period of it lost with [ByoyomiPassage.PeriodsLeft.left] still to go. */
sealed interface ByoyomiPassage {
    data object Entered : ByoyomiPassage
    data class PeriodsLeft(val left: Int) : ByoyomiPassage
}

/**
 * What there is to announce of a byoyomi between two states of a player's clock: main time spent
 * and byoyomi begun, as the timekeeper says it, or a period gone. Not the last period going, which
 * is the flag and is announced as one.
 */
internal fun byoyomiPassage(old: PlayerState, new: PlayerState): ByoyomiPassage? = when {
    // Not at the flag: main time ending with no period to enter -- none set, or one long tick
    // through them all -- is in byoyomi and out of time at once, and "Byoyomi" was said for it.
    new.isInByoyomi && !old.isInByoyomi && !new.isOutOfTime -> ByoyomiPassage.Entered
    new.isInByoyomi && new.byoyomiPeriodsRemaining < old.byoyomiPeriodsRemaining && !new.isOutOfTime ->
        ByoyomiPassage.PeriodsLeft(new.byoyomiPeriodsRemaining)
    else -> null
}

/**
 * What a shogi timekeeper calls as a byoyomi period of [periodMs] comes down from [previousMs] to
 * [nowMs], or null for nothing.
 *
 * The time gone, not the time left, and then a count: a minute a move is read "thirty seconds,
 * forty seconds, fifty seconds, one, two ... nine", thirty seconds a move "ten seconds, twenty
 * seconds, one ... nine". Ten is never called: to hear it is to have lost on time, which here is
 * the flag or the period going. So the tens of the last half minute, then one to nine over the last
 * ten seconds -- which is those two readings, and gives a period of any other length its own.
 * A period under ten seconds is counted from its start.
 */
internal fun byoyomiCall(periodMs: Long, previousMs: Long, nowMs: Long): ByoyomiCall? {
    val period = (periodMs / 1000).toInt()
    // A clock going up is a new period or a move played, not a second gone.
    if (period <= 0 || nowMs >= previousMs || nowMs <= 0) return null
    val was = ((periodMs - previousMs).coerceAtLeast(0) / 1000).toInt()
    val elapsed = ((periodMs - nowMs).coerceAtLeast(0) / 1000).toInt()
    if (elapsed == was || elapsed <= 0 || elapsed >= period) return null
    val left = period - elapsed
    return when {
        left <= 9 -> ByoyomiCall.Count(elapsed - (period - 10).coerceAtLeast(0))
        elapsed % 10 == 0 && left <= 30 -> ByoyomiCall.Seconds(elapsed)
        else -> null
    }
}

/**
 * What the background notification shows: whose turn it is, and the time until their flag.
 * [playerIndex] is null for a clock that is the table's. [countdownMs] is null where nothing counts
 * down to a flag -- a stopwatch, a move count, an overrun -- or where the time is not to be shown, in
 * Hidden, and the notification then says only that the clock runs. It is the time as it stood when
 * read: the notification counts it down on its own; see [NotifiedCountdown] for when it is read again.
 *
 * [soundsInMs] is the time until the clock next has something to sound, which is the same end unless
 * the time is withheld: Hidden shows nothing and flags all the same. It is what the phone is kept
 * awake for; see [wakeForMs].
 */
data class BackgroundClock(val playerIndex: Int?, val countdownMs: Long?, val soundsInMs: Long? = countdownMs)

/** Past the end it waits for: the tick that finds the flag, and the sound it then plays. */
const val WAKE_MARGIN_MS = 10_000L

/** A game forgotten with hours on its clock does not hold the processor all night. */
const val MAX_WAKE_MS = 4 * 3_600_000L

/**
 * How soon after a board's move a second one starting from where it ended is the same piece still
 * moving; see [BoardDiffer.slideOf]. A slide is a fraction of a second. Past this it is somebody
 * putting a piece right, or taking a move back and playing another, and that is a move of its own:
 * joined to the one before, the clock stayed with a player who had moved.
 */
const val SLIDE_WINDOW_MS = 1_000L

/**
 * How long the processor is kept awake for [clock] while its screen is off, or null for no need.
 *
 * The time was always right -- it is read from a clock a sleeping phone still counts -- but the tick
 * that finds a flag fallen is the app's own, and a phone asleep does not run it: the flag sounded
 * when something else next woke the phone, seconds or minutes late. Kept awake to the end the clock
 * counts to and a moment more, and no longer: a clock with no such end -- a stopwatch, a move count,
 * an overrun -- has nothing to be late for, and the lock lapses by itself if the game is abandoned.
 */
fun wakeForMs(clock: BackgroundClock?): Long? =
    clock?.soundsInMs?.takeIf { it > 0 }?.let { (it + WAKE_MARGIN_MS).coerceAtMost(MAX_WAKE_MS) }

/**
 * A countdown as a notification shows it: an end, on the elapsed-real-time clock, that it counts to
 * by itself. [endsAtMs] is null for no countdown.
 */
data class NotifiedCountdown(val playerIndex: Int?, val endsAtMs: Long?) {
    /**
     * Whether a notification showing this has to be redrawn for [now]. Keyed on whose turn it was, it
     * never was in the modes whose clock is the table's: Shared (Auto) handed the turn on every thirty
     * seconds and the notification went on into minus figures. Nor within a turn: byoyomi starting, a
     * period used, Overtime's reserve taking over. An end that moved by more than a moment, whatever
     * moved it, is what says the shown countdown is wrong.
     */
    fun outOfStepWith(now: NotifiedCountdown): Boolean {
        if (playerIndex != now.playerIndex || (endsAtMs == null) != (now.endsAtMs == null)) return true
        val then = endsAtMs ?: return false
        return kotlin.math.abs(then - now.endsAtMs!!) > NOTIFIED_DRIFT_MS
    }

    companion object {
        /** More than a tick's worth, so that the clock running does not redraw it, and less than anyone would notice. */
        const val NOTIFIED_DRIFT_MS = 1_500L

        fun of(clock: BackgroundClock, nowElapsedMs: Long) = NotifiedCountdown(clock.playerIndex, clock.countdownMs?.let { nowElapsedMs + it })
    }
}

/** The game [backgroundClockOf] keeps alive, or null when nothing is running and the service can stop. */
fun backgroundClockOf(state: ChessClockState, settings: ChessClockSettings): BackgroundClock? {
    val active = state.activePlayer ?: return null
    if (state.isPaused || isGameOver(state, settings.flagBehavior, settings.numberOfPlayers)) return null
    val player = state.players.getOrNull(active - 1) ?: return null
    val mode = settings.playerSettings(active).mode
    // Hidden withholds the time, as its beeps and its flash do: on the lock screen to the second, the
    // notification would say it outright.
    val runsOut = mode !in setOf(TimerMode.CHRONO_COUNTUP, TimerMode.MOVE_COUNTS_UP, TimerMode.MOVE_COUNTS_DOWN) &&
        !player.isOverrun(settings.flagBehavior)
    val counts = runsOut && mode != TimerMode.HIDDEN
    // A delay runs before the clock does, so the flag is that much further off. Counted down without it,
    // the notification ran a whole delay ahead on every move.
    val shown = countdownTimeMs(state, player, mode) + player.delayRemainingMs.coerceAtLeast(0)
    return BackgroundClock(
        playerIndex = active.takeUnless { mode.isWholeTable },
        countdownMs = shown.takeIf { counts && it > 0 },
        soundsInMs = shown.takeIf { runsOut && it > 0 },
    )
}

/**
 * The time a MOVE event records: the clock that was running out, as the warnings take it. It read
 * the player's own field, which in a table's Chrono never moves, in Global is the move clock with
 * the total left out, and in Overtime reads 0:00 with a reserve still to play. A move count has no
 * clock, and logged 0:00 as if a player had none left. An overrun is no time left.
 */
internal fun loggedMoveTimeMs(state: ChessClockState, player: PlayerState, mode: TimerMode, flagBehavior: FlagBehavior): Long? = when {
    mode == TimerMode.MOVE_COUNTS_UP || mode == TimerMode.MOVE_COUNTS_DOWN -> null
    player.isOverrun(flagBehavior) -> 0L
    else -> countdownTimeMs(state, player, mode).coerceAtLeast(0)
}

/** The clocks Berserk has a meaning on: each player's own, and a start time to give half of. */
private val BERSERK_MODES = setOf(TimerMode.SUDDEN_DEATH, TimerMode.FISCHER)

/** Moves a Berserk player must have played for a win to bring the extra point. */
const val BERSERK_POINT_MOVES = 7

/**
 * What going Berserk costs a player: half their time, which 1+2 is exempt from, as on Lichess. It
 * gives up its increment and nothing else.
 */
private fun berserkPenaltyMs(s: PlayerSettings): Long =
    if (s.mode == TimerMode.FISCHER && s.initialTimeMs == 60_000L && s.incrementMs == 2_000L) 0L else s.initialTimeMs / 2

/** Whether going Berserk takes half the time here, as it does but at 1+2, where only the increment goes. */
fun berserkHalvesTheTime(settings: ChessClockSettings, playerIndex: Int): Boolean = berserkPenaltyMs(settings.playerSettings(playerIndex)) > 0

/**
 * Whether everything on the clock but its faces is held shut: Presets, Reset, Pause, the arbiter's
 * panel, Settings and Back. In blitz the bar sits where a hand lands on its way to a press, and
 * one slip there stopped the game, or left it running behind a settings page.
 *
 * Only while a clock runs. Pause held for [LOCK_HOLD_MS] is the way out, so a paused game is open
 * again, as is one not yet started or already ended by a flag -- there is no game left to protect,
 * and Reset is what the players want next. The arbiter's panel open is the arbiter at work.
 * Berserk is not in it: it is a move of the game, offered before the first one only.
 */
fun controlsLocked(state: ChessClockState, settings: ChessClockSettings): Boolean {
    // Switched on from the Behaviour tab, which only Complete and Standard have; see [canBerserk].
    if (!settings.lockDuringGame || !FlavorConfig.hasFullSettingsTabs()) return false
    if (state.isPaused || state.isArbitreMode || state.phasesFinished) return false
    return !flagsEndGame(state.players, settings.flagBehavior, settings.numberOfPlayers.coerceAtLeast(1))
}

/** How long Pause is held to stop a locked game: longer than any hand rests on the bar by accident. */
const val LOCK_HOLD_MS = 3_000L

/** Whether [playerIndex] can still go Berserk: before their first move, and never at 0+1 or 0+2. */
fun canBerserk(state: ChessClockState, playerIndex: Int, settings: ChessClockSettings): Boolean {
    // Allowed from the Behaviour tab, which only Complete and Standard have. Elsewhere a stored true
    // could only have come from outside, and would show a button nothing on that build turns off.
    if (!settings.allowBerserk || !FlavorConfig.hasFullSettingsTabs()) return false
    val s = settings.playerSettings(playerIndex)
    val p = state.players.getOrNull(playerIndex - 1) ?: return false
    if (s.mode !in BERSERK_MODES || s.initialTimeMs <= 0) return false
    if (p.hasBerserked || p.moveCount > 0 || p.isOutOfTime) return false
    // The whole cost, the first move's bonus with the half: with only the half asked for, a player
    // whose clock had run down to just over it paid what was left and kept a millisecond, short of
    // the price by up to the bonus.
    return !isGameOver(state, settings.flagBehavior, settings.numberOfPlayers) &&
        p.timeRemainingMs > berserkPenaltyMs(s) + berserkBonusMs(s, settings)
}

/**
 * The clocks a game's log records as its start. Before the first move, the ones on the clock with any
 * Berserk taken back ([beforeBerserk]). Once the game is under way, the time control's
 * ([timeControlStart]): a log opens mid-game for a saved clock whose own log was trimmed or could
 * not be read, or after Clear history during a paused game, and it took the interruption's clocks for
 * the start -- with a Berserk's half added back
 * onto clocks that had long since paid it.
 */
internal fun gameStartPlayers(current: ChessClockState, settings: ChessClockSettings, timeControlStart: () -> ChessClockState): List<PlayerState> =
    if (current.activePlayer != null) timeControlStart().players
    else current.players.mapIndexed { i, p -> p.beforeBerserk(settings.playerSettings(i + 1), settings) }

/** This player as they stood before going Berserk; see [goBerserk]. */
internal fun PlayerState.beforeBerserk(s: PlayerSettings, settings: ChessClockSettings): PlayerState =
    if (!hasBerserked) this
    else copy(timeRemainingMs = timeRemainingMs + berserkPenaltyMs(s) + berserkBonusMs(s, settings), hasBerserked = false)

private fun berserkBonusMs(s: PlayerSettings, settings: ChessClockSettings): Long =
    if (s.mode == TimerMode.FISCHER && settings.fischerFideFirstMove) s.incrementMs else 0L

/**
 * [playerIndex] goes Berserk. The first move's bonus goes with the increment it is an advance on.
 * Taken off what is on the clock, not set: on their own turn it has been running.
 */
internal fun goBerserk(state: ChessClockState, playerIndex: Int, settings: ChessClockSettings): ChessClockState {
    if (!canBerserk(state, playerIndex, settings)) return state
    val s = settings.playerSettings(playerIndex)
    val firstMoveBonus = berserkBonusMs(s, settings)
    return state.copy(players = state.players.mapIndexed { i, p ->
        if (i + 1 != playerIndex) p
        else p.copy(timeRemainingMs = p.timeRemainingMs - berserkPenaltyMs(s) - firstMoveBonus, hasBerserked = true)
    })
}

/** All an Overtime player has left: what remains of the move, and the reserve behind it. */
internal fun PlayerState.overtimeTimeLeftMs(): Long = timeRemainingMs.coerceAtLeast(0) + secondaryTimeMs

/** An Overtime player with the reserve in place of a spent move clock; see [alertTimeMs]. */
internal fun PlayerState.withOvertimeClock(): PlayerState =
    if (!isOutOfTime && timeRemainingMs <= 0) copy(timeRemainingMs = secondaryTimeMs) else this

/**
 * Whether a press changed the game between [before] and [after], and not merely the time, which the
 * press settles on its way: the turn, a pause, a move counted, a phase.
 */
internal fun pressTook(before: ChessClockState, after: ChessClockState): Boolean =
    before.activePlayer != after.activePlayer || before.isPaused != after.isPaused || before.phasesFinished != after.phasesFinished ||
        before.players.size != after.players.size ||
        before.players.indices.any { i ->
            val a = before.players[i]; val b = after.players[i]
            a.moveCount != b.moveCount || a.currentPhaseIndex != b.currentPhaseIndex || a.isInInterPhasePause != b.isInInterPhasePause ||
                a.isPhaseAwaitingTap != b.isPhaseAwaitingTap || a.isOutOfTime != b.isOutOfTime
        }

/** Whether [clockAnnouncement] is urgent enough to interrupt whatever the reader is saying. */
fun isUrgentAnnouncement(state: ChessClockState, flagBehavior: FlagBehavior = FlagBehavior.FREEZE): Boolean =
    clockAnnouncement(state, flagBehavior) is ClockAnnouncement.OutOfTime

/**
 * The settings after Reset settings. The notebook is not a setting, and neither are the history
 * limits, whatever they are stored with: back at 100, the next game finished deleted every game past
 * the hundredth, for good, from a question that spoke only of settings.
 */
internal fun settingsAfterReset(current: ChessClockSettings) = ChessClockSettings(
    notebookNotes = current.notebookNotes,
    logHistoryLimit = current.logHistoryLimit,
    logDurationLimit = current.logDurationLimit,
)

/**
 * Whether going from [old] to [new] replaces the game on the clock. Public so that a screen can ask
 * first: one brush of a mode card or one digit ended a paused game and its autosave, with no way
 * back, as a preset's tile did until it asked.
 */
fun settingsEndTheGame(old: ChessClockSettings, new: ChessClockSettings): Boolean =
    old.main.asPlayed() != new.main.asPlayed() ||
        old.p1Custom.asPlayed() != new.p1Custom.asPlayed() ||
        old.p2Custom.asPlayed() != new.p2Custom.asPlayed() ||
        // p3Custom/p4Custom were missing here: changing only P4's settings (4-player,
        // differentSettingsPerPlayer) silently failed to refresh the clock until some other
        // tracked field also changed.
        old.p3Custom.asPlayed() != new.p3Custom.asPlayed() ||
        old.p4Custom.asPlayed() != new.p4Custom.asPlayed() ||
        old.numberOfPlayers != new.numberOfPlayers ||
        old.differentSettingsPerPlayer != new.differentSettingsPerPlayer ||
        old.gameType != new.gameType ||
        // What a clock at zero does is the game's rule, and a player out of time is stored as that
        // rule has them: changed in play, an overrun begun under Freeze counted up with no minus
        // sign, took no increment, and grew when the arbiter gave time back. A new rule is a new
        // game, asked for like any other; the options are looked at before one starts.
        old.flagBehavior != new.flagBehavior ||
        // It changes the clock a game starts from -- the first-move bonus -- and a fresh clock
        // kept showing 3:02 for a 3+2 after it was turned off.
        // Each of these two applies to one mode, and starts a new game only when it is that
        // mode's: switched during a Fischer game the move counter ended it, and its autosave.
        (old.fischerFideFirstMove != new.fischerFideFirstMove && new.usesMode(TimerMode.FISCHER)) ||
        // It decides how a FIDE period ends; switched mid-game it changed the rule on the spot.
        (old.forcedMoveCounter != new.forcedMoveCounter && new.usesMode(TimerMode.FIDE_PERIODS))

/**
 * A player's settings as the clock plays them: without what a phase is called. A name is read off
 * the settings as it is shown and spoken, and counts nothing. Compared with it, correcting a
 * spelling during a game was a change of time control: it asked to end the game, and ended it.
 */
private fun PlayerSettings.asPlayed(): PlayerSettings =
    if (phases.all { it.name.isEmpty() }) this else copy(phases = phases.map { it.copy(name = "") })

/**
 * What a move reported by a linked board should do to the clock.
 *
 * The board supplies notation and the clock supplies timing, and the two do not necessarily arrive
 * together: with [ChessClockSettings.autoSwitchOnBoardMove] off, the player still presses the clock
 * themselves, some moments after lifting the piece. Whichever arrives second completes the pair, so
 * a notation that cannot be used immediately is held rather than dropped -- otherwise every MOVE
 * event records `null` and an exported PGN is a column of "???".
 */
sealed interface BoardMoveOutcome {
    /**
     * Press the clock now, stamping the MOVE event with [notation].
     *
     * [playerIndex] is carried rather than looked up again by the caller: it is only ever produced
     * when a player is on move, so holding it here is what makes that guarantee readable instead of
     * something the caller has to assert.
     */
    data class SwitchNow(val notation: String, val playerIndex: Int) : BoardMoveOutcome

    /** Keep [notation] until the player presses the clock, and stamp that MOVE with it. */
    data class HoldForNextPress(val notation: String, val playerIndex: Int) : BoardMoveOutcome

    /** A clock that takes no presses: the move is noted and nothing more. */
    data class NoteOnly(val notation: String, val playerIndex: Int) : BoardMoveOutcome

    /** No clock is running, so there is no move to attach this to. Record it and move on. */
    data class NoGameRunning(val notation: String) : BoardMoveOutcome
}

fun boardMoveOutcome(
    notation: String,
    activePlayer: Int?,
    isPaused: Boolean,
    autoSwitchOnBoardMove: Boolean,
    takesPresses: Boolean = true,
): BoardMoveOutcome = when {
    activePlayer == null -> BoardMoveOutcome.NoGameRunning(notation)
    !takesPresses -> BoardMoveOutcome.NoteOnly(notation, activePlayer)
    // A paused clock must not be resumed by the board: pausing is deliberate, and a piece knocked
    // over while the players are away would otherwise restart the game behind their backs.
    autoSwitchOnBoardMove && !isPaused -> BoardMoveOutcome.SwitchNow(notation, activePlayer)
    else -> BoardMoveOutcome.HoldForNextPress(notation, activePlayer)
}

/**
 * Whether a press on this clock passes a turn. In Gong, Shared (Auto), a Chrono for the table and
 * PHASES it does not, and a move on a board lost its notation there, or in PHASES counted as a tap:
 * a piece put down ended a pause or skipped a phase.
 */
internal fun ChessClockSettings.takesMovePresses(playerIndex: Int): Boolean {
    val mode = playerSettings(playerIndex).mode
    return mode != TimerMode.GONG && mode != TimerMode.MOVE_TIMER_SHARED && mode != TimerMode.PHASES &&
        !(mode.name.startsWith("CHRONO") && isOneForAll)
}

/**
 * These events with the last one noted [from] -- a move, or a board's move held for a press -- noted
 * [to] instead. A castle reported rook first reaches the log as the rook's move; see
 * [BoardDiffer.completesCastle].
 */
internal fun List<GameEvent>.withLastNotationRenamed(from: String, to: String): List<GameEvent> {
    val i = indexOfLast { it.moveNotation == from }
    if (i < 0) return this
    val e = this[i]
    return toMutableList().apply {
        this[i] = e.copy(moveNotation = to, detail = e.detail?.replace(from, to))
    }
}

/**
 * Whether something happened in a game, so that it belongs in the history: a move, a flag, a phase
 * change -- PHASES has no moves -- or, for a CHRONO that runs for everyone and takes no taps, its
 * clock having been started.
 */
internal fun GameLog.isWorthKeeping(): Boolean {
    val s1 = if (settings.differentSettingsPerPlayer) settings.p1Custom else settings.main
    // PHASES too: a single long phase reset before it ended logged no PHASE, and was dropped.
    val tableClock = s1.mode == TimerMode.CHRONO_COUNTDOWN || s1.mode == TimerMode.CHRONO_COUNTUP || s1.mode == TimerMode.PHASES
    return events.any { it.eventType == "MOVE" || it.eventType == "FLAG" || it.eventType == "PHASE" || (tableClock && it.eventType == "RESUME") }
}

/**
 * Shared countdown + flag logic used both by [tickPlayer]'s default branch and by every mode that
 * has its own early-return in [ChessTimerViewModel.tick] (PHASES, MOVE_TIMER_SHARED,
 * MOVE_TIMER_GLOBAL_SHARED, HOURGLASS, CHRONO_COUNTDOWN, CHRONO_COUNTUP). These modes used to
 * bypass FlagBehavior/audio/voice entirely by never calling tickPlayer at all.
 */
internal fun applyFlagBehaviorDelta(currentTime: Long, isOut: Boolean, isNegative: Boolean, delta: Long, flagBehavior: FlagBehavior): Triple<Long, Boolean, Boolean> {
    var newTime = currentTime
    var out = isOut
    var neg = isNegative
    if (out) {
        if (flagBehavior == FlagBehavior.NEGATIVE || flagBehavior == FlagBehavior.REVERSE) {
            newTime += delta
        }
    } else {
        newTime -= delta
        if (newTime <= 0) {
            out = true
            when (flagBehavior) {
                FlagBehavior.NEGATIVE -> { neg = true; newTime = -newTime }
                FlagBehavior.REVERSE -> { neg = false; newTime = -newTime }
                else -> { newTime = 0 }
            }
        }
    }
    return Triple(newTime, out, neg)
}

/**
 * One tick of the move clock of MOVE_TIMER_GLOBAL and MOVE_TIMER_GLOBAL_SHARED.
 *
 * These were the only clocks that never went through [applyFlagBehaviorDelta]: the move clock just
 * kept falling below zero, with isNegative never set, and the display -- which draws the absolute
 * value and relies on isNegative for the sign -- showed an overrun as 0:01, 0:02, 0:03 counting up
 * under the FLAGGED label, like time being gained.
 *
 * Their isOutOfTime also covers the total clock running out, so whether the move clock itself is
 * already past zero has to be read off the move clock: under NEGATIVE that is isNegative, and
 * under FREEZE and FLAG a move clock that has run out sits at zero.
 *
 * REVERSE marks an overrun with nothing but the flag, and this read it as time left: a move clock
 * counting its overrun up was counted down again, flagged at zero, came back up a tick and went
 * down again, and sat at 0:00 for the rest of the move. Under REVERSE a player who is out is
 * counting an overrun -- of the move clock, or of the total, which [totalGoneIntoOverrun] starts from
 * zero for the same reason.
 */
private fun globalMoveClockTick(p: PlayerState, delta: Long, flagBehavior: FlagBehavior): Triple<Long, Boolean, Boolean> {
    val moveOverrun = p.isNegative || (p.isOutOfTime && (p.timeRemainingMs <= 0 || flagBehavior == FlagBehavior.REVERSE))
    return applyFlagBehaviorDelta(p.timeRemainingMs, moveOverrun, p.isNegative, delta, flagBehavior)
}

/**
 * A Global or Global Shared player as the countdown cues should see them: with the clock that will
 * run out first, the move clock or the total (the shared reserve). The cues read the move clock
 * alone, so a reserve running down below the move time reached zero -- and flagged the player, or
 * everyone at once in Global Shared -- with no beep and no voice line on the way.
 */
internal fun PlayerState.withBindingClock(): PlayerState =
    if (isOutOfTime || isNegative) this else copy(timeRemainingMs = minOf(timeRemainingMs, secondaryTimeMs))

/**
 * Whether this tick is the one that empties the total (or the shared reserve) under NEGATIVE or
 * REVERSE, so the move clock is to start counting the overrun from zero: the move time still left
 * on it is not time the player has. Under NEGATIVE it went on counting down as if it were, and once
 * it reached zero every later move handed out a full move time again.
 */
private fun totalGoneIntoOverrun(before: Long, after: Long, flagBehavior: FlagBehavior): Boolean =
    (flagBehavior == FlagBehavior.REVERSE || flagBehavior == FlagBehavior.NEGATIVE) && before > 0 && after <= 0

/**
 * The modes whose clocks run in stages of their own -- byoyomi periods, FIDE periods, Hidden's
 * draw -- and so never reached [applyFlagBehaviorDelta]. Under NEGATIVE they ignored it: Canadian
 * and Progressive byoyomi let the clock fall below zero with no sign, so an overrun read 0:01,
 * 0:02 counting up; Japanese byoyomi, FIDE and Hidden froze at 0:00 and never counted it at all.
 */
private val STAGED_MODES = setOf(TimerMode.BYOYOMI_JAPANESE, TimerMode.BYOYOMI_CANADIAN, TimerMode.BYOYOMI_PROGRESSIVE, TimerMode.FIDE_PERIODS, TimerMode.HIDDEN)

/**
 * The last stage running out: an overrun to count under NEGATIVE and REVERSE, a clock held at zero
 * otherwise. REVERSE held it at zero too, and the next tick, finding the clock at 0:00 and nothing
 * marking an overrun, ran the stage out again: the clock sat at 0:00 for the rest of the game.
 */
private fun PlayerState.finalFlag(overrunMs: Long, flagBehavior: FlagBehavior): PlayerState = when (flagBehavior) {
    FlagBehavior.NEGATIVE -> copy(timeRemainingMs = overrunMs.coerceAtLeast(0), isOutOfTime = true, isNegative = true)
    FlagBehavior.REVERSE -> copy(timeRemainingMs = overrunMs.coerceAtLeast(0), isOutOfTime = true, isNegative = false)
    else -> copy(timeRemainingMs = 0, isOutOfTime = true)
}

/**
 * Pure per-player time-transition function: given the current [PlayerState] and how much time
 * elapsed, returns the next [PlayerState] for every timer mode except the multi-player-coupled ones
 * (PHASES/GONG/HOURGLASS/CHRONO_COUNTDOWN/CHRONO_COUNTUP/MOVE_TIMER_SHARED/MOVE_TIMER_GLOBAL_SHARED, handled inline in
 * [ChessTimerViewModel.tick]). Has no dependency on Android or ViewModel state, so it's called
 * directly from both [ChessTimerViewModel.tick] and [ChessTimerLogicTest]: the previous test file
 * duplicated this logic instead of exercising it, so a real bug here could drift undetected.
 *
 * The part of a tick left over when one countdown runs out goes on to the next one, rather than
 * being thrown away. A tick that finished the US delay with 20ms of it left, or emptied the main
 * clock into byoyomi, or ran a Japanese period out, used to drop the rest of its time: up to a
 * tick's worth (100ms) per move, never charged to anyone.
 *
 * Each step that carries a remainder over strictly reduces what is left to run -- the delay is
 * gone, main time is gone, a period is consumed -- so the recursion ends, even with a byoyomi
 * period of zero length.
 */
internal fun tickPlayer(p: PlayerState, delta: Long, s: PlayerSettings, settings: ChessClockSettings): PlayerState {
    if (p.delayRemainingMs > 0) {
        // A delay ending on a clock with nothing behind it is the flag, not a tick more at 0:00.
        if (delta < p.delayRemainingMs || (delta == p.delayRemainingMs && p.timeRemainingMs > 0)) return p.copy(delayRemainingMs = p.delayRemainingMs - delta)
        return tickPlayer(p.copy(delayRemainingMs = 0), delta - p.delayRemainingMs, s, settings)
    }
    // An overrun past the last stage goes on growing; see finalFlag.
    if (p.isOverrun(settings.flagBehavior) && s.mode in STAGED_MODES) return p.copy(timeRemainingMs = p.timeRemainingMs + delta)
    return when (s.mode) {
        TimerMode.MOVE_TIMER_OVERTIME -> {
            // The reserve running out was always the end, whatever FlagBehavior said: the clock
            // froze at 0:00 under NEGATIVE and REVERSE too. Past the reserve the overrun now goes on
            // the move clock and follows FlagBehavior like every other clock -- negative and growing
            // under NEGATIVE, counting up under REVERSE, held at zero under FREEZE and FLAG.
            if (p.isOutOfTime) {
                val (t, out, neg) = applyFlagBehaviorDelta(p.timeRemainingMs, true, p.isNegative, delta, settings.flagBehavior)
                return p.copy(timeRemainingMs = t, isOutOfTime = out, isNegative = neg)
            }
            val newTime = p.timeRemainingMs - delta
            // Exactly zero with no reserve behind it is the end, not a tick more on the clock.
            if (newTime > 0 || (newTime == 0L && p.secondaryTimeMs > 0)) return p.copy(timeRemainingMs = newTime)
            val newSec = p.secondaryTimeMs + newTime
            if (newSec > 0) return p.copy(timeRemainingMs = 0, secondaryTimeMs = newSec)
            val overrun = -newSec
            when (settings.flagBehavior) {
                FlagBehavior.NEGATIVE -> p.copy(timeRemainingMs = overrun, secondaryTimeMs = 0, isOutOfTime = true, isNegative = true)
                FlagBehavior.REVERSE -> p.copy(timeRemainingMs = overrun, secondaryTimeMs = 0, isOutOfTime = true, isNegative = false)
                else -> p.copy(timeRemainingMs = 0, secondaryTimeMs = 0, isOutOfTime = true)
            }
        }
        TimerMode.MOVE_TIMER_GLOBAL -> {
            // The move clock honours FlagBehavior like every other clock; see globalMoveClockTick.
            val (moveTime, moveOut, moveNeg) = globalMoveClockTick(p, delta, settings.flagBehavior)
            val newSec = (p.secondaryTimeMs - delta).coerceAtLeast(0)
            val fromZero = !moveOut && totalGoneIntoOverrun(p.secondaryTimeMs, newSec, settings.flagBehavior)
            val overrunSign = settings.flagBehavior == FlagBehavior.NEGATIVE
            // Under FLAG a clock that is out stays at 0:00. The total gone with move time in hand
            // flagged the player and left that move time on the face, counting down under FLAGGED on
            // this turn and on later ones.
            val heldAtZero = settings.flagBehavior == FlagBehavior.FLAG && newSec <= 0
            p.copy(timeRemainingMs = if (fromZero || heldAtZero) 0 else moveTime, isNegative = if (fromZero) overrunSign else moveNeg, secondaryTimeMs = newSec, isOutOfTime = moveOut || newSec <= 0)
        }
        TimerMode.BYOYOMI_JAPANESE -> {
            val newTime = p.timeRemainingMs - delta
            if (newTime > 0) return p.copy(timeRemainingMs = newTime)
            // Worked out at once rather than a period at a time. The recursion that did it went one
            // call deeper per period the tick ran through, and a period of 0s runs through all of
            // them in a single tick: a million periods of nothing overflowed the stack the moment
            // main time ran out, and closed the app.
            val overrun = -newTime
            val period = s.byoyomiTimeMs
            // byoyomiPeriodsRemaining counts the period being played; once it has run out, those
            // left are the ones not yet begun. Main time running out begins the first of them --
            // and with no periods at all that is the end. It used to hand out a full period anyway,
            // so 0 periods played as 1.
            val notBegun = if (p.isInByoyomi) p.byoyomiPeriodsRemaining - 1 else p.byoyomiPeriodsRemaining
            val usedUp = if (period > 0) overrun / period else Long.MAX_VALUE
            if (notBegun <= 0 || usedUp >= notBegun) {
                val past = if (period > 0) overrun - notBegun.coerceAtLeast(0) * period else overrun
                return p.copy(isInByoyomi = true, byoyomiPeriodsRemaining = 0).finalFlag(past, settings.flagBehavior)
            }
            p.copy(isInByoyomi = true, byoyomiPeriodsRemaining = (notBegun - usedUp).toInt(), timeRemainingMs = period - (overrun - usedUp * period))
        }
        TimerMode.BYOYOMI_CANADIAN, TimerMode.BYOYOMI_PROGRESSIVE -> {
            val newTime = p.timeRemainingMs - delta
            when {
                p.isInByoyomi -> if (newTime > 0) p.copy(timeRemainingMs = newTime) else p.finalFlag(-newTime, settings.flagBehavior)
                newTime > 0 -> p.copy(timeRemainingMs = newTime)
                else -> tickPlayer(p.copy(timeRemainingMs = s.byoyomiTimeMs, isInByoyomi = true), -newTime, s, settings)
            }
        }
        TimerMode.FIDE_PERIODS -> {
            val newTime = p.timeRemainingMs - delta
            if (newTime > 0) return p.copy(timeRemainingMs = newTime)
            val periodIdx = p.currentPeriodIndex
            // A period ends on its time when no move count ends it: always without the move
            // counter, and with it for a period that has no count. Such a middle period -- one
            // left at 0 in the editor, or the old last one when a period is added after it -- used
            // to flag the player instead, and the periods after it were never reached.
            val endsOnTime = !settings.forcedMoveCounter || (s.fidePeriods.getOrNull(periodIdx)?.movesToNext ?: 0) <= 0
            if (endsOnTime && periodIdx < s.fidePeriods.size - 1) {
                // What the tick ran past the end comes off the next period, which it used to start
                // in full; a long tick runs on through it into the one after, as byoyomi does.
                val next = p.copy(timeRemainingMs = s.fidePeriods[periodIdx + 1].timeMs, currentPeriodIndex = periodIdx + 1, hasFlagged = true)
                tickPlayer(next, -newTime, s, settings)
            } else {
                // Not marked hasFlagged: that is for a period the player went on from. Set here too,
                // nothing could tell it from a flag in an earlier period, and clearing this one when
                // the player came back cleared that as well, a record an arbiter may need.
                p.finalFlag(-newTime, settings.flagBehavior)
            }
        }
        TimerMode.HIDDEN -> {
            val newTime = p.timeRemainingMs - delta
            var revealUntil = (p.revealTimeUntilMs - delta).coerceAtLeast(0)
            var lastPerc = p.lastRevealPercentage
            if (newTime <= 0) {
                p.copy(revealTimeUntilMs = 0).finalFlag(-newTime, settings.flagBehavior)
            } else {
                val initial = p.initialTotalTimeMs
                if (initial > 0 && s.showHiddenPercentages) {
                    val currentPerc = ((newTime * 100) / initial).toInt()
                    val thresholds = listOf(50, 25, 10, 5, 2, 1)
                    // Below the last one shown, not at it: with lastPerc included, 50 matched every
                    // later tick once it had been shown, so the face read "50%" until the flag and
                    // 25, 10, 5, 2 and 1 never came. Several crossed at once show the lowest.
                    val trigger = thresholds.lastOrNull { it in (currentPerc + 1) until lastPerc }
                    if (trigger != null) {
                        revealUntil = 5000L
                        lastPerc = trigger
                    }
                }
                p.copy(timeRemainingMs = newTime, revealTimeUntilMs = revealUntil, lastRevealPercentage = lastPerc)
            }
        }
        TimerMode.MOVE_COUNTS_UP, TimerMode.MOVE_COUNTS_DOWN -> p
        TimerMode.FAST_MOVE -> {
            var carry = p.accelCarryMs
            val effectiveDelta = if (s.fastMoveMode == FastMoveType.ACCELERATE && !p.isOutOfTime) {
                // The clock runs for the whole game, and initialTotalTimeMs is where it stood when
                // this move began: the acceleration starts again with every move.
                val exact = acceleratedMs(p.initialTotalTimeMs - p.timeRemainingMs, delta, p.initialTotalTimeMs, s) + carry
                val accelerated = exact.toLong()
                carry = exact - accelerated
                accelerated
            } else delta
            // Through FlagBehavior like every other clock. It was clamped at 0:00 whatever the setting:
            // under NEGATIVE and REVERSE no overrun was counted, so the move had no limit at all, and
            // the next tick, finding time "left" at zero, cleared the flag.
            val (newTime, isOut, isNeg) = applyFlagBehaviorDelta(p.timeRemainingMs, p.isOutOfTime, p.isNegative, effectiveDelta, settings.flagBehavior)
            p.copy(timeRemainingMs = newTime, isOutOfTime = isOut, isNegative = isNeg, accelCarryMs = carry)
        }
        else -> {
            val (newTime, isOut, isNeg) = applyFlagBehaviorDelta(p.timeRemainingMs, p.isOutOfTime, p.isNegative, delta, settings.flagBehavior)
            p.copy(timeRemainingMs = newTime, isOutOfTime = isOut, isNegative = isNeg)
        }
    }
}

/**
 * Whether a turn beginning under [mode] opens on a delay. US Delay's does, except for a clock that
 * FLAG holds at zero: its press only passes the turn on, it gets no increment and no move time,
 * and a delay counting down on a face that reads 0:00 was the one thing it still received.
 */
internal fun turnStartsWithDelay(mode: TimerMode, player: PlayerState, flagBehavior: FlagBehavior): Boolean =
    mode == TimerMode.US_DELAY && !(flagBehavior == FlagBehavior.FLAG && player.isOutOfTime)

/**
 * Whether flags have ended the game. FREEZE stops at the first flag; FLAG plays on until every
 * clock has run out; NEGATIVE and REVERSE never stop on a flag -- the overrun is shown and play
 * continues.
 *
 * FLAG stopped when one player was left, which with two players is the first flag: it was FREEZE
 * under another name. It marks who lost -- see [isFlagged] -- and the game goes on as it would at
 * a chess clock: turns still alternate, and only the flagged player's clock no longer runs.
 */
internal fun flagsEndGame(players: List<PlayerState>, flagBehavior: FlagBehavior, numberOfPlayers: Int): Boolean {
    val out = players.count { it.isOutOfTime }
    return when (flagBehavior) {
        FlagBehavior.FREEZE -> out > 0
        FlagBehavior.FLAG -> out >= numberOfPlayers.coerceAtLeast(1)
        FlagBehavior.NEGATIVE, FlagBehavior.REVERSE -> false
    }
}

/**
 * Whether [playerIndex] is the one shown as flagged: out of time, and under FLAG the first to be.
 *
 * Under FLAG the first clock to run out is the one that lost. The others play on, and one of them
 * reaching zero afterwards has run out of time without losing on it: it stops at 0:00, and is not
 * marked. Under every other behaviour whoever is out is flagged.
 */
fun isFlagged(state: ChessClockState, playerIndex: Int, flagBehavior: FlagBehavior): Boolean {
    if (state.players.getOrNull(playerIndex - 1)?.isOutOfTime != true) return false
    return flagBehavior != FlagBehavior.FLAG || state.firstToFlag == null || state.firstToFlag == playerIndex
}

/**
 * Whether the game on the clock is over: a PHASES game that ran through its phases, the table's
 * clock run out, or a flag that [flagsEndGame] says stops play. The player who was to move stays
 * active once it is, so TalkBack went on telling them "your turn" -- "Player 1, out of time, your turn".
 *
 * The table's clock ([tableClockRanOut]) ends the game whatever the flag behaviour, as PHASES does:
 * there is nobody else to play on and no player's overrun to count. Under NEGATIVE and REVERSE the
 * face said FINISHED while the ticker ran on, the overrun grew, Pause was offered and the game was
 * autosaved every fifteen seconds.
 */
fun isGameOver(state: ChessClockState, flagBehavior: FlagBehavior, numberOfPlayers: Int): Boolean =
    state.phasesFinished || tableClockRanOut(state) || flagsEndGame(state.players, flagBehavior, numberOfPlayers.coerceAtLeast(1))

/** At or below this charge, unplugged, a long game is warned of as it starts. */
const val LOW_BATTERY_PERCENT = 20

/** A game whose clocks start with this much time between them, an hour, is a long one. */
const val LONG_GAME_START_MS = 60 * 60_000L

/**
 * Whether a game starting with [startingClockMs] on its clocks, all players together, should warn
 * that the phone may not last it: a phone that dies in the middle of a classical game is the worst
 * case there is, and the game is saved but the table waits for a charger. Plugged in, nothing is
 * said; a charge the phone does not report (Android answers Int.MIN_VALUE) is not low.
 */
fun warnsOfLowBattery(startingClockMs: Long, batteryPercent: Int, pluggedIn: Boolean): Boolean =
    !pluggedIn && batteryPercent in 0..LOW_BATTERY_PERCENT && startingClockMs >= LONG_GAME_START_MS

/**
 * What a game starting from [state] has on its clocks, for [warnsOfLowBattery]: every player's time
 * together, or the table's where the table has one clock. That was the players' sum whatever the
 * mode, and in a table's Chrono or in Phases their own fields are not the game's time: a three-hour
 * Chrono counted as whatever those fields happened to hold. Phases are all of them end to end. A
 * Chrono counting up has no length to judge by, and is not warned of.
 */
internal fun startingClockMs(state: ChessClockState, settings: ChessClockSettings): Long = when (settings.playerSettings(1).mode) {
    TimerMode.PHASES -> settings.playerSettings(1).phases.sumOf { it.timeMs.coerceAtLeast(0) }
    TimerMode.CHRONO_COUNTDOWN -> state.globalTimeMs.coerceAtLeast(0)
    TimerMode.CHRONO_COUNTUP -> 0L
    else -> state.players.take(settings.numberOfPlayers.coerceAtLeast(1)).sumOf { it.timeRemainingMs.coerceAtLeast(0) }
}

/**
 * Who moves after [current]: the next seat round the table, whatever the flag behaviour.
 *
 * Under FLAG a player who has flagged keeps their seat, as at a chess clock: the others press to
 * them, their own clock stays at zero while they think, and their press starts the next clock. For
 * a while they were skipped, and with two players that left the one still in with a clock nothing
 * could stop -- no press of theirs passed the turn to anybody.
 */
@Suppress("UNUSED_PARAMETER")
internal fun nextPlayerInTurn(current: Int, players: List<PlayerState>, playerCount: Int, flagBehavior: FlagBehavior): Int =
    if (playerCount <= 1) 1 else (current % playerCount) + 1

/**
 * Records who flagged first, if this state is where it happened.
 *
 * Only the per-player tick path set firstToFlag, and under FLAG the loss colour depends on it: in
 * HOURGLASS, CHRONO_COUNTDOWN and the shared move timers the player who flagged got the FLAGGED
 * label and never the colour. The active player is preferred when several go out at once -- one
 * shared CHRONO clock running out puts everyone out together.
 *
 * A first flag stands only while that player is out. Brought back by the arbiter with others still
 * out, they went on being named: one of the players truly out took no blame, and the one back in
 * play kept the loss colour.
 */
internal fun ChessClockState.withFirstFlag(before: ChessClockState, active: Int): ChessClockState {
    if (firstToFlag != null && players.getOrNull(firstToFlag - 1)?.isOutOfTime == true) return this
    val out = players.indices.filter { players[it].isOutOfTime }
    val candidates = (if (firstToFlag != null) out else out.filter { before.players.getOrNull(it)?.isOutOfTime != true }).map { it + 1 }
    if (candidates.isEmpty()) return this
    return copy(firstToFlag = if (active in candidates) active else candidates.first())
}

/**
 * What each other player gains in an HOURGLASS tick, by player index: exactly what the active
 * player lost, and only that.
 *
 * The share was the tick divided between the other players with integer division, and the
 * remainder went nowhere: at four players a 100ms tick handed out 99ms, and with hundredths showing
 * (10ms ticks) 9ms of every 10 -- a tenth of all the time in the game draining away. The remainder
 * now goes a millisecond at a time to whoever holds the least, which keeps the total exact without
 * favouring a seat.
 *
 * What the active player loses is the time actually taken off a clock with time on it: nothing once
 * it is out, so a flagged player's clock -- which no longer runs -- stops feeding the others. Those
 * eliminated under FLAG take no share either; they used to go on gaining, and with two players the
 * survivor's clock climbed for ever after the game had ended.
 */
private fun hourglassGains(players: List<PlayerState>, active: Int, before: PlayerState, after: PlayerState, flagBehavior: FlagBehavior): Map<Int, Long> {
    val had = if (before.isOutOfTime) 0L else before.timeRemainingMs
    val has = if (after.isOutOfTime) 0L else after.timeRemainingMs
    val lost = (had - has).coerceAtLeast(0)
    val recipients = players.indices.filter { it != active - 1 && !(flagBehavior == FlagBehavior.FLAG && players[it].isOutOfTime) }
    if (lost == 0L || recipients.isEmpty()) return emptyMap()
    val share = lost / recipients.size
    val remainder = (lost % recipients.size).toInt()
    val leastFirst = recipients.sortedBy { players[it].signedTimeMs(flagBehavior) }
    return recipients.associateWith { idx -> share + if (leastFirst.indexOf(idx) < remainder) 1 else 0 }
}

/** A sound the clock makes on its own, as against one a press makes. */
internal enum class ClockSound { SHORT_BEEP, TRIPLE_BEEP, GONG, TICK, TOCK }

internal fun byoyomiPeriodLost(before: PlayerState, after: PlayerState): Boolean =
    after.isInByoyomi && before.isInByoyomi && after.byoyomiPeriodsRemaining < before.byoyomiPeriodsRemaining

/**
 * What one player's clock changing from [before] to [after] sounds like, for a tick or a move.
 *
 * Every sound is off until asked for. The flag's triple beep and the beeps of a FIDE or byoyomi
 * period run out sit under the time-up switch -- the single sound switch on Lite, Mini and E-Ink --
 * and the countdown under its threshold. The period beeps used to sound whatever the settings said.
 *
 * [lastBeepSecond] is the second last counted down, so that each one beeps once.
 */
internal fun cueSound(before: PlayerState, after: PlayerState, settings: ChessClockSettings, mode: TimerMode, lastBeepSecond: Long): ClockSound? {
    if (after.isOutOfTime && !before.isOutOfTime) return ClockSound.TRIPLE_BEEP.takeIf { settings.tripleBeepTimeUp }
    // Under NEGATIVE and REVERSE the clock runs on past the flag, counting the overrun, and its
    // first seconds used to beep as if they were the last ones left.
    if (after.isOutOfTime) return null
    // A plain beep, not the flag's triple one: the player plays on in the next period.
    if (after.currentPeriodIndex > before.currentPeriodIndex || byoyomiPeriodLost(before, after)) {
        return ClockSound.SHORT_BEEP.takeIf { settings.tripleBeepTimeUp }
    }
    // Hidden mode hides the clock, and a countdown beep in the last seconds says exactly what
    // the screen withholds. The flag above is shown on screen anyway, so it still sounds.
    if (mode == TimerMode.HIDDEN) return null
    val seconds = after.timeRemainingMs / 1000
    if (seconds == lastBeepSecond) return null
    val threshold = when (settings.beepThreshold) {
        BeepCountdownThreshold.OFF -> 0L
        BeepCountdownThreshold.THREE_SEC -> 3L
        BeepCountdownThreshold.TEN_SEC -> 10L
    }
    return ClockSound.SHORT_BEEP.takeIf { seconds in 1L..threshold }
}

/** The ticking stops here, so that the countdown's beeps and the voice have the last seconds to themselves. */
internal const val TICK_TOCK_STOPS_AT_SECONDS = 10L

/**
 * The time whose last seconds silence the tick-tock, or null where it has none to fall silent for.
 *
 * The time the beeps and the voice count down, [countdownTimeMs], since it is to them that those
 * seconds are left. It was the player's own field: 0:00 in Overtime for the whole of the reserve,
 * which was played in silence; a field that never moves in Phases and in a table's Chrono, which
 * ticked through their last seconds over the beeps; and the move clock in Global, with the total
 * about to run out behind it.
 *
 * Null in Hidden, where a tick-tock that stops says the ten seconds the screen withholds, as a beep
 * would; in a Chrono counting up, which has no end; and between two phases, a pause the countdown
 * does not cover either. A move count runs no clock, and stays silent as it was.
 */
internal fun tickTockClockMs(state: ChessClockState, active: PlayerState, mode: TimerMode): Long? = when {
    mode == TimerMode.MOVE_COUNTS_UP || mode == TimerMode.MOVE_COUNTS_DOWN -> 0L
    mode == TimerMode.HIDDEN || mode == TimerMode.CHRONO_COUNTUP -> null
    mode == TimerMode.PHASES && active.isInInterPhasePause -> null
    else -> countdownTimeMs(state, active, mode)
}

/**
 * What the tick-tock's preview plays, [TICK_TOCK_PREVIEW_GAP_MS] apart: one of each, in the order
 * and at the pace of a game, whose beats fall on its seconds. A tick alone would be half of the
 * sound, and both at once neither.
 */
internal val TICK_TOCK_PREVIEW = listOf(ClockSound.TICK, ClockSound.TOCK)
internal const val TICK_TOCK_PREVIEW_GAP_MS = 1_000L

/**
 * The tick-tock: a metronome that beats each whole second of the game's running time, [runningBeforeMs]
 * to [runningAfterMs] -- every second either clock has run, added up from the first press, standing
 * still in a pause -- a tick on an odd second and a tock on an even one, as a mechanical clock
 * alternates them. Silent once [active], the clock on the move, has run out or is in its last
 * [TICK_TOCK_STOPS_AT_SECONDS] seconds, by [tickTockClockMs].
 *
 * The game's time and not the clocks' own. Each clock turns its seconds at its own moment, so a
 * tick-tock that followed the clock on the move broke its rhythm at every move: the gap across a move
 * was anything from nothing to a second, a tick often landing on the switch sound. Heard on a phone,
 * and measured: every gap within one clock was a second, and every gap across a move was not.
 */
internal fun metronomeSound(
    runningBeforeMs: Long,
    runningAfterMs: Long,
    state: ChessClockState,
    active: PlayerState,
    mode: TimerMode,
    settings: ChessClockSettings,
): ClockSound? {
    if (!settings.tickTock || active.isOutOfTime) return null
    val left = tickTockClockMs(state, active, mode)
    if (left != null && left / 1000 <= TICK_TOCK_STOPS_AT_SECONDS) return null
    val second = runningAfterMs / 1000
    if (second == runningBeforeMs / 1000) return null
    return if (second % 2 == 1L) ClockSound.TICK else ClockSound.TOCK
}

/**
 * What PHASES moving from [before] to the stage [afterState] holds sounds like. Each change beeps
 * once, under the time-up switch: a phase over and waiting for its tap, the pause after it, the next
 * phase -- the one after a pause or a tap having beeped already -- and the last one's end.
 */
internal fun phaseSound(before: PlayerState, afterState: ChessClockState, settings: ChessClockSettings): ClockSound? {
    val after = afterState.players[0]
    val sound = when {
        // A phase run out that is not the last is a flag, which phaseTransitionSounds sounds as one.
        after.isOutOfTime -> if (!before.isOutOfTime && afterState.phasesFinished) ClockSound.TRIPLE_BEEP else null
        after.isPhaseAwaitingTap -> if (!before.isPhaseAwaitingTap) ClockSound.SHORT_BEEP else null
        after.isInInterPhasePause -> if (!before.isInInterPhasePause && !before.isPhaseAwaitingTap) ClockSound.SHORT_BEEP else null
        else -> if (!before.isInInterPhasePause && !before.isPhaseAwaitingTap) ClockSound.SHORT_BEEP else null
    }
    return sound?.takeIf { settings.tripleBeepTimeUp }
}

/**
 * Everything PHASES moving to another stage sounds, from a tick or a tap: [phaseSound], and a phase
 * that flags before the last, which sounds as any flag does.
 */
internal fun phaseTransitionSounds(before: PlayerState, afterState: ChessClockState, settings: ChessClockSettings): List<ClockSound> {
    val after = afterState.players[0]
    val flag = if (after.isOutOfTime && !before.isOutOfTime && !afterState.phasesFinished) {
        cueSound(before, after, settings, TimerMode.PHASES, lastBeepSecond = -1)
    } else null
    return listOfNotNull(phaseSound(before, afterState, settings), flag)
}

/**
 * Everything one tick makes heard, which the ViewModel plays as it stands: the cue's beep, a PHASES
 * stage, and the coupled modes' gong and handover.
 *
 * The gong is Gong itself, the mode's whole signal, and sounds whatever the settings say. Shared
 * (Auto)'s handover beep stands where a press would have made the switch sound, so it follows that.
 */
internal fun tickSounds(tick: ClockTick, settings: ChessClockSettings, lastBeepSecond: Long): List<ClockSound> = buildList {
    tick.cue?.let { cue -> cueSound(cue.before, cue.after, settings, settings.playerSettings(cue.playerIndex).mode, lastBeepSecond)?.let(::add) }
    tick.phaseChangedFrom?.let { addAll(phaseTransitionSounds(it, tick.state, settings)) }
    tick.coupled?.let { coupled ->
        if (coupled.playGong) add(ClockSound.GONG)
        if (coupled.handedOverBy != null && settings.playSwitchSound) add(ClockSound.SHORT_BEEP)
    }
    // The flag's own sound, under the same switch: the extra time is spent as the time was.
    if (tick.capReached && settings.tripleBeepTimeUp) add(ClockSound.TRIPLE_BEEP)
}

/**
 * A player's state before and after a tick, for the audio and voice cues to compare. [timeLeft] is
 * the time really left, before and after, where that is more than the clock counting down: what the
 * voice's "10 seconds" goes by.
 */
internal class TickCue(val before: PlayerState, val after: PlayerState, val playerIndex: Int, val timeLeft: Pair<Long, Long>? = null)

/**
 * The shortest a Gong phase runs. The editor takes 0, and a phase of nothing ended on every tick:
 * the clock flipped between reflection and move ten times a second, logging a move, striking the
 * gong and speaking at each flip.
 */
private const val MIN_GONG_PHASE_MS = 1_000L

/**
 * What [tickCoupled] decided: the next state, and the side effects the ViewModel is to carry out
 * for it -- a cue to compare for beeps and the voice, the gong, and in Shared (Auto) the player
 * whose move the clock has just ended ([handedOverBy]), for a beep and a MOVE in the log, and in
 * Gong the players whose move phase ended ([gongMoves]: player and the time the move took), for a
 * MOVE in the log -- the gong itself is the sound.
 */
internal class CoupledTick(
    val state: ChessClockState,
    val cue: TickCue? = null,
    val playGong: Boolean = false,
    val handedOverBy: Int? = null,
    val gongMoves: List<Pair<Int, Long>> = emptyList(),
)

/**
 * One tick of the modes whose players are coupled -- MOVE_TIMER_SHARED, MOVE_TIMER_GLOBAL_SHARED,
 * HOURGLASS, CHRONO_COUNTDOWN, CHRONO_COUNTUP and GONG -- or null for any other mode.
 *
 * These lived inline in [ChessTimerViewModel.tick], with their sounds played from the middle of
 * the arithmetic, so nothing could reach them from a test: the tests ran a hand-written copy of
 * them instead, which is how the hourglass losing time and the shared modes' flag handling went
 * unnoticed. The arithmetic is here now, pure, and the effects come back as data for tick() to
 * perform, as [tickClock] does for the other modes.
 */
internal fun tickCoupled(state: ChessClockState, delta: Long, settings: ChessClockSettings, s: PlayerSettings, active: Int): CoupledTick? {
    when (s.mode) {
        TimerMode.MOVE_TIMER_SHARED -> {
            // With no move time at all, every tick would end a move and the turn would spin round
            // the table ten times a second. Nothing runs instead.
            if (s.moveTimeMs <= 0) return CoupledTick(state)
            val p1 = state.players[0]
            val newTime = p1.timeRemainingMs - delta
            if (newTime > 0) {
                return CoupledTick(state.copy(players = state.players.map { it.copy(timeRemainingMs = newTime) }), TickCue(p1, p1.copy(timeRemainingMs = newTime), active))
            }
            // The move time running out is the move: nobody presses in this mode, so it is the end
            // of a turn, not a flag. It used to be handed to the cues as one -- every turn logged as
            // FLAG "Time Up", with the triple beep and "time is up" spoken, and no MOVE ever
            // recorded. What the tick ran past zero is the next player's, as it is in every other
            // mode that carries a remainder on.
            val next = (active % settings.numberOfPlayers) + 1
            val carried = (s.moveTimeMs + newTime).coerceAtLeast(0)
            val newPlayers = state.players.mapIndexed { idx, p ->
                p.copy(timeRemainingMs = carried, moveCount = if (idx == active - 1) p.moveCount + 1 else p.moveCount)
            }
            return CoupledTick(
                state.copy(players = newPlayers, activePlayer = next, cycleCount = if (next == 1) state.cycleCount + 1 else state.cycleCount),
                handedOverBy = active,
            )
        }
        TimerMode.MOVE_TIMER_GLOBAL_SHARED -> {
            val pActive = state.players[active - 1]
            val (newMoveTime, outMove, moveNeg) = globalMoveClockTick(pActive, delta, settings.flagBehavior)
            // Under FLAG a player who is out has stopped playing, and the reserve is everyone's: it
            // went on draining all the same, until it emptied and put the survivors out with it --
            // the winner of a two-player game ended it flagged too.
            val drains = !(pActive.isOutOfTime && settings.flagBehavior == FlagBehavior.FLAG)
            val newGlobalTime = if (drains) (pActive.secondaryTimeMs - delta).coerceAtLeast(0) else pActive.secondaryTimeMs
            val outGlobal = newGlobalTime <= 0
            val fromZero = totalGoneIntoOverrun(pActive.secondaryTimeMs, newGlobalTime, settings.flagBehavior)
            val overrunSign = settings.flagBehavior == FlagBehavior.NEGATIVE
            val newPlayers = state.players.mapIndexed { idx, p ->
                if (idx + 1 == active) p.copy(timeRemainingMs = if (fromZero && !outMove) 0 else newMoveTime, isNegative = if (fromZero && !outMove) overrunSign else moveNeg, secondaryTimeMs = newGlobalTime, isOutOfTime = outMove || outGlobal)
                // A player keeps the flag their own move clock earned. This used to be the pool's
                // state alone, so whoever ran out of move time was "back" as soon as someone else
                // was on the clock -- under FLAG with three or four players no elimination stuck,
                // and the game could never reach its last player.
                else p.copy(secondaryTimeMs = newGlobalTime, isOutOfTime = p.isOutOfTime || outGlobal, timeRemainingMs = if (fromZero) 0 else p.timeRemainingMs, isNegative = if (fromZero) overrunSign else p.isNegative)
            }
            return CoupledTick(
                state.copy(players = newPlayers, isPaused = settings.flagBehavior == FlagBehavior.FREEZE && (outMove || outGlobal)),
                TickCue(pActive.withBindingClock(), newPlayers[active - 1].withBindingClock(), active),
            )
        }
        TimerMode.HOURGLASS -> {
            val activeP = state.players[active - 1]
            val (newTime, isOut, isNeg) = applyFlagBehaviorDelta(activeP.timeRemainingMs, activeP.isOutOfTime, activeP.isNegative, delta, settings.flagBehavior)
            val newActiveP = activeP.copy(timeRemainingMs = newTime, isOutOfTime = isOut, isNegative = isNeg)
            val gains = hourglassGains(state.players, active, activeP, newActiveP, settings.flagBehavior)
            val newPlayers = state.players.mapIndexed { idx, p ->
                if (idx + 1 == active) newActiveP else gains[idx]?.let { p.credited(it, settings.flagBehavior) } ?: p
            }
            return CoupledTick(
                state.copy(players = newPlayers, isPaused = settings.flagBehavior == FlagBehavior.FREEZE && isOut),
                TickCue(activeP, newActiveP, active),
            )
        }
        TimerMode.CHRONO_COUNTDOWN -> {
            val p1 = state.players[0]
            val (newGlobal, isOut, isNeg) = applyFlagBehaviorDelta(state.globalTimeMs, p1.isOutOfTime, p1.isNegative, delta, settings.flagBehavior)
            val oldForAudio = p1.copy(timeRemainingMs = state.globalTimeMs)
            val newForAudio = p1.copy(timeRemainingMs = newGlobal, isOutOfTime = isOut, isNegative = isNeg)
            return CoupledTick(
                state.copy(globalTimeMs = newGlobal, players = state.players.map { it.copy(isOutOfTime = isOut, isNegative = isNeg) }, isPaused = settings.flagBehavior == FlagBehavior.FREEZE && isOut),
                TickCue(oldForAudio, newForAudio, 1),
            )
        }
        TimerMode.CHRONO_COUNTUP -> return CoupledTick(state.copy(globalTimeMs = state.globalTimeMs + delta))
        TimerMode.GONG -> {
            // Whether the table plays at once is one choice for the game, player 1's; each player's
            // own times are their own. Both used to come from whoever was on the clock and applied to
            // everyone, so a player's own reflection time held for their first reflection only.
            val isSim = (if (settings.differentSettingsPerPlayer) settings.p1Custom else settings.main).gongSimultaneous
            fun own(idx: Int) = if (!settings.differentSettingsPerPlayer) settings.main else when (idx) { 1 -> settings.p1Custom; 2 -> settings.p2Custom; 3 -> settings.p3Custom; 4 -> settings.p4Custom; else -> settings.main }
            val playersToUpdate = if (isSim) (1..settings.numberOfPlayers).toList() else listOf(active)
            var newState = state
            var gong = false
            val moves = mutableListOf<Pair<Int, Long>>()
            for (idx in playersToUpdate) {
                val p = newState.players[idx - 1]
                val ps = own(idx)
                var newTime = p.timeRemainingMs - delta
                var isReflection = p.isGongReflectionPhase
                var nextActiveIdx = newState.activePlayer ?: 1
                var moveCount = p.moveCount

                // What the tick ran past the end of a phase comes off the next one, which started in
                // full: up to a tick per phase, the drift the other clocks no longer have.
                if (newTime <= 0) {
                    if (isReflection) {
                        newTime = (ps.gongMoveMs.coerceAtLeast(MIN_GONG_PHASE_MS) + newTime).coerceAtLeast(0)
                        isReflection = false
                        // Anyone's, when all play at once: with their own times, a player's phases
                        // end when player 1's do not, and only player 1's were heard.
                        if (isSim || idx == active) gong = true
                    } else {
                        newTime = (ps.gongReflectionMs.coerceAtLeast(MIN_GONG_PHASE_MS) + newTime).coerceAtLeast(0)
                        isReflection = true
                        moveCount++
                        // The end of the move phase is the move. Nothing was logged for it, so a Gong
                        // game held no MOVE, never flags, and was deleted from the history on Reset.
                        moves += idx to (ps.gongReflectionMs.coerceAtLeast(MIN_GONG_PHASE_MS) + ps.gongMoveMs.coerceAtLeast(MIN_GONG_PHASE_MS))
                        if (!isSim) { nextActiveIdx = (active % settings.numberOfPlayers) + 1 }
                    }
                }
                val updatedP = p.copy(timeRemainingMs = newTime, isGongReflectionPhase = isReflection, moveCount = moveCount)
                newState = newState.copy(players = newState.players.toMutableList().apply { this[idx - 1] = updatedP }, activePlayer = nextActiveIdx)
            }
            // The cue for the player whose turn this tick was. GONG used to return none, so it was the
            // one mode with no countdown beeps and no voice at all -- its "Move" and "Reflect" lines
            // in handleVoice were dead code.
            return CoupledTick(newState, TickCue(state.players[active - 1], newState.players[active - 1], active), playGong = gong, gongMoves = moves)
        }
        else -> return null
    }
}

/** Whether this player's [PlayerState.timeRemainingMs] is an overrun rather than time left. */
private fun PlayerState.isOverrun(flagBehavior: FlagBehavior): Boolean =
    isOutOfTime && (isNegative || flagBehavior == FlagBehavior.REVERSE)

/**
 * The remaining time with its sign. NEGATIVE and REVERSE store an overrun as a positive
 * [PlayerState.timeRemainingMs] -- NEGATIVE with [PlayerState.isNegative] beside it, REVERSE with
 * nothing but the flag -- and arithmetic on the bare field read the overrun as time left: an
 * increment pushed -0:05 to -0:07 instead of -0:03, and Save & Cap banked an overrun as savings.
 * Under REVERSE it still did, the sign being read off isNegative alone: a player who had flagged
 * was handed every increment, and in FIDE the whole of the next period at move 40, while still
 * shown as flagged.
 */
private fun PlayerState.signedTimeMs(flagBehavior: FlagBehavior): Long =
    if (isOverrun(flagBehavior)) -timeRemainingMs else timeRemainingMs

/**
 * Stores a signed remaining time back. Above zero again, an overrun player has time again and is
 * no longer out -- firstToFlag still records who flagged first. Only an overrun player can come
 * back this way; one eliminated under FLAG has no overrun and stays out.
 */
private fun PlayerState.withSignedTime(t: Long, flagBehavior: FlagBehavior): PlayerState = when {
    // Eliminated (FLAG) or frozen out: no overrun to pay off and no time to give. The increment
    // used to go onto the stopped clock, which then read 0:02 in the loss colour.
    isOutOfTime && !isOverrun(flagBehavior) -> this
    !isOverrun(flagBehavior) -> copy(timeRemainingMs = t)
    t > 0 -> copy(timeRemainingMs = t, isNegative = false, isOutOfTime = false)
    else -> copy(timeRemainingMs = -t)
}

/**
 * Gives a player [amountMs] (taken away when negative), counted against an overrun first.
 *
 * Both overflowing flag behaviours store the overrun as a positive [PlayerState.timeRemainingMs] --
 * NEGATIVE with [PlayerState.isNegative] beside it, REVERSE with nothing but the flag -- and the
 * hourglass and the arbiter's adjustment added to the bare field: a player at -0:02 handed a second
 * went to -0:03, so every second the opponent spent pushed them further under. Credit now pays the
 * overrun off, and past zero the player has time again and is no longer out, as [withSignedTime]
 * already allows.
 *
 * Taken past zero, the clock has run out, as it would have by running down: an overrun of what was
 * taken beyond the time left under NEGATIVE and REVERSE, a flag at 0:00 under FREEZE and FLAG. It
 * stopped at 0:00 and nothing marked it, so an arbiter's −1m to a player with 0:20 left cost them
 * twenty seconds instead of a minute, and a FIDE period the arbiter undid lost the player's whole
 * overrun -- 15:30 left less a 30-minute period read 0:00, not −14:30 -- while a waiting player sat
 * at an unflagged 0:00 until their turn came round.
 */
internal fun PlayerState.credited(amountMs: Long, flagBehavior: FlagBehavior): PlayerState {
    if (!isOverrun(flagBehavior)) {
        val t = timeRemainingMs + amountMs
        if (t <= 0 && amountMs < 0 && !isOutOfTime) return copy(timeRemainingMs = 0).finalFlag(-t, flagBehavior)
        return copy(timeRemainingMs = t.coerceAtLeast(0))
    }
    val t = amountMs - timeRemainingMs
    return if (t > 0) copy(timeRemainingMs = t, isNegative = false, isOutOfTime = false) else copy(timeRemainingMs = -t)
}

/**
 * [credited], for time an arbiter gives. Under FREEZE and FLAG a player who ran out has no overrun
 * to pay off, so credit left them out: two minutes given after a clock malfunction showed 2:00 in
 * the loss colour, and the game stayed over. An arbiter's credit that leaves time on the clock puts
 * the player back in play. The flag that fell stays in the log; firstToFlag moves to a player still out, or goes.
 */
internal fun PlayerState.arbiterCredited(amountMs: Long, flagBehavior: FlagBehavior): PlayerState {
    val c = credited(amountMs, flagBehavior)
    return if (c.isOutOfTime && !c.isOverrun(flagBehavior) && c.timeRemainingMs > 0) c.copy(isOutOfTime = false) else c
}

/**
 * A Japanese byoyomi player the arbiter brought back. They flagged with no period left, and the
 * period they are back in has to count: they played on at "0 periods" on the face and to a screen
 * reader. A game with no byoyomi at all has none to go back to, though the flag marked it as in one,
 * and the next move handed the player a byoyomi period the game does not have, at every move after.
 */
private fun PlayerState.backInByoyomi(s: PlayerSettings): PlayerState = when {
    s.byoyomiPeriods <= 0 -> copy(isInByoyomi = false)
    byoyomiPeriodsRemaining <= 0 -> copy(byoyomiPeriodsRemaining = 1)
    else -> this
}

/**
 * Fast Move's Accelerate measures the time spent on a move from where the clock stood when the
 * move began, [PlayerState.initialTotalTimeMs]. Time the arbiter gives or takes moves that mark
 * with it: a minute given would otherwise have read as a minute less spent, and held the
 * acceleration back by as much. A player the credit brings back into play starts from a new mark.
 */
internal fun PlayerState.withAccelerateMarkFrom(before: PlayerState): PlayerState = when {
    isOutOfTime -> this
    before.isOutOfTime -> copy(initialTotalTimeMs = timeRemainingMs)
    else -> copy(initialTotalTimeMs = before.initialTotalTimeMs + (timeRemainingMs - before.timeRemainingMs))
}

/**
 * The move totals at which each FIDE period ends, counted from the start of the game; 0 for a
 * period that ends on its time.
 *
 * A count that does not pass the one before it -- 20 after 40, typed per period rather than from
 * the start -- is read as moves within its period: 40 and 20 make 60. It was taken as a total, so
 * the third period of 2h/40 + 1h/20 + 30' came the move after the second, at move 41, and the face
 * counted MOVES: -21. The editor still marks such a count; the clock no longer skips a period over it.
 */
fun fideMoveTotals(periods: List<FidePeriod>): List<Int> {
    var previous = 0
    return periods.map { period ->
        val n = period.movesToNext
        val total = when {
            n <= 0 -> 0
            n <= previous -> previous + n
            else -> n
        }
        if (total > 0) previous = total
        total
    }
}

/**
 * The moves left before the next FIDE period, or null when no count is running: the move counter
 * off, the last period, or a period that ends on its time.
 *
 * The screen worked this out three times over, for the face, for TalkBack and for what the face
 * leaves out beside it.
 */
fun fideMovesLeft(p: PlayerState, s: PlayerSettings, settings: ChessClockSettings): Int? {
    if (s.mode != TimerMode.FIDE_PERIODS || !settings.forcedMoveCounter) return null
    if (p.currentPeriodIndex >= s.fidePeriods.size - 1) return null
    val total = fideMoveTotals(s.fidePeriods).getOrNull(p.currentPeriodIndex) ?: 0
    return if (total > 0) (total - p.moveCount).coerceAtLeast(0) else null
}

/**
 * [periods] with one more at the end.
 *
 * The period that was last becomes a middle one and needs a move count to end on: left at none it
 * ended only when its time ran out, which with the move counter on is a flag, and the new period
 * could never be reached. It gets the FIDE pattern -- 40 moves, then 20 more each -- unless it has
 * one; the new period is the last and has none. Worked out from the totals the clock counts: off the
 * raw counts, 40, 20 got 40 for the period after, which reads as move 100 rather than 80.
 */
fun withPeriodAdded(periods: List<FidePeriod>): List<FidePeriod> {
    val last = periods.lastOrNull() ?: return listOf(FidePeriod(movesToNext = 0))
    val movesBefore = fideMoveTotals(periods).dropLast(1).lastOrNull { it > 0 } ?: 0
    val ended = if (last.movesToNext > 0) last else last.copy(movesToNext = movesBefore + if (movesBefore == 0) 40 else 20)
    // Keeping the control's kind of bonus. The new one was always Fischer, so a delay game added a
    // period that gave 30 seconds a move.
    val added = FidePeriod(movesToNext = 0, isFischer = last.isFischer, hasDelay = last.hasDelay, incrementMs = last.incrementMs)
    return periods.dropLast(1) + ended + added
}

/** [periods] without one. Whichever is last now has no count to reach, and kept showing its old one. */
fun withPeriodRemoved(periods: List<FidePeriod>, index: Int): List<FidePeriod> {
    val left = periods.filterIndexed { i, _ -> i != index }
    return left.dropLast(1) + listOfNotNull(left.lastOrNull()?.copy(movesToNext = 0))
}

/**
 * The arbiter's correction to a FIDE move count: an illegal move taken back, or a press too many.
 * The count was the one thing about the clock that could not be put right, and a period then began
 * a move early or late for the rest of the game. DGT clocks let the arbiter set it.
 *
 * A count raised to a period's total starts the next period, as the move would have; one lowered
 * below where a move count began the current period undoes it.
 */
internal fun adjustFideMoveCount(p: PlayerState, delta: Int, s: PlayerSettings, settings: ChessClockSettings): PlayerState {
    val fb = settings.flagBehavior
    var next = p.copy(moveCount = (p.moveCount + delta).coerceIn(0, MAX_FIDE_MOVES))
    if (!settings.forcedMoveCounter) return next
    val totals = fideMoveTotals(s.fidePeriods)
    fun bonus(period: FidePeriod?) = if (period != null && period.isFischer) period.incrementMs else 0L
    fun delay(period: FidePeriod) = if (!period.isFischer && period.hasDelay) period.incrementMs else 0L
    // Raised to a period's total: that period starts, as the press would have started it -- its
    // time, and the bonus or delay of the move to come at its own rate rather than the old one's.
    // Without them the 30 seconds of the 120'/40 + 60'/20 + 15' + 30s control never came for move 61.
    while (true) {
        val idx = next.currentPeriodIndex
        val total = totals.getOrNull(idx) ?: 0
        if (total <= 0 || next.moveCount < total || idx >= s.fidePeriods.size - 1) break
        val entered = s.fidePeriods[idx + 1]
        val added = entered.timeMs + bonus(entered) - bonus(s.fidePeriods.getOrNull(idx))
        // As the arbiter's time is given: a player out under FREEZE or FLAG -- the press missed before
        // the flag, the very case this is for -- gets the period's time and is back in play. Through
        // withSignedTime, which leaves an out player be, the period advanced with none of its time.
        next = next.arbiterCredited(added, fb)
            .copy(currentPeriodIndex = idx + 1, delayRemainingMs = delay(entered))
    }
    // Lowered below where the current period began, when a move count began it: the period is
    // undone, its time and bonus taken back. A + too many at move 39 started the second period and
    // added its 30 minutes, which - left in place: the arbiter had thirty -1m taps to make instead.
    while (delta < 0) {
        val idx = next.currentPeriodIndex
        val start = totals.getOrNull(idx - 1) ?: 0
        if (idx <= 0 || idx >= s.fidePeriods.size || start <= 0 || next.moveCount >= start) break
        val left = s.fidePeriods[idx]
        val previous = s.fidePeriods[idx - 1]
        val removed = left.timeMs + bonus(left) - bonus(previous)
        next = next.arbiterCredited(-removed, fb)
            .copy(currentPeriodIndex = idx - 1, delayRemainingMs = delay(previous))
    }
    return next
}

/**
 * A player's own settings: player [playerIndex]'s when each player has their own, the table's
 * otherwise.
 */
internal fun ChessClockSettings.playerSettings(playerIndex: Int): PlayerSettings =
    if (!differentSettingsPerPlayer) main else when (playerIndex) {
        1 -> p1Custom
        2 -> p2Custom
        3 -> p3Custom
        4 -> p4Custom
        else -> main
    }

/** Whether the arbiter's ±1m/±1s means anything in [mode]: a move count is not a time. */
internal fun isTimeAdjustableMode(mode: TimerMode): Boolean = !mode.name.startsWith("MOVE_COUNTS")

/**
 * The arbiter's ±time on [playerIndex], applied to [state].
 *
 * Pure, so the game simulation in the tests can reach it: it lived inside the ViewModel, and the
 * corrections where most of the clock's remaining defects sat were the one thing no test could
 * call. The ViewModel checks that the arbiter panel is open and hands the result to the screen.
 */
internal fun arbiterAdjustTime(state: ChessClockState, playerIndex: Int, amountMs: Long, settings: ChessClockSettings): ChessClockState =
    // A penalty takes a clock no further past zero than the game's own cap does.
    arbiterAdjustTimeUncapped(state, playerIndex, amountMs, settings).capOverrun(settings)

private fun arbiterAdjustTimeUncapped(state: ChessClockState, playerIndex: Int, amountMs: Long, settings: ChessClockSettings): ChessClockState {
    val flagBehavior = settings.flagBehavior
    // Shared (Auto) keeps one move clock, copied into every player and ticked from player 1's,
    // so an adjustment to anyone else's was overwritten by the next tick. It is the table's.
    val mode = settings.playerSettings(playerIndex).mode
    // A move count is not a time; there is nothing here to give or take (the buttons are off).
    if (!isTimeAdjustableMode(mode)) return state
    val wholeTable = mode == TimerMode.MOVE_TIMER_SHARED
    val adjusted = when (mode) {
        // CHRONO's clock is the table's, globalTimeMs; adjusting a player's own field, which
        // the face never shows, changed nothing.
        TimerMode.CHRONO_COUNTDOWN, TimerMode.CHRONO_COUNTUP -> {
            val p1 = state.players[0]
            // A stopwatch has nothing to run out of: a penalty past zero read FLAGGED, ended the game
            // under FREEZE, and under NEGATIVE counted further below zero for good.
            if (mode == TimerMode.CHRONO_COUNTUP) state.copy(globalTimeMs = (state.globalTimeMs + amountMs).coerceAtLeast(0))
            else {
                val clock = PlayerState(state.globalTimeMs, isOutOfTime = p1.isOutOfTime, isNegative = p1.isNegative).arbiterCredited(amountMs, flagBehavior)
                state.copy(globalTimeMs = clock.timeRemainingMs, players = state.players.map { it.copy(isOutOfTime = clock.isOutOfTime, isNegative = clock.isNegative) })
            }
        }
        // PHASES shows the phase's clock, globalTimeMs, or during a timed pause what is left
        // of it; time went to the player's own field, which the face never shows and the next
        // phase overwrites. A phase over, waiting for its tap, or a game finished, is left be.
        TimerMode.PHASES -> {
            val p1 = state.players[0]
            when {
                p1.isOutOfTime || p1.isPhaseAwaitingTap || state.phasesFinished -> state
                p1.isInInterPhasePause -> if (settings.pauseUntilTap) state
                    else state.copy(players = state.players.toMutableList().apply { this[0] = p1.copy(pauseTimeRemainingMs = (p1.pauseTimeRemainingMs + amountMs).coerceAtLeast(0)) })
                else -> state.copy(globalTimeMs = (state.globalTimeMs + amountMs).coerceAtLeast(0))
            }
        }
        TimerMode.MOVE_TIMER_GLOBAL, TimerMode.MOVE_TIMER_OVERTIME, TimerMode.MOVE_TIMER_GLOBAL_SHARED ->
            arbiterAdjustReserve(state, playerIndex, amountMs, mode, settings)
        // Shared (Auto)'s clock running out is the end of a turn, not a flag, so a penalty past
        // zero leaves it at zero for the tick to hand over.
        else -> state.copy(players = state.players.mapIndexed { idx, p ->
            // Gong has phases, not flags: a penalty past zero ends the phase on the next tick.
            if (wholeTable || (mode == TimerMode.GONG && idx + 1 == playerIndex)) p.copy(timeRemainingMs = (p.timeRemainingMs + amountMs).coerceAtLeast(0))
            else if (idx + 1 == playerIndex && p.penaltyRunsOn(amountMs, settings.playerSettings(idx + 1))) p.penaltyRunningOn(amountMs, settings.playerSettings(idx + 1), settings, onMove = state.activePlayer == playerIndex)
            else if (idx + 1 == playerIndex) p.arbiterCredited(amountMs, flagBehavior).let {
                val ps = settings.playerSettings(idx + 1)
                when {
                    ps.mode == TimerMode.FAST_MOVE && ps.fastMoveMode == FastMoveType.ACCELERATE -> it.withAccelerateMarkFrom(p)
                    ps.mode == TimerMode.BYOYOMI_JAPANESE && p.isOutOfTime && !it.isOutOfTime -> it.backInByoyomi(ps)
                    else -> it
                }
            }
            else p
        })
    }
    // Nobody out any more: no flag stands, so none is first. A flag the arbiter's penalty caused
    // is first like any other; the player it was given to is preferred if several fall at once.
    // The table's clock running out is nobody's flag, as when it runs out on its own. Named, it read
    // "Player 1, out of time", and under NEGATIVE and REVERSE the game was not over at all.
    if (mode == TimerMode.CHRONO_COUNTDOWN) return adjusted.copy(firstToFlag = null)
    return if (adjusted.players.none { it.isOutOfTime }) adjusted.copy(firstToFlag = null) else adjusted.withFirstFlag(state, playerIndex)
}

/**
 * Whether a penalty takes this clock past zero into what comes after it. Time taken is time run down:
 * main time gone is byoyomi, and a FIDE period gone on its time is the next one. It flagged the player
 * on the spot, with five byoyomi periods untouched.
 */
private fun PlayerState.penaltyRunsOn(amountMs: Long, s: PlayerSettings): Boolean =
    !isOutOfTime && amountMs < 0 && timeRemainingMs + amountMs <= 0 && when (s.mode) {
        TimerMode.BYOYOMI_JAPANESE, TimerMode.BYOYOMI_CANADIAN, TimerMode.BYOYOMI_PROGRESSIVE, TimerMode.FIDE_PERIODS -> true
        else -> false
    }

/**
 * The clock's own arithmetic for what follows zero, with the delay out of it: a delay is for thinking,
 * and shields no one from a penalty.
 *
 * Nor does it outlive what the penalty did. It was put back whatever happened, so a player the penalty
 * flagged kept a delay their overrun then waited out on every resume, and one taken into the next
 * period kept the old period's. A delay is for the move to come, from the period it is played in, as
 * computePostMoveState arms it: a player waiting for their turn gets the new period's, and one on the
 * move keeps no more than was left of theirs.
 */
private fun PlayerState.penaltyRunningOn(amountMs: Long, s: PlayerSettings, settings: ChessClockSettings, onMove: Boolean): PlayerState {
    val ran = tickPlayer(copy(delayRemainingMs = 0), -amountMs, s, settings)
    val delay = when {
        ran.isOutOfTime -> 0L
        ran.currentPeriodIndex == currentPeriodIndex -> delayRemainingMs
        else -> {
            val period = s.fidePeriods.getOrNull(ran.currentPeriodIndex)
            val periodDelay = if (period != null && !period.isFischer && period.hasDelay) period.incrementMs else 0L
            if (onMove) minOf(delayRemainingMs, periodDelay) else periodDelay
        }
    }
    return ran.copy(delayRemainingMs = delay)
}

/**
 * The arbiter's time in the modes with a move clock and a reserve: Global's total, Overtime's
 * reserve, and Global Shared's reserve, which is everyone's.
 *
 * Time given went to the reserve whatever had run out. Three things followed from that:
 * - A move clock run out with reserve still left is a flag of its own in Global and Global
 *   Shared, and no time given could undo it -- every tap fed a reserve the player could not
 *   reach, and only Reset ended the game. Time given to such a player now goes on the move clock,
 *   paying any overrun first, as for a plain clock, and a player it brings back has a whole move.
 * - A reserve given back to a player in overrun because it was empty left them there in Global
 *   and Overtime: the overrun went on growing beside a reserve with time in it -- in Global the
 *   reserve drained under it -- until the next press. Global Shared already brought everyone back;
 *   all three do now, with a fresh move clock in Global and Global Shared, as the press would give.
 * - A reserve taken to exactly zero marked nothing: under FREEZE and FLAG the player went on until
 *   the next tick, and under NEGATIVE and REVERSE the tick that found it empty saw no reserve
 *   running out, so NEGATIVE handed out full move times for the rest of the game and REVERSE
 *   counted the move time still left as overrun. A reserve emptied by the arbiter now ends as one
 *   emptied by the clock: out, and in overrun from zero under NEGATIVE and REVERSE. In Overtime
 *   only once the move clock is spent too, since until then the player is still on it.
 */
private fun arbiterAdjustReserve(state: ChessClockState, playerIndex: Int, amountMs: Long, mode: TimerMode, settings: ChessClockSettings): ChessClockState {
    val fb = settings.flagBehavior
    val overflowing = fb == FlagBehavior.NEGATIVE || fb == FlagBehavior.REVERSE
    val target = state.players.getOrNull(playerIndex - 1) ?: return state
    val moveClockFlag = mode != TimerMode.MOVE_TIMER_OVERTIME && target.isOutOfTime && target.secondaryTimeMs > 0
    if (moveClockFlag) {
        val credited = target.arbiterCredited(amountMs, fb)
        // Back in play with a whole move, or the time given if that is more: +1s handed back a clock
        // of 0:01 that fell again at once, and every tap after it went to the reserve, the player no
        // longer being out.
        val moveTime = settings.playerSettings(playerIndex).moveTimeMs
        val back = if (credited.isOutOfTime) credited else credited.copy(timeRemainingMs = maxOf(credited.timeRemainingMs, moveTime))
        return state.copy(players = state.players.toMutableList().apply { this[playerIndex - 1] = back })
    }
    return state.copy(
        players = state.players.mapIndexed { idx, p ->
            if (mode != TimerMode.MOVE_TIMER_GLOBAL_SHARED && idx + 1 != playerIndex) return@mapIndexed p
            val reserve = (p.secondaryTimeMs + amountMs).coerceAtLeast(0)
            val moveTime = settings.playerSettings(idx + 1).moveTimeMs
            val moveClockSpent = mode == TimerMode.MOVE_TIMER_OVERTIME && p.timeRemainingMs <= 0
            when {
                p.secondaryTimeMs > 0 && reserve <= 0 && !p.isOutOfTime -> when {
                    mode == TimerMode.MOVE_TIMER_OVERTIME && !moveClockSpent -> p.copy(secondaryTimeMs = 0)
                    overflowing -> p.copy(secondaryTimeMs = 0, timeRemainingMs = 0, isOutOfTime = true, isNegative = fb == FlagBehavior.NEGATIVE)
                    else -> p.copy(secondaryTimeMs = 0, isOutOfTime = true)
                }
                p.isOverrun(fb) && p.secondaryTimeMs <= 0 && reserve > 0 -> p.copy(
                    secondaryTimeMs = reserve,
                    timeRemainingMs = if (mode == TimerMode.MOVE_TIMER_OVERTIME) 0 else moveTime,
                    isOutOfTime = false,
                    isNegative = false,
                )
                // Out on the reserve, under FREEZE and FLAG. A move clock that had run out as well
                // comes back with it, as the press would refill it; one waiting for the reserve in
                // Overtime is spent by design and stays at zero.
                p.isOutOfTime && !p.isOverrun(fb) && p.secondaryTimeMs <= 0 && reserve > 0 -> p.copy(
                    secondaryTimeMs = reserve,
                    timeRemainingMs = if (mode != TimerMode.MOVE_TIMER_OVERTIME && p.timeRemainingMs <= 0) moveTime else p.timeRemainingMs,
                    isOutOfTime = false,
                )
                else -> p.copy(secondaryTimeMs = reserve)
            }
        },
    )
}

/** The arbiter's ±1 move on [playerIndex], applied to [state]; see [adjustFideMoveCount]. */
internal fun arbiterAdjustMoveCount(state: ChessClockState, playerIndex: Int, delta: Int, settings: ChessClockSettings): ChessClockState {
    val before = state.players.getOrNull(playerIndex - 1) ?: return state
    val after = adjustFideMoveCount(before, delta, settings.playerSettings(playerIndex), settings)
    val adjusted = state.copy(players = state.players.toMutableList().apply { this[playerIndex - 1] = after })
    // As after the arbiter's time: nobody out any more, no flag stands first, and a period undone
    // past zero is a flag like one on the clock.
    // Held to the Flag Cap, as the arbiter's time is: a period undone past zero went beyond it, shown
    // and saved so until the next tick brought it back.
    return (if (adjusted.players.none { it.isOutOfTime }) adjusted.copy(firstToFlag = null) else adjusted.withFirstFlag(state, playerIndex)).capOverrun(settings)
}

/**
 * The clocks a game starts with. [randomRoll] is RANDOM and HIDDEN's drawn base time and increment,
 * which the ViewModel draws, or keeps for a reset, before calling this; every other mode ignores it.
 * Pure, for the same reason as [arbiterAdjustTime].
 */
internal fun initialClockState(settings: ChessClockSettings, randomRoll: Pair<Long, Long>): ChessClockState {
    val s1 = settings.playerSettings(1)
    fun initP(pSettings: PlayerSettings): PlayerState {
        if (pSettings.mode == TimerMode.RANDOM || pSettings.mode == TimerMode.HIDDEN) {
            return PlayerState(
                timeRemainingMs = randomRoll.first, 
                secondaryTimeMs = randomRoll.second,
                initialTotalTimeMs = randomRoll.first
            )
        }

        val bonus = if (pSettings.mode == TimerMode.FISCHER && settings.fischerFideFirstMove) pSettings.incrementMs else 0
        return when (pSettings.mode) {
            TimerMode.MOVE_TIMER_STANDARD, TimerMode.MOVE_TIMER_SHARED -> PlayerState(timeRemainingMs = pSettings.moveTimeMs)
            TimerMode.MOVE_TIMER_SAVE_CAP -> PlayerState(timeRemainingMs = pSettings.moveTimeMs, secondaryTimeMs = 0)
            TimerMode.MOVE_TIMER_OVERTIME, TimerMode.MOVE_TIMER_GLOBAL, TimerMode.MOVE_TIMER_GLOBAL_SHARED -> PlayerState(timeRemainingMs = pSettings.moveTimeMs, secondaryTimeMs = pSettings.initialTimeMs)
            TimerMode.BYOYOMI_JAPANESE -> PlayerState(timeRemainingMs = pSettings.initialTimeMs, byoyomiPeriodsRemaining = pSettings.byoyomiPeriods)
            TimerMode.BYOYOMI_CANADIAN, TimerMode.BYOYOMI_PROGRESSIVE -> pSettings.byoyomiPeriods.coerceAtLeast(1).let { quota -> PlayerState(timeRemainingMs = pSettings.initialTimeMs, movesRemainingInPeriod = quota, currentByoyomiMovesGoal = quota) }
            TimerMode.MOVE_COUNTS_UP -> PlayerState(timeRemainingMs = 0, moveCount = 0)
            // At least one, as a byoyomi quota is. At 0 there was nothing to count down from, and the face
            // read 0 until the first press flagged the player.
            TimerMode.MOVE_COUNTS_DOWN -> PlayerState(timeRemainingMs = 0, moveCount = pSettings.maxMoves.coerceAtLeast(1))
            TimerMode.FIDE_PERIODS -> {
                val first = pSettings.fidePeriods.firstOrNull() ?: FidePeriod()
                PlayerState(
                    // The bonus for move 1; see computePostMoveState.
                    timeRemainingMs = first.timeMs + if (first.isFischer) first.incrementMs else 0L,
                    currentPeriodIndex = 0,
                    // Same rule computePostMoveState applies to every later move. Without it the
                    // first move of each player had no delay at all -- delayRemainingMs took
                    // PlayerState's default of 0, and startClock arms a delay only for
                    // US_DELAY -- so a delay period granted its delay from move 2 onwards. On
                    // the built-in "US 80'/40 + 30' + 30s" that is 30 seconds each, taken from
                    // the main clock on the one move where a player is least likely to notice.
                    delayRemainingMs = if (!first.isFischer && first.hasDelay) first.incrementMs else 0L,
                )
            }
            TimerMode.PHASES -> {
                val first = pSettings.phases.firstOrNull() ?: GamePhase()
                PlayerState(timeRemainingMs = first.timeMs, currentPhaseIndex = 0)
            }
            TimerMode.GONG -> PlayerState(timeRemainingMs = pSettings.gongReflectionMs.coerceAtLeast(MIN_GONG_PHASE_MS), isGongReflectionPhase = true)
            TimerMode.FAST_MOVE -> PlayerState(
                timeRemainingMs = if (pSettings.fastMoveMode == FastMoveType.TRANSFER) pSettings.moveTimeMs else pSettings.initialTimeMs,
                initialTotalTimeMs = pSettings.initialTimeMs
            )
            else -> PlayerState(timeRemainingMs = pSettings.initialTimeMs + bonus)
        }
    }

    val players = (1..settings.numberOfPlayers.coerceIn(1, 4)).map { initP(settings.playerSettings(it)) }
    return ChessClockState(players = players, globalTimeMs = initialGlobalTimeMs(s1))
}

/**
 * Ends the current phase: the game flags if the phase says so, otherwise the pause between
 * phases starts, or the next phase, or the game finishes after the last one.
 *
 * [skipped] is a tap that cuts the phase short (allowPhaseSkip). The flag on a phase's end is
 * for its time running out: a skip used to flag the game on the spot, so a phase that flags on
 * its end could not be skipped at all -- the tap ended the game instead.
 *
 * The flag ends the game whatever the flag behaviour. PHASES runs one clock for the table, with
 * no overrun to count and no other player to play on, but under NEGATIVE and REVERSE the game
 * was not over as far as anything else knew: the ticker ran on, the clock was autosaved every
 * fifteen seconds, and TalkBack still said "your turn". It stops here as FREEZE stops a game.
 */
internal fun startPhaseTransition(state: ChessClockState, settings: ChessClockSettings, skipped: Boolean = false): ChessClockState {
    val s = settings.playerSettings(1)
    val p = state.players[0]
    val currentPhase = s.phases.getOrNull(p.currentPhaseIndex) ?: GamePhase()
    if (currentPhase.flagOnEnd && !skipped) {
        val newList = state.players.toMutableList().apply { this[0] = p.copy(isOutOfTime = true, timeRemainingMs = 0, isPhaseAwaitingTap = false) }
        // firstToFlag as any flag sets it: without it, FLAG drew the flagged clock in the
        // inactive colour, the game being paused, where the other behaviours drew the loss one.
        return state.copy(players = newList, globalTimeMs = 0, isPaused = true, firstToFlag = 1)
    }
    // A pause is a wait for the next phase. After the last one of a non-looping game there is
    // none, and a tap on the finished game used to start a fresh PAUSE countdown before the
    // clock fell back to finished.
    val isLastPhase = p.currentPhaseIndex >= s.phases.size - 1 && !settings.loopPhases
    if ((settings.pauseBetweenPhasesMs > 0 || settings.pauseUntilTap) && !isLastPhase) {
        // A phase that waited for its tap was still flagged here, so the whole pause read as out of time.
        // A pause until a tap has no countdown; tick() holds it, and the face shows 0:00.
        val pauseMs = if (settings.pauseUntilTap) 0L else settings.pauseBetweenPhasesMs
        val pausedPlayer = p.copy(isInInterPhasePause = true, pauseTimeRemainingMs = pauseMs, isPhaseAwaitingTap = false)
        val newList = state.players.toMutableList().apply { this[0] = pausedPlayer }
        return state.copy(players = newList)
    }
    return advancePhase(state, settings)
}

/** On to the next phase; see [nextPhaseState]. PHASES has one clock for the table, player 1's. */
private fun advancePhase(state: ChessClockState, settings: ChessClockSettings): ChessClockState =
    nextPhaseState(state, 1, settings.playerSettings(1).phases, settings.loopPhases)

/**
 * What a tap does to a running PHASES game, or null if it does nothing. [tapped] is player 1 as the
 * player saw them when they tapped: the tick that settles the clock before a press can end the very
 * pause or phase the tap was meant for, and acting on it as well skipped the phase just begun.
 */
internal fun phaseTap(state: ChessClockState, tapped: PlayerState, settings: ChessClockSettings): ChessClockState? {
    val p1 = state.players[0]
    if (tapped.currentPhaseIndex != p1.currentPhaseIndex || tapped.isInInterPhasePause != p1.isInInterPhasePause || tapped.isPhaseAwaitingTap != p1.isPhaseAwaitingTap) return null
    return when {
        // A tap during the pause between phases skips it. It went to startPhaseTransition, which
        // starts the pause -- so a tap with five seconds of it left put it back to its full
        // length, and the pause could never be skipped at all. Waiting for a tap at a phase's end is
        // the same pause, held until the tap: through startPhaseTransition it started the timed
        // pause as well, and the game waited twice over before the next phase.
        p1.isInInterPhasePause || p1.isPhaseAwaitingTap -> advancePhase(state, settings)
        settings.allowPhaseSkip -> startPhaseTransition(state, settings, skipped = true)
        else -> null
    }
}

/**
 * How much of [delta] a clock that passes the turn by itself can take in one step: up to the end of
 * the turn, or of the Gong phase, that is running.
 *
 * Shared (Auto) and Gong hand the turn on once a tick, whatever the tick's length. A phone asleep
 * with the game left running comes back with one long tick: ten minutes of thirty-second turns
 * passed one turn, the rest of the time went nowhere, and the table found the wrong player on the
 * move and the wrong cycle. Stepped to each edge, every turn that went by is passed and counted.
 * PHASES the same: a tick ends one phase or one pause, and what it ran past that is taken off
 * the next and held at zero there, so ten minutes asleep over two-minute phases ended one, emptied
 * the pause after it, and the rest -- some nine minutes -- went nowhere, the table left several
 * phases behind. Stepped to the end of each phase and of each timed pause, every one is gone
 * through. Nothing runs while it waits for a tap, and that takes whatever is left.
 * And the clocks whose running out ends the game for the whole table -- the move clock with a
 * reserve, the table's countdown -- stop there: taken whole, the tick that ran one out went on
 * draining what was beside it, so a game left running came back over with a reserve at zero that
 * had twenty seconds in it when the flag fell, a second player flagged with it, or a countdown read
 * as far past its end as the phone had slept. See [clockIsOver], which ends the stepping there.
 * Any other clock takes [delta] whole: one player's time is one subtraction, however long.
 */
internal fun catchUpStepMs(state: ChessClockState, delta: Long, settings: ChessClockSettings): Long {
    val active = state.activePlayer ?: return delta
    val s = settings.playerSettings(active)
    val untilEdge = when (s.mode) {
        TimerMode.MOVE_TIMER_SHARED -> if (s.moveTimeMs > 0) state.players.firstOrNull()?.timeRemainingMs else null
        TimerMode.GONG -> {
            val together = settings.playerSettings(1).gongSimultaneous
            val running = if (together) state.players.take(settings.numberOfPlayers.coerceIn(1, 4)) else listOfNotNull(state.players.getOrNull(active - 1))
            running.minOfOrNull { it.timeRemainingMs }
        }
        TimerMode.PHASES -> state.players.firstOrNull()?.let { p1 ->
            when {
                p1.isInInterPhasePause -> p1.pauseTimeRemainingMs.takeUnless { settings.pauseUntilTap }
                p1.isPhaseAwaitingTap || p1.isOutOfTime || state.phasesFinished -> null
                else -> state.globalTimeMs
            }
        }
        TimerMode.MOVE_TIMER_GLOBAL, TimerMode.MOVE_TIMER_GLOBAL_SHARED ->
            state.players.getOrNull(active - 1)?.withBindingClock()?.timeRemainingMs?.takeIf { it > 0 }
        TimerMode.CHRONO_COUNTDOWN -> state.globalTimeMs.takeIf { it > 0 }
        else -> null
    } ?: return delta
    return minOf(delta, untilEdge.coerceAtLeast(1))
}

/**
 * What [delta] of real time takes off an Accelerate clock that has already spent [spentMs] of its
 * move, the speed changing where the settings say it does: at the grace period's end, and where the
 * full rate begins.
 *
 * The speed was chosen once a tick, from where the tick began. A tenth of a second at a time that is
 * right to within a tick; a clock run on after the app was closed, or back from five minutes out of
 * sight, took the whole of it at the first speed -- five minutes left during the grace period cost
 * five, where play would have cost fourteen at the default rates.
 *
 * And at [emptyAtMs] spent, the clock is empty: the acceleration is on the time left, not on an
 * overrun, which counts at the speed of time. The tick that empties the clock counted the rest of
 * itself accelerated too, so a 10s tick at double speed with 7s left read 13s over rather than the
 * 6.5s that had passed since zero.
 */
internal fun acceleratedMs(spentMs: Long, delta: Long, emptyAtMs: Long, s: PlayerSettings): Double {
    val grace = s.fastMoveGracePeriodMs.toDouble()
    // Not before the grace period, whatever is set: a full speed that began below it left the
    // grace period no grace at all.
    val full = maxOf(s.fastMoveFastPeriodMs, s.fastMoveGracePeriodMs).toDouble()
    val empty = emptyAtMs.toDouble()
    var spent = spentMs.toDouble()
    var left = delta.toDouble()
    var taken = 0.0
    // Four stretches at most: grace, the first rate, the full rate, the overrun.
    repeat(4) {
        if (left <= 0.0) return taken
        val rate = when {
            spent >= empty -> 0f
            spent >= full -> s.fastMoveFullAccelRate
            spent >= grace -> s.fastMoveAccelRate
            else -> 0f
        }
        val speed = (1.0 + rate).coerceAtLeast(MIN_ACCELERATED_SPEED)
        val edge = listOf(grace, full, empty).filter { it > spent }.minOrNull()
        val real = if (edge == null) left else minOf(left, (edge - spent) / speed)
        taken += real * speed
        // Onto the edge itself where it is reached, so that rounding cannot leave the clock a hair short of it.
        spent = if (edge != null && real < left) edge else spent + real * speed
        left -= real
    }
    return taken + left
}

/** A rate of -1 or less would stop the clock or run it backwards; no setting offers one. */
private const val MIN_ACCELERATED_SPEED = 0.01

/**
 * Whether the game is over, as what stops the ticker asks it: by its flags, or by a game of phases
 * flagged or finished, which [isGameOver] does not know under NEGATIVE and REVERSE. A long tick is
 * stopped where this comes true, as the ticker is at the tick it does.
 */
internal fun clockIsOver(state: ChessClockState, settings: ChessClockSettings): Boolean =
    (settings.playerSettings(1).mode == TimerMode.PHASES && state.players.firstOrNull()?.isOutOfTime == true) ||
        isGameOver(state, settings.flagBehavior, settings.numberOfPlayers)

/** More turns than any sleep is worth following one by one; past it the rest is taken at once. */
internal const val MAX_CATCH_UP_STEPS = 500

/**
 * [state] as its clock stands [delta] later, with nothing sounded and nothing logged: the clock a
 * saved game is brought back to, run on from its save to the moment it was last alive. The engine's
 * own tick in the steps the ticker takes, so that it is the clock play would have shown.
 */
internal fun advanceClock(state: ChessClockState, delta: Long, settings: ChessClockSettings): ChessClockState {
    if (delta <= 0 || state.isPaused || state.activePlayer == null) return state
    var current = state
    var left = delta
    var steps = 0
    while (true) {
        val step = if (steps++ < MAX_CATCH_UP_STEPS) catchUpStepMs(current, left, settings) else left
        current = tickClock(current, step, settings).state
        left -= step
        if (left <= 0 || current.isPaused || clockIsOver(current, settings)) break
    }
    return current
}

/**
 * What [tickClock] decided: the next state, and the effects the ViewModel is to carry out for it.
 * [cue] is the states the beeps and the voice compare, [coupled] what a coupled mode added to it,
 * and [phaseChangedFrom] player 1 as they stood when this tick took PHASES to another stage.
 */
internal class ClockTick(
    val state: ChessClockState,
    val cue: TickCue? = null,
    val coupled: CoupledTick? = null,
    val phaseChangedFrom: PlayerState? = null,
    /** An overrun reached [ChessClockSettings.flagCapMs] on this tick: heard once, as a flag is. */
    val capReached: Boolean = false,
)

/**
 * Holds every overrun to [ChessClockSettings.flagCapMs] under NEGATIVE and REVERSE.
 *
 * An overrun had no end: a clock left running counted below zero, or back up, for as long as
 * nobody stopped it. With a cap it stops there -- at -10:00, or at 10:00 -- and play goes on, the
 * player keeping their turn on a clock that no longer moves. One clamp after the event, rather
 * than a limit in each of the modes that count an overrun their own way: whatever took a clock
 * past the cap, a tick or an arbiter's penalty, it is brought back to it here.
 */
internal fun ChessClockState.capOverrun(settings: ChessClockSettings): ChessClockState {
    val cap = settings.flagCapMs
    val fb = settings.flagBehavior
    if (cap <= 0 || (fb != FlagBehavior.NEGATIVE && fb != FlagBehavior.REVERSE)) return this
    if (players.none { it.isOverrun(fb) && it.timeRemainingMs > cap }) return this
    return copy(players = players.map { if (it.isOverrun(fb) && it.timeRemainingMs > cap) it.copy(timeRemainingMs = cap) else it })
}

/** Whether some clock's overrun, short of the cap in [before], stands at it in [after]. */
private fun overrunReachedCap(before: ChessClockState, after: ChessClockState, settings: ChessClockSettings): Boolean {
    val cap = settings.flagCapMs
    val fb = settings.flagBehavior
    if (cap <= 0 || (fb != FlagBehavior.NEGATIVE && fb != FlagBehavior.REVERSE)) return false
    return after.players.indices.any { i ->
        val was = before.players.getOrNull(i) ?: return@any false
        val now = after.players[i]
        now.isOverrun(fb) && now.timeRemainingMs >= cap && !(was.isOverrun(fb) && was.timeRemainingMs >= cap)
    }
}

/**
 * One tick of the running clock, in every mode. [ChessTimerViewModel.tick] calls this and performs
 * what comes back, and the game simulation in the tests calls the same function: it used to hold a
 * copy of this dispatch, which is how the Hourglass bug went unnoticed in the tests before it.
 */
internal fun tickClock(state: ChessClockState, delta: Long, settings: ChessClockSettings): ClockTick {
    val tick = tickClockUncapped(state, delta, settings)
    val capped = tick.state.capOverrun(settings)
    val reached = overrunReachedCap(state, capped, settings)
    if (capped === tick.state && !reached) return tick
    return ClockTick(capped, tick.cue, tick.coupled, tick.phaseChangedFrom, capReached = reached)
}

private fun tickClockUncapped(state: ChessClockState, delta: Long, settings: ChessClockSettings): ClockTick {
    val active = state.activePlayer ?: 1
    val s = settings.playerSettings(active)
    if (s.mode == TimerMode.PHASES) return tickPhases(state, delta, settings, s)
    tickCoupled(state, delta, settings, s, active)?.let { result ->
        // The CHRONO countdown is the table's clock; no one flags first on it. See tableClockRanOut.
        return ClockTick(if (s.mode == TimerMode.CHRONO_COUNTDOWN) result.state else result.state.withFirstFlag(state, active), result.cue, result)
    }
    val pActive = state.players[active - 1]
    val newStateP = tickPlayer(pActive, delta, s, settings)
    val cue = when (s.mode) {
        TimerMode.MOVE_TIMER_GLOBAL -> TickCue(pActive.withBindingClock(), newStateP.withBindingClock(), active)
        // The beeps follow the move clock, which is about to pass to the reserve. The voice says what
        // is left, and "10 seconds" with minutes of reserve behind it was a scare over nothing.
        TimerMode.MOVE_TIMER_OVERTIME -> TickCue(pActive.withOvertimeClock(), newStateP.withOvertimeClock(), active, pActive.overtimeTimeLeftMs() to newStateP.overtimeTimeLeftMs())
        else -> TickCue(pActive, newStateP, active)
    }
    return ClockTick(
        state.copy(
            players = state.players.toMutableList().apply { this[active - 1] = newStateP },
            isPaused = settings.flagBehavior == FlagBehavior.FREEZE && newStateP.isOutOfTime,
            firstToFlag = if (newStateP.isOutOfTime && state.firstToFlag == null) active else state.firstToFlag,
        ),
        cue,
    )
}

private fun tickPhases(state: ChessClockState, delta: Long, settings: ChessClockSettings, s: PlayerSettings): ClockTick {
    val p1 = state.players[0]
    if (p1.isInInterPhasePause) {
        // Waiting for the tap that ends it (startOrSwitch); nothing runs.
        if (settings.pauseUntilTap) return ClockTick(state)
        val newPause = p1.pauseTimeRemainingMs - delta
        if (newPause <= 0) return ClockTick(advancePhase(state, settings).carryPhaseOvershoot(-newPause), phaseChangedFrom = p1)
        return ClockTick(state.copy(players = state.players.toMutableList().apply { this[0] = p1.copy(pauseTimeRemainingMs = newPause) }))
    }
    // Waiting for the tap that moves on to the next phase, or over: nothing runs.
    if (p1.isPhaseAwaitingTap || p1.isOutOfTime) return ClockTick(state)

    val currentPhase = s.phases.getOrNull(p1.currentPhaseIndex) ?: GamePhase()
    val newGlobal = state.globalTimeMs - delta
    if (newGlobal <= 0) {
        // The last phase of a game that does not loop has no next phase to wait for, so it ends the
        // game as auto-advance would -- finished, or flagged if the phase says so. It used to wait,
        // flagged, for a tap that could only finish it, and the finish then went unannounced. A
        // phase that flags on its end flags as its time runs out, not on the tap after.
        val isLastPhase = p1.currentPhaseIndex >= s.phases.size - 1 && !settings.loopPhases
        if (currentPhase.autoAdvance || isLastPhase || currentPhase.flagOnEnd) {
            return ClockTick(startPhaseTransition(state, settings).carryPhaseOvershoot(-newGlobal), phaseChangedFrom = p1)
        }
        val waiting = state.copy(globalTimeMs = 0, players = state.players.toMutableList().apply { this[0] = p1.copy(isPhaseAwaitingTap = true) })
        return ClockTick(waiting, phaseChangedFrom = p1)
    }
    // The cues read a player's clock, and the phase's is the table's: handed p1 as it stands they
    // would go silent, with every test still green.
    return ClockTick(state.copy(globalTimeMs = newGlobal), TickCue(p1.copy(timeRemainingMs = state.globalTimeMs), p1.copy(timeRemainingMs = newGlobal), 1))
}

/**
 * Pure post-move state transition (increments/resets/period-advances the mover after
 * [ChessTimerViewModel.startOrSwitch] records a move) for every mode driven by [applyPostMoveLogic].
 * Exposed at the top level for the same testability reason as [tickPlayer].
 */
internal fun computePostMoveState(state: ChessClockState, playerIndex: Int, timeSpentOnMove: Long, settings: ChessClockSettings, s: PlayerSettings): ChessClockState {
    val p = state.players[playerIndex - 1]
    val tempP = if (s.mode == TimerMode.MOVE_COUNTS_DOWN) {
        val next = (p.moveCount - 1).coerceAtLeast(0)
        p.copy(moveCount = next, isOutOfTime = next <= 0)
    } else {
        p.copy(moveCount = p.moveCount + 1)
    }

    // FAST_MOVE/TRANSFER updates two players (the mover resets to moveTimeMs, the opponent receives
    // the transferred time), so it can't fit the single-player `newP` slot below; handled as its own
    // early return. (Previously computed into a local `updatedPlayers` list that nothing ever read, so
    // the opponent's transferred time was silently discarded.)
    if (s.mode == TimerMode.FAST_MOVE && s.fastMoveMode == FastMoveType.TRANSFER) {
        val fb = settings.flagBehavior
        // The time goes to whoever moves next. Under FLAG that can be a player who has flagged:
        // they keep their turn and their clock stays at zero, so they are given nothing, and their
        // own press hands the player after them a move's time as anyone's would.
        val flaggedOut = { q: PlayerState -> fb == FlagBehavior.FLAG && q.isOutOfTime }
        val recipient = nextPlayerInTurn(playerIndex, state.players, settings.numberOfPlayers, fb) - 1
        // The next move gets the move time plus the time just spent. Cumulative keeps what the
        // player had left from their earlier moves on top of that, and the mover keeps what is left
        // of their own; not cumulative, what was left is lost. Both gave the time spent alone,
        // without the move time: not cumulative, a move answered in a second left the reply one
        // second to be played in.
        //
        // The clock a player starts with is their first move's time, not a reserve: until they have
        // moved, it is replaced, or cumulative would have given the second player two move times.
        // The recipient's move time, not the mover's: with settings per player a handicap of 10s
        // against 30s was handed across the table and reversed from the second move.
        val recipientSettings = if (settings.differentSettingsPerPlayer) when (recipient) { 0 -> settings.p1Custom; 1 -> settings.p2Custom; 2 -> settings.p3Custom; else -> settings.p4Custom } else settings.main
        val gift = recipientSettings.moveTimeMs + timeSpentOnMove
        val movedP = if (s.fastMoveTransferCumulative || flaggedOut(p)) tempP
            else tempP.copy(timeRemainingMs = s.moveTimeMs).let { if (p.isOverrun(fb)) it.copy(isNegative = false, isOutOfTime = false) else it }
        val newList = state.players.toMutableList().apply { this[playerIndex - 1] = movedP }
        if (recipient != playerIndex - 1 && !flaggedOut(state.players[recipient])) {
            val opponent = state.players[recipient]
            newList[recipient] = if (s.fastMoveTransferCumulative && opponent.moveCount > 0) opponent.credited(gift, fb)
                else opponent.copy(timeRemainingMs = gift).let { if (opponent.isOverrun(fb)) it.copy(isNegative = false, isOutOfTime = false) else it }
        }
        return state.copy(players = newList)
    }

    // Under FLAG a player who has flagged still takes their turn, and their press is only that: it
    // passes the clock on. Without this an increment, a fresh move time or a new period went onto a
    // clock that is out, and showed time on a face marked FLAGGED.
    if (settings.flagBehavior == FlagBehavior.FLAG && p.isOutOfTime && s.mode != TimerMode.MOVE_COUNTS_DOWN) {
        return state.copy(players = state.players.toMutableList().apply { this[playerIndex - 1] = tempP })
    }

    val newP = when (s.mode) {
        TimerMode.FISCHER -> tempP.withSignedTime(p.signedTimeMs(settings.flagBehavior) + if (p.hasBerserked) 0 else s.incrementMs, settings.flagBehavior)
        // The reveal ends with the move. It only ran down on the player's own turn, so what the
        // opponent's turn showed was the percentage, the very thing the mode hides.
        TimerMode.RANDOM, TimerMode.HIDDEN -> tempP.withSignedTime(p.signedTimeMs(settings.flagBehavior) + p.secondaryTimeMs, settings.flagBehavior).copy(revealTimeUntilMs = 0)
        TimerMode.BRONSTEIN -> tempP.withSignedTime(p.signedTimeMs(settings.flagBehavior) + timeSpentOnMove.coerceAtMost(s.incrementMs), settings.flagBehavior)
        // Every move starts a fresh allowance, and an overrun of the last one is over with it. The
        // reset restored the time and left isOutOfTime/isNegative set, so under NEGATIVE every
        // later turn counted up from -0:30 and the player could never flag again. Under REVERSE,
        // whose overrun has no isNegative to clear, it still did.
        TimerMode.MOVE_TIMER_STANDARD -> if (p.isOverrun(settings.flagBehavior)) tempP.copy(timeRemainingMs = s.moveTimeMs, isNegative = false, isOutOfTime = false) else tempP.copy(timeRemainingMs = s.moveTimeMs)
        // A fresh move clock; an overrun of the last one ends with it, and the player stays out
        // only if the total (or the shared pool) is gone too. REVERSE marks the overrun with the
        // flag alone, which no reset cleared: the player stayed FLAGGED on every later move. Once
        // the total is gone there is no move time left to give, and the next overrun counts from zero.
        TimerMode.MOVE_TIMER_GLOBAL, TimerMode.MOVE_TIMER_GLOBAL_SHARED -> when {
            p.isOverrun(settings.flagBehavior) ->
                if (p.secondaryTimeMs > 0) tempP.copy(timeRemainingMs = s.moveTimeMs, isNegative = false, isOutOfTime = false)
                else tempP.copy(timeRemainingMs = 0)
            else -> tempP.copy(timeRemainingMs = s.moveTimeMs)
        }
        // A fresh move clock. Under NEGATIVE and REVERSE play goes on past an empty reserve, so the
        // overrun ends with the move and the next one counts down again -- straight into a new
        // overrun at zero, the reserve being gone. Under FLAG the player stays out.
        TimerMode.MOVE_TIMER_OVERTIME ->
            if (p.isOutOfTime && (settings.flagBehavior == FlagBehavior.NEGATIVE || settings.flagBehavior == FlagBehavior.REVERSE))
                tempP.copy(timeRemainingMs = s.moveTimeMs, isOutOfTime = false, isNegative = false)
            else tempP.copy(timeRemainingMs = s.moveTimeMs)
        TimerMode.MOVE_TIMER_SAVE_CAP -> {
            // What is left of the pot at the moment of the press. SAVE_CAP is not named in
            // tickPlayer, so it burns through the generic branch as a single number: timeRemainingMs
            // is already moveTimeMs plus the bank, minus whatever this turn cost.
            //
            // That is why the bank must not be added again. It used to be -- `secondaryTimeMs +
            // timeRemainingMs` -- which re-credited the whole previous bank every move, so from the
            // second move on the bank grew by itself: with 30s moves and 10s spent, move two banked
            // 60s where 40s were left. The bank drove what the clock showed, so the player
            // watched a number that had stopped meaning anything.
            // Signed: under NEGATIVE an overrun is stored as a positive number, and this banked it
            // -- forty seconds on a thirty-second move started the next turn at 0:40.
            val carried = p.signedTimeMs(settings.flagBehavior).coerceAtLeast(0)
            // The cap is the ceiling on the clock as a whole, not on the bank alone: with 30s moves
            // and a 2:00 cap the clock stops at 2:00, never 2:30. A cap below the move time cannot
            // bind without handing the player less than one move, so it is floored there -- which
            // makes a cap of zero mean "save nothing", i.e. plain MOVE_TIMER_STANDARD.
            val cap = s.timeCapMs.coerceAtLeast(s.moveTimeMs)
            val newTotal = (s.moveTimeMs + carried).coerceAtMost(cap)
            val saved = tempP.copy(timeRemainingMs = newTotal, secondaryTimeMs = (newTotal - s.moveTimeMs).coerceAtLeast(0))
            if (p.isOverrun(settings.flagBehavior)) saved.copy(isNegative = false, isOutOfTime = false) else saved
        }
        // A move refills a period only for a player who still has one: after the last has run out,
        // under NEGATIVE, a move would otherwise hand a fresh period to someone already out.
        TimerMode.BYOYOMI_JAPANESE -> if (p.isInByoyomi && !p.isOutOfTime) tempP.copy(timeRemainingMs = s.byoyomiTimeMs) else tempP
        // A block is at least one move. A quota of 0 renewed the block on every move -- a full block
        // of time per move, for the rest of the game -- while the face read "MOVES: 0".
        TimerMode.BYOYOMI_CANADIAN -> if (p.isInByoyomi && !p.isOutOfTime) { val rem = p.movesRemainingInPeriod - 1; if (rem <= 0) tempP.copy(timeRemainingMs = s.byoyomiTimeMs, movesRemainingInPeriod = s.byoyomiPeriods.coerceAtLeast(1)) else tempP.copy(movesRemainingInPeriod = rem) } else tempP
        // The goal grows by the progression each block, and saturates: added as plain Ints, a large
        // progression wrapped it negative, and every move after renewed the block.
        TimerMode.BYOYOMI_PROGRESSIVE -> if (p.isInByoyomi && !p.isOutOfTime) { val rem = p.movesRemainingInPeriod - 1; if (rem <= 0) { val goal = (p.currentByoyomiMovesGoal.toLong() + s.byoyomiProgression).coerceIn(1, MAX_BYOYOMI_COUNT.toLong()).toInt(); tempP.copy(timeRemainingMs = s.byoyomiTimeMs, movesRemainingInPeriod = goal, currentByoyomiMovesGoal = goal) } else tempP.copy(movesRemainingInPeriod = rem) } else tempP
        TimerMode.FIDE_PERIODS -> {
            val currentPeriod = s.fidePeriods.getOrNull(p.currentPeriodIndex) ?: FidePeriod()
            // Signed, as for the increment modes: under NEGATIVE an overrun is stored positive.
            var nextTime = p.signedTimeMs(settings.flagBehavior)
            var periodIdx = p.currentPeriodIndex
            val flagged = p.hasFlagged
            var activePeriod = currentPeriod
            val moveTotal = fideMoveTotals(s.fidePeriods).getOrNull(p.currentPeriodIndex) ?: 0
            if (settings.forcedMoveCounter && moveTotal > 0 && tempP.moveCount >= moveTotal && p.currentPeriodIndex < s.fidePeriods.size - 1) {
                val nextIdx = p.currentPeriodIndex + 1
                val nextPeriod = s.fidePeriods[nextIdx]
                nextTime += nextPeriod.timeMs
                periodIdx = nextIdx
                // Not a flag: reaching the move count is how a period is meant to end. Setting
                // hasFlagged here put a red PERIOD FLAG under the clock of everyone who reached
                // move 40 with time to spare, for the rest of the game. Without the move counter
                // a period ends by running out, and tickPlayer still marks that one.
                activePeriod = nextPeriod
            }
            // The bonus is for the move to come, as a FIDE clock gives it: the DGT2500 adds it
            // "before each move from the start of the game", so the first is on the clock before
            // move 1 (createInitialState) and each press adds the one for the player's next move,
            // from the period that move is played in. It was added after each move instead, from
            // the period just finished, so the player was always one bonus short -- 90:00 rather
            // than 90:30 to start a 90' + 30s game -- and a bonus that begins with a period, as in
            // the DGT manual's "30 seconds from move 61", began a move late.
            if (activePeriod.isFischer) nextTime += activePeriod.incrementMs
            // Non-Fischer periods can optionally carry a per-move delay (US Chess Delay-style), reusing the
            // same generic delayRemainingMs mechanism US_DELAY uses. hasDelay distinguishes plain Sudden
            // Death (no delay) from US Delay -- both are non-Fischer, only the latter reads incrementMs.
            val nextDelay = if (!activePeriod.isFischer && activePeriod.hasDelay) activePeriod.incrementMs else 0L
            tempP.copy(currentPeriodIndex = periodIdx, hasFlagged = flagged, delayRemainingMs = nextDelay).withSignedTime(nextTime, settings.flagBehavior)
        }
        TimerMode.FAST_MOVE -> {
            // TRANSFER is handled above (needs to update the opponent too); only SHRINK/ACCELERATE reach here.
            if (s.fastMoveMode == FastMoveType.SHRINK) {
                // Each move starts a fresh allowance, so an overrun of the last one ends with it.
                val fresh = if (p.isOverrun(settings.flagBehavior)) tempP.copy(isNegative = false, isOutOfTime = false) else tempP
                // Staircase Down only shrinks: a floor set above it made the first move raise it.
                // Up only grows, to its ceiling, and a ceiling set below the time it starts at keeps
                // it there rather than bringing it down.
                val nextTurnStartTime = if (s.fastMoveShrinkGrows) {
                    (p.initialTotalTimeMs + s.fastMoveShrinkDecrementMs).coerceAtMost(maxOf(s.fastMoveShrinkFloorMs, p.initialTotalTimeMs))
                } else {
                    (p.initialTotalTimeMs - s.fastMoveShrinkDecrementMs).coerceAtLeast(minOf(s.fastMoveShrinkFloorMs, p.initialTotalTimeMs))
                }
                fresh.copy(timeRemainingMs = nextTurnStartTime, initialTotalTimeMs = nextTurnStartTime)
            } else {
                // ACCELERATE is one clock for the whole game, as Sudden Death is: nothing is
                // refilled, and an overrun stands. It refilled to the initial time on every move,
                // which made it a move timer. What starts again is the acceleration, measured from
                // here: the clock as the player's next move will find it.
                tempP.copy(initialTotalTimeMs = p.timeRemainingMs)
            }
        }
        else -> tempP
    }
    val newList = state.players.toMutableList().apply { this[playerIndex - 1] = newP }
    // A move count has no overrun to play on into, which is all NEGATIVE and REVERSE keep a flag from
    // ending the game for. So it never ended: the counter stayed at 0, "out of time", and the clocks
    // went on being passed. Over for the table, as [isGameOver] takes it for a run of phases.
    //
    // Over once every player has played their moves, and not before: ended as the first reached
    // zero, the others were a move short -- the one who moves second never played their last. Only
    // FLAG waited for them.
    //
    // And nobody is marked out before that, under any flag behaviour: all are, together, with the
    // last move. Only FREEZE held the mark back -- it ends a game at the first clock out -- and under
    // the three others the first to finish stood out of time while the rest played on: with no
    // first flag on record that reads as flagged, so their face took the loss colour and FLAGGED,
    // and TalkBack said out of time, for having played their moves.
    if (s.mode != TimerMode.MOVE_COUNTS_DOWN) return state.copy(players = newList)
    val seats = settings.numberOfPlayers.coerceIn(1, newList.size)
    val allPlayed = newList.take(seats).all { it.moveCount <= 0 }
    val players = newList.mapIndexed { i, q -> if (i < seats) q.copy(isOutOfTime = allPlayed) else q }
    return state.copy(players = players, phasesFinished = state.phasesFinished || allPlayed)
}

/**
 * How long until a clock reading [remainingMs] shows its next second, for a face that shows nothing
 * finer: the E Ink build's, minutes and seconds. It ticked every 100ms like the phone, ten wake-ups a
 * second to redraw a reading that changes once, on a device that lives on its battery. The time is
 * taken from the difference between two readings, so a slower tick counts the same; and the flag
 * falls on a second's edge, so it is not late for it.
 *
 * A millisecond past the edge, where the face shows whole seconds rounded down: at 4.000 it still
 * reads 0:04, and 0:03 only from 3.999. Never less than [MIN_WHOLE_SECOND_TICK_MS], so a tick that
 * lands just short of an edge does not ask for it again at once.
 *
 * On the edge itself where the face rounds up ([roundsUp], see [wholeSecondsShown]): 0:04 from
 * 4.000 down to 3.001, and 0:03 at 3.000.
 */
internal fun wholeSecondTickMs(remainingMs: Long, countsUp: Boolean = remainingMs <= 0, roundsUp: Boolean = false): Long {
    val intoSecond = kotlin.math.abs(remainingMs) % 1000
    if (roundsUp && !countsUp) return (if (intoSecond == 0L) 1000L else intoSecond).coerceIn(MIN_WHOLE_SECOND_TICK_MS, 1000L)
    // Counting down, the next reading is just under this second's start; an overrun counts up.
    // Told, and not read off the sign: an overrun is stored as a positive time, so the sign never
    // said so. Nothing asks for an overrun's tick today; the default is what a negative reading meant.
    val toNextReading = if (!countsUp) intoSecond + 1 else 1000 - intoSecond
    return toNextReading.coerceIn(MIN_WHOLE_SECOND_TICK_MS, 1000L)
}

private const val MIN_WHOLE_SECOND_TICK_MS = 20L

/**
 * The events a game comes back with from a save taken at [savedAt], with [eventCount] events in its
 * log then, whose clock ran on [ranOnMs] after it: those up to the save, by position, and of those
 * after it the ones within the run-on -- a flag that fell in it, a period that began.
 *
 * By position, because the events' times are the wall clock's and the clock itself is not. A phone
 * whose time was put back during a game -- the network's correction, or by hand -- stamped the next
 * save earlier than moves already played, and a resume cut those moves from the log and the PGN
 * while the clocks kept them. A save older than the count is cut by time, as it was.
 */
internal fun eventsUpToSave(events: List<GameEvent>, eventCount: Int?, savedAt: Long, ranOnMs: Long): List<GameEvent> {
    val inRunOn = { e: GameEvent -> e.timestamp <= savedAt + ranOnMs }
    if (eventCount == null || eventCount < 0) return events.filter(inRunOn)
    return events.take(eventCount) + events.drop(eventCount).filter(inRunOn)
}

/**
 * The seconds a face with nothing finer shows for [remainingMs]: rounded up, as a clock on a table
 * reads. Rounded down, the E Ink face showed 9:59 twenty milliseconds into a ten-minute game, and
 * 0:00 for the whole last second of a clock that was still running -- a press in that second is a
 * move, and in Fischer took the reading from 0:00 to 0:10 -- with the flag's mark a second behind
 * the zeros. The phone shows tenths under ten seconds and has no such second.
 */
fun wholeSecondsShown(remainingMs: Long): Long = if (remainingMs <= 0) 0 else (remainingMs + 999) / 1000

/**
 * Whether the phone's face, with [player] on the move in [mode] and reading [displayedMs], shows
 * nothing that changes more often than once a second -- so that the clock may tick on the second's
 * edge, as the E Ink build's does, rather than ten times a second.
 *
 * Ten ticks a second recomposed the whole clock screen ten times to redraw it once: measured, 3 to
 * 4 % of a core for the length of a game, against next to nothing. The time itself is taken from
 * the difference between two readings, so it is as exact at either rate.
 *
 * Only where one clock counts down in whole seconds and nothing else moves:
 * - not while tenths are on screen, which [ChessClockSettings.showsTenthsAt] decides -- under ten
 *   seconds by default, so the last seconds tick as they always did;
 * - not during a delay, which the face counts to a tenth;
 * - not past zero, where an overrun counts the other way;
 * - and only in the modes below. The others move two clocks at once (Hourglass, Gong, the shared
 *   and global move timers, whose second clock would lag), run at a rate of their own (Fast Move),
 *   or show the table's clock (Chronos, Phases).
 */
internal fun ticksOnTheSecond(mode: TimerMode, player: PlayerState, settings: ChessClockSettings, displayedMs: Long): Boolean {
    if (player.isOutOfTime || player.delayRemainingMs > 0) return false
    if (settings.showsTenthsAt(kotlin.math.abs(displayedMs))) return false
    return when (mode) {
        TimerMode.SUDDEN_DEATH, TimerMode.FISCHER, TimerMode.BRONSTEIN, TimerMode.US_DELAY,
        TimerMode.MOVE_TIMER_STANDARD,
        TimerMode.BYOYOMI_JAPANESE, TimerMode.BYOYOMI_CANADIAN, TimerMode.BYOYOMI_PROGRESSIVE,
        TimerMode.FIDE_PERIODS -> true
        else -> false
    }
}
