package com.masterclock.app.logic

import com.masterclock.app.data.storedJson
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What the store holds beside the settings -- the Omni setup, an Omni session under way, the
 * scoreboard -- read back with one value this build does not know: an enum a newer version added,
 * or one renamed since. Each of these is read whole or not at all, and "not at all" is the default
 * written over what the player had at the next save. One unknown value must cost that value alone.
 */
class StoredTablesTolerantTest {

    private inline fun <reified T> reread(value: T, change: (String) -> String): T =
        storedJson.decodeFromString(change(storedJson.encodeToString(value)))

    private val setup = OmniSettings(
        numberOfPlayers = 5,
        playerOrderType = PlayerOrderType.SNAKE,
        games = listOf(OmniGameSettings(name = "Final", rounds = listOf(
            OmniRoundSettings(name = "Draft", turnLogic = RoundTurnLogic.SEQUENCE, roundEndBehavior = RoundEndBehavior.LOOP),
        ))),
    )

    @Test
    fun `an Omni setup with an order this build does not know keeps everything else`() {
        val read = reread(setup) { it.replace("\"SNAKE\"", "\"SPIRAL\"") }
        assertEquals(setup.copy(playerOrderType = OmniSettings().playerOrderType), read)
    }

    @Test
    fun `an Omni setup with a round rule this build does not know keeps the round`() {
        val read = reread(setup) { it.replace("\"LOOP\"", "\"REPLAY\"").replace("\"SEQUENCE\"", "\"AUCTION\"") }
        val round = setup.games[0].rounds[0]
        val expected = round.copy(turnLogic = OmniRoundSettings().turnLogic, roundEndBehavior = OmniRoundSettings().roundEndBehavior)
        assertEquals(setup.copy(games = listOf(setup.games[0].copy(rounds = listOf(expected)))), read)
    }

    @Test
    fun `a key a newer version added is passed over, in the setup and in the scoreboard`() {
        assertEquals(setup, reread(setup) { it.replaceFirst("{", "{\"teamPlay\":{\"teams\":[1,2]},") })
        val board = ScoreboardSession(player1Name = "Ada", player2Name = "Bo", games = listOf(ScoreboardGame(result = "1-0"), ScoreboardGame(result = "draw")))
        assertEquals(board, reread(board) { it.replaceFirst("{", "{\"bestOf\":7,") })
    }

    @Test
    fun `an Omni session under way is read back as it was written`() {
        val running = createInitialOmniState(setup).copy(isRunning = true, hasStarted = true)
        assertEquals(running, reread(running) { it.replaceFirst("{", "{\"spectators\":3,") })
    }
}
