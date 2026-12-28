package com.masterclock.app.logic

import androidx.annotation.StringRes
import com.masterclock.core.R as CoreR

/*
 * What the voice says of a clock that has just moved on. The rules were in the view model, in a
 * function that decided and spoke at once, so nothing but an emulator with a listener on its voice
 * could say whether a rule held. They are a function of two states here, and the view model says
 * what it is handed.
 */

/** One thing for the voice to say. */
internal sealed interface VoiceLine {
    /** A sentence of the app's, with what fills its blanks. */
    data class Words(@StringRes val text: Int, val args: List<Any>) : VoiceLine {
        constructor(@StringRes text: Int, vararg args: Any) : this(text, args.toList())
    }

    /**
     * A bare number, which the voice reads in its own language. [afterTheLast] has it wait for what
     * is being said to end rather than cut it short.
     */
    data class Number(val number: Int, val afterTheLast: Boolean) : VoiceLine
}

private fun byoyomiPassageLine(old: PlayerState, new: PlayerState): VoiceLine? =
    when (val passage = byoyomiPassage(old, new)) {
        ByoyomiPassage.Entered -> VoiceLine.Words(CoreR.string.voice_byoyomi)
        is ByoyomiPassage.PeriodsLeft -> VoiceLine.Words(CoreR.string.voice_byoyomi_periods_left, passage.left)
        null -> null
    }

/**
 * What there is to say of player [playerIndex]'s clock going from [old] to [new], in the order it is
 * said. [player] is that player's time control. [state] is the game as the view model holds it when
 * it asks, which is after a move made and before a tick is applied: it is read for one thing, whether
 * a count of moves used up has ended the game, and no tick brings that about (tickPlayer leaves a
 * count of moves as it is).
 * [timeLeft] is the time to read the thresholds on where that is not the player's own, before and
 * after; [afterPress] says the change is a move made and not time passing.
 */
internal fun voiceLines(
    old: PlayerState,
    new: PlayerState,
    settings: ChessClockSettings,
    player: PlayerSettings,
    playerIndex: Int,
    state: ChessClockState,
    timeLeft: Pair<Long, Long>? = null,
    afterPress: Boolean = false,
): List<VoiceLine> = buildList {
    // The byoyomi read aloud, a switch of its own: the count without "one minute remaining".
    // Japanese byoyomi alone, where each move has its period; a Canadian block is so many moves
    // in a time, which no timekeeper reads this way. Within a period only: the tick that enters
    // byoyomi, loses a period or flags is not a second of one.
    val readsByoyomi = settings.spokenByoyomi && player.mode == TimerMode.BYOYOMI_JAPANESE && !afterPress &&
        old.isInByoyomi && new.isInByoyomi && !new.isOutOfTime &&
        new.byoyomiPeriodsRemaining == old.byoyomiPeriodsRemaining
    if (readsByoyomi) {
        when (val call = byoyomiCall(player.byoyomiTimeMs, old.timeRemainingMs, new.timeRemainingMs)) {
            is ByoyomiCall.Seconds -> add(VoiceLine.Words(CoreR.string.voice_byoyomi_seconds, call.elapsed))
            // "One" comes a second after the last of the tens, which takes a little over a second
            // to say: it waits for it, the only call that does, rather than cut "twenty seconds"
            // short.
            is ByoyomiCall.Count -> add(VoiceLine.Number(call.number, afterTheLast = call.number == 1))
            null -> Unit
        }
    }
    if (!settings.voiceAnnouncementsEnabled) {
        // Its own switch says where the byoyomi stands as well as reading it: that it has begun,
        // and how many periods are left when one goes. Both were the announcements' alone, and
        // the count came out of nowhere, with nothing to say a period had just been lost.
        if (settings.spokenByoyomi && player.mode == TimerMode.BYOYOMI_JAPANESE) byoyomiPassageLine(old, new)?.let(::add)
        return@buildList
    }

    // 1. Time's Up -- or, the table's CHRONO countdown running out, the end of the game.
    if (new.isOutOfTime && !old.isOutOfTime) {
        when (player.mode) {
            // A count of moves used up is no flag, and nothing is said of one player's: the game is
            // finished when the table's are, and "Finished" is said then.
            TimerMode.MOVE_COUNTS_DOWN ->
                if (isGameOver(state, settings.flagBehavior, settings.numberOfPlayers)) add(VoiceLine.Words(CoreR.string.voice_finished))
            // PHASES too, a phase that flags on its end: one clock for the table, and "time is up for
            // player 1" named a player nobody is.
            TimerMode.CHRONO_COUNTDOWN, TimerMode.PHASES -> add(VoiceLine.Words(CoreR.string.voice_finished))
            else -> add(VoiceLine.Words(CoreR.string.voice_time_up, playerIndex))
        }
        return@buildList
    }

    // 2. Thresholds (1m, 30s, 10s) -- never in Hidden mode, where "1 minute remaining" is the
    // very thing the clock face replaces with ??:??.
    //
    // Announced every time the clock comes down through one. A threshold can only be crossed on
    // the way down, so each crossing is new; the per-player "last announced" memory that used to
    // sit here only ever suppressed real ones -- in a move timer, after a Fischer increment or in
    // each byoyomi period the clock comes down through the same threshold again, and from the
    // second time on it said nothing. Several crossed in one tick are all asked for, highest
    // first, and the voice's flushing queue keeps the last, the lowest.
    // Not either side of a flag: an overrun is stored as a positive time, and an increment taking
    // 1:01.5 over down to 0:59.5 over read as coming down through a minute -- "one minute left"
    // to a player a minute past their time.
    val previous = timeLeft?.first ?: old.timeRemainingMs
    val time = timeLeft?.second ?: new.timeRemainingMs
    // Nor over a byoyomi being read aloud: "thirty seconds remaining" on top of "thirty seconds".
    val thresholds = if (afterPress || readsByoyomi || player.mode == TimerMode.HIDDEN || old.isOutOfTime || new.isOutOfTime) emptyList()
        else listOf(60000L to CoreR.string.voice_one_minute_left, 30000L to CoreR.string.voice_thirty_seconds_left, 10000L to CoreR.string.voice_ten_seconds_left)
    for ((t, words) in thresholds) {
        if (previous > t && time <= t) add(VoiceLine.Words(words))
    }

    // 3. FIDE Periods
    if (new.currentPeriodIndex > old.currentPeriodIndex) add(VoiceLine.Words(CoreR.string.voice_period, new.currentPeriodIndex + 1))

    // 4. Byoyomi entry, or a period lost; see ChessTimerViewModel.handleAudio for its sound.
    byoyomiPassageLine(old, new)?.let(::add)

    // Phase names are announced by onPhaseTransition: this function is only ever handed two
    // states of the same phase, and the check that stood here could never fire.

    // 5. Gong Mode
    if (player.mode == TimerMode.GONG) {
        if (old.isGongReflectionPhase && !new.isGongReflectionPhase) add(VoiceLine.Words(CoreR.string.voice_move))
        else if (!old.isGongReflectionPhase && new.isGongReflectionPhase) add(VoiceLine.Words(CoreR.string.voice_reflect))
    }
}
