package com.masterclock.app.logic

import com.masterclock.app.data.storedJson
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A game saved and read back, field for field.
 *
 * The clock's state is copied into what is stored, and back, by position: twenty-one arguments, most
 * of them one of three types, so two of them changed over compile. Three fields were pinned; the
 * others came back right because they had been typed in the right order.
 */
class SavedStateRoundTripTest {

    /** Every field its own value, so that one taken for another shows. */
    private val player = PlayerState(
        timeRemainingMs = 101, secondaryTimeMs = 102, delayRemainingMs = 103,
        isOutOfTime = true, isNegative = false, isInByoyomi = true,
        byoyomiPeriodsRemaining = 204, movesRemainingInPeriod = 205, currentByoyomiMovesGoal = 206, moveCount = 207,
        currentPeriodIndex = 208, hasFlagged = false, currentPhaseIndex = 209, isInInterPhasePause = true,
        pauseTimeRemainingMs = 110, revealTimeUntilMs = 111, lastRevealPercentage = 212, initialTotalTimeMs = 113,
        isGongReflectionPhase = false, isPhaseAwaitingTap = true, hasBerserked = false,
    )

    /** The same with every yes and no the other way: a pair that agree above differ here. */
    private val opposite = player.copy(
        isOutOfTime = false, isNegative = true, isInByoyomi = false, hasFlagged = true, isInInterPhasePause = false,
        isGongReflectionPhase = true, isPhaseAwaitingTap = false, hasBerserked = true,
    )

    private fun assertStoredByName(state: PlayerState) {
        val stored = state.toProxy()
        assertEquals(state.timeRemainingMs, stored.timeRemainingMs)
        assertEquals(state.secondaryTimeMs, stored.secondaryTimeMs)
        assertEquals(state.delayRemainingMs, stored.delayRemainingMs)
        assertEquals(state.isOutOfTime, stored.isOutOfTime)
        assertEquals(state.isNegative, stored.isNegative)
        assertEquals(state.isInByoyomi, stored.isInByoyomi)
        assertEquals(state.byoyomiPeriodsRemaining, stored.byoyomiPeriodsRemaining)
        assertEquals(state.movesRemainingInPeriod, stored.movesRemainingInPeriod)
        assertEquals(state.currentByoyomiMovesGoal, stored.currentByoyomiMovesGoal)
        assertEquals(state.moveCount, stored.moveCount)
        assertEquals(state.currentPeriodIndex, stored.currentPeriodIndex)
        assertEquals(state.hasFlagged, stored.hasFlagged)
        assertEquals(state.currentPhaseIndex, stored.currentPhaseIndex)
        assertEquals(state.isInInterPhasePause, stored.isInInterPhasePause)
        assertEquals(state.pauseTimeRemainingMs, stored.pauseTimeRemainingMs)
        assertEquals(state.revealTimeUntilMs, stored.revealTimeUntilMs)
        assertEquals(state.lastRevealPercentage, stored.lastRevealPercentage)
        assertEquals(state.initialTotalTimeMs, stored.initialTotalTimeMs)
        assertEquals(state.isGongReflectionPhase, stored.isGongReflectionPhase)
        assertEquals(state.isPhaseAwaitingTap, stored.isPhaseAwaitingTap)
        assertEquals(state.hasBerserked, stored.hasBerserked)
    }

    @Test
    fun `each field of a player's clock is stored under its own name`() {
        assertStoredByName(player)
        assertStoredByName(opposite)
    }

    @Test
    fun `a player's clock comes back as it was saved, through the file`() {
        for (state in listOf(player, opposite)) {
            val text = storedJson.encodeToString(PlayerStateProxy.serializer(), state.toProxy())
            assertEquals(state, storedJson.decodeFromString(PlayerStateProxy.serializer(), text).toState())
        }
    }

    @Test
    fun `what a speeding clock had not yet charged is not kept`() {
        // Under a millisecond, and a move's own: a game resumed starts its next tick from none.
        assertEquals(0.0, player.copy(accelCarryMs = 0.7).toProxy().toState().accelCarryMs, 0.0)
    }

    @Test
    fun `the table comes back as it was saved, through the file`() {
        val table = ChessClockState(
            players = listOf(player, opposite, player.copy(timeRemainingMs = 5), opposite.copy(moveCount = 9)),
            activePlayer = 3, isPaused = false, cycleCount = 4, globalTimeMs = 505,
            isArbitreMode = true, firstToFlag = 2, phasesFinished = true,
        )
        val stored = table.toProxy()
        assertEquals(table.activePlayer, stored.activePlayer)
        assertEquals(table.isPaused, stored.isPaused)
        assertEquals(table.cycleCount, stored.cycleCount)
        assertEquals(table.globalTimeMs, stored.globalTimeMs)
        assertEquals(table.isArbitreMode, stored.isArbitreMode)
        assertEquals(table.firstToFlag, stored.firstToFlag)
        assertEquals(table.phasesFinished, stored.phasesFinished)

        val text = storedJson.encodeToString(ChessClockStateProxy.serializer(), stored)
        assertEquals(table, storedJson.decodeFromString(ChessClockStateProxy.serializer(), text).toState())
        assertEquals(table.copy(isPaused = true, isArbitreMode = false, phasesFinished = false),
            table.copy(isPaused = true, isArbitreMode = false, phasesFinished = false).toProxy().toState())
    }
}
