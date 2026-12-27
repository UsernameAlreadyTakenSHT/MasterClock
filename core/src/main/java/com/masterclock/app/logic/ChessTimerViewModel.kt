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

@Serializable
data class PlayerStateProxy(
    val timeRemainingMs: Long,
    val secondaryTimeMs: Long = 0,
    val delayRemainingMs: Long = 0,
    val isOutOfTime: Boolean = false,
    val isNegative: Boolean = false,
    val isInByoyomi: Boolean = false,
    val byoyomiPeriodsRemaining: Int = 0,
    val movesRemainingInPeriod: Int = 0,
    val currentByoyomiMovesGoal: Int = 0,
    val moveCount: Int = 0,
    val currentPeriodIndex: Int = 0,
    val hasFlagged: Boolean = false,
    val currentPhaseIndex: Int = 0,
    val isInInterPhasePause: Boolean = false,
    val pauseTimeRemainingMs: Long = 0,
    val revealTimeUntilMs: Long = 0,
    val lastRevealPercentage: Int = 101,
    val initialTotalTimeMs: Long = 0,
    val isGongReflectionPhase: Boolean = true,
    // See PlayerState.isPhaseAwaitingTap. False in snapshots older than the field, which stored a
    // phase waiting for its tap as out of time.
    val isPhaseAwaitingTap: Boolean = false,
    val hasBerserked: Boolean = false,
)

@Serializable
data class ChessClockStateProxy(
    val players: List<PlayerStateProxy>,
    val activePlayer: Int? = null,
    val isPaused: Boolean = true,
    val cycleCount: Int = 1,
    val globalTimeMs: Long = 0,
    val isArbitreMode: Boolean = false,
    val firstToFlag: Int? = null,
    // Which stored game this clock belongs to, so that resuming it goes on writing that game rather
    // than starting a new one whose "starting" times are the ones it had mid-game. Only the
    // autosave sets it; null in snapshots older than the field, which then resume as before.
    val gameLogId: String? = null,
    // How long the move in progress had been running. Resuming started the move's clock from
    // zero, so Bronstein credited only what was spent after the interruption -- and the logged
    // time for that move lost everything before it.
    val moveElapsedMs: Long = 0,
    // When the save was taken, on the elapsed-time clock: what its alive mark is measured from, to
    // run the clock on to the moment it was last known running. See AliveMark. Zero in saves older
    // than the field, which come back as they were saved.
    val savedAtElapsedMs: Long = 0,
    // See ChessClockState.phasesFinished. False in snapshots older than the field: a finished
    // PHASES game saved by them comes back reading as flagged, as it did when it was saved.
    val phasesFinished: Boolean = false,
    // How many events the game's log held when this was saved; see eventsUpToSave. Null in saves
    // older than the field, which are cut by time as they were.
    val logEventCount: Int? = null,
)

fun PlayerState.toProxy() = PlayerStateProxy(
    timeRemainingMs, secondaryTimeMs, delayRemainingMs, isOutOfTime, isNegative, isInByoyomi,
    byoyomiPeriodsRemaining, movesRemainingInPeriod, currentByoyomiMovesGoal, moveCount,
    currentPeriodIndex, hasFlagged, currentPhaseIndex, isInInterPhasePause,
    pauseTimeRemainingMs, revealTimeUntilMs, lastRevealPercentage, initialTotalTimeMs, isGongReflectionPhase,
    isPhaseAwaitingTap, hasBerserked,
)

fun PlayerStateProxy.toState() = PlayerState(
    timeRemainingMs, secondaryTimeMs, delayRemainingMs, isOutOfTime, isNegative, isInByoyomi,
    byoyomiPeriodsRemaining, movesRemainingInPeriod, currentByoyomiMovesGoal, moveCount,
    currentPeriodIndex, hasFlagged, currentPhaseIndex, isInInterPhasePause,
    pauseTimeRemainingMs, revealTimeUntilMs, lastRevealPercentage, initialTotalTimeMs, isGongReflectionPhase,
    isPhaseAwaitingTap, hasBerserked,
)

fun ChessClockState.toProxy() = ChessClockStateProxy(
    players.map { it.toProxy() }, activePlayer, isPaused, cycleCount, globalTimeMs, isArbitreMode, firstToFlag,
    phasesFinished = phasesFinished,
)

fun ChessClockStateProxy.toState() = ChessClockState(
    players.map { it.toState() }, activePlayer, isPaused, cycleCount, globalTimeMs, isArbitreMode, firstToFlag,
    phasesFinished = phasesFinished,
)

@Serializable
enum class TimerMode {
    SUDDEN_DEATH, FISCHER, BRONSTEIN, US_DELAY,
    MOVE_TIMER_STANDARD, MOVE_TIMER_SAVE_CAP, MOVE_TIMER_OVERTIME, MOVE_TIMER_GLOBAL, MOVE_TIMER_SHARED, MOVE_TIMER_GLOBAL_SHARED,
    HOURGLASS, BYOYOMI_JAPANESE, BYOYOMI_CANADIAN, BYOYOMI_PROGRESSIVE,
    CHRONO_COUNTDOWN, CHRONO_COUNTUP, MOVE_COUNTS_UP, MOVE_COUNTS_DOWN,
    FIDE_PERIODS, PHASES, RANDOM, HIDDEN, GONG, FAST_MOVE;

    /**
     * The modes that run one clock for the whole table: a single move time, and in Global Shared a
     * single reserve, that every player draws on in turn, and the single clock of PHASES. Per-player
     * settings have nothing to give them. The shared modes read the move time from whoever was on
     * the clock, so player 2's setting timed player 3's turn and a reserve set per player was
     * ignored outright; PHASES ran player 1's phases while the screen went by the main settings and
     * player 2's phase editor changed nothing. CHRONO's clock is the table's too, timed from player
     * 1's settings, and player 2's were never read. They are turned off for these modes; see
     * [wholeTableSettings].
     */
    val isWholeTable: Boolean get() = this == MOVE_TIMER_SHARED || this == MOVE_TIMER_GLOBAL_SHARED || this == PHASES ||
        this == CHRONO_COUNTDOWN || this == CHRONO_COUNTUP
}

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
    new.isInByoyomi && !old.isInByoyomi -> ByoyomiPassage.Entered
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

@Serializable
enum class FlagBehavior { FREEZE, FLAG, NEGATIVE, REVERSE }
@Serializable
/**
 * The app's theme. BLACK is the dark theme with a black of zero instead of Material's near-black: on an
 * OLED screen a black pixel is switched off. A fourth choice beside the three rather than a switch under
 * them, and AUTO follows the system into the ordinary dark: one setting to read, not two. Stored by name,
 * so the order here is only the order of the buttons.
 */
enum class AppThemeMode { LIGHT, DARK, BLACK, AUTO }

/**
 * The colours the interface is drawn in -- not the clock's two sides, which are the player's own.
 * [BLUE] is the app's palette, the same on every phone. [VIOLET] is Material's, which phones before
 * Android 12 used to get. [DYNAMIC] is the wallpaper's, which Android 12 and later can give and
 * which every such phone used to get, asked or not: the app had no look of its own from one phone
 * to the next. Where there are none to give, [DYNAMIC] is not offered and draws as [BLUE].
 */
@Serializable
enum class AppColors { BLUE, VIOLET, DYNAMIC }

/**
 * How large the digits of a one- or two-player clock are drawn. [SMALL] is what they always were,
 * 64sp, which leaves "10:00" across less than half of a phone's width. [LARGE] is 96sp, near the
 * shared clock and Phases, which stood at 100sp on the same screen. [FIT] grows each reading until
 * it fills its face, so it is the largest of the three -- and the one whose size changes as a
 * reading gains or loses a unit, at the hour and when the tenths come in. That is why it is a
 * choice and not the rule. Three and four players, the shared clock and Phases keep their own sizes.
 */
@Serializable
enum class DigitSize { SMALL, LARGE, FIT }

/** The size [this] starts from, in sp. [DigitSize.FIT] starts from the large one and is then fitted. */
fun DigitSize.twoPlayerSp(): Int = if (this == DigitSize.SMALL) 64 else 96

/**
 * The font the app is drawn in, text and clock alike. [SYSTEM] is what each build always drew:
 * the device's own on the phone, with its monospace for the clock; Mudita's Lato on E Ink. The
 * two Noto faces ship with the app and have the whole of Latin, Greek and Cyrillic.
 */
@Serializable
enum class AppFont { SYSTEM, NOTO_SANS, NOTO_SANS_MONO }

/**
 * How wide each unit of a clock reading is written.
 *
 * Orthogonal to [ChessClockSettings.alwaysShowHours] and [ChessClockSettings.alwaysShowMinutes]:
 * those decide which units appear at all, this decides how each one is spelled. With hours forced
 * on at nine minutes past, the three give "00:09:08", "0:09:08" and "0:9:8".
 *
 * MINIMAL is the only one whose width changes as the clock runs -- 10 seconds is two characters
 * and 9 is one -- so the reading shifts on every crossing. That is the point of offering it, not
 * an oversight.
 */
enum class TimePadding {
    /** Every unit two digits: 01:09:08. */
    FULL,

    /** Leading unit as-is, the rest padded: 1:09:08. The usual clock convention. */
    STANDARD,

    /** Nothing padded: 1:9:8. */
    MINIMAL,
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
@Serializable
enum class BeepCountdownThreshold { OFF, THREE_SEC, TEN_SEC }
@Serializable
enum class LogDurationLimit { ONE_DAY, ONE_WEEK, ONE_MONTH, SIX_MONTHS, ONE_YEAR, INFINITE }
@Serializable
enum class MultiPlayerLayout { BALANCED, INVERTED }

@Serializable
data class GamePhase(
    val name: String = "",
    val timeMs: Long = 300_000,
    val autoAdvance: Boolean = true,
    val flagOnEnd: Boolean = false,
)

@Serializable
data class FidePeriod(
    val timeMs: Long = 5400_000,
    val incrementMs: Long = 30_000,
    val movesToNext: Int = 40,
    val isFischer: Boolean = true,
    val hasDelay: Boolean = false,
)

@Serializable
data class PlayerSettings(
    val initialTimeMs: Long = 600_000,
    val moveTimeMs: Long = 30_000,
    val incrementMs: Long = 10_000,
    val timeCapMs: Long = 120_000,
    val mode: TimerMode = TimerMode.SUDDEN_DEATH,
    val byoyomiPeriods: Int = 5,
    val byoyomiTimeMs: Long = 30_000,
    val byoyomiProgression: Int = 5,
    val maxMoves: Int = 20,
    // No move count: it is the last period, which has none to reach, and the editor read 40.
    val fidePeriods: List<FidePeriod> = listOf(FidePeriod(movesToNext = 0)),
    val phases: List<GamePhase> = listOf(GamePhase()),
    val randomMinTimeMs: Long = 60_000,
    val randomMaxTimeMs: Long = 600_000,
    val randomMinIncMs: Long = 0,
    val randomMaxIncMs: Long = 10_000,
    val roundedTime: Boolean = true,
    val showHiddenPercentages: Boolean = true,
    val gongSimultaneous: Boolean = false,
    val gongReflectionMs: Long = 10_000,
    val gongMoveMs: Long = 2000,
    
    // Fast Move settings
    val fastMoveMode: FastMoveType = FastMoveType.ACCELERATE,
    val fastMoveGracePeriodMs: Long = 5000,
    val fastMoveFastPeriodMs: Long = 20_000,
    val fastMoveAccelRate: Float = 0.5f,
    val fastMoveFullAccelRate: Float = 2.0f,
    val fastMoveShrinkDecrementMs: Long = 10_000,
    val fastMoveShrinkFloorMs: Long = 5000,
    val fastMoveTransferCumulative: Boolean = true,
    /**
     * Staircase Up: the move time grows by [fastMoveShrinkDecrementMs] at each move, up to
     * [fastMoveShrinkFloorMs], which is then a ceiling. Staircase is stored as Fast Move's SHRINK, as
     * it was before it was a mode of its own, so presets, backups and older versions read it as it
     * always was; an older version reads Up as Down, rather than failing the file.
     */
    val fastMoveShrinkGrows: Boolean = false,
)

/** Whether [this] is the Staircase mode, which is stored as Fast Move's SHRINK; see [fastMoveShrinkGrows]. */
val PlayerSettings.isStaircase: Boolean get() = mode == TimerMode.FAST_MOVE && fastMoveMode == FastMoveType.SHRINK

/** The mode's name as the settings show it: Staircase apart from Fast Move, whose variant it is stored as. */
fun PlayerSettings.modeName(): String = if (isStaircase) "Staircase" else mode.displayName()

@Serializable
enum class FastMoveType { ACCELERATE, SHRINK, TRANSFER }

@Serializable
enum class GameType {
    CHESS,
    DRAUGHTS,

    /**
     * Hidden from the game picker for now; see [GameType.isOfferable].
     *
     * Nothing about shogi is removed -- the KIF export, the rules document and the spoken labels
     * all stay, so a game already recorded as shogi still opens and still exports. It is only
     * withdrawn from the choices offered, because the electronic-board work that surrounds that
     * picker has no shogi to offer: no manufacturer makes a shogi board, and no protocol here
     * speaks one.
     */
    SHOGI;

    /**
     * Whether this game can be picked.
     *
     * A game already set stays offered even when withdrawn, or anyone who had chosen it would be
     * unable to see what they had chosen, let alone change it.
     */
    fun isOfferable(current: GameType): Boolean = this != SHOGI || current == SHOGI
}

@Serializable
enum class ClockOrientation { VERTICAL, HORIZONTAL_LEFT, HORIZONTAL_RIGHT }

@Serializable
enum class NotebookNoteType { TEXT, DRAWING, VOICE, IMAGE, VIDEO, BOARD }

@Serializable
data class DrawingPath(
    val points: List<Pair<Float, Float>> = emptyList(),
    val color: Long = 0xFF000000,
    val strokeWidth: Float = 5f,
    val isEraser: Boolean = false,
    /**
     * A [DrawingShape], drawn from its first point to its last; [DrawingShape.FREE] for a stroke of
     * the finger. A number rather than an enum, so that a shape a later version adds reads here as a
     * line between its two points instead of failing the whole settings file.
     */
    val shape: Int = DrawingShape.FREE,
    /** What a [DrawingShape.PIECE] is: one of [DRAWING_PIECES]. Empty for anything else. */
    val label: String = "",
)

@Serializable
data class NotebookNote(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String = "New Note",
    val content: String = "",
    @EncodeDefault val timestamp: Long = System.currentTimeMillis(),
    val type: NotebookNoteType = NotebookNoteType.TEXT,
    val audioPath: String? = null,
    val audioDurationMs: Long = 0,
    val drawingPaths: List<DrawingPath> = emptyList(),
    /**
     * The size of the canvas [drawingPaths] were drawn on, in its pixels, or zero for a drawing from
     * before it was kept. The strokes are that canvas's own coordinates: opened on a screen of another
     * size -- a backup restored on a tablet -- they were drawn as they stood, off to a corner or cut
     * at the edge. See [drawingScale].
     */
    val drawingWidth: Float = 0f,
    val drawingHeight: Float = 0f,
    val imagePath: String? = null,
    val videoPath: String? = null,
    val boardPosition: List<String> = List(64) { "" },
    val boardVariant: BoardNoteVariant = BoardNoteVariant.CHESS,
    /**
     * A drawing drawn over a board: [boardPosition] and [boardVariant], copied from a board note,
     * shown under its strokes. A drawing over a photo has [imagePath] instead, its own copy, which
     * import, backup and deletion already treat as they do a photo note's. Both are a drawing's
     * fields used for its background, so that a background needs nothing new from any of them.
     */
    val drawingBoard: Boolean = false,
    /**
     * A text note's formatting, beside its [content]; see [NoteSpan]. [richFormat] is false for a
     * note written before, whose content still carries the old markers and is converted when it is
     * read; see [richTextOf].
     */
    val richSpans: List<NoteSpan> = emptyList(),
    val richFormat: Boolean = false,
)

/**
 * Which board a board note draws.
 *
 * Notes written before this existed have no variant stored and no geometry other than eight by
 * eight, so chess is the default and they keep working untouched -- the events blob is read with
 * unknown keys ignored, and a missing one falls back here.
 *
 * Draughts pieces use the letters the open board protocol settled on: `m`/`M` for men, `d`/`D` for
 * dames, lower case for black. Reusing them means one vocabulary across the app rather than a
 * second one invented for the notebook.
 */
@Serializable
enum class BoardNoteVariant(val side: Int) {
    CHESS(8),

    /** International draughts, and the default when draughts is picked: ten by ten. */
    DRAUGHTS_INTERNATIONAL(10),

    /** Russian, Brazilian and English draughts, all played on eight by eight. */
    DRAUGHTS_SMALL(8);

    val squareCount: Int get() = side * side

    val isDraughts: Boolean get() = this != CHESS
}

@Serializable
data class ChessClockSettings(
    val gameType: GameType = GameType.CHESS,
    val main: PlayerSettings = PlayerSettings(),
    val p1Custom: PlayerSettings = PlayerSettings(),
    val p2Custom: PlayerSettings = PlayerSettings(),
    val p3Custom: PlayerSettings = PlayerSettings(),
    val p4Custom: PlayerSettings = PlayerSettings(),
    val differentSettingsPerPlayer: Boolean = false,
    val numberOfPlayers: Int = 2,
    val multiPlayerLayout: MultiPlayerLayout = MultiPlayerLayout.BALANCED,
    val playerMapping: List<Int> = listOf(1, 2, 3, 4),
    
    val isOneForAll: Boolean = true,
    val flagBehavior: FlagBehavior = FlagBehavior.FREEZE,
    /**
     * How far a clock may run past zero under NEGATIVE and REVERSE; zero is no limit. At the cap
     * the clock stops and play goes on: see [capOverrun]. It means nothing under FREEZE and FLAG,
     * where a clock stops at zero.
     */
    val flagCapMs: Long = 0,
    val confirmReset: Boolean = true,
    val fischerFideFirstMove: Boolean = false,
    /** Lets a player go Berserk before their first move; see [goBerserk]. */
    val allowBerserk: Boolean = false,
    val forcedMoveCounter: Boolean = true,
    val triggerOnPress: Boolean = true,
    val pauseOnBackground: Boolean = true,
    /** With [pauseOnBackground] off, a foreground service keeps the game alive; see [runsInBackground]. */
    val keepRunningInBackground: Boolean = false,

    val alwaysShowHours: Boolean = false,
    val alwaysShowMinutes: Boolean = true,
    val timePadding: TimePadding = TimePadding.FULL,
    val showTenthsThresholdMs: Long = 10_000,
    val forceScreenOn: Boolean = true,
    val showCurrentPeriod: Boolean = true,
    val alwaysShowMoveCount: Boolean = false,
    val themeMode: AppThemeMode = AppThemeMode.AUTO,
    val appFont: AppFont = AppFont.SYSTEM,
    val appColors: AppColors = AppColors.BLUE,
    val digitSize: DigitSize = DigitSize.LARGE,
    val flashOnLowTime: Boolean = false,
    val clockOrientation: ClockOrientation = ClockOrientation.VERTICAL,
    val showHundredths: Boolean = false,
    val showHundredthsOnlyUnder10s: Boolean = false,
    val activePlayerSideBigger: Boolean = false,
    val autoSwitchOnBoardMove: Boolean = false,
    val forceFullBrightness: Boolean = false,
    val fullscreenMode: Boolean = false,

    // Audio - Default OFF for Mindful Zen start
    val hapticFeedback: Boolean = false,
    val playSwitchSound: Boolean = false,
    /** A tick and a tock, one a second, while a clock runs; see [metronomeSound]. */
    val tickTock: Boolean = false,
    val voiceAnnouncementsEnabled: Boolean = false,
    /** A Japanese byoyomi period read aloud as a shogi timekeeper reads it; see [byoyomiCall]. */
    val spokenByoyomi: Boolean = false,
    val beepThreshold: BeepCountdownThreshold = BeepCountdownThreshold.OFF,
    val tripleBeepTimeUp: Boolean = false,
    val hapticCountdownThreshold: BeepCountdownThreshold = BeepCountdownThreshold.OFF,
    val audioOutputMedia: Boolean = true, // Default to Media stream
    val soundsVolume: Float = 0.7f,
    val voiceVolume: Float = 0.7f,

    // Custom Sounds (URIs)
    val customGongUri: String? = null,
    val customBeepUri: String? = null,
    val customFinalBeepUri: String? = null,
    val customSwitchUri: String? = null,

    // Display Colors (ARGB)
    val activeColor: Long = 0xFF4CAF50,
    val inactiveColor: Long = 0xFF9E9E9E,
    val activeTextColor: Long = 0xFFFFFFFF,
    val inactiveTextColor: Long = 0xFFFFFFFF,
    val secondaryTextColor: Long = 0xFFFFFFFF, // Default to white
    val alertTextColor: Long = 0xFFFFFFFF,    // White for critical alerts
    val lossColor: Long = 0xFFF44336,          // Red for loss
    val reflectionColor: Long = 0xFF2196F3,    // Default to blue for Gong reflection
    val eInkDarkMode: Boolean = false,         // E-Ink Color Reversal

    // Logs
    val logHistoryLimit: Int = 100,
    val logDurationLimit: LogDurationLimit = LogDurationLimit.INFINITE,
    
    val loopPhases: Boolean = false,
    // When true, a manual tap can advance/skip the current phase early (before its own timer
    // expires), on top of the normal auto/manual advance rules.
    val allowPhaseSkip: Boolean = false,
    val pauseBetweenPhasesMs: Long = 0,
    // The pause between phases lasts until a tap rather than for pauseBetweenPhasesMs: for a
    // break whose length nobody can know beforehand.
    val pauseUntilTap: Boolean = false,
    val notebookNotes: List<NotebookNote> = emptyList()
)

/** A time control the player saved themselves, listed alongside the built-in presets. */
@Serializable
data class SavedPreset(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String,
    @EncodeDefault val createdAt: Long = System.currentTimeMillis(),
    val settings: ChessClockSettings,
)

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

@Serializable
data class GameEvent(
    // Always written, here and on the four other times that default to "now". A field equal to its
    // default is left out of what is stored, and for a default that is not a constant "equal" is
    // worked out again at the moment of writing: an event written in the millisecond it was made
    // had no time, and read back as the time of reading. That is the last move before the app is
    // killed -- which a resume then took for one made after the save and cut from the log -- and
    // a note, a preset or a result whose date moved at each launch and doubled on a re-import.
    @EncodeDefault val timestamp: Long = System.currentTimeMillis(),
    val eventType: String,
    val playerIndex: Int? = null,
    val timeRemainingMs: Long? = null,
    val moveCount: Int? = null,
    val detail: String? = null,
    val moveNotation: String? = null, // For PGN (e.g., "e2e4")
    /**
     * Wall-clock time the player actually spent on this move.
     *
     * Only set on MOVE events, and only on games recorded from v0.8.13 onwards -- [moveDurations]
     * falls back to timestamp differences for older logs. Adding it here needs no Room migration
     * because events live in a JSON blob read with ignoreUnknownKeys.
     */
    val timeSpentMs: Long? = null
)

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

@Serializable
data class GameLog(
    val id: String = java.util.UUID.randomUUID().toString(),
    @EncodeDefault val startTime: Long = System.currentTimeMillis(),
    val settings: ChessClockSettings,
    val events: List<GameEvent> = emptyList(),
    val initialPlayerStates: List<PlayerStateProxy> = emptyList(), // Store actual starting times
    /** Arrived in an import; the history trim removes these before the player's own games. */
    val imported: Boolean = false,
)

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

@Serializable
data class SharePackage(
    val settings: ChessClockSettings,
    val logs: List<GameLog>? = null,
    val scoreboard: ScoreboardSession? = null,
    // Only a full backup carries these two; a settings file or QR code leaves them null.
    val customPresets: List<SavedPreset>? = null,
    val omniSettings: OmniSettings? = null,
)

/** Everything an export writes, as one consistent read; see [ChessTimerViewModel.exportSnapshot]. */
data class ExportSnapshot(
    val settings: ChessClockSettings,
    val logs: List<GameLog>,
    val scoreboard: ScoreboardSession,
    val presets: List<SavedPreset>,
)

@Serializable
data class ScoreboardGame(
    val id: String = java.util.UUID.randomUUID().toString(),
    val result: String = "",
    @EncodeDefault val timestamp: Long = System.currentTimeMillis()
)

/**
 * The scoreboard's two names are empty until typed: the screen shows each field's own label, "Player
 * 1" in the app's language, where a name would be. They defaulted to the English "Player 1" and
 * "Player 2", which every language showed as typed text; see [OLD_DEFAULT_PLAYER_NAMES].
 */
@Serializable
data class ScoreboardSession(
    val id: String = java.util.UUID.randomUUID().toString(),
    val player1Name: String = "",
    val player2Name: String = "",
    val games: List<ScoreboardGame> = emptyList()
)

data class PlayerState(
    val timeRemainingMs: Long,
    val secondaryTimeMs: Long = 0,
    val delayRemainingMs: Long = 0,
    val isOutOfTime: Boolean = false,
    val isNegative: Boolean = false,
    val isInByoyomi: Boolean = false,
    val byoyomiPeriodsRemaining: Int = 0,
    val movesRemainingInPeriod: Int = 0,
    val currentByoyomiMovesGoal: Int = 0,
    val moveCount: Int = 0,
    val currentPeriodIndex: Int = 0,
    val hasFlagged: Boolean = false,
    val currentPhaseIndex: Int = 0,
    val isInInterPhasePause: Boolean = false,
    val pauseTimeRemainingMs: Long = 0,
    val revealTimeUntilMs: Long = 0,
    val lastRevealPercentage: Int = 101, // Start higher than any threshold
    val initialTotalTimeMs: Long = 0,
    val isGongReflectionPhase: Boolean = true,
    /**
     * PHASES: this phase's time is up, it does not advance on its own, and the clock waits for a
     * tap to move on. It used to be told apart by isOutOfTime alone, so a phase merely waiting was
     * a flag to everything that reads one -- the triple beep, "time is up" spoken, a FLAG in the
     * log, the loss colour -- and under FREEZE the button that was to move it on was disabled,
     * leaving Reset as the only way out of the game.
     */
    val isPhaseAwaitingTap: Boolean = false,
    /** Gave up half their time and their increment before their first move; see [goBerserk]. */
    val hasBerserked: Boolean = false,
    /**
     * The fraction of a millisecond Accelerate has yet to take. A clock counts whole milliseconds and
     * each tick's share was cut off, so a rate of 15% lost 7% of itself at the slow tick, 11.5 becoming
     * 11 lost a third at the fast one, and the finer the clock the less it accelerated. Not saved:
     * under a millisecond is not worth an autosave field.
     */
    val accelCarryMs: Double = 0.0,
)

data class ChessClockState(
    val players: List<PlayerState>,
    val activePlayer: Int? = null, // 1-based index
    val isPaused: Boolean = true,
    val cycleCount: Int = 1,
    val globalTimeMs: Long = 0,
    val isArbitreMode: Boolean = false,
    val firstToFlag: Int? = null,
    /**
     * A PHASES game that ran through its last phase, with no flag set on that phase: it is over,
     * but nobody lost. Player 1 is still marked out of time, so everything that stops a finished
     * game stops this one; this only changes what the game is called. It read "FLAGGED" in loss
     * colour and the voice said time was up, which is what [GamePhase.flagOnEnd] is there to mean.
     */
    val phasesFinished: Boolean = false,
)

/**
 * Imported settings (QR / JSON / ZIP share packages) come from an untrusted source and must never
 * be trusted with raw file paths or note ids: [NotebookNote.id] feeds a `contains(id)` file filter
 * on delete (an empty/crafted id can match every file in `filesDir`), and audioPath/imagePath/
 * videoPath/custom*Uri are read and written to directly.
 */
private fun sanitizeImportedSettings(
    context: android.content.Context,
    settings: ChessClockSettings,
    grants: Set<String> = persistedReadGrants(context),
): ChessClockSettings =
    sanitizeSettings(context, settings, freshNoteIds = true, grants = grants)

/**
 * Re-checks settings that were read back from DataStore, rather than ones arriving from outside.
 *
 * Every guard above ran on `isImport = true` and nowhere else, so all of them were doors with no
 * room behind them: an import that landed before the guard existed was persisted, and the app read
 * it straight back into [_settings] on every launch afterwards without looking at it again. The
 * v0.8.29 fix for the note that aims the notebook's shredder at `settings.preferences_pb` therefore
 * protected clean installs and did nothing at all for an install that already carried the payload.
 *
 * Note ids are the one thing that must survive: they are what the notebook's own files are named
 * after, so regenerating them on read would orphan every recording and photo on every launch.
 * Everything else here is idempotent, which is what makes it safe to run each time.
 */
private fun sanitizeStoredSettings(context: android.content.Context, settings: ChessClockSettings): ChessClockSettings =
    sanitizeSettings(context, settings, freshNoteIds = false)

/**
 * The number of players settings from outside the app are kept with: two to four, which is all the
 * clock offers. It was one to four, and a file edited by hand to 0 or 1 gave a game for one player
 * under the two faces the screen draws whatever the count.
 */
internal fun playerCountKept(numberOfPlayers: Int): Int = numberOfPlayers.coerceIn(2, 4)

private fun sanitizeSettings(
    context: android.content.Context,
    settings: ChessClockSettings,
    freshNoteIds: Boolean,
    grants: Set<String> = persistedReadGrants(context),
): ChessClockSettings = sanitizeSettingsIn(context.filesDir, settings, freshNoteIds, grants)

/**
 * [sanitizeSettings] by what it reads of the device: the app's folder and the URIs it may open.
 * Apart, so that every bound below can be tested: behind a Context none of them was, and any could
 * have been taken out with every test still passing.
 */
internal fun sanitizeSettingsIn(
    filesDir: java.io.File,
    settings: ChessClockSettings,
    freshNoteIds: Boolean,
    grants: Set<String>,
): ChessClockSettings {
    val sanitizedNotes = settings.notebookNotes.take(MAX_IMPORTED_NOTES).map { sanitizeNote(filesDir, it, freshNoteIds) }
    val sanitizedNumberOfPlayers = playerCountKept(settings.numberOfPlayers)
    return sanitizeSettingsRest(settings, sanitizedNotes, sanitizedNumberOfPlayers, grants)
}

/**
 * One note as the notebook keeps it: bounded, its board fitted to its variant, its media paths
 * rebuilt for this device. A function of its own so that the media a restore writes is chosen from
 * the notes exactly as the import will keep them; see [ZipBackupManager.restoreDestinations].
 */
internal fun sanitizeNote(filesDir: java.io.File, note: NotebookNote, freshId: Boolean): NotebookNote =
        note.copy(
            id = if (freshId) java.util.UUID.randomUUID().toString() else note.id,
            title = note.title.take(MAX_IMPORTED_NOTE_TITLE_CHARS),
            content = note.content.take(MAX_IMPORTED_NOTE_CONTENT_CHARS),
            // Held to the text as it is kept, cut as it may have been.
            richSpans = cleanSpans(note.richSpans, note.content.length.coerceAtMost(MAX_IMPORTED_NOTE_CONTENT_CHARS)),
            drawingPaths = note.drawingPaths.take(MAX_IMPORTED_DRAWING_PATHS).map { stroke ->
                // A piece is kept only as one of the pieces drawn; anything else in its label goes,
                // and a piece of no known name is read as a stroke.
                // So is an emoji, as one emoji and nothing else.
                val piece = stroke.shape == DrawingShape.PIECE && stroke.label in DRAWING_PIECES
                val emoji = stroke.shape == DrawingShape.EMOJI && isOneEmoji(stroke.label)
                val sticker = piece || emoji
                stroke.copy(
                    // Each point within what a drawing can be, and a width a pen can have: a sticker
                    // sized from two points a million pixels apart is laid out at that size.
                    points = stroke.points.take(MAX_IMPORTED_DRAWING_POINTS).map { (x, y) ->
                        (x.takeIf { it.isFinite() } ?: 0f).coerceIn(-MAX_DRAWING_SIDE_PX, 2 * MAX_DRAWING_SIDE_PX) to
                            (y.takeIf { it.isFinite() } ?: 0f).coerceIn(-MAX_DRAWING_SIDE_PX, 2 * MAX_DRAWING_SIDE_PX)
                    },
                    strokeWidth = (stroke.strokeWidth.takeIf { it.isFinite() } ?: 5f).coerceIn(0.5f, 200f),
                    shape = stroke.shape.takeIf { it in DrawingShape.KNOWN && (it !in STICKER_SHAPES || sticker) } ?: DrawingShape.FREE,
                    label = if (sticker) stroke.label else "",
                )
            },
            // A size no screen has, or none: the drawing is then shown as it stands.
            drawingWidth = note.drawingWidth.takeIf { it.isFinite() && it in 0f..MAX_DRAWING_SIDE_PX } ?: 0f,
            drawingHeight = note.drawingHeight.takeIf { it.isFinite() && it in 0f..MAX_DRAWING_SIDE_PX } ?: 0f,
            // The grid is laid out from boardVariant.side, so an imported list of any other length
            // means the tap and drag handlers index past its end the first time the board is
            // touched. Normalising here is what keeps the two in step; the editor's own resize
            // already does the same when the variant changes.
            boardPosition = note.boardPosition.take(note.boardVariant.squareCount).let { squares ->
                if (squares.size == note.boardVariant.squareCount) squares
                else squares + List(note.boardVariant.squareCount - squares.size) { "" }
            },
            audioPath = sanitizeImportedMediaPath(filesDir, note.audioPath),
            imagePath = sanitizeImportedMediaPath(filesDir, note.imagePath),
            videoPath = sanitizeImportedMediaPath(filesDir, note.videoPath),
        )

private fun sanitizeSettingsRest(
    settings: ChessClockSettings,
    sanitizedNotes: List<NotebookNote>,
    sanitizedNumberOfPlayers: Int,
    grants: Set<String>,
): ChessClockSettings {
    return settings.copy(
        notebookNotes = sanitizedNotes,
        customBeepUri = sanitizeImportedContentUri(grants, settings.customBeepUri),
        customGongUri = sanitizeImportedContentUri(grants, settings.customGongUri),
        customFinalBeepUri = sanitizeImportedContentUri(grants, settings.customFinalBeepUri),
        customSwitchUri = sanitizeImportedContentUri(grants, settings.customSwitchUri),
        numberOfPlayers = sanitizedNumberOfPlayers,
        flagCapMs = settings.flagCapMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
        // Volumes are fractions the sliders keep between 0 and 1, and the pause between phases a
        // duration like the others; none of the three was bounded.
        soundsVolume = settings.soundsVolume.coerceIn(0f, 1f),
        voiceVolume = settings.voiceVolume.coerceIn(0f, 1f),
        pauseBetweenPhasesMs = settings.pauseBetweenPhasesMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
        // The one integer that reaches SQL directly, and the one this function used to miss.
        // trimLogs(0) runs DELETE ... WHERE id NOT IN (SELECT id ... LIMIT 0), whose subquery
        // selects nothing, so every row goes -- silently, at the end of the next game. And SQLite
        // reads any negative LIMIT as no limit, so a value like -2 slips past the ceiling in
        // loadHistory, which only recognised -1. The UI offers -1 or 10..10000; nothing else is a
        // value a user could have chosen.
        logHistoryLimit = if (settings.logHistoryLimit == -1) -1
            else settings.logHistoryLimit.coerceIn(1, MAX_UNLIMITED_HISTORY),
        // Per-player customization (p3Custom/p4Custom) is only ever offered by the app's own UI for
        // 2 players (SettingsBehaviorPage forces this same rule when toggling "more players"); an
        // import must not be able to sneak past that restriction.
        differentSettingsPerPlayer = settings.differentSettingsPerPlayer && sanitizedNumberOfPlayers <= 2,
        playerMapping = settings.playerMapping.let { mapping ->
            if (mapping.size == 4 && mapping.all { it in 1..4 }) mapping else listOf(1, 2, 3, 4)
        },
        main = validateImportedPlayerSettings(settings.main),
        p1Custom = validateImportedPlayerSettings(settings.p1Custom),
        // One mode per game, chosen by Player 1: the modes page writes P1's mode into the others
        // and offers no way to change theirs. A file can still carry different ones, and with P2 in
        // RANDOM under a P1 that is not, P2's time was never drawn -- it started at 0:00 and
        // flagged on its first tick. The others follow P1 here too.
        p2Custom = validateImportedPlayerSettings(settings.p2Custom).followingModeOf(settings.p1Custom),
        p3Custom = validateImportedPlayerSettings(settings.p3Custom).followingModeOf(settings.p1Custom),
        p4Custom = validateImportedPlayerSettings(settings.p4Custom).followingModeOf(settings.p1Custom),
    )
}

/**
 * The notebook after an import: every note the device already has, plus each imported note it
 * does not have yet.
 *
 * The notebook lives inside [ChessClockSettings], and an import replaced the settings whole, so it
 * replaced the notebook with whatever the file carried -- and no export but the ZIP carries all of
 * it. A QR code and a settings file without history carry no notes at all, and one with history
 * carries the text notes only. Importing any of them, a user's own export included, deleted every
 * note, drawing and recording on the device, with "Import successful!" on screen.
 *
 * Merging means an import can only ever add to the notebook. A note counts as already present
 * when everything but its id matches, since an import regenerates ids: that keeps re-importing
 * one's own export, or restoring a backup onto the device it came from, from doubling every note.
 *
 * Imported notes stop at [MAX_NOTEBOOK_NOTES]. The device's own notes come first and are never
 * the ones cut; past the ceiling, the launch-time sanitiser would otherwise cut the newest.
 */
internal fun mergeImportedNotes(local: List<NotebookNote>, imported: List<NotebookNote>): List<NotebookNote> {
    // One file under one name. An import's paths are canonical -- sanitizeImportedMediaPath writes
    // them so -- while a note taken in this session names its file as the app's folder is handed
    // out, /data/user/0/ where the canonical form is /data/data/. Compared as written, a backup
    // restored in the session its photo was taken in brought the note in a second time, both
    // naming the one file, and deleting the copy deleted the original's photo.
    fun canonical(path: String?) = path?.let { runCatching { java.io.File(it).canonicalPath }.getOrDefault(it) }
    fun NotebookNote.asCompared() = copy(id = "", audioPath = canonical(audioPath), imagePath = canonical(imagePath), videoPath = canonical(videoPath))
    val present = local.mapTo(HashSet()) { it.asCompared() }
    val room = (MAX_NOTEBOOK_NOTES - local.size).coerceAtLeast(0)
    // A media file belongs to one note. An imported note naming one a note here already has -- the
    // same backup restored again after that note was edited -- kept both pointing at it, and
    // deleting either, or retaking its media, shredded the other's. The note comes in without it.
    val owned = local.flatMapTo(HashSet()) { listOfNotNull(canonical(it.audioPath), canonical(it.imagePath), canonical(it.videoPath)) }
    fun claim(path: String?) = path?.takeIf { owned.add(canonical(it)!!) }
    return local + imported.filter { present.add(it.asCompared()) }.take(room).map { note ->
        note.copy(audioPath = claim(note.audioPath), imagePath = claim(note.imagePath), videoPath = claim(note.videoPath))
    }
}

/**
 * Clamps imported PlayerSettings to sane, non-negative bounds. Without this, a crafted
 * randomMinTimeMs > randomMaxTimeMs crashes the app the moment a RANDOM/HIDDEN-mode game is
 * started: `(min..max).random()` in createInitialState() throws IllegalArgumentException on an
 * empty/inverted range.
 */
private fun validateImportedPlayerSettings(settings: PlayerSettings): PlayerSettings {
    // Bounded above too, as every duration below is: FIDE and byoyomi were, and nothing else. An
    // initial time near Long.MAX_VALUE overflowed as the first increment was added, into a negative
    // clock that flagged on the next tick, and a random range there overflowed the draw.
    // Put in order rather than the maximum raised to the minimum: that made a range typed the wrong
    // way round a fixed time, and lost the bound the user had typed.
    val (lowTime, highTime) = randomRangeOf(settings.randomMinTimeMs, settings.randomMaxTimeMs)
    val randomMinTimeMs = lowTime.coerceIn(0, MAX_IMPORTED_DURATION_MS)
    val randomMaxTimeMs = highTime.coerceIn(randomMinTimeMs, MAX_IMPORTED_DURATION_MS)
    val (lowInc, highInc) = randomRangeOf(settings.randomMinIncMs, settings.randomMaxIncMs)
    val randomMinIncMs = lowInc.coerceIn(0, MAX_IMPORTED_DURATION_MS)
    val randomMaxIncMs = highInc.coerceIn(randomMinIncMs, MAX_IMPORTED_DURATION_MS)
    return settings.copy(
        initialTimeMs = settings.initialTimeMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        moveTimeMs = settings.moveTimeMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        incrementMs = settings.incrementMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        timeCapMs = settings.timeCapMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        // Bounded above as well: a huge progression overflowed the growing goal into unlimited time.
        byoyomiPeriods = settings.byoyomiPeriods.coerceIn(0, MAX_BYOYOMI_COUNT),
        byoyomiTimeMs = settings.byoyomiTimeMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        byoyomiProgression = settings.byoyomiProgression.coerceIn(0, MAX_BYOYOMI_COUNT),
        maxMoves = settings.maxMoves.coerceIn(0, MAX_FIDE_MOVES),
        randomMinTimeMs = randomMinTimeMs,
        randomMaxTimeMs = randomMaxTimeMs,
        randomMinIncMs = randomMinIncMs,
        randomMaxIncMs = randomMaxIncMs,
        gongReflectionMs = settings.gongReflectionMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        gongMoveMs = settings.gongMoveMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        fastMoveGracePeriodMs = settings.fastMoveGracePeriodMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        fastMoveFastPeriodMs = settings.fastMoveFastPeriodMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        // Bounded above by the slider: a rate of 3e38 made each tick's delta Long.MAX_VALUE, and the
        // overrun under NEGATIVE wrapped round to a negative number.
        fastMoveAccelRate = settings.fastMoveAccelRate.coerceIn(0f, MAX_FAST_MOVE_RATE),
        fastMoveFullAccelRate = settings.fastMoveFullAccelRate.coerceIn(0f, MAX_FAST_MOVE_RATE),
        fastMoveShrinkDecrementMs = settings.fastMoveShrinkDecrementMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        fastMoveShrinkFloorMs = settings.fastMoveShrinkFloorMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        // Every scalar above was clamped and both lists were left alone. Their length drives how
        // much the settings screen composes at once, and phases additionally drives the clock:
        // see performPhaseAdvance, which loops back to phases[0] and needs there to be one.
        // An empty list gets one phase, as the FIDE periods below get one period: kept empty, the face
        // read 0:00, the first tick flagged the game, and the panel offered no phase to edit.
        phases = settings.phases.take(MAX_IMPORTED_PERIODS).map { phase ->
            phase.copy(timeMs = phase.timeMs.coerceIn(0, MAX_IMPORTED_DURATION_MS), name = phase.name.take(MAX_IMPORTED_NOTE_TITLE_CHARS))
        }.ifEmpty { listOf(GamePhase()) },
        // Bounded above too: a period near Long.MAX_VALUE overflowed as its bonus was added, into a
        // negative clock that flagged on the next tick. An empty list fell back to a default period
        // here and there while the face counted "PERIOD: 1/0"; it gets one stated outright.
        fidePeriods = settings.fidePeriods.take(MAX_IMPORTED_PERIODS).map { period ->
            period.copy(
                timeMs = period.timeMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
                incrementMs = period.incrementMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
                movesToNext = period.movesToNext.coerceIn(0, MAX_FIDE_MOVES),
            )
        }.ifEmpty { listOf(FidePeriod()) },
    )
}

/**
 * The three shapes the notebook ever writes a media file in. Nothing else is a note's own media,
 * whatever directory it sits in.
 */
private val NOTE_AUDIO_NAME = Regex("""audio_[A-Za-z0-9-]{1,64}\.mp4""")
private val NOTE_IMAGE_NAME = Regex("""image_[A-Za-z0-9-]{1,64}\.jpg""")
private val NOTE_VIDEO_NAME = Regex("""video_[A-Za-z0-9-]{1,64}\.mp4""")

/**
 * The note media path a stored or imported path stands for on this device, or null if it names
 * nothing the notebook itself could have written: `filesDir/audio_<id>.mp4`,
 * `filesDir/shares/image_<id>.jpg` or `filesDir/shares/video_<id>.mp4`.
 *
 * Only the file name is read, and the path is rebuilt from it in this device's own sandbox. The
 * whole path used to be kept when it already sat there, and dropped otherwise -- but a sandbox's
 * absolute path is not the same everywhere: another user or a work profile, a debug build against a
 * release one, the app moved to adopted storage. A backup restored across any of those lost every
 * link and every media file without a word, and on adopted storage the launch-time pass dropped the
 * device's own links. A name is the same everywhere, and a rebuilt path cannot point anywhere a
 * note's own could not.
 *
 * Containment in the sandbox used to be the whole test, and that is not the same question. The
 * app's own DataStore lives at `filesDir/datastore/settings.preferences_pb`, which is inside
 * filesDir and therefore passed. The notebook's delete button hands these three fields to
 * `shredFile`, which overwrites a file with random bytes and unlinks it -- so a note carrying that
 * path turned one tap on a trash icon into the irrecoverable loss of every setting, preset and note
 * the user had. Five independent reviews found this same path.
 *
 * Matching the naming convention rather than dropping the fields outright keeps the case that is
 * legitimate: restoring a backup, whose media entries [ZipBackupManager.restoreMedia] writes back
 * to exactly the paths this function accepts -- or finds still present, on the device the backup
 * came from. This function is also what decides where those entries may land, through
 * [ZipBackupManager.mediaDestinations], so the two cannot disagree.
 *
 * Residual, and accepted: since note ids are regenerated on import, a path cannot be tied back to
 * the note that owns it, so one note can still name another note's recording. That costs a media
 * file rather than the settings store, and closing it would mean giving up relinking entirely.
 */
internal fun sanitizeImportedMediaPath(filesDirRaw: java.io.File, path: String?): String? {
    if (path.isNullOrBlank()) return null
    return try {
        // The name alone, after the last separator of either kind: a path written on Windows-like
        // tooling, or "..", has no say in where the file is. The patterns admit no separator.
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        val filesDir = filesDirRaw.canonicalFile
        when {
            NOTE_AUDIO_NAME.matches(name) -> java.io.File(filesDir, name).path
            NOTE_IMAGE_NAME.matches(name) || NOTE_VIDEO_NAME.matches(name) -> java.io.File(java.io.File(filesDir, "shares"), name).path
            else -> null
        }
    } catch (_: Exception) {
        null
    }
}

/**
 * Keep an imported custom-sound URI only if this app actually holds a persisted read grant for it.
 *
 * The test used to be `startsWith("content://")`, which is a check on spelling rather than on
 * access: any provider URI on the device survived it, and SoundManager then called
 * openFileDescriptor on whatever arrived, at every settings load.
 *
 * SettingsAudioPage takes a persistable read permission whenever the user picks a sound, so a URI
 * the user chose always has one and a URI that came from somewhere else does not. Dropping the
 * latter also makes the state honest: without a grant the sound could never have played anyway, so
 * the setting silently fell back to the default while still displaying a custom file.
 */
private fun sanitizeImportedContentUri(grants: Set<String>, uri: String?): String? {
    if (uri.isNullOrBlank() || !uri.startsWith("content://")) return null
    return if (uri in grants) uri else null
}

/**
 * The URIs this app holds a persisted read grant for. Read once per sanitising pass: it is a call
 * into the system, and it was made four times per settings -- for each of the custom sounds -- so
 * forty thousand times for a backup of ten thousand games, on the main thread.
 */
internal fun persistedReadGrants(context: android.content.Context): Set<String> = try {
    context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(HashSet()) { it.uri.toString() }
} catch (_: Exception) {
    emptySet()
}

/**
 * The longer of two history limits, where -1 is no limit. A full backup restored onto a device
 * keeps the more generous of the two: kept as the device's, a fresh install's 100 trimmed a backup
 * of 800 games to its newest 100 the moment it was restored.
 */
internal fun longerHistoryLimit(a: Int, b: Int): Int = if (a == -1 || b == -1) -1 else maxOf(a, b)

/**
 * The longest recorded competitive chess game ran 269 moves, so a log carrying more than this many
 * events is not a game anyone played. The cap matters because the log detail screen renders one
 * composable Row per move inside a scrolling Column rather than a lazy list: without it, a crafted
 * backup with a hundred thousand MOVE events freezes the app the moment the log is opened.
 */
const val MAX_IMPORTED_EVENTS_PER_LOG = 2_000

/** Places under [MAX_IMPORTED_EVENTS_PER_LOG] kept for the events that end a game; see [eventFitsLog]. */
internal const val ENDING_EVENTS_HEADROOM = 8

/**
 * Whether a game's log holding [count] events takes [event]. A long game reaching the cap lost what
 * ended it -- its FLAG, its PHASE "Finished", its RESET -- since they come last; those keep the last
 * few places. The cap itself stands, since an import holds a log to it and would cut the same tail.
 */
internal fun eventFitsLog(count: Int, event: GameEvent): Boolean {
    val ending = event.eventType == "FLAG" || event.eventType == "RESET" || (event.eventType == "PHASE" && event.detail == "Finished")
    return count < if (ending) MAX_IMPORTED_EVENTS_PER_LOG else MAX_IMPORTED_EVENTS_PER_LOG - ENDING_EVENTS_HEADROOM
}

/*
 * Ceilings on the parts of an imported notebook that the UI composes eagerly.
 *
 * A drawing is rendered by rebuilding a Path from its points on every frame, and the notebook list
 * and note editors are plain Columns. The 10 MB the reader allows is a great many coordinates, and
 * the settings blob is re-encoded to DataStore on every later change, so an oversized import is
 * paid for again and again rather than once. These are deliberately far above anything a person
 * would produce by hand.
 */
/**
 * How many notes the notebook holds, enforced where notes are made as well as where they arrive.
 *
 * It used to be a ceiling on imports alone, while the notebook let a user go on adding notes past
 * it. sanitizeStoredSettings applies the same ceiling at every launch and new notes are appended
 * last, so the 501st note a user wrote was deleted the next time the app started -- with its media
 * left orphaned on disk. The screen now refuses the note instead, and a merging import stops at
 * the ceiling rather than filling the notebook past it.
 */
const val MAX_NOTEBOOK_NOTES = 500
internal const val MAX_IMPORTED_NOTES = MAX_NOTEBOOK_NOTES
private const val MAX_IMPORTED_PRESETS = 500
/**
 * The longest note or phase title, and the longest note text, the app keeps. Public so the screens
 * that write them stop there: the stored-settings check cuts anything longer at every launch, and
 * the fields used to accept it -- so a long paste was silently shortened the next day.
 */
const val MAX_NOTE_TITLE_CHARS = 200
const val MAX_NOTE_CONTENT_CHARS = 100_000
private const val MAX_IMPORTED_NOTE_TITLE_CHARS = MAX_NOTE_TITLE_CHARS
private const val MAX_IMPORTED_NOTE_CONTENT_CHARS = MAX_NOTE_CONTENT_CHARS
/** More pixels than any canvas is across. */
private const val MAX_DRAWING_SIDE_PX = 100_000f

/** The strokes a drawing keeps and the points a stroke keeps; public so the editor stops there. */
const val MAX_DRAWING_PATHS = 5_000
const val MAX_DRAWING_POINTS = 10_000
private const val MAX_IMPORTED_DRAWING_PATHS = MAX_DRAWING_PATHS
private const val MAX_IMPORTED_DRAWING_POINTS = MAX_DRAWING_POINTS

/**
 * A game has one time control, and a period or phase is a thing a person types in one at a time.
 * Both lists are rendered by a `forEachIndexed` inside a scrolling Column, one Card with several
 * text fields each, so a few hundred thousand of them is an unresponsive settings screen that
 * persists across restarts.
 */
internal const val MAX_IMPORTED_PERIODS = 64

/** Long enough for any detail this app writes. The row as a whole is bounded in bytes; see fitEventsToRow. */
private const val MAX_IMPORTED_EVENT_DETAIL_CHARS = 256

/** Long enough for any event name this app writes; short enough not to be a payload. */
private const val MAX_IMPORTED_EVENT_TYPE_CHARS = 64

/** More than anyone has played, and far below what makes the history screen or the database suffer. */
internal const val MAX_IMPORTED_LOGS = 10_000

/** How many imported games are prepared and stored at a time; see updateSettings. */
private const val IMPORT_BATCH = 200

/**
 * The shortest a Gong phase runs. The editor takes 0, and a phase of nothing ended on every tick:
 * the clock flipped between reflection and move ten times a second, logging a move, striking the
 * gong and speaking at each flip.
 */
private const val MIN_GONG_PHASE_MS = 1_000L

/** An id this app makes is a UUID, 36 characters. */
private const val MAX_IMPORTED_ID_CHARS = 64

/** More results than any club night records; the scoreboard composes them all. */
const val MAX_SCOREBOARD_GAMES = 5_000

/** A result is "1 - 0" or a few words, a name a name. Public so the screen that takes them stops there. */
const val MAX_SCOREBOARD_TEXT_CHARS = 100

/** A month per move is already absurd; anything past it is a crafted value, not a slow player. */
internal const val MAX_IMPORTED_DURATION_MS = 30L * 24 * 60 * 60 * 1000

/** A move count no game reaches; the editor's field takes four digits. */
const val MAX_FIDE_MOVES = 9_999

/** The same for byoyomi's periods, block moves and progression, entered in the same kind of field. */
const val MAX_BYOYOMI_COUNT = 9_999

/** Long enough for any real SAN/USI/PDN move, short enough not to be a payload. */
private const val MAX_MOVE_NOTATION_CHARS = 32

/**
 * Bounds the parts of an imported [GameLog] that [sanitizeImportedSettings] does not reach.
 *
 * Only `settings` used to be sanitized, which was the right call for the finding it answered (raw
 * file paths and note ids). But `events` and `initialPlayerStates` were passed through to Room
 * verbatim, and they now feed the statistics screen and its chart. Nothing there can escape the
 * sandbox -- [GameEvent] holds no path or URI -- so the exposure is denial of service and nonsense
 * arithmetic rather than data theft, which is why the limits below are generous rather than strict.
 */
// The id is deliberately left alone, unlike NotebookNote's and ScoreboardGame's. Keeping it is what
// makes restoring a backup idempotent, so a user who restores the same archive twice gets their
// history back rather than two of everything. An imported log carrying the id of a recorded game
// overwrites nothing: updateSettings skips an id already here, which stays the player's.
//
// Takes a log whose settings are already sanitised: the indices into its phases and periods are held
// to those lists, so read from the raw settings they could fit a list the sanitiser then replaced.
internal fun sanitizeImportedLog(log: GameLog): GameLog = log.copy(
    // Kept, as above -- unless it is no id this app could have made. Nothing bounded it, and it is
    // the row's primary key, stored and compared on every write of that game.
    id = if (log.id.length <= MAX_IMPORTED_ID_CHARS) log.id else java.util.UUID.randomUUID().toString(),
    // The history is trimmed by count keeping the newest rows by startTime, so an imported log
    // dated in the future ranks above every game played from then on: ten of them dated 2100, under
    // a limit of ten, and each new game was deleted by the trim that stored it. Nothing imported
    // can have started later than the moment it arrives.
    startTime = log.startTime.coerceIn(0L, System.currentTimeMillis()),
    events = log.events.take(MAX_IMPORTED_EVENTS_PER_LOG).map { event ->
        event.copy(
            // Neither of these was bounded. Characters are not bytes, though: the row itself is
            // held to what Room can read by fitEventsToRow, on the way into the database.
            eventType = event.eventType.take(MAX_IMPORTED_EVENT_TYPE_CHARS),
            detail = event.detail?.take(MAX_IMPORTED_EVENT_DETAIL_CHARS),
            // moveDurations() drops a MOVE with a null playerIndex while the log screen used to
            // keep it, so an out-of-range index desynchronised the two lists. Normalising here
            // means the display never has to guess.
            playerIndex = event.playerIndex?.takeIf { it in 1..4 },
            timeRemainingMs = event.timeRemainingMs?.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
            timeSpentMs = event.timeSpentMs?.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
            moveCount = event.moveCount?.coerceIn(0, MAX_IMPORTED_EVENTS_PER_LOG),
            moveNotation = event.moveNotation?.take(MAX_MOVE_NOTATION_CHARS),
        )
    },
    // The app supports at most four players, so a longer list can only come from outside it. Last
    // Games starts the clock from these states as they are: one per player, or none, which starts
    // from the settings instead -- a single state under four players built a one-player clock. And
    // each index into the game's phases or periods is held to them, since a phase or period change
    // indexed past the list and closed the app.
    initialPlayerStates = log.initialPlayerStates.take(4)
        .takeIf { it.size == playerCountKept(log.settings.numberOfPlayers) }.orEmpty()
        .mapIndexed { idx, state ->
            val own = log.settings.playerSettings(idx + 1)
            state.copy(
                timeRemainingMs = state.timeRemainingMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
                secondaryTimeMs = state.secondaryTimeMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
                delayRemainingMs = state.delayRemainingMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
                pauseTimeRemainingMs = state.pauseTimeRemainingMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
                initialTotalTimeMs = state.initialTotalTimeMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
                // The clocks a game starts with are not out, flagged, overrun or in byoyomi: Last
                // Games starts from these as they are, and a file that said otherwise opened a game
                // already lost.
                isOutOfTime = false,
                isNegative = false,
                hasFlagged = false,
                isInByoyomi = false,
                revealTimeUntilMs = state.revealTimeUntilMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
                lastRevealPercentage = state.lastRevealPercentage.coerceIn(0, 101),
                currentPhaseIndex = state.currentPhaseIndex.coerceIn(0, (own.phases.size.coerceAtMost(MAX_IMPORTED_PERIODS) - 1).coerceAtLeast(0)),
                currentPeriodIndex = state.currentPeriodIndex.coerceIn(0, (own.fidePeriods.size.coerceAtMost(MAX_IMPORTED_PERIODS) - 1).coerceAtLeast(0)),
                byoyomiPeriodsRemaining = state.byoyomiPeriodsRemaining.coerceIn(0, MAX_BYOYOMI_COUNT),
                movesRemainingInPeriod = state.movesRemainingInPeriod.coerceIn(0, MAX_BYOYOMI_COUNT),
                currentByoyomiMovesGoal = state.currentByoyomiMovesGoal.coerceIn(0, MAX_BYOYOMI_COUNT),
                moveCount = state.moveCount.coerceIn(0, MAX_IMPORTED_EVENTS_PER_LOG),
            )
        },
)

/**
 * Saved presets from a backup, each one's settings through the same sanitiser an imported
 * configuration gets: applying a preset copies its time control onto the clock, so a crafted one
 * is exactly as dangerous as a crafted settings file. Presets never carry a notebook.
 */
internal fun sanitizeImportedPresets(context: android.content.Context, presets: List<SavedPreset>, cap: Int = MAX_IMPORTED_PRESETS): List<SavedPreset> =
    sanitizeImportedPresetsIn(context.filesDir, persistedReadGrants(context), presets, cap)

/** [sanitizeImportedPresets] by what it reads of the device, as [sanitizeSettingsIn] is. */
internal fun sanitizeImportedPresetsIn(filesDir: java.io.File, grants: Set<String>, presets: List<SavedPreset>, cap: Int): List<SavedPreset> {
    // A blank name showed as an empty tile, and as Delete ""?; such a preset is not worth keeping.
    // The newest, should a backup hold more than the cap: presets are saved in order, and taking the
    // first kept the oldest -- restored onto a new phone, the newest went under "Import successful".
    return presets.filter { it.name.isNotBlank() }.takeLast(cap).map { preset ->
        preset.copy(
            // Kept, so a restore onto the same device doubles nothing -- unless it is no id this
            // app could have made: it was unbounded, and it becomes a launcher shortcut's id.
            // Derived from the preset rather than drawn: this runs at every launch, and a random id
            // changed each time, so a pinned shortcut to such a preset broke at every restart.
            id = if (preset.id.isNotBlank() && preset.id.length <= MAX_IMPORTED_ID_CHARS) preset.id
                else java.util.UUID.nameUUIDFromBytes("${preset.name}|${preset.createdAt}".toByteArray()).toString(),
            name = preset.name.trim().take(MAX_PRESET_NAME_CHARS),
            settings = sanitizeSettingsIn(filesDir, preset.settings, freshNoteIds = true, grants = grants).copy(notebookNotes = emptyList()),
        )
    }
}

/** The fastest a Fast Move rate goes, as its slider does. */
const val MAX_FAST_MOVE_RATE = 20f

/**
 * The device's presets plus each restored one it does not already have, by id -- a preset keeps
 * its id through a backup, so restoring onto the same device doubles nothing, and nothing the user
 * saved since is lost.
 */
internal fun mergeImportedPresets(local: List<SavedPreset>, imported: List<SavedPreset>): List<SavedPreset> {
    val present = local.mapTo(HashSet()) { it.id }
    // Held to the cap an import applies, the device's own first: past it, restoring this backup
    // elsewhere kept the first 500 and silently dropped the newest.
    // Of the restored ones, the newest that fit; the device's own are kept whole.
    return local + imported.filter { present.add(it.id) }.takeLast((MAX_IMPORTED_PRESETS - local.size).coerceAtLeast(0))
}

/** A preset's name: what the tile has room for and then some; saving, renaming and restoring all hold to it. */
const val MAX_PRESET_NAME_CHARS = 200

/**
 * Omni settings from a backup. The engine already falls back to a default for every list it finds
 * empty, so what is bounded here is what the settings page composes from: one row per player, per
 * game, per round, per turn and per phase.
 *
 * Durations are held above as the clock's are. They were held to zero or more and no further: one
 * near the largest number there is overflowed as banked time was added to it.
 */
internal fun sanitizeImportedOmniSettings(settings: OmniSettings): OmniSettings = settings.copy(
    // The settings page's slider runs from 1 to 20.
    numberOfPlayers = settings.numberOfPlayers.coerceIn(1, 20),
    playerColors = settings.playerColors.take(20),
    globalDurationMs = settings.globalDurationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
    gameDurationMs = settings.gameDurationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
    interTurnPauseMs = settings.interTurnPauseMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
    interRoundPauseMs = settings.interRoundPauseMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
    interGamePauseMs = settings.interGamePauseMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
    launchCountdownMs = settings.launchCountdownMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
    games = settings.games.take(MAX_IMPORTED_PERIODS).map { game ->
        game.copy(
            name = game.name.take(MAX_IMPORTED_NOTE_TITLE_CHARS),
            durationMs = game.durationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
            rounds = game.rounds.take(MAX_IMPORTED_PERIODS).map { round ->
                round.copy(
                    name = round.name.take(MAX_IMPORTED_NOTE_TITLE_CHARS),
                    durationMs = round.durationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
                    turnDurationMs = round.turnDurationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
                    fixedTurnPhases = round.fixedTurnPhases.take(MAX_IMPORTED_PERIODS).map { phase ->
                        phase.copy(name = phase.name.take(MAX_IMPORTED_NOTE_TITLE_CHARS), durationMs = phase.durationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS))
                    },
                    customTurns = round.customTurns.take(MAX_IMPORTED_PERIODS).map { turn ->
                        turn.copy(
                            durationMs = turn.durationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
                            phases = turn.phases.take(MAX_IMPORTED_PERIODS).map { phase ->
                                phase.copy(
                                    name = phase.name.take(MAX_IMPORTED_NOTE_TITLE_CHARS),
                                    durationMs = phase.durationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
                                )
                            },
                        )
                    },
                )
            // A game needs a round, and the session a game: the wizard opens on the first of each, and
            // an empty list from a backup crashed it on every opening after the restore.
            }.ifEmpty { listOf(OmniRoundSettings()) },
        )
    }.ifEmpty { listOf(OmniGameSettings()) },
)

/**
 * The scoreboard with [imported]'s games added to [local]'s, a game already there -- same result at
 * the same moment -- not twice, and the local names kept. An import used to replace the scoreboard
 * outright: a friend's settings file "with games", or an older backup, wiped every game on it under
 * "Import successful", the loss the notebook merge was written to prevent.
 */
internal fun mergeImportedScoreboard(local: ScoreboardSession, imported: ScoreboardSession): ScoreboardSession {
    val seen = local.games.map { it.result to it.timestamp }.toHashSet()
    // Within the cap, the device's own first, as presets and notes are merged.
    // Of the imported ones, the newest that fit, as sanitizeImportedScoreboard keeps them.
    val added = imported.games.filter { seen.add(it.result to it.timestamp) }.takeLast((MAX_SCOREBOARD_GAMES - local.games.size).coerceAtLeast(0))
    return if (added.isEmpty()) local else local.copy(games = (local.games + added).sortedBy { it.timestamp })
}

// The ids were the only thing bounded: the number of games and the length of every string went
// straight into the stored settings and the scoreboard screen, which composes each game.
/**
 * The scoreboard was the one import channel reaching the UI with no validation at all.
 *
 * Its games live in memory rather than in Room, so unlike [GameLog] -- whose id is a primary key,
 * and whose uniqueness the database therefore enforces -- nothing else stops two imported games
 * from carrying the same id. The scoreboard list is keyed on that id, and Compose throws on a
 * duplicate key, so a crafted session would crash the screen the moment it was opened.
 *
 * Fresh ids on the way in, which is the same treatment [sanitizeImportedSettings] gives
 * [NotebookNote.id]. The games are held to [MAX_SCOREBOARD_GAMES], and it is the newest that are
 * kept: the list is oldest first, and taking its first five thousand dropped, at the next launch,
 * the games just played -- for good, since the next result saved the shortened list.
 *
 * The stored session goes through this too at every launch, since a restore is what usually wrote
 * it. Regenerating its ids there costs nothing: nothing refers to a scoreboard game by id but the
 * list's own keys.
 */
/**
 * What the two names defaulted to before they were empty. A store or a backup that still holds them
 * holds no name anyone typed -- the stored session passes through [sanitizeImportedScoreboard] at
 * each launch -- so they are read as empty, and the fields show their translated labels instead of
 * the English text in every language. A name typed by hand, "Player 1" among them on purpose, is
 * the one thing this cannot tell apart, and it is the rarer case.
 */
internal val OLD_DEFAULT_PLAYER_NAMES = "Player 1" to "Player 2"

internal fun sanitizeImportedScoreboard(session: ScoreboardSession): ScoreboardSession = session.copy(
    id = java.util.UUID.randomUUID().toString(),
    player1Name = session.player1Name.takeUnless { it == OLD_DEFAULT_PLAYER_NAMES.first }.orEmpty().take(MAX_SCOREBOARD_TEXT_CHARS),
    player2Name = session.player2Name.takeUnless { it == OLD_DEFAULT_PLAYER_NAMES.second }.orEmpty().take(MAX_SCOREBOARD_TEXT_CHARS),
    games = session.games.takeLast(MAX_SCOREBOARD_GAMES).map { game ->
        game.copy(id = java.util.UUID.randomUUID().toString(), result = game.result.take(MAX_SCOREBOARD_TEXT_CHARS))
    },
)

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
private const val MAX_CATCH_UP_STEPS = 500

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
private const val MAX_UNLIMITED_HISTORY = 10_000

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
