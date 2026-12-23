package com.masterclock.app.logic

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.masterclock.app.data.SettingsRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

/** GLOBAL_RESERVE shares one pool across every player instead of one bank per player. */
internal fun bankKeyFor(settings: OmniSettings, playerIndex: Int): Int =
    if (settings.timeBankMode == TimeBankMode.GLOBAL_RESERVE) OMNI_GLOBAL_TIME_BANK_KEY else playerIndex

/**
 * The shared reserve, as a reserve: everyone's unspent turn time goes into it, and a player draws on it
 * only once their own turn clock has run out, for as long as it lasts. It was handed whole to whoever
 * played next, as their turn began: the player after a quick one was given time they had not saved,
 * and a slow one could take what the whole table had put by. Only with the turn clock on: without it
 * a turn has no time to run out of.
 */
fun omniSharedPoolMs(state: OmniState, settings: OmniSettings): Long =
    if (settings.timeBankMode == TimeBankMode.GLOBAL_RESERVE && settings.useTurnClock) state.playerTimeBanks[OMNI_GLOBAL_TIME_BANK_KEY] ?: 0L else 0L

/** What the turn on the clock has left before it ends: its own time, and the shared reserve behind it. */
fun omniTurnLeftMs(state: OmniState, settings: OmniSettings): Long = state.currentTurnTimeMs + omniSharedPoolMs(state, settings)

internal fun applyOmniTimeBanking(state: OmniState, settings: OmniSettings, playerIndex: Int, timeRemainingInTurn: Long): Map<Int, Long> {
    // Nor from a turn that has no clock: its time is never spent, so every Next banked the whole of
    // it, and the reserve grew by a turn at each press with no turn clock on screen to draw it into.
    if (settings.timeBankMode == TimeBankMode.NONE || !settings.useTurnClock || timeRemainingInTurn <= 0) return state.playerTimeBanks
    val key = bankKeyFor(settings, playerIndex)
    val currentBanks = state.playerTimeBanks.toMutableMap()
    currentBanks[key] = (currentBanks[key] ?: 0L) + timeRemainingInTurn
    return currentBanks
}

/**
 * Draws whatever is banked for the player about to start their turn into that turn's time, and
 * clears just that entry so it is not re-applied on every subsequent turn. Previously the whole
 * time-banking system computed playerTimeBanks but nothing ever read it back into a clock or
 * displayed it -- purely cosmetic.
 */
internal fun drawOmniBank(banks: Map<Int, Long>, settings: OmniSettings, nextPlayerIndex: Int): Pair<Map<Int, Long>, Long> {
    // The shared reserve is not handed to anyone as their turn begins; see omniSharedPoolMs.
    if (settings.timeBankMode == TimeBankMode.NONE || settings.timeBankMode == TimeBankMode.GLOBAL_RESERVE) return banks to 0L
    val key = bankKeyFor(settings, nextPlayerIndex)
    val banked = banks[key] ?: 0L
    if (banked <= 0L) return banks to 0L
    return (banks + (key to 0L)) to banked
}

/**
 * What survives [event] under [scope].
 *
 * TURN_TO_TURN used to clear everything at every event -- including the turn boundary at which
 * the next turn was about to draw the bank -- so in that scope the deposit was gone before anyone
 * could use it and banking did nothing at all. A turn's deposit now lasts exactly one turn: the
 * older ones are dropped before it is made (see [computeOmniAdvance]), and it is kept here for the
 * next turn to draw.
 */
internal fun handleTimeBankScope(currentBanks: Map<Int, Long>, scope: TimeBankScope, event: String): Map<Int, Long> {
    return when (scope) {
        TimeBankScope.TURN_TO_TURN -> if (event == "SESSION") emptyMap() else currentBanks
        TimeBankScope.ROUND_TO_ROUND -> if (event == "ROUND" || event == "GAME" || event == "SESSION") emptyMap() else currentBanks
        TimeBankScope.GAME_TO_GAME -> if (event == "GAME" || event == "SESSION") emptyMap() else currentBanks
        TimeBankScope.SESSION_WIDE -> currentBanks
    }
}

/**
 * The turns [round] holds, in the order they are played: for a FIXED round one per player, each
 * carrying the round's [OmniRoundSettings.fixedTurnPhases]; for a SEQUENCE round each of its own
 * turns once per player, every player playing the first before anyone plays the second.
 *
 * A SEQUENCE round's turns were the round's whole list: two turns set up for four players made a
 * round of two, and players 3 and 4 never played in it. They are the turns each player plays, as the
 * wizard sets them up -- one turn is a FIXED round, and a second is each player's second turn.
 * [numberOfPlayers] of 1 gives the turns as they are set up, which is what the wizard lists.
 *
 * The one place this is decided. The engine and the screens each built the list themselves, four
 * times over, and a FIXED round's synthesised turns had no phases in any of them.
 */
fun omniTurnsOf(round: OmniRoundSettings, numberOfPlayers: Int): List<OmniTurnSettings> {
    val players = numberOfPlayers.coerceAtLeast(0)
    return if (round.turnLogic == RoundTurnLogic.SEQUENCE) round.customTurns.flatMap { turn -> List(players) { turn } }
    else List(players) { OmniTurnSettings(durationMs = round.turnDurationMs, phases = round.fixedTurnPhases) }
}

/**
 * The game [state] is in. An index can be past the list when a paused session's structure has been
 * edited; it reads as the last one. The engine and the screens each looked this up themselves, ten
 * times over, some falling back to the first entry and some to the last.
 */
fun omniCurrentGame(settings: OmniSettings, state: OmniState): OmniGameSettings =
    settings.games.getOrNull(state.currentGameIndex) ?: settings.games.lastOrNull() ?: OmniGameSettings()

/** The round [state] is in; see [omniCurrentGame]. */
fun omniCurrentRound(settings: OmniSettings, state: OmniState): OmniRoundSettings {
    val game = omniCurrentGame(settings, state)
    return game.rounds.getOrNull(state.currentRoundIndex) ?: game.rounds.lastOrNull() ?: OmniRoundSettings()
}

/** The phases of the turn [state] is in; empty when that turn has none. */
internal fun omniCurrentTurnPhases(settings: OmniSettings, state: OmniState): List<OmniPhaseSettings> =
    omniTurnsOf(omniCurrentRound(settings, state), settings.numberOfPlayers).getOrNull(state.turnCounterInRound)?.phases ?: emptyList()

/**
 * Which turn of the round this is, for each player. A LOOP round starts its turn count over at every
 * pass, so the count alone read "TURN 1" for as long as the round lasted.
 */
fun omniTurnNumber(settings: OmniSettings, state: OmniState): Int {
    val players = settings.numberOfPlayers.coerceAtLeast(1)
    val turnsPerPlayer = (omniTurnsOf(omniCurrentRound(settings, state), players).size / players).coerceAtLeast(1)
    return state.roundPasses * turnsPerPlayer + state.turnCounterInRound / players + 1
}

internal fun getOmniDuration(settings: OmniSettings, level: String, gameIdx: Int = 0, roundIdx: Int = 0, playerIdx: Int = 0, phaseIdx: Int = 0): Long {
    // Was always settings.games.firstOrNull(), so any per-game duration/structure was silently
    // ignored from Game 2 onward.
    val game = settings.games.getOrNull(gameIdx) ?: settings.games.lastOrNull() ?: OmniGameSettings()
    val round = game.rounds.getOrNull(roundIdx) ?: game.rounds.lastOrNull() ?: OmniRoundSettings()
    return when (level) {
        "ROUND" -> round.durationMs
        // [playerIdx] is the turn's place in the round, which omniTurnsOf maps to the turn set up.
        "TURN" -> omniTurnsOf(round, settings.numberOfPlayers).getOrNull(playerIdx)?.durationMs ?: round.turnDurationMs
        "PHASE" -> {
            val turn = omniTurnsOf(round, settings.numberOfPlayers).getOrNull(playerIdx)
            when {
                turn == null -> OmniPhaseSettings().durationMs
                // A turn with no phases is one phase as long as the turn. It used to get a default
                // 60-second phase that advanced on its own, which ended the turn -- so with the
                // phase clock on and no phase set up, every ten-minute turn stopped after one.
                turn.phases.isEmpty() -> turn.durationMs
                else -> turn.phases.getOrNull(phaseIdx)?.durationMs ?: OmniPhaseSettings().durationMs
            }
        }
        else -> 0L
    }
}

/**
 * The clock of the first phase of a turn about to begin, with [bankedMs] drawn into the turn. A turn
 * with no phases is one phase as long as the turn (see [getOmniDuration]), so what is drawn into the
 * turn goes onto that phase as well. It went onto the turn alone: with the phase clock on, a 1:00 turn
 * given 0:20 from the bank sounded its end at 1:00, the turn clock still reading 0:20.
 */
internal fun omniFirstPhaseTimeMs(settings: OmniSettings, gameIdx: Int, roundIdx: Int, turnIdx: Int, bankedMs: Long): Long {
    val game = settings.games.getOrNull(gameIdx) ?: settings.games.lastOrNull() ?: OmniGameSettings()
    val round = game.rounds.getOrNull(roundIdx) ?: game.rounds.lastOrNull() ?: OmniRoundSettings()
    val hasPhases = omniTurnsOf(round, settings.numberOfPlayers).getOrNull(turnIdx)?.phases?.isNotEmpty() == true
    return getOmniDuration(settings, "PHASE", gameIdx = gameIdx, roundIdx = roundIdx, playerIdx = turnIdx, phaseIdx = 0) + if (hasPhases) 0L else bankedMs
}

/**
 * The player for [turnIndex] of the round, on the session's [tablePass]: SNAKE turns back at every
 * pass round the table and ROTATE moves on by one, as the wizard's patterns say. See
 * [OmniState.tablePass], and [omniTablePassAt] for when a pass begins.
 */
internal fun calculateNextPlayerIndex(turnIndex: Int, tablePass: Int, settings: OmniSettings): Int {
    val numPlayers = settings.numberOfPlayers.coerceAtLeast(1)
    return when (settings.playerOrderType) {
        PlayerOrderType.LINEAR -> turnIndex % numPlayers
        PlayerOrderType.SNAKE -> if (tablePass % 2 == 0) turnIndex % numPlayers else (numPlayers - 1) - (turnIndex % numPlayers)
        PlayerOrderType.ROTATE -> (turnIndex + tablePass) % numPlayers
        // RANDOM is drawn once per round into OmniState.roundPlayerOrder; this branch is only the
        // fallback for a state whose order is missing (and stays deterministic on purpose).
        PlayerOrderType.RANDOM -> turnIndex % numPlayers
    }
}

/** How many turns a round holds -- the same sizing computeOmniAdvance uses for its turn list. */
internal fun omniTurnCount(settings: OmniSettings, gameIdx: Int, roundIdx: Int): Int {
    val game = settings.games.getOrNull(gameIdx) ?: settings.games.lastOrNull() ?: OmniGameSettings()
    val round = game.rounds.getOrNull(roundIdx) ?: game.rounds.lastOrNull() ?: OmniRoundSettings()
    return omniTurnsOf(round, settings.numberOfPlayers).size
}

/**
 * Draws one player, favouring whoever is behind: a player's weight is its shortfall against the
 * most-played player so far, plus one so nobody is ever excluded outright. The draw stays
 * genuinely random -- taking two turns in a row is allowed -- but the odds of a third keep
 * dropping, so gaps close instead of accumulating over a long round.
 */
private fun adaptivePick(turnsTaken: IntArray, exclude: Int?, random: Random): Int {
    val candidates = drawCandidates(turnsTaken.size, exclude)
    val mostPlayed = turnsTaken.max()
    val weights = candidates.map { 1 + (mostPlayed - turnsTaken[it]) }
    var ticket = random.nextInt(weights.sum())
    candidates.forEachIndexed { i, player ->
        ticket -= weights[i]
        if (ticket < 0) return player
    }
    return candidates.last()
}

/** An even draw: every eligible player equally likely, however much they have already played. */
private fun uniformPick(numPlayers: Int, exclude: Int?, random: Random): Int {
    val candidates = drawCandidates(numPlayers, exclude)
    return candidates[random.nextInt(candidates.size)]
}

/** Excluding the previous player must never empty the pool (it would at a single player). */
private fun drawCandidates(numPlayers: Int, exclude: Int?): List<Int> =
    (0 until numPlayers).filter { it != exclude }.ifEmpty { (0 until numPlayers).toList() }

/**
 * Draws the player for each turn of one round under [PlayerOrderType.RANDOM].
 *
 * Two shapes, per [OmniSettings.randomEachTurn]: a shuffled permutation (everyone plays once per
 * round, repeated in fresh blocks if the round holds more turns than there are players), or a draw
 * per turn -- self-balancing via [adaptivePick] (turn counts start fresh each round) or an even
 * [uniformPick], per [OmniSettings.randomAutoBalance]. [previousPlayer] is the player who just
 * played, used to honour [OmniSettings.randomAvoidBackToBack] across the round boundary.
 */
internal fun generateOmniRoundOrder(
    settings: OmniSettings,
    turnCount: Int,
    previousPlayer: Int?,
    random: Random = Random.Default,
): List<Int> {
    val numPlayers = settings.numberOfPlayers.coerceAtLeast(1)
    if (turnCount <= 0) return emptyList()
    val avoidRepeat = settings.randomAvoidBackToBack && numPlayers > 1
    val order = ArrayList<Int>(turnCount)
    var last = previousPlayer

    if (settings.randomEachTurn) {
        val turnsTaken = IntArray(numPlayers)
        repeat(turnCount) {
            val exclude = if (avoidRepeat) last else null
            val pick =
                if (settings.randomAutoBalance) adaptivePick(turnsTaken, exclude, random)
                else uniformPick(numPlayers, exclude, random)
            order.add(pick)
            turnsTaken[pick]++
            last = pick
        }
    } else {
        while (order.size < turnCount) {
            val block = (0 until numPlayers).shuffled(random).toMutableList()
            // Swapping the head away is enough to break a repeat across the block boundary, and
            // unlike reshuffling until it passes it always terminates.
            if (avoidRepeat && last != null && block.first() == last) {
                val other = 1 + random.nextInt(numPlayers - 1)
                val head = block[0]
                block[0] = block[other]
                block[other] = head
            }
            for (player in block) {
                if (order.size >= turnCount) break
                order.add(player)
                last = player
            }
        }
    }
    return order
}

/** The order to store when a round starts -- only RANDOM needs one. */
internal fun omniRoundOrderFor(
    settings: OmniSettings,
    gameIdx: Int,
    roundIdx: Int,
    previousPlayer: Int?,
    random: Random = Random.Default,
): List<Int> =
    if (settings.playerOrderType != PlayerOrderType.RANDOM) emptyList()
    else generateOmniRoundOrder(settings, omniTurnCount(settings, gameIdx, roundIdx), previousPlayer, random)

/**
 * The player taking [turnIndex] of the current round, reading the drawn order under RANDOM. An order
 * drawn for more players than there now are -- the count lowered on a paused session, then resumed --
 * named players who were gone: the screen wrapped them onto someone else, and their banked time went
 * where nobody drew it.
 */
internal fun omniPlayerForTurn(order: List<Int>, turnIndex: Int, tablePass: Int, settings: OmniSettings): Int =
    if (settings.playerOrderType == PlayerOrderType.RANDOM) {
        order.getOrNull(turnIndex)?.takeIf { it < settings.numberOfPlayers } ?: calculateNextPlayerIndex(turnIndex, tablePass, settings)
    } else {
        calculateNextPlayerIndex(turnIndex, tablePass, settings)
    }

/**
 * The table pass of [nextTurnIdx], the turn about to begin, after the one [state] was in. A pass
 * begins with every round's first turn -- a LOOP round's next pass, a new round, a new game -- and
 * within a round at each multiple of the player count: a round of two turns a player is two passes.
 * A round cut short in the middle of a pass ends that pass with it.
 */
internal fun omniTablePassAt(state: OmniState, nextTurnIdx: Int, settings: OmniSettings): Int =
    if (nextTurnIdx % settings.numberOfPlayers.coerceAtLeast(1) == 0) state.tablePass + 1 else state.tablePass

/**
 * Whether, in [round], each player plays once and keeps a bank of their own: their deposit is then
 * drawn on their turn in the next round, and the end of the round must not empty it.
 */
internal fun omniNobodyPlaysTwice(settings: OmniSettings, round: OmniRoundSettings): Boolean =
    settings.timeBankMode == TimeBankMode.ACCUMULATIVE && round.roundEndBehavior == RoundEndBehavior.ADVANCE &&
        omniTurnsOf(round, settings.numberOfPlayers).size <= settings.numberOfPlayers

/**
 * What the turn now ending puts by. Under "one turn", and under "one round" where each player plays
 * once a round, saved time is for the player's next turn only: what they drew from the bank and did
 * not spend goes, and only what they saved of the turn's own time is put by -- their own time spent
 * first, the drawn time after it. It was all put by again, so time drawn and left over went on from
 * turn to turn: "one round" kept a player's savings to the end of the game, as "one game" did, and
 * "one turn" let them build up. Under "one game" and "the whole session" savings are meant to build.
 */
internal fun omniTurnSavings(state: OmniState, settings: OmniSettings): Long {
    val oneTurnOnly = settings.timeBankScope == TimeBankScope.TURN_TO_TURN ||
        (settings.timeBankScope == TimeBankScope.ROUND_TO_ROUND && omniNobodyPlaysTwice(settings, omniCurrentRound(settings, state)))
    return if (oneTurnOnly) (state.currentTurnTimeMs - state.turnDrawnMs).coerceAtLeast(0) else state.currentTurnTimeMs
}

/**
 * Advances the Omni session by exactly one step (phase, or turn/round/game/session if the current
 * one is exhausted), normally called from the manual Next button.
 *
 * forceLevel lets a level's own clock reaching zero (see OmniSettings *ForcesCutoff fields) cut
 * short whatever is happening inside that level instead of waiting for it to finish naturally:
 * TURN/ROUND/GAME treat the phase/turn/round respectively as exhausted regardless of how much of
 * it is actually left, cascading exactly like the natural-exhaustion path already does. SESSION
 * ends the whole session immediately. Phase-level cutoff needs no special case: advancing by one
 * phase (the default, forceLevel = null) already is "cut this phase short".
 *
 * Callers must ensure `!state.isInTransition` — the only caller (OmniTimerScreen's manual Next
 * button) is wired to render `TransitionOverlay`/`confirmOmniReady()` instead while a transition
 * is showing, so this is never invoked mid-transition.
 */
internal fun computeOmniAdvance(
    state: OmniState,
    settings: OmniSettings,
    forceLevel: String? = null,
    random: Random = Random.Default,
): OmniState {
    // Leftover turn time is banked only on the paths where the turn actually ends
    // (turn/round/game/session advance). The pure phase-advance return below must NOT apply
    // this: the turn keeps its remaining time, so crediting it there banked the full remainder
    // again at every phase boundary — banks ballooned with phases + time bank enabled.
    // In the turn scope a bank lasts one turn, so whatever an earlier turn left undrawn in this
    // bank is dropped before this turn makes its own deposit. This bank only: every bank was
    // emptied, and with one bank per player (Accumulative) the next player's turn wiped each
    // deposit before its owner played again -- nobody ever got any time. The shared reserve is one
    // bank, and is emptied as before.
    val bankBase = if (settings.timeBankScope == TimeBankScope.TURN_TO_TURN)
        state.copy(playerTimeBanks = state.playerTimeBanks - bankKeyFor(settings, state.currentPlayerIndex))
    else state
    val updatedBanks = applyOmniTimeBanking(bankBase, settings, state.currentPlayerIndex, omniTurnSavings(state, settings))

    if (forceLevel == "SESSION") {
        return state.copy(isRunning = false, isInTransition = true, transitionLabel = "SESSION", playerTimeBanks = handleTimeBankScope(updatedBanks, settings.timeBankScope, "SESSION"))
    }

    var nextPhaseIdx = state.currentPhaseIndex + 1
    // Raw, ever-incrementing turn count within the round -- NOT currentPlayerIndex, which is
    // already reduced to [0, numberOfPlayers) by calculateNextPlayerIndex() below and would
    // double-apply the player-order transform for ROTATE/SNAKE (see OmniState.turnCounterInRound).
    var nextTurnIdx = state.turnCounterInRound

    val currentGameIdx = state.currentGameIndex
    val currentGame = omniCurrentGame(settings, state)
    val currentRound = omniCurrentRound(settings, state)
    // FIXED rounds always have exactly numberOfPlayers turns; customTurns left over from a
    // previous SEQUENCE configuration must not inflate the count (getOmniDuration and the UI
    // already assume numberOfPlayers for FIXED).
    val turnsList = omniTurnsOf(currentRound, settings.numberOfPlayers)
    val currentTurn = turnsList.getOrNull(nextTurnIdx) ?: OmniTurnSettings(durationMs = currentRound.turnDurationMs)

    var nextRoundIdx = state.currentRoundIndex

    val phaseDone = !settings.usePhaseClock || nextPhaseIdx >= currentTurn.phases.size ||
        forceLevel == "TURN" || forceLevel == "ROUND" || forceLevel == "GAME"
    if (phaseDone) {
        nextPhaseIdx = 0
        nextTurnIdx++

        var loopedRound = false
        val turnDone = nextTurnIdx >= turnsList.size || forceLevel == "ROUND" || forceLevel == "GAME"
        if (turnDone) {
            // A LOOP round ends when its round clock does, so it loops only with one running: with
            // the round clock off, or a round of 0:00, Next went round the same players for ever.
            // Nor with its clock already run out: it is the clock reaching zero that ends the loop, and
            // one already there never reaches it again. A round whose clock had run out, then set to
            // loop on a paused session -- or a round of 0:00 then given a time -- went round for ever,
            // with Reset the only way out. In a session nobody edited the clock's last tick ends the
            // round before Next can find it at zero, which is why this never showed in play.
            val roundCanEnd = settings.useRoundClock && state.currentRoundTimeMs > 0 &&
                getOmniDuration(settings, "ROUND", gameIdx = currentGameIdx, roundIdx = state.currentRoundIndex) > 0
            if (currentRound.roundEndBehavior == RoundEndBehavior.LOOP && roundCanEnd && forceLevel != "GAME" && forceLevel != "ROUND") {
                nextTurnIdx = 0
                loopedRound = true
            } else {
                nextTurnIdx = 0
                nextRoundIdx++
                val roundDone = nextRoundIdx >= currentGame.rounds.size || forceLevel == "GAME"
                if (roundDone) {
                    val nextFinalGameIdx = state.currentGameIndex + 1
                    if (nextFinalGameIdx >= settings.games.size) {
                        return state.copy(isRunning = false, isInTransition = true, transitionLabel = "SESSION", playerTimeBanks = handleTimeBankScope(updatedBanks, settings.timeBankScope, "SESSION"))
                    }
                    val gameBanks = handleTimeBankScope(updatedBanks, settings.timeBankScope, "GAME")
                    val nextGameOrder = omniRoundOrderFor(settings, nextFinalGameIdx, 0, state.currentPlayerIndex, random)
                    val nextGamePass = omniTablePassAt(state, 0, settings)
                    val nextGamePlayerIdx = omniPlayerForTurn(nextGameOrder, 0, nextGamePass, settings)
                    val (drawnBanks, bankedMs) = drawOmniBank(gameBanks, settings, nextGamePlayerIdx)
                    return state.copy(
                        currentGameIndex = nextFinalGameIdx, currentRoundIndex = 0, currentPlayerIndex = nextGamePlayerIdx,
                        currentPhaseIndex = 0, turnCounterInRound = 0, roundPlayerOrder = nextGameOrder,
                        isInTransition = omniGamePauseMs(settings) > 0, transitionTimeRemainingMs = omniGamePauseMs(settings), transitionLabel = "GAME", roundPasses = 0, tablePass = nextGamePass,
                        currentRoundTimeMs = getOmniDuration(settings, "ROUND", gameIdx = nextFinalGameIdx, roundIdx = 0),
                        currentTurnTimeMs = getOmniDuration(settings, "TURN", gameIdx = nextFinalGameIdx, roundIdx = 0, playerIdx = 0) + bankedMs,
                        currentPhaseTimeMs = omniFirstPhaseTimeMs(settings, nextFinalGameIdx, 0, 0, bankedMs),
                        currentGameTimeMs = settings.games.getOrNull(nextFinalGameIdx)?.durationMs ?: settings.gameDurationMs,
                        playerTimeBanks = drawnBanks, turnDrawnMs = bankedMs
                    )
                }
                // A player's own bank is drawn on their next turn, and in a round where nobody plays
                // twice that is always in the next one: emptied here, a deposit was shown in reserve
                // through the other players' turns and then gone, and banking did nothing in the
                // default scope. The shared reserve can be drawn by whoever is next, and ends with the
                // round as the scope says.
                val nobodyPlaysTwice = omniNobodyPlaysTwice(settings, currentRound)
                val roundBanks = if (nobodyPlaysTwice) updatedBanks else handleTimeBankScope(updatedBanks, settings.timeBankScope, "ROUND")
                val nextRoundOrder = omniRoundOrderFor(settings, currentGameIdx, nextRoundIdx, state.currentPlayerIndex, random)
                val nextRoundPass = omniTablePassAt(state, nextTurnIdx, settings)
                val nextPlayerIdx = omniPlayerForTurn(nextRoundOrder, nextTurnIdx, nextRoundPass, settings)
                val (drawnBanks, bankedMs) = drawOmniBank(roundBanks, settings, nextPlayerIdx)
                return state.copy(
                    currentRoundIndex = nextRoundIdx, currentPlayerIndex = nextPlayerIdx, currentPhaseIndex = nextPhaseIdx,
                    turnCounterInRound = nextTurnIdx, roundPlayerOrder = nextRoundOrder,
                    isInTransition = omniRoundPauseMs(settings) > 0, transitionTimeRemainingMs = omniRoundPauseMs(settings), transitionLabel = "ROUND", roundPasses = 0, tablePass = nextRoundPass,
                    currentRoundTimeMs = getOmniDuration(settings, "ROUND", gameIdx = currentGameIdx, roundIdx = nextRoundIdx),
                    currentTurnTimeMs = getOmniDuration(settings, "TURN", gameIdx = currentGameIdx, roundIdx = nextRoundIdx, playerIdx = nextTurnIdx) + bankedMs,
                    currentPhaseTimeMs = omniFirstPhaseTimeMs(settings, currentGameIdx, nextRoundIdx, nextTurnIdx, bankedMs),
                    playerTimeBanks = drawnBanks, turnDrawnMs = bankedMs
                )
            }
        }
        val turnBanks = handleTimeBankScope(updatedBanks, settings.timeBankScope, "TURN")
        // A LOOP round starting its turns over is a fresh pass, so it gets a fresh draw; an
        // ordinary turn keeps reading the order drawn when the round started.
        val turnOrder = if (loopedRound) omniRoundOrderFor(settings, currentGameIdx, nextRoundIdx, state.currentPlayerIndex, random) else state.roundPlayerOrder
        val nextPass = omniTablePassAt(state, nextTurnIdx, settings)
        val nextPlayerIdx = omniPlayerForTurn(turnOrder, nextTurnIdx, nextPass, settings)
        val (drawnBanks, bankedMs) = drawOmniBank(turnBanks, settings, nextPlayerIdx)
        return state.copy(
            currentPlayerIndex = nextPlayerIdx, currentPhaseIndex = nextPhaseIdx, turnCounterInRound = nextTurnIdx, roundPlayerOrder = turnOrder,
            // Only where there is a pause. With none, the screen flashed TURN FINISHED for a tick at
            // every turn; and a choice of Ready left from when pauses were on, whose switch goes with
            // them, stopped the game on "I AM READY" after every turn with nothing to wait for.
            isInTransition = settings.interTurnPauseMs > 0, transitionTimeRemainingMs = settings.interTurnPauseMs, transitionLabel = "TURN",
            roundPasses = if (loopedRound) state.roundPasses + 1 else state.roundPasses,
            tablePass = nextPass,
            currentTurnTimeMs = getOmniDuration(settings, "TURN", gameIdx = currentGameIdx, roundIdx = nextRoundIdx, playerIdx = nextTurnIdx) + bankedMs,
            // Without this, the new turn inherited the old turn's spent phase clock (usually 0):
            // the phase display froze at 00:00 for the rest of the session and the <10s
            // fast-tick path kept the ticker at 10ms permanently.
            currentPhaseTimeMs = omniFirstPhaseTimeMs(settings, currentGameIdx, nextRoundIdx, nextTurnIdx, bankedMs),
            playerTimeBanks = drawnBanks, turnDrawnMs = bankedMs
        )
    }
    return state.copy(currentPhaseIndex = nextPhaseIdx, currentPhaseTimeMs = getOmniDuration(settings, "PHASE", gameIdx = currentGameIdx, roundIdx = nextRoundIdx, playerIdx = nextTurnIdx, phaseIdx = nextPhaseIdx))
}

/**
 * A stored session as it is taken back: paused, since nothing ran it while it was away, and with the
 * player on turn one of [settings]'s, whose count may have changed since. Null for one that is no
 * session to go back to -- never started, or run to its end.
 */
internal fun omniSessionToRestore(saved: OmniState?, settings: OmniSettings): OmniState? {
    if (saved == null || !saved.hasStarted || (saved.isInTransition && saved.transitionLabel == "SESSION")) return null
    val players = settings.numberOfPlayers.coerceAtLeast(1)
    return saved.copy(
        isRunning = false,
        currentPlayerIndex = saved.currentPlayerIndex.takeIf { it in 0 until players } ?: 0,
    )
}

/**
 * What the background notification shows for a running Omni session: the player on turn, and the
 * time left of their turn while one is counting down. Null when nothing is running, and the service
 * can stop. Between turns, during the launch countdown and with the turn clock off, it says only that
 * the clock runs: no turn is counting down to anything.
 *
 * What it sounds at, and so what the phone is kept awake for, is wider; see [omniNextDueMs].
 *
 * The service kept the chess clock alone, so a session left running in the background was the first
 * thing Android closed.
 */
fun omniBackgroundClockOf(state: OmniState, settings: OmniSettings): BackgroundClock? {
    if (!state.isRunning || !state.hasStarted) return null
    val turnLeft = omniTurnLeftMs(state, settings)
    val counting = settings.useTurnClock && !state.isInTransition && !state.isLaunching && turnLeft > 0
    val countdown = turnLeft.takeIf { counting }
    return BackgroundClock(
        playerIndex = state.currentPlayerIndex % settings.numberOfPlayers.coerceAtLeast(1) + 1,
        countdownMs = countdown,
        soundsInMs = omniNextDueMs(state, settings),
    )
}

/**
 * How long until a running session next does something by itself: the soonest of every clock that
 * is counting. Null when none is, and the session waits for a hand.
 *
 * The turn's clock is one of five, and the one a session may well not use. A round's limit, a
 * game's or the session's ends on a sound and on what comes next just as a turn does, and with the
 * screen off the phone slept through all three: with the turn clock off nothing kept it awake at
 * all, and with it on, a round that ended before the turn did was still slept through. The pause
 * between turns and the launch countdown were, too -- a session came back from a ten-second pause
 * minutes late -- and during a pause only the clocks told to run through it count.
 */
/**
 * The pause at the end of a round, and of a game: their own, and never less than the one between turns.
 * Every one of them is also a turn ending and another beginning -- the device passed on all the same --
 * and with a pause set between turns but none between rounds, the last turn of a round went straight
 * to the next player with no pause at all.
 */
internal fun omniRoundPauseMs(settings: OmniSettings): Long = maxOf(settings.interRoundPauseMs, settings.interTurnPauseMs)

/** See [omniRoundPauseMs]. */
internal fun omniGamePauseMs(settings: OmniSettings): Long = maxOf(settings.interGamePauseMs, settings.interTurnPauseMs)

/** Which clocks run through a pause; see [omniPauseClocks]. */
internal class OmniPauseClocks(val global: Boolean, val game: Boolean, val round: Boolean)

/**
 * The clocks a pause of [transitionLabel] runs: those its pauseDeductsFrom* switch is on for, and of
 * those only a clock that is the same on both sides of the pause. A pause between turns is inside its
 * round, so it can cost the round; one between rounds is in no round, and between games in no game.
 *
 * The round and game clocks were run through every pause. By the pause between rounds the next round
 * is already loaded, so it was the round still to come that paid: a 60-second pause before a 30-second
 * round emptied it, and with a cutoff or a looping round it ended before anyone had played in it. The
 * pause between games did the same to the next game's clock.
 */
internal fun omniPauseClocks(settings: OmniSettings, transitionLabel: String) = OmniPauseClocks(
    global = settings.pauseDeductsFromGlobal && settings.useGlobalClock,
    game = settings.pauseDeductsFromGame && settings.useGameClock && transitionLabel != "GAME",
    round = settings.pauseDeductsFromRound && settings.useRoundClock && transitionLabel == "TURN",
)

internal fun omniNextDueMs(state: OmniState, settings: OmniSettings): Long? {
    if (state.isLaunching) return state.launchTimeRemainingMs.takeIf { it > 0 }
    val pause = omniPauseClocks(settings, state.transitionLabel)
    val counting = if (state.isInTransition) listOf(
        state.transitionTimeRemainingMs,
        state.currentGlobalTimeMs.takeIf { pause.global },
        state.currentGameTimeMs.takeIf { pause.game },
        state.currentRoundTimeMs.takeIf { pause.round },
    ) else listOf(
        state.currentGlobalTimeMs.takeIf { settings.useGlobalClock },
        state.currentGameTimeMs.takeIf { settings.useGameClock },
        state.currentRoundTimeMs.takeIf { settings.useRoundClock },
        omniTurnLeftMs(state, settings).takeIf { settings.useTurnClock },
        state.currentPhaseTimeMs.takeIf { settings.usePhaseClock },
    )
    // A clock at zero has already said what it had to say; see computeOmniTick, which sounds a
    // clock only as it crosses.
    return counting.filterNotNull().filter { it > 0 }.minOrNull()
}

/** What of [state] is worth storing: a session under way, or nothing; see [omniSessionToRestore]. */
internal fun omniSessionToStore(state: OmniState): OmniState? =
    state.takeIf { it.hasStarted && !(it.isInTransition && it.transitionLabel == "SESSION") }

internal fun createInitialOmniState(settings: OmniSettings): OmniState {
    val order = omniRoundOrderFor(settings, gameIdx = 0, roundIdx = 0, previousPlayer = null)
    return OmniState(
        currentGlobalTimeMs = settings.globalDurationMs,
        currentGameTimeMs = settings.games.firstOrNull()?.durationMs ?: settings.gameDurationMs,
        currentRoundTimeMs = getOmniDuration(settings, "ROUND", gameIdx = 0, roundIdx = 0),
        currentTurnTimeMs = getOmniDuration(settings, "TURN", gameIdx = 0, roundIdx = 0, playerIdx = 0),
        currentPhaseTimeMs = getOmniDuration(settings, "PHASE", gameIdx = 0, roundIdx = 0, playerIdx = 0, phaseIdx = 0),
        currentPlayerIndex = omniPlayerForTurn(order, 0, 0, settings),
        turnCounterInRound = 0,
        roundPlayerOrder = order,
        playerTimeBanks = emptyMap()
    )
}

/** The sounds a tick of the Omni clock owes, in the order they fall due. */
internal enum class OmniSound { GAME_END, ROUND_END, TURN_END }

/** What [computeOmniTick] decided: the next state, and the sounds for the ViewModel to play. */
internal class OmniTick(val state: OmniState, val sounds: List<OmniSound>)

/**
 * One tick of a running Omni session. Pure like [computeOmniAdvance], which is what it hands the
 * cutoffs to, and for the same reason: this was the one part of the engine no test could reach.
 */
internal fun computeOmniTick(state: OmniState, delta: Long, settings: OmniSettings): OmniTick {
    val sounds = mutableListOf<OmniSound>()
    var newState = state

    if (state.isLaunching) {
        val newLaunchRem = (state.launchTimeRemainingMs - delta).coerceAtLeast(0)
        newState = newState.copy(launchTimeRemainingMs = newLaunchRem, isLaunching = newLaunchRem > 0)
        if (newLaunchRem > 0) return OmniTick(newState, sounds)
        // The tick that ends the countdown counts whole for the clocks, the part of it before the
        // launch included: a tenth of a second at most, and what OmniSimulationTest's rule that each
        // clock loses the time that passed is written against.
    }

    if (state.isInTransition) {
        val newTransition = (state.transitionTimeRemainingMs - delta).coerceAtLeast(0)
        // Only from clocks in use. A clock switched off still drained during the pauses:
        // hidden, it ran out after enough of them, and ended its round or game unannounced.
        // Nor from the round or game still to come; see omniPauseClocks.
        val pause = omniPauseClocks(settings, state.transitionLabel)
        newState = newState.copy(
            transitionTimeRemainingMs = newTransition,
            currentGlobalTimeMs = if (pause.global) (state.currentGlobalTimeMs - delta).coerceAtLeast(0) else state.currentGlobalTimeMs,
            currentGameTimeMs = if (pause.game) (state.currentGameTimeMs - delta).coerceAtLeast(0) else state.currentGameTimeMs,
            currentRoundTimeMs = if (pause.round) (state.currentRoundTimeMs - delta).coerceAtLeast(0) else state.currentRoundTimeMs
        )
        // A clock drained to zero by pauseDeductsFrom* during the pause still owes its
        // end-of-level sound and cutoff; without these checks the crossing happened
        // outside the main tick path and was never noticed (oldX > 0 was already false
        // by the time the transition ended).
        val oldG = state.currentGlobalTimeMs; val oldGa = state.currentGameTimeMs; val oldR = state.currentRoundTimeMs
        if (oldG > 0 && newState.currentGlobalTimeMs <= 0 && settings.soundGameEnd) sounds += OmniSound.GAME_END
        if (oldGa > 0 && newState.currentGameTimeMs <= 0 && settings.soundGameEnd) sounds += OmniSound.GAME_END
        if (oldR > 0 && newState.currentRoundTimeMs <= 0 && settings.soundRoundEnd) sounds += OmniSound.ROUND_END
        val pausedRound = omniCurrentRound(settings, state)
        val pausedForce = when {
            settings.globalForcesCutoff && oldG > 0 && newState.currentGlobalTimeMs <= 0 -> "SESSION"
            settings.gameForcesCutoff && oldGa > 0 && newState.currentGameTimeMs <= 0 -> "GAME"
            (settings.roundForcesCutoff || pausedRound.roundEndBehavior == RoundEndBehavior.LOOP) && oldR > 0 && newState.currentRoundTimeMs <= 0 -> "ROUND"
            else -> null
        }
        if (pausedForce != null) {
            // The pause already shows the next turn, which nobody has played. Banked as if it
            // had been, its whole fresh turn went into the incoming player's bank -- a free
            // turn's worth. What they drew from their bank goes back; nothing more.
            val fresh = getOmniDuration(settings, "TURN", gameIdx = newState.currentGameIndex, roundIdx = newState.currentRoundIndex, playerIdx = newState.turnCounterInRound)
            // What is left is that drawn time, unspent and owed back whole: not drawn time the
            // player had and did not use, which omniTurnSavings lets go.
            newState = computeOmniAdvance(newState.copy(currentTurnTimeMs = (newState.currentTurnTimeMs - fresh).coerceAtLeast(0), turnDrawnMs = 0), settings, pausedForce)
        } else if (newTransition <= 0 && settings.transitionType == TransitionType.AUTOMATIC) { newState = newState.copy(isInTransition = false) }
        return OmniTick(newState, sounds)
    }

    val oldGlobal = state.currentGlobalTimeMs; val oldGame = state.currentGameTimeMs; val oldRound = state.currentRoundTimeMs; val oldTurn = omniTurnLeftMs(state, settings); val oldPhase = state.currentPhaseTimeMs
    if (settings.useGlobalClock) newState = newState.copy(currentGlobalTimeMs = (newState.currentGlobalTimeMs - delta).coerceAtLeast(0))
    if (settings.useGameClock) newState = newState.copy(currentGameTimeMs = (newState.currentGameTimeMs - delta).coerceAtLeast(0))
    if (settings.useRoundClock) newState = newState.copy(currentRoundTimeMs = (newState.currentRoundTimeMs - delta).coerceAtLeast(0))
    if (settings.useTurnClock) {
        // What the tick runs past the turn's own time comes off the shared reserve, while there is one.
        val past = (delta - newState.currentTurnTimeMs).coerceAtLeast(0)
        val pool = omniSharedPoolMs(newState, settings)
        newState = newState.copy(currentTurnTimeMs = (newState.currentTurnTimeMs - delta).coerceAtLeast(0))
        if (past > 0 && pool > 0) newState = newState.copy(playerTimeBanks = newState.playerTimeBanks + (OMNI_GLOBAL_TIME_BANK_KEY to (pool - past).coerceAtLeast(0)))
    }
    if (settings.usePhaseClock) newState = newState.copy(currentPhaseTimeMs = (newState.currentPhaseTimeMs - delta).coerceAtLeast(0))

    if (oldGlobal > 0 && newState.currentGlobalTimeMs <= 0 && settings.soundGameEnd) sounds += OmniSound.GAME_END
    if (oldGame > 0 && newState.currentGameTimeMs <= 0 && settings.soundGameEnd) sounds += OmniSound.GAME_END
    if (oldRound > 0 && newState.currentRoundTimeMs <= 0 && settings.soundRoundEnd) sounds += OmniSound.ROUND_END
    // The turn ends with its own time and the shared reserve behind it both gone.
    val newTurn = omniTurnLeftMs(newState, settings)
    if (oldTurn > 0 && newTurn <= 0 && settings.soundTurnEnd) sounds += OmniSound.TURN_END
    // The same sound, so one is enough when both end together, as a turn with no phases always does.
    val turnEnded = oldTurn > 0 && newTurn <= 0
    // A turn with no phases is one phase, the turn itself, whose end the turn's own sound says: it
    // runs on into the shared reserve, and its phase clock, run out with the turn's own time, rang early.
    val phaseIsTheTurn = settings.useTurnClock && omniCurrentTurnPhases(settings, state).isEmpty()
    if (oldPhase > 0 && newState.currentPhaseTimeMs <= 0 && settings.soundTurnEnd && !turnEnded && !phaseIsTheTurn) sounds += OmniSound.TURN_END

    // Whichever level with *ForcesCutoff enabled crossed to zero this tick forces an advance,
    // outermost first (a session/game/round cutoff already implies whatever is nested inside
    // it is being cut short too, so there is never a need to apply more than one per tick).
    // A LOOP round has no natural turn-exhaustion end (computeOmniAdvance keeps cycling its
    // turns), so its round clock expiring IS its end — without this, a LOOP round could
    // literally never finish unless roundForcesCutoff happened to be enabled.
    val tickRound = omniCurrentRound(settings, state)
    val loopRoundEnds = tickRound.roundEndBehavior == RoundEndBehavior.LOOP
    val forceLevel = when {
        settings.globalForcesCutoff && oldGlobal > 0 && newState.currentGlobalTimeMs <= 0 -> "SESSION"
        settings.gameForcesCutoff && oldGame > 0 && newState.currentGameTimeMs <= 0 -> "GAME"
        (settings.roundForcesCutoff || loopRoundEnds) && oldRound > 0 && newState.currentRoundTimeMs <= 0 -> "ROUND"
        settings.turnForcesCutoff && oldTurn > 0 && newTurn <= 0 -> "TURN"
        // The phase cutoff switch alone. The phase's own "auto advance" was read beside
        // it, and that one is true by default with nothing in the wizard to change it: every
        // phase with a duration advanced on its own, the switch did nothing, and a turn
        // ended by itself when its last phase did, its remaining time banked.
        // Only for a turn that has phases: the phase clock of one without is the turn
        // itself, and cutting it off would end every turn whatever turnForcesCutoff says. Nor for
        // its last phase, which has no phase after it to cut to: advancing from it ends the turn,
        // and that is turnForcesCutoff's to say.
        settings.phaseForcesCutoff &&
            state.currentPhaseIndex < omniCurrentTurnPhases(settings, state).size - 1 &&
            oldPhase > 0 && newState.currentPhaseTimeMs <= 0 -> "PHASE"
        else -> null
    }
    if (forceLevel != null) {
        newState = computeOmniAdvance(newState, settings, if (forceLevel == "PHASE") null else forceLevel)
    }

    return OmniTick(newState, sounds)
}

/** More turns than any sleep is worth following one by one; past it the rest is taken at once. */
private const val MAX_OMNI_CATCH_UP_STEPS = 500

/**
 * How much of [delta] one [computeOmniTick] may take: up to the next thing that ends -- the launch
 * countdown, the pause, or the first of the clocks in use to reach zero.
 *
 * A tick applies one cutoff, whatever its length, and holds each clock at zero. The app frozen in
 * the background with a session left running -- Lite has no service to keep it awake -- came back
 * with one long tick: ten minutes of one-minute turns passed a single turn, the next began whole,
 * and the game and session clocks, ten minutes down, no longer agreed with the turns played.
 */
internal fun omniCatchUpStepMs(state: OmniState, delta: Long, settings: OmniSettings): Long {
    val ends = when {
        state.isLaunching -> listOf(state.launchTimeRemainingMs)
        state.isInTransition -> omniPauseClocks(settings, state.transitionLabel).let { pause ->
            listOfNotNull(
                state.transitionTimeRemainingMs,
                state.currentGlobalTimeMs.takeIf { pause.global },
                state.currentGameTimeMs.takeIf { pause.game },
                state.currentRoundTimeMs.takeIf { pause.round },
            )
        }
        else -> listOfNotNull(
            state.currentGlobalTimeMs.takeIf { settings.useGlobalClock },
            state.currentGameTimeMs.takeIf { settings.useGameClock },
            state.currentRoundTimeMs.takeIf { settings.useRoundClock },
            omniTurnLeftMs(state, settings).takeIf { settings.useTurnClock },
            state.currentPhaseTimeMs.takeIf { settings.usePhaseClock },
        )
    }
    val next = ends.filter { it > 0 }.minOrNull() ?: return delta
    return minOf(delta, next)
}

/** [delta] of a running session, in the steps [omniCatchUpStepMs] cuts it into, its sounds each once. */
internal fun computeOmniTicks(state: OmniState, delta: Long, settings: OmniSettings): OmniTick {
    var current = state
    var left = delta
    var steps = 0
    val sounds = LinkedHashSet<OmniSound>()
    while (true) {
        val step = if (steps++ < MAX_OMNI_CATCH_UP_STEPS) omniCatchUpStepMs(current, left, settings) else left
        val tick = computeOmniTick(current, step, settings)
        sounds += tick.sounds
        current = tick.state
        left -= step
        if (left <= 0 || !current.isRunning) break
    }
    return OmniTick(current, sounds.toList())
}

/**
 * Whether a clock on show is in its last ten seconds, where it counts in hundredths. Neither clock
 * counts when it is switched off: a turn clock left off stands at the length its turn was given,
 * and one given under ten seconds held the ticker at a hundred frames a second for the whole turn.
 */
internal fun omniNeedsFastTick(state: OmniState, settings: OmniSettings): Boolean =
    (settings.useTurnClock && state.currentTurnTimeMs in 1 until 10_000) ||
        (settings.usePhaseClock && state.currentPhaseTimeMs in 1 until 10_000)

class OmniTimerViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsRepo = SettingsRepository(application)
    private val soundManager = SoundManager(application)

    private val _omniSettings = MutableStateFlow(OmniSettings())
    val omniSettings: StateFlow<OmniSettings> = _omniSettings.asStateFlow()

    private val _omniState = MutableStateFlow(createInitialOmniState(OmniSettings()))
    val omniState: StateFlow<OmniState> = _omniState.asStateFlow()

    private var timerJob: Job? = null
    private var settingsUpdatedBeforeLoad = false

    /** [SystemClock.elapsedRealtime]; see the note on the same field in [ChessTimerViewModel]. */
    private var lastTickTime: Long = 0

    // With a handler, as the clock's has: a write that fails is logged, and does not close the app.
    private val writerScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.e("OmniTimerViewModel", "A write to storage failed", e) }
    )

    /** When the session was last written; see [saveSession]. [SystemClock.elapsedRealtime]. */
    private var lastSessionSave = 0L

    /**
     * Writes the session as it stands, or takes it away when there is none. On every pause, every
     * turn ended and every [SESSION_SAVE_INTERVAL_MS] of play, so a session Android closes in the
     * background comes back from at most that far behind.
     */
    private fun saveSession() {
        lastSessionSave = SystemClock.elapsedRealtime()
        val session = omniSessionToStore(_omniState.value)
        writerScope.launch { settingsRepo.saveOmniSession(session) }
    }

    init {
        viewModelScope.launch {
            val savedOmni = settingsRepo.omniSettingsFlow.first()
            // A backup restore can create this ViewModel and hand it settings in the same breath;
            // the stored copy read here would then overwrite them in memory, and the next edit
            // would write the old ones back.
            if (!settingsUpdatedBeforeLoad) {
                _omniSettings.value = savedOmni
                _omniState.value = createInitialOmniState(savedOmni)
                // The session under way when the app was last closed, paused where it was. It lived
                // in memory alone: Android closing the app in the background, or the app swiped
                // away, lost every game, round and bank of it. The wizard's Launch then offers to
                // resume it or start a new one, as for a session paused in this run.
                omniSessionToRestore(settingsRepo.omniSessionFlow.first(), savedOmni)?.let { saved ->
                    if (!_omniState.value.hasStarted) _omniState.value = saved
                }
            }

            // Reuses the classic clock's own audio prefs (custom sounds/volume) rather than adding
            // a separate Omni-specific audio settings page — and keeps following them: loading them
            // once meant a volume or custom-sound change made in the Audio tab only reached Omni
            // after an app restart. Same reload-vs-setVolume split as ChessTimerViewModel's
            // updateSettings (volume alone must not reload samples on every slider drag frame).
            var prev: ChessClockSettings? = null
            // Read off the main thread. The stored settings are decoded whole, notebook and all, at
            // every write -- a volume slider writes on every frame of a drag -- and that ran on the
            // main thread here once Omni had been opened: settings edits stuttered in proportion to
            // the notebook. A note edited, or settings written back unchanged, no longer reach it.
            settingsRepo.settingsWithoutNotebookFlow
                .distinctUntilChanged()
                .flowOn(Dispatchers.Default)
                .collect { s ->
                val p = prev
                if (p == null ||
                    p.customBeepUri != s.customBeepUri || p.customGongUri != s.customGongUri ||
                    p.customFinalBeepUri != s.customFinalBeepUri || p.customSwitchUri != s.customSwitchUri ||
                    p.audioOutputMedia != s.audioOutputMedia) {
                    soundManager.loadSounds(s)
                } else if (p.soundsVolume != s.soundsVolume) {
                    soundManager.setVolume(s.soundsVolume)
                }
                prev = s
            }
        }
    }

    /** Omni settings arriving from a backup, which is untrusted input like any other import. */
    fun restoreOmniSettings(imported: OmniSettings) = updateOmniSettings(sanitizeImportedOmniSettings(imported))

    fun updateOmniSettings(newSettings: OmniSettings) {
        settingsUpdatedBeforeLoad = true
        _omniSettings.value = newSettings
        // Only a session not yet started takes the new settings from the beginning. Leaving the
        // Omni screen pauses it, so any edit in the wizard -- a colour, a beep -- or a restore threw
        // away a paused session's games, rounds and banks. Reset is there to start over.
        if (!_omniState.value.hasStarted) {
            _omniState.value = createInitialOmniState(newSettings)
        } else {
            // Fewer players than the session has seated: the one on turn must be one who is still there.
            _omniState.update { if (it.currentPlayerIndex >= newSettings.numberOfPlayers) it.copy(currentPlayerIndex = 0) else it }
        }
        // Not viewModelScope, which is cancelled as the screen closes and can take the write with it.
        writerScope.launch {
            settingsRepo.saveOmniSettings(newSettings)
        }
    }

    fun startOmni() {
        val settings = _omniSettings.value

        // A finished session starts over. Play on its closing screen restarted the ticker on dead
        // clocks, and an automatic transition then cleared the screen over them.
        val sessionOver = _omniState.value.isInTransition && _omniState.value.transitionLabel == "SESSION"
        if (!_omniState.value.hasStarted || sessionOver) {
            val initial = createInitialOmniState(settings)
            _omniState.value = initial.copy(
                isRunning = true,
                hasStarted = true,
                isLaunching = settings.launchCountdownMs > 0,
                launchTimeRemainingMs = settings.launchCountdownMs
            )
        } else {
            _omniState.update { it.copy(isRunning = true) }
        }
        saveSession()

        if (timerJob == null) {
            lastTickTime = SystemClock.elapsedRealtime()
            timerJob = viewModelScope.launch {
                while (isActive) {
                    val state = _omniState.value
                    if (!state.isRunning) break

                    // The fast tick is for a clock in its last ten seconds. A clock frozen at zero,
                    // waiting for Next, has nothing left to show -- with no cutoff that is the
                    // normal end of a turn, and it held the ticker at 100 frames a second until
                    // someone tapped.
                    val delayMs = if (omniNeedsFastTick(state, settings)) 10L else 100L

                    delay(delayMs.milliseconds)
                    val now = SystemClock.elapsedRealtime()
                    tickOmni(now - lastTickTime)
                    lastTickTime = now
                    if (now - lastSessionSave >= SESSION_SAVE_INTERVAL_MS) saveSession()
                }
                timerJob = null
            }
        }
    }

    /** Whether Launch has a choice to offer: a session under way, not one that has finished. */
    fun hasSessionToResume(): Boolean {
        val state = _omniState.value
        return state.hasStarted && !(state.isInTransition && state.transitionLabel == "SESSION")
    }

    /**
     * Launch with the settings as they stand now. Resuming instead keeps the paused session's place --
     * its clocks and where it was -- but not its structure: the wizard's changes apply to it from there,
     * and the question before Launch says so. It said "as it stands", and this said the session kept
     * its own structure; neither was true.
     */
    fun launchNewSession() {
        resetOmni()
        startOmni()
    }

    fun pauseOmni() {
        _omniState.update { it.copy(isRunning = false) }
        saveSession()
    }

    fun stopOmni() {
        timerJob?.cancel()
        timerJob = null
        _omniState.update { it.copy(isRunning = false, hasStarted = false) }
        saveSession()
    }

    fun resetOmni() {
        timerJob?.cancel()
        timerJob = null
        _omniState.value = createInitialOmniState(_omniSettings.value)
        saveSession()
    }

    fun advanceOmni() {
        // Only in a session under way. Before Play the Next button moved the turn on -- three taps
        // showed player 2 -- and Play then started from player 1 as if nothing had happened; after
        // Stop it moved a session that was over.
        if (!_omniState.value.hasStarted) return
        _omniState.update { state -> computeOmniAdvance(state, _omniSettings.value) }
        saveSession()
    }

    fun confirmOmniReady() {
        _omniState.update { it.copy(isInTransition = false, transitionTimeRemainingMs = 0) }
        // Saved as every other press is. The store kept the pause this ended, so a session Android
        // closed before the next save came back waiting for a hand that had already been given.
        saveSession()
    }

    private fun tickOmni(delta: Long) {
        var moved = false
        _omniState.update { state ->
            if (!state.isRunning) return@update state
            val tick = computeOmniTicks(state, delta, _omniSettings.value)
            tick.sounds.forEach { sound ->
                when (sound) {
                    OmniSound.GAME_END -> soundManager.playTripleBeep()
                    OmniSound.ROUND_END -> soundManager.playGong()
                    OmniSound.TURN_END -> soundManager.playShortBeep()
                }
            }
            // The turn, the round or the pause between them changed, by the clock and not by a press.
            moved = tick.sounds.isNotEmpty() || tick.state.isInTransition != state.isInTransition ||
                tick.state.currentPlayerIndex != state.currentPlayerIndex || tick.state.turnCounterInRound != state.turnCounterInRound
            tick.state
        }
        // Saved as a turn ended by Next is. Only the press saved, so a session running on its
        // cutoffs came back up to fifteen seconds and a turn behind.
        if (moved) saveSession()
    }

    override fun onCleared() {
        soundManager.release()
        timerJob?.cancel()
        // As it stood, paused: nothing runs it any more. The write outlives this ViewModel.
        _omniState.update { it.copy(isRunning = false) }
        saveSession()
    }

    private companion object {
        const val SESSION_SAVE_INTERVAL_MS = 15_000L
    }
}
