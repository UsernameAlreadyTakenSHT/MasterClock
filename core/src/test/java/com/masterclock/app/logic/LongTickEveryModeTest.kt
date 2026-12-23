package com.masterclock.app.logic

import org.junit.Assert.fail
import org.junit.Test
import kotlin.random.Random

/**
 * A clock that was not looked at for a while reads what it would have, had it been ticked all
 * along: in every mode, under every flag behaviour, for two to four players.
 *
 * It is what a process frozen in the background comes back to, and what a resume runs a saved game
 * on by. Each mode had its own test of it, written after its own mistake -- Phases and Omni the
 * last two -- and the modes nobody had got wrong yet had none.
 */
class LongTickEveryModeTest {

    private fun started(settings: ChessClockSettings, presses: Int, random: Random): ClockSim {
        val sim = ClockSim(settings)
        sim.press(1)
        repeat(presses) {
            sim.tick(random.nextInt(1, 4) * 500L)
            sim.state.activePlayer?.let { sim.press(it) }
        }
        return sim
    }

    @Test
    fun `one long tick leaves every clock where small ticks would have`() {
        val random = Random(20261223)
        val failures = mutableListOf<String>()
        repeat(1_500) { game ->
            val settings = randomSimSettings(random)
            val presses = random.nextInt(0, 4)
            val seed = random.nextInt()
            val away = random.nextInt(1, 240) * 500L

            val ticked = started(settings, presses, Random(seed))
            val jumped = started(settings, presses, Random(seed))
            if (!ticked.running) return@repeat
            repeat((away / TICK).toInt()) { ticked.tick(TICK) }
            jumped.tick(away)

            val a = ticked.state
            val b = jumped.state
            // An hourglass hands each waiting player a share of every tick, rounded down: a
            // millisecond lost a tick at three and four players, which the jump does not lose.
            val slack = SLACK + away / TICK
            val same = a.activePlayer == b.activePlayer && a.isPaused == b.isPaused && a.phasesFinished == b.phasesFinished &&
                // Not the table's clock during a pause between phases: it is not shown there, the
                // next phase sets it, and what it holds meanwhile is whatever the ended phase had
                // left before its last tick.
                a.firstToFlag == b.firstToFlag && (a.players[0].isInInterPhasePause || kotlin.math.abs(a.globalTimeMs - b.globalTimeMs) <= slack) &&
                a.players.zip(b.players).all { (p, q) ->
                    p.isOutOfTime == q.isOutOfTime && p.isInByoyomi == q.isInByoyomi && p.currentPhaseIndex == q.currentPhaseIndex &&
                        p.currentPeriodIndex == q.currentPeriodIndex && p.byoyomiPeriodsRemaining == q.byoyomiPeriodsRemaining &&
                        p.isInInterPhasePause == q.isInInterPhasePause && p.isPhaseAwaitingTap == q.isPhaseAwaitingTap &&
                        kotlin.math.abs(p.timeRemainingMs - q.timeRemainingMs) <= slack &&
                        kotlin.math.abs(p.secondaryTimeMs - q.secondaryTimeMs) <= slack
                }
            if (!same) {
                fun brief(s: ChessClockState) = "active=${s.activePlayer} paused=${s.isPaused} global=${s.globalTimeMs} first=${s.firstToFlag} " +
                    s.players.joinToString(" | ") { "${it.timeRemainingMs}/${it.secondaryTimeMs} out=${it.isOutOfTime} ph=${it.currentPhaseIndex} pause=${it.isInInterPhasePause} moves=${it.moveCount}" }
                val m = settings.main
                failures += "${m.mode} ${settings.flagBehavior} x${settings.numberOfPlayers} game $game, $presses presses, $away ms away; init=${m.initialTimeMs} move=${m.moveTimeMs} inc=${m.incrementMs} cap=${m.timeCapMs} maxMoves=${m.maxMoves} oneForAll=${settings.isOneForAll}\n  ticked ${brief(a)}\n  jumped ${brief(b)}"
            }
        }
        if (failures.isNotEmpty()) {
            val byMode = failures.groupBy { it.substringBefore(" ") }
            fail("${failures.size} games differ; by mode: ${byMode.mapValues { it.value.size }}\n" + byMode.values.joinToString("\n") { it.take(2).joinToString("\n") })
        }
    }

    private companion object {
        /** The ticker's own step. */
        const val TICK = 100L
        /** A step that crosses an edge by a few milliseconds is the ticker's own imprecision, not the jump's. */
        const val SLACK = 100L
    }
}
