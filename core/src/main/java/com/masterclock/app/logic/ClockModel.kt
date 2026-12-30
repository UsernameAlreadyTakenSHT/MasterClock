@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.masterclock.app.logic

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

/*
 * What the clock is made of: its settings, the state of a game, a game's log, the notebook and the
 * scoreboard, as they are held in memory and written to disk. No rule of the clock is here, only
 * what a type says of itself: those are in ClockEngine.kt. All of it lived in ChessTimerViewModel.kt
 * until that file was 6,000 lines.
 */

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
    /** Holds the clock's bar and Back shut while a game runs; see [controlsLocked]. */
    val lockDuringGame: Boolean = false,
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
