package com.masterclock.app.logic

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.elementNames
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The names everything is stored and exported under, written out.
 *
 * A field is stored under its Kotlin name and an enum value under its constant's, and every reader
 * ignores a key it does not know and gives a value it does not know its default. So a rename compiles,
 * passes every other test -- each writes and reads with the same build -- and on a phone reads as
 * "never set": the setting goes back to its default on every install at the update, and no settings
 * file, backup or QR code written before says it any more. A mode renamed is every game and preset
 * of that mode read as Sudden Death. Nothing fails, which is why this does.
 *
 * A name missing from the code is the case above: keep the old name, or read both. A name missing
 * from here is a new one: add it, and from then on it is held as the others are.
 */
class StoredNamesTest {

    private fun words(text: String): Set<String> = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()

    @OptIn(ExperimentalSerializationApi::class)
    private fun assertFields(serializer: KSerializer<*>, names: String) {
        val type = serializer.descriptor.serialName.substringAfterLast('.')
        val written = words(names)
        val now = serializer.descriptor.elementNames.toSet()
        assertEquals("$type: fields stored before and no longer read", emptySet<String>(), written - now)
        assertEquals("$type: new fields, to be written in StoredNamesTest", emptySet<String>(), now - written)
    }

    private inline fun <reified E : Enum<E>> assertValues(names: String) {
        val type = E::class.java.simpleName
        val written = words(names)
        val now = enumValues<E>().map { it.name }.toSet()
        assertEquals("$type: values stored before and no longer read", emptySet<String>(), written - now)
        assertEquals("$type: new values, to be written in StoredNamesTest", emptySet<String>(), now - written)
    }

    @Test
    fun `every field is still stored under the name it had`() {
        assertFields(
            ChessClockSettings.serializer(),
            """
            gameType main p1Custom p2Custom p3Custom p4Custom differentSettingsPerPlayer
            numberOfPlayers multiPlayerLayout playerMapping isOneForAll flagBehavior flagCapMs
            confirmReset fischerFideFirstMove allowBerserk lockDuringGame forcedMoveCounter
            triggerOnPress pauseOnBackground keepRunningInBackground alwaysShowHours
            alwaysShowMinutes timePadding showTenthsThresholdMs forceScreenOn showCurrentPeriod
            alwaysShowMoveCount themeMode appFont appColors digitSize flashOnLowTime
            clockOrientation showHundredths showHundredthsOnlyUnder10s activePlayerSideBigger
            autoSwitchOnBoardMove forceFullBrightness fullscreenMode hapticFeedback
            playSwitchSound tickTock voiceAnnouncementsEnabled spokenByoyomi beepThreshold
            tripleBeepTimeUp hapticCountdownThreshold audioOutputMedia soundsVolume voiceVolume
            customGongUri customBeepUri customFinalBeepUri customSwitchUri activeColor
            inactiveColor activeTextColor inactiveTextColor secondaryTextColor alertTextColor
            lossColor reflectionColor eInkDarkMode logHistoryLimit logDurationLimit loopPhases
            allowPhaseSkip pauseBetweenPhasesMs pauseUntilTap notebookNotes
            """,
        )
        assertFields(
            PlayerSettings.serializer(),
            """
            initialTimeMs moveTimeMs incrementMs timeCapMs mode byoyomiPeriods byoyomiTimeMs
            byoyomiProgression maxMoves fidePeriods phases randomMinTimeMs randomMaxTimeMs
            randomMinIncMs randomMaxIncMs roundedTime showHiddenPercentages gongSimultaneous
            gongReflectionMs gongMoveMs fastMoveMode fastMoveGracePeriodMs fastMoveFastPeriodMs
            fastMoveAccelRate fastMoveFullAccelRate fastMoveShrinkDecrementMs
            fastMoveShrinkFloorMs fastMoveTransferCumulative fastMoveShrinkGrows
            """,
        )
        assertFields(
            FidePeriod.serializer(),
            """
            timeMs incrementMs movesToNext isFischer hasDelay
            """,
        )
        assertFields(
            GamePhase.serializer(),
            """
            name timeMs autoAdvance flagOnEnd
            """,
        )
        assertFields(
            NotebookNote.serializer(),
            """
            id title content timestamp type audioPath audioDurationMs drawingPaths drawingWidth
            drawingHeight imagePath videoPath boardPosition boardVariant drawingBoard richSpans
            richFormat
            """,
        )
        assertFields(
            DrawingPath.serializer(),
            """
            points color strokeWidth isEraser shape label
            """,
        )
        assertFields(
            NoteSpan.serializer(),
            """
            start end styles color
            """,
        )
        assertFields(
            SavedPreset.serializer(),
            """
            id name createdAt settings
            """,
        )
        assertFields(
            GameEvent.serializer(),
            """
            timestamp eventType playerIndex timeRemainingMs moveCount detail moveNotation
            timeSpentMs
            """,
        )
        assertFields(
            GameLog.serializer(),
            """
            id startTime settings events initialPlayerStates imported
            """,
        )
        assertFields(
            SharePackage.serializer(),
            """
            settings logs scoreboard customPresets omniSettings
            """,
        )
        assertFields(
            ScoreboardGame.serializer(),
            """
            id result timestamp
            """,
        )
        assertFields(
            ScoreboardSession.serializer(),
            """
            id player1Name player2Name games
            """,
        )
        assertFields(
            PlayerStateProxy.serializer(),
            """
            timeRemainingMs secondaryTimeMs delayRemainingMs isOutOfTime isNegative isInByoyomi
            byoyomiPeriodsRemaining movesRemainingInPeriod currentByoyomiMovesGoal moveCount
            currentPeriodIndex hasFlagged currentPhaseIndex isInInterPhasePause
            pauseTimeRemainingMs revealTimeUntilMs lastRevealPercentage initialTotalTimeMs
            isGongReflectionPhase isPhaseAwaitingTap hasBerserked
            """,
        )
        assertFields(
            ChessClockStateProxy.serializer(),
            """
            players activePlayer isPaused cycleCount globalTimeMs isArbitreMode firstToFlag
            gameLogId moveElapsedMs savedAtElapsedMs phasesFinished logEventCount
            """,
        )
        assertFields(
            OmniSettings.serializer(),
            """
            useGlobalClock useGameClock useRoundClock useTurnClock usePhaseClock numberOfPlayers
            playerOrderType playerColors randomEachTurn randomAvoidBackToBack randomAutoBalance
            globalDurationMs gameDurationMs games interTurnPauseMs interRoundPauseMs
            interGamePauseMs launchCountdownMs transitionType pauseDeductsFromGlobal
            pauseDeductsFromGame pauseDeductsFromRound timeBankMode timeBankScope soundTurnEnd
            soundRoundEnd soundGameEnd phaseForcesCutoff turnForcesCutoff roundForcesCutoff
            gameForcesCutoff globalForcesCutoff
            """,
        )
        assertFields(
            OmniGameSettings.serializer(),
            """
            id name durationMs rounds
            """,
        )
        assertFields(
            OmniRoundSettings.serializer(),
            """
            id name durationMs turnDurationMs turnLogic roundEndBehavior customTurns
            fixedTurnPhases
            """,
        )
        assertFields(
            OmniTurnSettings.serializer(),
            """
            id durationMs phases
            """,
        )
        assertFields(
            OmniPhaseSettings.serializer(),
            """
            id name durationMs autoAdvance
            """,
        )
        assertFields(
            OmniState.serializer(),
            """
            isRunning hasStarted currentGlobalTimeMs currentGameTimeMs currentRoundTimeMs
            currentTurnTimeMs currentPhaseTimeMs currentGameIndex currentRoundIndex
            currentPlayerIndex currentPhaseIndex turnCounterInRound roundPlayerOrder roundPasses
            tablePass turnDrawnMs isInTransition transitionTimeRemainingMs transitionLabel
            isLaunching launchTimeRemainingMs playerTimeBanks
            """,
        )
    }

    @Test
    fun `every value is still stored under the name it had`() {
        assertValues<TimerMode>(
            """
            SUDDEN_DEATH FISCHER BRONSTEIN US_DELAY MOVE_TIMER_STANDARD MOVE_TIMER_SAVE_CAP
            MOVE_TIMER_OVERTIME MOVE_TIMER_GLOBAL MOVE_TIMER_SHARED MOVE_TIMER_GLOBAL_SHARED
            HOURGLASS BYOYOMI_JAPANESE BYOYOMI_CANADIAN BYOYOMI_PROGRESSIVE CHRONO_COUNTDOWN
            CHRONO_COUNTUP MOVE_COUNTS_UP MOVE_COUNTS_DOWN FIDE_PERIODS PHASES RANDOM HIDDEN
            GONG FAST_MOVE
            """,
        )
        assertValues<FlagBehavior>(
            """
            FREEZE FLAG NEGATIVE REVERSE
            """,
        )
        assertValues<AppThemeMode>(
            """
            LIGHT DARK BLACK AUTO
            """,
        )
        assertValues<AppColors>(
            """
            BLUE VIOLET DYNAMIC
            """,
        )
        assertValues<DigitSize>(
            """
            SMALL LARGE FIT
            """,
        )
        assertValues<AppFont>(
            """
            SYSTEM NOTO_SANS NOTO_SANS_MONO
            """,
        )
        assertValues<TimePadding>(
            """
            FULL STANDARD MINIMAL
            """,
        )
        assertValues<BeepCountdownThreshold>(
            """
            OFF THREE_SEC TEN_SEC
            """,
        )
        assertValues<LogDurationLimit>(
            """
            ONE_DAY ONE_WEEK ONE_MONTH SIX_MONTHS ONE_YEAR INFINITE
            """,
        )
        assertValues<MultiPlayerLayout>(
            """
            BALANCED INVERTED
            """,
        )
        assertValues<FastMoveType>(
            """
            ACCELERATE SHRINK TRANSFER
            """,
        )
        assertValues<GameType>(
            """
            CHESS DRAUGHTS SHOGI
            """,
        )
        assertValues<ClockOrientation>(
            """
            VERTICAL HORIZONTAL_LEFT HORIZONTAL_RIGHT
            """,
        )
        assertValues<NotebookNoteType>(
            """
            TEXT DRAWING VOICE IMAGE VIDEO BOARD
            """,
        )
        assertValues<BoardNoteVariant>(
            """
            CHESS DRAUGHTS_INTERNATIONAL DRAUGHTS_SMALL
            """,
        )
        assertValues<RoundTurnLogic>(
            """
            FIXED SEQUENCE
            """,
        )
        assertValues<RoundEndBehavior>(
            """
            ADVANCE LOOP
            """,
        )
        assertValues<TimeBankMode>(
            """
            NONE ACCUMULATIVE GLOBAL_RESERVE
            """,
        )
        assertValues<TransitionType>(
            """
            AUTOMATIC MANUAL_READY
            """,
        )
        assertValues<TimeBankScope>(
            """
            TURN_TO_TURN ROUND_TO_ROUND GAME_TO_GAME SESSION_WIDE
            """,
        )
        assertValues<PlayerOrderType>(
            """
            LINEAR SNAKE ROTATE RANDOM
            """,
        )
    }
}
