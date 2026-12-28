package com.masterclock.app.logic

import com.masterclock.core.R
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What the voice says of a clock that has moved on; see [voiceLines]. These rules were written one
 * bug at a time inside the view model, where only an emulator could hear them.
 */
class VoiceLinesTest {

    private val announcing = ChessClockSettings(voiceAnnouncementsEnabled = true)
    private val readingByoyomi = ChessClockSettings(voiceAnnouncementsEnabled = false, spokenByoyomi = true)
    private val japanese = PlayerSettings(mode = TimerMode.BYOYOMI_JAPANESE, byoyomiTimeMs = 30_000)

    private fun at(ms: Long) = PlayerState(timeRemainingMs = ms)
    private fun inByoyomi(ms: Long, periods: Int = 3) = PlayerState(timeRemainingMs = ms, isInByoyomi = true, byoyomiPeriodsRemaining = periods)
    private fun words(text: Int, vararg args: Any): VoiceLine = VoiceLine.Words(text, *args)

    private fun said(
        old: PlayerState,
        new: PlayerState,
        settings: ChessClockSettings = announcing,
        player: PlayerSettings = PlayerSettings(mode = TimerMode.SUDDEN_DEATH),
        playerIndex: Int = 1,
        state: ChessClockState = ChessClockState(players = listOf(new, at(60_000))),
        timeLeft: Pair<Long, Long>? = null,
        afterPress: Boolean = false,
    ) = voiceLines(old, new, settings, player, playerIndex, state, timeLeft, afterPress)

    @Test
    fun `nothing is said with both switches off`() {
        val silent = ChessClockSettings(voiceAnnouncementsEnabled = false, spokenByoyomi = false)
        assertEquals(emptyList<VoiceLine>(), said(at(60_050), at(59_950), silent))
        assertEquals(emptyList<VoiceLine>(), said(at(50), at(0).copy(isOutOfTime = true), silent))
    }

    @Test
    fun `a clock coming down through a minute, thirty and ten seconds says so`() {
        assertEquals(listOf(words(R.string.voice_one_minute_left)), said(at(60_050), at(59_950)))
        assertEquals(listOf(words(R.string.voice_thirty_seconds_left)), said(at(30_050), at(29_950)))
        assertEquals(listOf(words(R.string.voice_ten_seconds_left)), said(at(10_050), at(10_000)))
        assertEquals(emptyList<VoiceLine>(), said(at(45_050), at(44_950)))
    }

    @Test
    fun `a threshold is said each time the clock comes down through it`() {
        // Down through the minute, back above it on an increment, and down through it again.
        val minute = listOf(words(R.string.voice_one_minute_left))
        assertEquals(minute, said(at(60_050), at(59_950)))
        assertEquals(emptyList<VoiceLine>(), said(at(59_950), at(62_950)))
        assertEquals(minute, said(at(60_050), at(59_950)))
    }

    @Test
    fun `a clock standing on a threshold has already come through it`() {
        assertEquals(emptyList<VoiceLine>(), said(at(60_000), at(59_900)))
    }

    @Test
    fun `several thresholds crossed at once are asked for highest first`() {
        // The voice's queue flushes on each, so the last, the lowest, is the one heard.
        assertEquals(
            listOf(words(R.string.voice_one_minute_left), words(R.string.voice_thirty_seconds_left)),
            said(at(61_000), at(29_000)),
        )
    }

    @Test
    fun `a clock going up through a threshold says nothing`() {
        assertEquals(emptyList<VoiceLine>(), said(at(59_000), at(61_000)))
    }

    @Test
    fun `no threshold is said of a move made, in Hidden, or either side of a flag`() {
        assertEquals(emptyList<VoiceLine>(), said(at(60_050), at(59_950), afterPress = true))
        assertEquals(emptyList<VoiceLine>(), said(at(60_050), at(59_950), player = PlayerSettings(mode = TimerMode.HIDDEN)))
        // An overrun is stored as a positive time: 1:01 over coming down to 0:59 over is no minute left.
        val over = PlayerState(timeRemainingMs = 61_000, isOutOfTime = true, isNegative = true)
        assertEquals(emptyList<VoiceLine>(), said(over, over.copy(timeRemainingMs = 59_000)))
    }

    @Test
    fun `the thresholds are read on the time handed in, where it is not the player's own`() {
        // A table's clock: the player's own time has not moved, the table's has come through ten seconds.
        assertEquals(listOf(words(R.string.voice_ten_seconds_left)), said(at(300_000), at(300_000), timeLeft = 10_050L to 9_950L))
        assertEquals(emptyList<VoiceLine>(), said(at(10_050), at(9_950), timeLeft = 300_000L to 299_900L))
    }

    @Test
    fun `a flag names the player, and nothing else is said with it`() {
        val flagged = at(0).copy(isOutOfTime = true)
        assertEquals(listOf(words(R.string.voice_time_up, 2)), said(at(50), flagged, playerIndex = 2))
        // Through ten seconds and out in one step: the flag alone.
        assertEquals(listOf(words(R.string.voice_time_up, 1)), said(at(10_050), flagged))
    }

    @Test
    fun `a table's countdown and a phase running out are finished, with no player named`() {
        val flagged = at(0).copy(isOutOfTime = true)
        val finished = listOf(words(R.string.voice_finished))
        assertEquals(finished, said(at(50), flagged, player = PlayerSettings(mode = TimerMode.CHRONO_COUNTDOWN)))
        assertEquals(finished, said(at(50), flagged, player = PlayerSettings(mode = TimerMode.PHASES)))
    }

    @Test
    fun `a count of moves used up is finished only when the game is`() {
        val counting = PlayerSettings(mode = TimerMode.MOVE_COUNTS_DOWN)
        val out = at(0).copy(isOutOfTime = true)
        val flag = announcing.copy(flagBehavior = FlagBehavior.FLAG, numberOfPlayers = 2)
        // One player's moves gone, the other's not: the game goes on, and nothing is said.
        assertEquals(
            emptyList<VoiceLine>(),
            said(at(0), out, flag, counting, state = ChessClockState(players = listOf(out, at(0)))),
        )
        assertEquals(
            listOf(words(R.string.voice_finished)),
            said(at(0), out, flag, counting, state = ChessClockState(players = listOf(out, out))),
        )
    }

    @Test
    fun `a new FIDE period is named by its number`() {
        assertEquals(
            listOf(words(R.string.voice_period, 2)),
            said(at(5_000), at(1_805_000).copy(currentPeriodIndex = 1), player = PlayerSettings(mode = TimerMode.FIDE_PERIODS)),
        )
    }

    @Test
    fun `byoyomi is announced as it begins and as a period goes`() {
        assertEquals(listOf(words(R.string.voice_byoyomi)), said(at(50), inByoyomi(30_000), player = japanese))
        assertEquals(
            listOf(words(R.string.voice_byoyomi_periods_left, 2)),
            said(inByoyomi(50, periods = 3), inByoyomi(30_000, periods = 2), player = japanese),
        )
    }

    @Test
    fun `the last period going is the flag and not a period lost`() {
        val gone = inByoyomi(0, periods = 0).copy(isOutOfTime = true)
        assertEquals(listOf(words(R.string.voice_time_up, 1)), said(inByoyomi(50, periods = 1), gone, player = japanese))
    }

    @Test
    fun `a byoyomi read aloud calls the tens and then counts, the one waiting for what came before`() {
        // Thirty seconds a move: "ten seconds, twenty seconds, one ... nine".
        assertEquals(
            listOf(words(R.string.voice_byoyomi_seconds, 10)),
            said(inByoyomi(20_050), inByoyomi(19_950), readingByoyomi, japanese),
        )
        assertEquals(
            listOf<VoiceLine>(VoiceLine.Number(1, afterTheLast = true)),
            said(inByoyomi(9_050), inByoyomi(8_950), readingByoyomi, japanese),
        )
        assertEquals(
            listOf<VoiceLine>(VoiceLine.Number(2, afterTheLast = false)),
            said(inByoyomi(8_050), inByoyomi(7_950), readingByoyomi, japanese),
        )
    }

    @Test
    fun `the byoyomi's own switch says where it stands as well, and nothing more`() {
        assertEquals(listOf(words(R.string.voice_byoyomi)), said(at(50), inByoyomi(30_000), readingByoyomi, japanese))
        assertEquals(
            listOf(words(R.string.voice_byoyomi_periods_left, 1)),
            said(inByoyomi(50, periods = 2), inByoyomi(30_000, periods = 1), readingByoyomi, japanese),
        )
        // Not the flag, which is the announcements' to say, and not a threshold in main time.
        val gone = inByoyomi(0, periods = 0).copy(isOutOfTime = true)
        assertEquals(emptyList<VoiceLine>(), said(inByoyomi(50, periods = 1), gone, readingByoyomi, japanese))
        assertEquals(emptyList<VoiceLine>(), said(at(60_050), at(59_950), readingByoyomi, japanese))
    }

    @Test
    fun `a byoyomi read aloud is not talked over by a threshold`() {
        val both = ChessClockSettings(voiceAnnouncementsEnabled = true, spokenByoyomi = true)
        // Ten seconds left of thirty is "twenty seconds", and "ten seconds remaining" is not added.
        assertEquals(
            listOf(words(R.string.voice_byoyomi_seconds, 20)),
            said(inByoyomi(10_050), inByoyomi(9_950), both, japanese),
        )
        // Read aloud off, the threshold is said as in any other mode.
        assertEquals(
            listOf(words(R.string.voice_ten_seconds_left)),
            said(inByoyomi(10_050), inByoyomi(9_950), announcing, japanese),
        )
    }

    @Test
    fun `only Japanese byoyomi is read aloud, and never of a move made`() {
        val canadian = PlayerSettings(mode = TimerMode.BYOYOMI_CANADIAN, byoyomiTimeMs = 30_000)
        assertEquals(emptyList<VoiceLine>(), said(inByoyomi(20_050), inByoyomi(19_950), readingByoyomi, canadian))
        assertEquals(emptyList<VoiceLine>(), said(inByoyomi(20_050), inByoyomi(19_950), readingByoyomi, japanese, afterPress = true))
    }

    @Test
    fun `the gong says move as reflection ends and reflect as it begins`() {
        val gong = PlayerSettings(mode = TimerMode.GONG)
        val reflecting = at(300_000).copy(isGongReflectionPhase = true)
        val moving = at(300_000).copy(isGongReflectionPhase = false)
        assertEquals(listOf(words(R.string.voice_move)), said(reflecting, moving, player = gong))
        assertEquals(listOf(words(R.string.voice_reflect)), said(moving, reflecting, player = gong))
        assertEquals(emptyList<VoiceLine>(), said(reflecting, reflecting, player = gong))
        // The same change in another mode is nothing to it.
        assertEquals(emptyList<VoiceLine>(), said(reflecting, moving))
    }

    @Test
    fun `a threshold is said before a period, and before a byoyomi beginning`() {
        assertEquals(
            listOf(words(R.string.voice_one_minute_left), words(R.string.voice_period, 2)),
            said(at(60_050), at(59_950).copy(currentPeriodIndex = 1), player = PlayerSettings(mode = TimerMode.FIDE_PERIODS)),
        )
        assertEquals(
            listOf(words(R.string.voice_ten_seconds_left), words(R.string.voice_byoyomi)),
            said(at(10_050), inByoyomi(9_950), player = japanese),
        )
    }

    @Test
    fun `a move made silences the thresholds and nothing else`() {
        // What a press is announced for: the period it opens, the byoyomi it begins, the flag it brings.
        assertEquals(
            listOf(words(R.string.voice_period, 2)),
            said(at(60_050), at(59_950).copy(currentPeriodIndex = 1), player = PlayerSettings(mode = TimerMode.FIDE_PERIODS), afterPress = true),
        )
        assertEquals(listOf(words(R.string.voice_byoyomi)), said(at(10_050), inByoyomi(9_950), player = japanese, afterPress = true))
        assertEquals(listOf(words(R.string.voice_time_up, 1)), said(at(50), at(0).copy(isOutOfTime = true), afterPress = true))
    }

    @Test
    fun `a clock that was over its time says no threshold on coming back under it`() {
        val over = PlayerState(timeRemainingMs = 61_000, isOutOfTime = true)
        assertEquals(emptyList<VoiceLine>(), said(over, at(59_000)))
    }

    @Test
    fun `a flag is said in Hidden, where the thresholds are not`() {
        assertEquals(
            listOf(words(R.string.voice_time_up, 1)),
            said(at(50), at(0).copy(isOutOfTime = true), player = PlayerSettings(mode = TimerMode.HIDDEN)),
        )
    }

    @Test
    fun `with both switches on a byoyomi beginning or a period lost is said once`() {
        val both = ChessClockSettings(voiceAnnouncementsEnabled = true, spokenByoyomi = true)
        assertEquals(listOf(words(R.string.voice_byoyomi)), said(at(50), inByoyomi(30_000), both, japanese))
        assertEquals(
            listOf(words(R.string.voice_byoyomi_periods_left, 2)),
            said(inByoyomi(50, periods = 3), inByoyomi(30_000, periods = 2), both, japanese),
        )
    }

    @Test
    fun `the change that begins a byoyomi or loses a period is not read as a second of one`() {
        val both = ChessClockSettings(voiceAnnouncementsEnabled = true, spokenByoyomi = true)
        // Each lands ten seconds into a thirty-second period, where a period being read says "ten seconds".
        assertEquals(listOf(words(R.string.voice_byoyomi)), said(at(25_000), inByoyomi(19_950), both, japanese))
        assertEquals(
            listOf(words(R.string.voice_byoyomi_periods_left, 2)),
            said(inByoyomi(25_000, periods = 3), inByoyomi(19_950, periods = 2), both, japanese),
        )
    }

    @Test
    fun `a Canadian byoyomi is announced with the announcements, and not by the byoyomi's own switch`() {
        val canadian = PlayerSettings(mode = TimerMode.BYOYOMI_CANADIAN, byoyomiTimeMs = 30_000)
        assertEquals(listOf(words(R.string.voice_byoyomi)), said(at(50), inByoyomi(30_000), announcing, canadian))
        assertEquals(emptyList<VoiceLine>(), said(at(50), inByoyomi(30_000), readingByoyomi, canadian))
    }

    @Test
    fun `the gong says nothing with the announcements off`() {
        val reflecting = at(300_000).copy(isGongReflectionPhase = true)
        assertEquals(
            emptyList<VoiceLine>(),
            said(reflecting, reflecting.copy(isGongReflectionPhase = false), readingByoyomi, PlayerSettings(mode = TimerMode.GONG)),
        )
    }
}
