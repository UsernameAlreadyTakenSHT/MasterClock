package com.masterclock.app.logic

// Single source of truth for the version footer shown in Settings (More or Modes page,
// depending on flavor). Update BUILD_DATE and append to CHANGELOG on every release.
object AppInfo {
    const val BUILD_DATE = "2026-12-30"

    /**
     * One release's notes. [notes] are every build's, unless [perFlavor] gives a build its own: the
     * changes are mostly in core and reach all five, but Berserk is not in Mini, nor the board in
     * Standard, and every build read every note. An empty list is a release that changed nothing in
     * that build: it is still listed, so the version on the screen can be found, with [SHARED_ONLY].
     */
    data class ChangelogEntry(
        val version: String,
        val date: String,
        val notes: List<Note>,
        val perFlavor: Map<AppFlavor, List<String>> = emptyMap(),
    ) {
        fun notesFor(flavor: AppFlavor): List<String> = perFlavor[flavor] ?: notes.filter { flavor in it.flavors }.map { it.text }
    }

    /** One line of a release's notes, and the builds it is about: every build unless it says otherwise. */
    data class Note(val text: String, val flavors: Set<AppFlavor> = ALL)

    /** One release as a build's changelog shows it. */
    data class ChangelogView(val version: String, val date: String, val notes: List<String>)

    /** What a build's changelog says for a release with nothing of its own in it. */
    const val SHARED_ONLY = "Shared update, with nothing specific to this build."

    /** The changelog as [flavor] has it: its own notes, and [SHARED_ONLY] for a release that left it untouched. */
    fun changelogFor(flavor: AppFlavor = FlavorConfig.currentFlavor): List<ChangelogView> =
        CHANGELOG.map { entry -> ChangelogView(entry.version, entry.date, entry.notesFor(flavor).ifEmpty { listOf(SHARED_ONLY) }) }

    // Who a note is about, by what each build has: every mode, presets, the arbiter, Omni and Last
    // Games are Complete, Standard and Lite's, since Mini and E-Ink keep three modes; the Behaviour and
    // Display tabs are Complete and Standard's; the notebook, boards, QR codes, the full backup, rules
    // and game logs Complete's -- import and export too, which E-Ink never had. A note names a build
    // when it was about one, and says what that build had then: statistics, before 0.8.32, were in
    // Standard and Lite as well, and every build showed every credit before 0.8.30.
    private val ALL = AppFlavor.entries.toSet()
    private val PHONE = setOf(AppFlavor.COMPLETE, AppFlavor.STANDARD, AppFlavor.LITE, AppFlavor.MINI)
    private val FULL_MODES = setOf(AppFlavor.COMPLETE, AppFlavor.STANDARD, AppFlavor.LITE)
    private val BEHAVIOUR_TAB = setOf(AppFlavor.COMPLETE, AppFlavor.STANDARD)
    private val COMPLETE_ONLY = setOf(AppFlavor.COMPLETE)
    private val E_INK_ONLY = setOf(AppFlavor.E_INK)
    /** A note that was wrong: 0.8.29 said the E-Ink build's import and export were fixed, and it has neither. */
    private val NOWHERE = emptySet<AppFlavor>()

    val CHANGELOG = listOf(
        ChangelogEntry(
            version = "0.8.54",
            date = "2026-12-30",
            notes = listOf(
                Note("Lock controls during a game, under Behavior, off by default: with a clock running, Presets, Reset, the arbiter's panel, Settings and Back only say they are locked, and Pause is held three seconds to stop the game.", BEHAVIOUR_TAB),
                Note("Behavior: the 3 and 4 players buttons are the size a finger needs, and every explanation is one text size.", BEHAVIOUR_TAB),
                Note("Translations read again in ten languages: one word for the game played on a board, players in lower case.", PHONE),
                Note("Fixed: \"Byoyomi\" is not said at the flag when no period is left to enter; a Berserk after Clear history is saved with the game.", BEHAVIOUR_TAB),
                Note("Fixed: Omni's pause durations stay while the last one is retyped; a face touched before Play on a table clock no longer dates the game.", FULL_MODES),
                Note("Fixed: an export written over a longer file can be imported again; a backup of another app's settings is refused.", COMPLETE_ONLY),
                Note("Fixed: a king's step and the reply in one report from a board are not read as a castle; a photo restored from a backup is not deleted with another note.", COMPLETE_ONLY),
                Note("Nothing changes in this build.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.53",
            date = "2026-12-28",
            notes = listOf(
                Note("Resume at launch: when the app was closed during a game, the next launch asks whether to resume it. It stays in Last Games too, until another game replaces it.", FULL_MODES),
                Note("A game the app was closed on comes back by itself at the next launch, paused.", setOf(AppFlavor.MINI)),
                Note("English (United Kingdom) beside English, in Android 13's list of app languages: British spelling, and draughts for checkers.", ALL),
                Note("Display: Theme, Colors and Font are three blocks of one Appearance section. A row of choices stays on one line before it breaks in two.", BEHAVIOUR_TAB),
                Note("Fixed: Reset, a re-roll and a Berserk no longer end the game waiting to be resumed without a word; a phone that slept through several phases or Omni turns goes through each of them.", FULL_MODES),
                Note("Fixed: correcting a phase's name during a game does not end it; an Omni turn clock switched off no longer redraws the screen without end; deleting an Omni turn asks first.", FULL_MODES),
                Note("Fixed: the voice follows the app's language when it changes. A dialog survives a change of theme or font.", BEHAVIOUR_TAB),
                Note("Fixed: a dialog survives a change of theme or font.", setOf(AppFlavor.LITE, AppFlavor.MINI)),
                Note("Some rules: five of the six rulebooks are their publishers' own files, and a search in the Laws of Chess finds its words again.", COMPLETE_ONLY),
                Note("Notebook: a color swatch says its name to a screen reader; lists keep the cursor on its line; a drawing with an oversized sticker from an import opens. Staircase games are counted as Staircase.", COMPLETE_ONLY),
                Note("Fixed: TalkBack says a stopped clock as the face shows it, the window resizes for the keyboard, and the navigation bar follows reversed colors on Android 8 and 9.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.52",
            date = "2026-12-22",
            notes = listOf(
                Note("Material 3 Expressive: a new look, with its motion. A choice is a row of connected buttons, the chosen one filled, with no check mark.", PHONE),
                Note("Colors: the app's own Blue, Material's Violet, or Dynamic, the wallpaper's, on Android 12 and later. Blue by default.", PHONE),
                Note("Digit size, in Display: Small, Large or Fit. Large by default, half as large again as before.", BEHAVIOUR_TAB),
                Note("The clock's digits are half as large again for one and two players.", setOf(AppFlavor.LITE, AppFlavor.MINI)),
                Note("Ticking clock: a preview in Audio, a tick then a tock; silent in the last seconds the beeps count down; its sound is in the Credits.", BEHAVIOUR_TAB),
                Note("Settings: one page fades into the next and comes back where it was scrolled. A clock on its side keeps its reading on its face.", BEHAVIOUR_TAB),
                Note("Fixed: the low-battery notice for a game started by Play, and the navigation bar's color on Android 8 and 9.", PHONE),
                Note("Fixed: the question before a preset ends a game outlives a change of theme, and an Omni pause ended by hand is saved as ended.", FULL_MODES),
                Note("Notebook: a voice, photo or video note scrolls under its title once the keyboard is open. A scan arriving after Back no longer closes a screen.", COMPLETE_ONLY),
                Note("Nothing changes in this build: this release is about the phone builds.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.51",
            date = "2026-12-14",
            notes = listOf(
                Note("Black, a fourth theme beside Light, Dark and Auto: a true-black background for OLED screens. The waiting player's half turns black too while it is still the default gray.", BEHAVIOUR_TAB),
                Note("Ticking clock, in Audio: a tick and a tock a second while a clock runs, on one steady beat across moves. Off by default, and silent in a clock's last ten seconds.", BEHAVIOUR_TAB),
                Note("A new game of an hour or more, started with the phone unplugged at 20% battery or less, says so and asks for a charger.", PHONE),
                Note("More modes go by what they are for: Chronos and Move Counts first, Phases and Omni last. The six modes in sight do not move.", FULL_MODES),
                Note("Nothing changes in this build: this release is about the phone builds.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.50",
            date = "2026-11-29",
            notes = listOf(
                Note("The version number is the bare 0.8.50, without \"-complete\": F-Droid follows each release by it. A shared copy of the app is named MasterClock-complete-0.8.50.apk.", COMPLETE_ONLY),
                // The three were told how a shared copy is named, and none of them can share the app: that is
                // on the More page, which Complete alone has.
                Note("Nothing changes in this build: this release is about Complete's version number, for F-Droid.", setOf(AppFlavor.STANDARD, AppFlavor.LITE, AppFlavor.MINI)),
                Note("Nothing changes in this build. This release is about Complete's version number, for F-Droid.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.49",
            date = "2026-11-28",
            notes = listOf(
                Note("New languages: Polish, Turkish, Russian and Ukrainian, the voice included.", ALL),
                Note("Omni: the shared reserve is drawn on once a player's own turn time is out, rather than handed to whoever plays next; a line under the time bank says what each choice does.", FULL_MODES),
                Note("Omni: Snake and Rotate turn at every pass round the table; a pause is taken only from a clock it does not straddle; time from the bank lengthens a phaseless turn's phase; TalkBack hears whose turn it is.", FULL_MODES),
                Note("Ticking clock (soon) has its place in Audio, grayed.", BEHAVIOUR_TAB),
                Note("Scoreboard names start empty and show Player 1 and Player 2 in the app's language. A game log's \"Left\" column is the time left in every language.", COMPLETE_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.48",
            date = "2026-11-25",
            notes = listOf(
                Note("Font, in Display: System, Noto Sans or Noto Sans Mono, for every text and the clock's digits. The Noto fonts ship with the app, so the clock looks the same on every phone.", BEHAVIOUR_TAB),
                Note("Font, at the foot of the settings: System, Noto Sans or Noto Sans Mono, for every text and the clock's digits.", setOf(AppFlavor.LITE, AppFlavor.MINI)),
                Note("Font, at the end of the settings: System (Lato, as before), Noto Sans or Noto Sans Mono.", E_INK_ONLY),
                Note("On a narrow screen the clock's button bar gives way rather than push Settings off the edge. A full disk no longer closes the app.", PHONE),
                Note("Screen off, the phone stays awake long enough for the flag's sound: a spoken \"time is up\" could come late, or not at all. \"No voice\" is said once.", BEHAVIOUR_TAB),
                Note("Arbiter: what Save kept survives Clear logs; a correction that changed nothing is not logged, one on a table clock is; Resume is offered only with something to resume, and leaves the panel as it was.", FULL_MODES),
                Note("A game waiting behind Resume is asked about before a settings change or a preset ends it, and the question says it is that game. Berserk and a phase's tap are saved as they happen.", FULL_MODES),
                Note("Move Counts, Count Down: nobody is shown flagged before every player has played. Omni: a game or a round is not deleted by one stray tap.", FULL_MODES),
                Note("Notebook: the board editor's pieces stay in reach on a small screen; a text note shows its text with the keyboard up; headings, centering and numbered lists behave; a voice note stops recording when the app is left; an imported note can no longer stall the editor.", COMPLETE_ONLY),
                Note("An import, a scanned code and Reset settings ask before ending a game. A file shared with someone else no longer names your custom sounds in its games. Statistics and Game Logs wait for the history to be read.", COMPLETE_ONLY),
                Note("Connected board, still not tried on a real one: a Certabo over Bluetooth LE keeps its protocol, a DGT Pegasus is read raw, a refused permission is said, and the frame log marks what the board refused.", COMPLETE_ONLY),
                Note("A clock that ran out says TIME, and the middle button then starts the next game, after Reset's question. A paused clock still shows whose move it is; 0:00 and the flag come together.", E_INK_ONLY),
                Note("Messages come one at a time, are read to TalkBack, and never take a press meant for the clock. A label too wide is made smaller rather than cut in two. German Resume reads \"Weiter\".", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.47",
            date = "2026-11-20",
            notes = listOf(
                Note("A new icon: a knight in a clock's ring, in this build's own color. Gold is Complete, silver Standard, bronze Lite, iron Mini.", PHONE),
                // Every build: the two credits are shown by all five, the E-Ink one included, which
                // was not told.
                Note("Credits: the logo is credited to Tabler Icons and the switch sound to its author.", ALL),
                Note("A new icon: a knight in a clock's ring, in the frame Mudita's own apps have.", E_INK_ONLY),
                Note("The version, the changelog and the credits are a screen of their own, opened by a button at the foot of the settings.", E_INK_ONLY),
                Note("Reset, Start and Settings are taller. Press Back again to exit is said at the foot of the screen, in the app's own style.", E_INK_ONLY),
                Note("A page that scrolls stops where the finger lifts, and a dialog appears at once: no animation is left to trace on the screen.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.46",
            date = "2026-11-19",
            notes = listOf(
                Note("Arbiter: Save keeps the clocks as they stand and Resume brings them back, after asking. Resume used to bring back the clocks a correction had just left. And every correction is in the game's log.", FULL_MODES),
                Note("Fast Move, Accelerate: a game closed by surprise, or left out of sight, is charged its absence at the speeds play would have counted, not all of it at the first.", FULL_MODES),
                Note("Move Counts, Count Down: a player's last move is no longer said and logged as a flag. Random and Hidden: retyping a range's maximum no longer empties its minimum.", FULL_MODES),
                Note("Flag behavior changed with a game in play ends that game, after asking. A voice installed after the app said it had none is found without restarting.", BEHAVIOUR_TAB),
                Note("Notebook: a drawing no longer shrinks when the toolbar opens a row, nor loses every other shape; a long text note no longer slows at each keystroke; a heading set on several lines comes off them at once.", COMPLETE_ONLY),
                Note("Tools: the variants generator's buttons and ten straws fit a narrow screen. A configuration shared with someone else no longer carries the location of your custom sounds.", COMPLETE_ONLY),
                Note("Connected board, still not tried on a real one: a slid castle is a castle; a first move taken back is a move; a DGT played from the other side is read the right way; a USB bridge says it needs a driver.", COMPLETE_ONLY),
                Note("The questions before an import, Reset settings, Clear logs and an Omni session no longer close when the theme changes or a tablet turns.", FULL_MODES),
                Note("A screen tapped twice opens once.", setOf(AppFlavor.MINI)),
                Note("The question before a settings change that ends the game stays on screen when the font size or the language changes.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.45",
            date = "2026-11-18",
            notes = listOf(
                Note("Modes: the six most played stay in sight, and More modes opens the others. What a mode is set with shows without scrolling. FIDE Periods is third, not ninth.", FULL_MODES),
                Note("A connected board's screen keeps what the board said in the last minutes, and shares it as a text file: what to send when a board does not work.", COMPLETE_ONLY),
                Note("Connected board, still not tried on a real one: a piece slid across a square is one move, not two; a Certabo's lines are read; a Millennium that lost a notification is heard again; a pawn changed for a queen no longer ends the reading of moves.", COMPLETE_ONLY),
                // Complete and Standard: the builds that keep a clock running in the background. Lite
                // has Omni and neither the service nor the wake lock, and was told of this all the same.
                Note("Omni-Timer, screen off: the phone is kept awake for whichever of its clocks ends first, not for the turn's alone.", BEHAVIOUR_TAB),
                Note("Translations: words that disagreed between two screens agree, in Spanish, Portuguese, Brazilian, French, German and Italian. Off, in the Omni settings, is Sans, Sin, Sem.", FULL_MODES),
                Note("Nothing changes in this build. This release is about the modes screen, Omni-Timer and the connected board, which this build does not have.", setOf(AppFlavor.MINI, AppFlavor.E_INK)),
            ),
        ),
        ChangelogEntry(
            version = "0.8.44",
            date = "2026-11-18",
            notes = listOf(
                Note("Spoken byoyomi, in Audio: a Japanese byoyomi period is read aloud as a shogi timekeeper reads it -- ten seconds, twenty seconds, one, two ... nine. It also says that the byoyomi has begun and how many periods are left.", BEHAVIOUR_TAB),
                Note("A game closed by surprise comes back where it stopped, to within a fifth of a second, rather than at its last save.", PHONE),
                Note("Save game every is gone: it set how much a game closed by surprise could lose, and that is now a fifth of a second, whatever it was set to.", BEHAVIOUR_TAB),
                Note("A text note's insert panel gives way to the keyboard when it comes back.", COMPLETE_ONLY),
                Note("Move Counts, Count Down: the game ends once every player has played their moves. It ended as the first reached zero, a move short for whoever moves second.", FULL_MODES),
                Note("Move Timer Global under Flag: a clock whose total is gone stays at 0:00. And the arbiter's correction of a move count stops at the Flag Cap.", BEHAVIOUR_TAB),
                Note("Omni-Timer: a time bank no longer fills from turns with no clock, and a turn the clock ended is saved.", FULL_MODES),
                Note("Omni-Timer, screen off: the phone is kept awake through the pause between turns.", BEHAVIOUR_TAB),
                Note("A game imported from a file starts as a game starts, not already flagged.", COMPLETE_ONLY),
                Note("Nothing changes in this build. This release is about the phone app: a byoyomi read aloud, and a game that comes back where it stopped.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.43",
            date = "2026-11-17",
            notes = listOf(
                Note("The keyboard no longer slides the screen under the status bar: each screen is laid out above it.", PHONE),
                Note("The flag's sound is on time with the screen off, under Keep running in the background: the phone is kept awake until the running clock's end. One more permission for it, which Android grants without a prompt.", BEHAVIOUR_TAB),
                Note("A custom sound that cannot be played is no longer silent: the default sound plays in its place.", BEHAVIOUR_TAB),
                Note("The app says when the device has no text-to-speech voice, as soon as the announcements are on.", BEHAVIOUR_TAB),
                Note("A text note's insert panels put the keyboard away as they open.", COMPLETE_ONLY),
                Note("Nothing changes in this build. This release fixes the phone app: the screen under the keyboard, and sounds that were late or silent.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.42",
            date = "2026-11-17",
            notes = listOf(
                Note("Flag Cap, under Flag Behavior: how far a clock may run past zero under Negative and Reverse. It stops there and play goes on. The Scrabble preset sets it to 10:00.", BEHAVIOUR_TAB),
                Note("Save game every, in Behavior's Advanced section: 10s, 5s, 2s or 1s, two seconds unless set. It was fifteen.", BEHAVIOUR_TAB),
                Note("A game in play survives the app being closed: it comes back by itself at the next launch, paused.", setOf(AppFlavor.MINI)),
                Note("A move is saved as it is played.", PHONE),
                Note("The clock ticks once a second while it shows whole seconds alone: about a quarter of the processor time of a running game.", PHONE),
                Note("Audio keeps a place for a spoken byoyomi, and for reading it in Japanese. They do nothing yet.", BEHAVIOUR_TAB),
                Note("Omni-Timer is marked \"(beta)\" in the mode picker, no longer \"(alpha)\".", FULL_MODES),
                Note("Under Flag with US Delay, a player already flagged was still given a delay at each of their turns.", BEHAVIOUR_TAB),
                Note("Nothing changes in this build. This release is about the phone app: a cap on overruns, and a game in play that survives the app being closed.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.41",
            date = "2026-11-16",
            notes = listOf(
                Note("Flag behavior: the game goes on after the first flag, as at a chess clock. The first clock to run out is flagged, turns still alternate, and the game ends when every clock has run out. Freeze is unchanged.", BEHAVIOUR_TAB),
                Note("Large font sizes and long words no longer break the layout: buttons stack, rows of choices break into lines, tabs shrink together, and no word is cut in the middle.", PHONE),
                Note("The arbiter's panel says what each button changes, and shows each player's clock and move count.", FULL_MODES),
                Note("Omni: a looping round with its clock already at zero no longer runs forever, and the last step keeps one button to start the session.", FULL_MODES),
                Note("Voice notes are recorded at a better quality, and an emoji on a drawing stays sharp at any size.", COMPLETE_ONLY),
                Note("The rulebooks of Quoridor, Abalone, Hex and Santorini are removed: their rights holders did not answer the request to bundle them.", COMPLETE_ONLY),
                Note("French says Aspect for Display, and Spanish, Italian and Brazilian reset settings in Android's own words.", BEHAVIOUR_TAB),
                Note("German resumes a game with Fortsetzen."),
                Note("E-Ink: the buttons under the clock and the mode cards fit their labels at a large font size.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.40",
            date = "2026-11-15",
            notes = listOf(
                Note("Staircase, a mode of its own: Shrink, a step off each move down to a floor, and now Up, a step more each move up to a ceiling.", FULL_MODES),
                Note("The notebook becomes an editor: colors, highlighters, pieces and emojis in text; shapes, pieces and a photo under a drawing; captions and zoom on media.", COMPLETE_ONLY),
                Note("An Omni session survives the app being closed, and every player plays each turn of a round.", FULL_MODES),
                Note("A running Omni session keeps the background notification, as a game does.", BEHAVIOUR_TAB),
                Note("An arbiter's correction survives the app being closed, and is logged with it.", FULL_MODES),
                Note("A preset shortcut tapped with the app open reaches the clock already there.", FULL_MODES),
                Note("Four clocks keep apart, and translated labels keep to one line.", BEHAVIOUR_TAB),
                Note("The buzz answers only a press that did something.", PHONE),
                Note("Turning a tablet or changing the theme no longer closes the clock's questions.", PHONE),
                Note("The scoreboard and imports keep the newest games and presets, and long histories no longer freeze the statistics.", COMPLETE_ONLY),
                Note("E-Ink: the clock wakes once a second rather than ten times, TalkBack says which mode is selected, and changing the colors or the font no longer pauses the game.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.39",
            date = "2026-11-09",
            notes = listOf(
                Note("Keep running in the background, in Behavior: a game left running shows a notification with whose turn it is and their time, so that Android does not close the app.", BEHAVIOUR_TAB),
                Note("Berserk asks first, turned toward its player, and says what it costs.", BEHAVIOUR_TAB),
                Note("The arbiter's penalties are heard and logged as the time running out would be.", FULL_MODES),
                Note("Turning a tablet or changing the theme no longer pauses a running game.", PHONE),
                Note("Nor an Omni session.", FULL_MODES),
                Note("TalkBack announces a reserve run out in Global as a flag, not a pause.", FULL_MODES),
                Note("The digits no longer jump on large screens while a face turns.", PHONE),
                Note("The board reads castling however it is played, and a Certabo promotion as a queen.", COMPLETE_ONLY),
                Note("E-Ink: TalkBack announces the clock from the first Start.", E_INK_ONLY),
                Note("Each build's changelog now lists its own changes."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.38",
            date = "2026-11-08",
            notes = listOf(
                Note("Berserk, in Behavior: before their first move a player gives up half their time and their increment, as on Lichess."),
                Note("The arbiter's corrections act on the clock that needs them, and a penalty past zero runs on into byoyomi or the next period."),
                Note("A game left survives the app being closed. Settings and Presets pause a running game, and a time control edited mid-game asks first."),
                Note("The clock is silent until asked, TalkBack reads a running clock by steps, and the digits grow on tablets and foldables."),
                Note("Many fixes across the clocks at zero, Omni, the notebook and the board connections. The board is still untested with a real one."),
            ),
            perFlavor = mapOf(
                AppFlavor.STANDARD to listOf(
                    "Berserk, in Behavior: before their first move a player gives up half their time and their increment, as on Lichess.",
                    "The arbiter's corrections act on the clock that needs them, and a penalty past zero runs on into byoyomi or the next period.",
                    "A game left survives the app being closed. Settings and Presets pause a running game, and a time control edited mid-game asks first.",
                    "The clock is silent until asked, TalkBack reads a running clock by steps, and the digits grow on tablets and foldables.",
                    "Many fixes across the clocks at zero and Omni.",
                ),
                AppFlavor.LITE to listOf(
                    "The arbiter's corrections act on the clock that needs them, and a penalty past zero runs on into byoyomi or the next period.",
                    "A game left survives the app being closed. Settings and Presets pause a running game, and a time control edited mid-game asks first.",
                    "The clock is silent until asked, TalkBack reads a running clock by steps, and the digits grow on tablets and foldables.",
                    "Many fixes across the clocks at zero and Omni.",
                ),
                AppFlavor.MINI to listOf(
                    "The clock is silent until asked: no beep sounds with the sound off.",
                    "TalkBack reads a running clock by steps, and the digits grow on tablets and foldables.",
                    "Fixes across the clocks at zero and the time fields.",
                ),
                AppFlavor.E_INK to listOf(
                    "Settings pause a running game, and a time control edited mid-game asks first.",
                    "The clock is silent until asked: no beep sounds with the sound off.",
                    "Fixes across the clocks at zero.",
                ),
            ),
        ),
        ChangelogEntry(
            version = "0.8.37",
            date = "2026-11-01",
            notes = listOf(
                Note("Fast Move: Accelerate is one clock for the whole game, and Transfer gives the move time plus the time the opponent just spent.", FULL_MODES),
                Note("FIDE periods: the arbiter can correct a player's move count, and a count typed per period is understood.", FULL_MODES),
                Note("Backups hold any history, and restore it in full on a new phone. To restore a large one on another phone, update the app there first.", COMPLETE_ONLY),
                Note("Picking a preset during a game asks first. Phases, Omni, the shared modes and the notebook had many fixes.", FULL_MODES),
                Note("Sharing the app offers an APK or a ZIP.", COMPLETE_ONLY),
                Note("Every language was checked and corrected."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.36",
            date = "2026-10-31",
            notes = listOf(
                Note("E-Ink: the clock's digits fit the screen whatever the font size, and a turn switches on touch.", E_INK_ONLY),
                Note("E-Ink: screens change at once, with no gray fade, and reversed colors start black with no white flash.", E_INK_ONLY),
                Note("E-Ink: easier with TalkBack, the keyboard and a finger. The other builds have no changes.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.35",
            date = "2026-10-30",
            notes = listOf(
                Note("A full review of the app fixed close to a hundred issues, across every mode, the game history, presets, imports and the notebook.", FULL_MODES),
                Note("Play charges the first move from the moment it is pressed. It was charged the time since the phone was switched on."),
                Note("A finished game stops ticking, and resuming a saved game or resetting the settings no longer loses your notes.", FULL_MODES),
                Note("The arbiter's adjustments reach the clock on screen, and can give a flagged player time back.", FULL_MODES),
                Note("Back pressed twice on the clock leaves the app."),
                Note("Texts that were in English in every language are translated. Electronic boards are handled more reliably."),
                Note("The game history is converted once on the first launch; nothing you can see is lost.", FULL_MODES),
            ),
        ),
        ChangelogEntry(
            version = "0.8.34",
            date = "2026-10-17",
            notes = listOf(
                Note("A Phases game that runs through all its phases reads FINISHED, not FLAGGED, unless its last phase is set to flag at its end.", FULL_MODES),
                Note("Random and Hidden times are never drawn below the minimum you set. Rounded time could go up to ten seconds under it.", FULL_MODES),
                Note("TalkBack no longer says \"your turn\" once the game is over."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.33",
            date = "2026-10-16",
            notes = listOf(
                Note("Pauses no longer count as thinking time. In Bronstein a pause was even paid back, and histories and statistics counted pauses as moves.", FULL_MODES),
                Note("A move is charged exactly up to the press. The time since the clock's last refresh was charged to no one, about three seconds a player over sixty moves."),
                Note("Hidden mode no longer gives its time away through beeps, vibration, the voice, the low-time flash or TalkBack.", FULL_MODES),
                Note("A game that plays on after a flag can be resumed after a pause. Negative time works in byoyomi, FIDE periods, Hidden, Global and Overtime.", FULL_MODES),
                Note("Phases, Gong, FIDE periods, Move Counts, the hourglass and Omni fixed, with their sounds and voice lines.", FULL_MODES),
                Note("Voice announcements speak the device's language when a voice for it is installed, and are heard every time a threshold is crossed.", BEHAVIOUR_TAB),
                Note("QR codes carry accented and non-Latin text intact. Pressing Play then Reset no longer adds an empty game.", FULL_MODES),
                Note("E-Ink: built with Mudita Mindful Design, Mudita's own interface library, which is credited in Licenses.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.32",
            date = "2026-10-16",
            notes = listOf(
                Note("A game that did not end with Reset was never recorded: closing the app after a flag, a crash, changing the time control mid-game or a re-roll all lost it. Games are now written to the history as they are played.", FULL_MODES),
                Note("Resuming a saved clock lost every move made before it. It now continues the same game.", FULL_MODES),
                Note("Importing a settings file or a QR code emptied your notebook. An import now only ever adds notes.", COMPLETE_ONLY),
                Note("The full backup now really contains your photos, recordings and videos, as well as your presets and Omni setup.", COMPLETE_ONLY),
                Note("Just after launch the screens were live before your settings had loaded, and saving a preset then could erase every other one. Nothing can be tapped until loading is done."),
                Note("The scoreboard is kept when the app closes, and a launcher shortcut no longer re-applies itself when the screen is rebuilt.", FULL_MODES),
                Note("Importing someone else's settings no longer changes how much of your history is kept, and a day-long retention no longer deletes the game just saved.", COMPLETE_ONLY),
                Note("The notebook says it is full instead of deleting its 501st note at the next launch, and a Random range can no longer invert.", FULL_MODES),
                Note("PGN export produces files chess software accepts, and importing a file asks first.", COMPLETE_ONLY),
                Note("Statistics are in the Complete build only. Mini and the E-Ink build no longer record games they have no screen to show."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.31",
            date = "2026-09-10",
            notes = listOf(
                Note("Save & Cap shows its ceiling rather than its bank. The bank is the clock minus one move, so a two-minute cap with thirty-second moves settled at 1:30 — a number nobody typed, under a clock that was stopping at 2:00.", FULL_MODES),
                Note("The E-Ink build credits the design its interface is modeled on: MMD, the design language Mudita's own software uses.", E_INK_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.30",
            date = "2026-09-10",
            notes = listOf(
                Note("Connecting a Bluetooth board has never worked in a released build. The app asked for the connection through a part of Android that no phone has yet, so it failed instantly on every device.", COMPLETE_ONLY),
                Note("Importing the wrong file destroyed your notebook. Any JSON file at all, and any .zip holding no backup, was accepted as a settings export and reported as a success — and your notes and drawings live inside your settings.", COMPLETE_ONLY),
                Note("Last release's fix for the notebook shredder only protected clean installs: settings were checked on the way in and never on the way out, so an install that had already taken a bad file kept it. What comes out of storage is now checked too.", COMPLETE_ONLY),
                Note("Your game history could be deleted at the end of every game, from a stored history limit of zero that was refused on read and obeyed on trim.", FULL_MODES),
                Note("The QR scanner left the camera running after you left it, and a code entering the frame afterwards still asked to apply itself.", COMPLETE_ONLY),
                Note("Resuming a saved clock gave you a clock that looked like it was running and counted nothing, and the first press charged the mover for the time since the phone was switched on.", FULL_MODES),
                Note("US Delay gave the delay back in full on every pause and play — and with pause-in-the-background on, on every screen lock.", FULL_MODES),
                Note("A FIDE period with a delay gave no delay on the first move of each player.", FULL_MODES),
                Note("Save & Cap counted its bank twice from the second move on, and its ceiling now applies to the clock rather than to the bank alone: thirty-second moves with a two-minute cap stop at two minutes, not two and a half.", FULL_MODES),
                Note("Turning Bluetooth off with a board connected crashed the app, and so did opening it on a device with no Bluetooth hardware at all."),
                Note("The mode guide described Overtime backwards: it draws on the reserve when you go past your move time, it does not add unused time to it.", COMPLETE_ONLY),
                Note("The four builds with no board screen no longer reach for Bluetooth and USB hardware at launch, and credits now list only what your build actually contains."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.29",
            date = "2026-09-02",
            notes = listOf(
                Note("A security release. Nothing here is reachable without importing a file, scanning a code or restoring an archive somebody else gave you — but all of it survives a restart once it is in.", COMPLETE_ONLY),
                Note("An imported note could point the notebook's shredder at your own settings file, so deleting that note destroyed every setting, preset and note you had, unrecoverably.", COMPLETE_ONLY),
                Note("A crafted import could make the app crash on every launch afterwards — a board note sized wrong, an empty phase list, or a game log too large for the database — until app data was cleared.", COMPLETE_ONLY),
                Note("An imported file could silently delete your entire game history by setting the history limit to zero.", COMPLETE_ONLY),
                Note("A scanned QR code now shows what it will do and waits for you, instead of replacing your settings the moment the camera sees it.", COMPLETE_ONLY),
                Note("The Complete build no longer asks for a network permission. It arrived through a camera library and this app makes no network call at all.", COMPLETE_ONLY),
                Note("The E-Ink build's import and export were a release behind: they ran on the drawing thread and reported nothing either way.", NOWHERE),
                Note("Sharing your settings writes to a fresh location each time, and a failed backup export no longer leaves the archive in the cache.", COMPLETE_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.28",
            date = "2026-08-31",
            notes = listOf(
                Note("A voice note recorded for the full minute was always lost, and the microphone kept recording after the screen said it had stopped. The one-minute limit only changed the label.", COMPLETE_ONLY),
                Note("Leaving a voice note while it was still recording threw the recording away. It is kept now.", COMPLETE_ONLY),
                Note("Importing a JSON file said nothing at all, whether it worked or not. Both outcomes are reported now.", COMPLETE_ONLY),
                Note("The precision trainer measured with a clock that can be reset mid-attempt, and kept the reading from its last poll rather than from your tap — on the one screen where the measurement is the whole point.", COMPLETE_ONLY),
                Note("Retaking a video kept showing the previous one.", COMPLETE_ONLY),
                Note("The clock no longer stops to serialize the notebook every fifteen seconds, and the game history no longer loads on the drawing thread — nor without limit when history is set to unlimited."),
                Note("Typing in a note no longer rewrites the entire notebook on every keystroke. Edits are saved after a pause, and immediately if you leave.", COMPLETE_ONLY),
                Note("A debug build no longer replaces an installed release build. This only affects builds made from source."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.27",
            date = "2026-08-30",
            notes = listOf(
                Note("A phone correcting its own clock could hand a player time or take it away, and this was true of every release so far. Timing came from wall-clock time, so an NTP sync or a manual change landed straight on whoever was on move. It now uses a clock that cannot be set by anyone."),
                Note("The clock no longer redraws a hundred times a second. The tick follows the display — fast only while hundredths are showing — which costs less battery over a long game. Accuracy is unchanged."),
                Note("Link board: an error no longer hides the scan button, so a scan that failed because Bluetooth was off can be retried once it is on.", COMPLETE_ONLY),
                Note("Link board: a board going out of range used to keep a Bluetooth connection slot for good, until the phone was restarted.", COMPLETE_ONLY),
                Note("Link board: a move read from the board is dropped when the board goes away, instead of being recorded against a later game.", COMPLETE_ONLY),
                Note("Link board: reconnecting no longer leaks the previous connection, acknowledgements are no longer silently dropped, and a Certabo now says it is waiting for the pieces to be set up.", COMPLETE_ONLY),
                Note("The credit for the checkers pieces pointed at Wikimedia's chess piece category instead of the checkers one."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.26",
            date = "2026-08-29",
            notes = listOf(
                Note("Link board works now — but nothing in it has ever met a real board. It is written and tested against frames built to each protocol's description only, because there is no device here to test with. Treat it as an experiment, and please report what happens either way.", COMPLETE_ONLY),
                Note("Five protocols are understood: the open BLE board protocol, Chessnut, DGT, Millennium ChessLink and Certabo.", COMPLETE_ONLY),
                Note("Three ways to connect: Bluetooth LE, USB cable, and Bluetooth Classic for the older DGT e-Boards.", COMPLETE_ONLY),
                Note("Moves read from a board are recorded with the game and reach the PGN export. \"Auto switch turn on move\" presses the clock for you; with it off, the board still names the move your own press records.", COMPLETE_ONLY),
                Note("Checkers is covered, ten-by-ten included, on boards speaking the open protocol.", COMPLETE_ONLY),
                Note("Fixed: the Link board screen used to connect and then stay silent forever, because it never subscribed to anything.", COMPLETE_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.25",
            date = "2026-08-29",
            notes = listOf(
                Note("Board notes can hold a checkers position: international draughts on 10x10, or 8x8 for the Russian, Brazilian and English games. Chess is still what a new note opens as.", COMPLETE_ONLY),
                Note("The board note editor has an undo button, which takes back clearing the board too.", COMPLETE_ONLY),
                Note("Pieces can be dragged: out of the tray onto a square, between squares, and off the board to remove one.", COMPLETE_ONLY),
                Note("A single piece can be removed again. Once a piece was picked it stayed picked, so wiping the whole board was one tap away while removing one piece was not.", COMPLETE_ONLY),
                Note("Shogi is no longer offered when choosing a game, since no electronic shogi board exists. Games already recorded as shogi still open and still export.", COMPLETE_ONLY),
                Note("The Licenses tab now lists what each build actually ships."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.24",
            date = "2026-08-28",
            notes = listOf(
                Note("MasterClock Light is now MasterClock Lite. If you use it, this update will not reach you: the rename changed the app's identity, so Android treats it as a different app. Install the new one from the release page and remove the old one. The other builds update normally.", setOf(AppFlavor.LITE)),
                Note("The Complete build's icon no longer carries a FULL badge.", COMPLETE_ONLY),
                Note("Releases now include a SHA256SUMS.txt so you can check what you downloaded, and release tags are signed from this version on."),
                Note("Restoring a backup: an oversized archive is refused as it arrives instead of being written to the cache in full first.", COMPLETE_ONLY),
                Note("The Lato typeface used by the E-Ink build is credited in Credits."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.23",
            date = "2026-08-27",
            notes = listOf(
                Note("A shared settings file could make your game history unopenable, and keep it that way after a restart. Imported games are told apart by their own identifier now, so it cannot happen.", COMPLETE_ONLY),
                Note("The same weakness in the scoreboard is closed too.", COMPLETE_ONLY),
                Note("E-Ink: the Close button is back in the version dialog on small screens; the changelog was taking all the room.", E_INK_ONLY),
                Note("Time Parameters no longer appears with nothing under it on Chronos Count Up and Move Counts Count Up, and the spacing above it is even across modes.", FULL_MODES),
                Note("The mode options for Hidden, Random, Phases, Gong and Chronos have rounded corners like every other option.", FULL_MODES),
            ),
        ),
        ChangelogEntry(
            version = "0.8.22",
            date = "2026-08-26",
            notes = listOf(
                Note("The app is now available in German, Italian, Portuguese and Dutch as well, seven languages besides English."),
                Note("Brazilian Portuguese follows the European translation and overrides only the words where the two differ."),
                Note("None of the new translations has been checked by a native speaker yet; corrections are welcome."),
                Note("E-Ink: the settings page scrolls as one, so the time fields can no longer be pushed off a small screen by the options below them.", E_INK_ONLY),
                Note("E-Ink: settings and the changelog now have a scrollbar, with chevrons to page up and down.", E_INK_ONLY),
                Note("Changes, Credits and Licenses each open at their own first line instead of sharing one scroll position."),
                Note("The launcher icon is smaller inside its mask, so it no longer crowds the edge next to other apps."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.21",
            date = "2026-08-22",
            notes = listOf(
                Note("The app is now available in French and Spanish, as well as English."),
                Note("On Android 13 and later you can pick the language for MasterClock alone, under Settings, Apps, MasterClock, Language. On older versions it follows the phone's language."),
                Note("The Spanish has not been checked by a native speaker yet; corrections are welcome."),
                Note("Restoring a backup: an archive that is too large is now refused with a message instead of closing the app.", COMPLETE_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.20",
            date = "2026-08-17",
            notes = listOf(
                Note("The clock now writes 09:56 where it wrote 9:56. Display settings let you choose 01:09:08, 1:09:08 or 1:9:8 instead.", BEHAVIOUR_TAB),
                Note("E-Ink, Light and Mini keep the two-digit reading they have always had.", setOf(AppFlavor.LITE, AppFlavor.MINI, AppFlavor.E_INK)),
            ),
        ),
        ChangelogEntry(
            version = "0.8.19",
            date = "2026-08-09",
            notes = listOf(
                Note("The web addresses in Credits and Licenses now open when you tap them, instead of just looking like links."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.18",
            date = "2026-08-08",
            notes = listOf(
                Note("The sounds work again. The bundled beep, gong, end-of-time and switch files were corrupt and silently played nothing; they have been replaced."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.17",
            date = "2026-08-07",
            notes = listOf(
                Note("E-Ink: the row of buttons no longer shifts when you start the clock.", E_INK_ONLY),
                Note("Light, Mini and E-Ink gain the Fullscreen option, which until now only Complete and Standard could switch on.", setOf(AppFlavor.LITE, AppFlavor.MINI, AppFlavor.E_INK)),
            ),
        ),
        ChangelogEntry(
            version = "0.8.16",
            date = "2026-08-03",
            notes = listOf(
                Note("Standard, Light and Mini shrink again: 4.0 MB down to 2.8 MB to download, and roughly a third less once installed. They were still carrying the code for tools only Complete can open.", setOf(AppFlavor.STANDARD, AppFlavor.LITE, AppFlavor.MINI)),
                Note("Complete is unchanged and keeps every tool, rulebook and setting.", COMPLETE_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.15",
            date = "2026-08-03",
            notes = listOf(
                Note("Standard, Light and Mini are about three times smaller: 13.1 MB down to 4.0 MB. They were carrying the ten bundled rulebooks, which only Complete can open.", setOf(AppFlavor.STANDARD, AppFlavor.LITE, AppFlavor.MINI)),
                Note("The game log's move list is drawn as you scroll instead of all at once, so a long game opens without the wait.", COMPLETE_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.14",
            date = "2026-08-02",
            notes = listOf(
                Note("Standard, Light and Mini no longer ask for the camera, microphone, Bluetooth or location permissions. They never had a feature that could use them; only Complete does.", setOf(AppFlavor.STANDARD, AppFlavor.LITE, AppFlavor.MINI)),
                Note("Importing a settings or backup file is now bounded, so an oversized or malformed one can no longer freeze the app instead of being rejected.", COMPLETE_ONLY),
                Note("A game log could show the wrong time against a move when the recording was incomplete.", COMPLETE_ONLY),
            ),
        ),
        ChangelogEntry(
            version = "0.8.13",
            date = "2026-08-02",
            notes = listOf(
                Note("The clock now works with a screen reader. The player areas were invisible to TalkBack, so the turn could never be passed; they are labeled buttons, and flags, turns and pauses are spoken."),
                Note("Statistics: average and slowest move, time under pressure, and a time-per-move chart for each recorded game.", FULL_MODES),
                Note("Long-press the app icon to start from a recent game or a saved preset.", FULL_MODES),
                Note("Rename or delete a saved preset by long-pressing it, instead of a button crowding the tile.", FULL_MODES),
                Note("The clock no longer gets cut off when the system font size is turned up."),
                Note("The chess, shogi and both checkers rulebooks opened blank. Replaced with the real documents.", COMPLETE_ONLY),
                Note("Groundwork for translation: the interface now lives in resource files, and French, Spanish, Portuguese, Italian, German and Dutch are ready to be filled in. On Android 13 and later the language can be picked per app."),
                Note("The Fischer mode was misspelled internally. Correcting it resets your settings and clears the moves from older Fischer games."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.12",
            date = "2026-08-01",
            notes = listOf(
                Note("Custom presets: save your time control under a name, then load, rename or delete it.", FULL_MODES),
                Note("Random/Hidden: a dice button draws a new time without switching modes away and back.", FULL_MODES),
                Note("Presets no longer reset your colors, sounds and other preferences — they change the time control only.", FULL_MODES),
            ),
        ),
        ChangelogEntry(
            version = "0.8.11",
            date = "2026-08-01",
            notes = listOf(
                Note("The bundled rulebooks now open offline — six buttons on the rules screen used to do nothing at all.", COMPLETE_ONLY),
                Note("Every rules document is credited to its author or publisher, in the app and in the README."),
                Note("New Licenses tab listing the open-source libraries the app ships."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.10",
            date = "2026-07-25",
            notes = listOf(
                Note("Fixed no sound at all on some phones: the volume rocker now adjusts the media stream in the app."),
                Note("Omni: pick each player's color in the wizard.", FULL_MODES),
                Note("Omni: Random turn order now has real sub-options (shuffle per round or draw per turn, no repeats, balanced draw).", FULL_MODES),
                Note("Omni: fixed the phase clock freezing at 00:00, time banking counted twice, endless looping rounds, and Close session not ending the session.", FULL_MODES),
            ),
        ),
        ChangelogEntry(
            version = "0.8.9",
            date = "2026-07-25",
            notes = listOf(
                Note("Light/Mini's System behavior toggles reordered to match paper's, and the card now has rounded corners like Complete/Standard.", setOf(AppFlavor.LITE, AppFlavor.MINI)),
            ),
        ),
        ChangelogEntry(
            version = "0.8.8",
            date = "2026-07-25",
            notes = listOf(
                Note("Light/Mini/paper's \"Sound\" toggle now also controls the time's-up/flag sound.", setOf(AppFlavor.LITE, AppFlavor.MINI, AppFlavor.E_INK)),
                Note("Omni-Timer is now labeled \"(alpha)\" in the mode picker.", FULL_MODES),
                Note("Byoyomi's 3 sub-modes and Mini's 3 mode cards are now all on one row instead of splitting one onto its own line.", PHONE),
            ),
        ),
        ChangelogEntry(
            version = "0.8.7",
            date = "2026-07-22",
            notes = listOf(
                Note("FIDE Periods now has a real \"US Delay\" option, distinct from Sudden Death.", FULL_MODES),
                Note("Mini no longer shows a Bonus/Move Timer sub-panel with a single, unchangeable option.", setOf(AppFlavor.MINI)),
                Note("Fixed Reset reverting to a stale random roll after loading a Random/Hidden game from Last Games.", FULL_MODES),
            ),
        ),
        ChangelogEntry(
            version = "0.8.6",
            date = "2026-07-21",
            notes = listOf(
                Note("Each flavor's launcher icon now prints its own word (FULL/STD/LITE/MINI) inside the clock face.", PHONE),
                Note("ExtraLight renamed to Mini everywhere, including the package ID — reinstall needed if updating from ExtraLight.", setOf(AppFlavor.MINI)),
            ),
        ),
        ChangelogEntry(
            version = "0.8.5",
            date = "2026-07-21",
            notes = listOf(
                Note("Each flavor now shows its own name in the launcher.", PHONE),
                Note("Standard and Light now have access to Omni-Timer.", setOf(AppFlavor.STANDARD, AppFlavor.LITE)),
                Note("Fixed Move Timer (Global Shared) flagging every player out on a single move-timer expiry.", FULL_MODES),
                Note("Fixed Gong/Phases/Move Timer (Shared)/Chrono (one-for-all) games never being saved to history.", FULL_MODES),
                Note("Gong's move-phase background now matches the classic active-player green.", FULL_MODES),
                Note("Random/Hidden: Reset keeps the already-rolled time instead of re-rolling.", FULL_MODES),
                Note("ExtraLight's Bonus/Move Timer submenus restricted to Fischer/Standard only.", setOf(AppFlavor.MINI)),
            ),
        ),
        ChangelogEntry(
            version = "0.8.4",
            date = "2026-07-20",
            notes = listOf(
                Note("Light and ExtraLight now have Sound/Haptic/Keep-screen-awake toggles.", setOf(AppFlavor.LITE, AppFlavor.MINI)),
            ),
        ),
        ChangelogEntry(
            version = "0.8.3",
            date = "2026-07-20",
            notes = listOf(
                Note("App ID renamed (io.github.usernamealreadytakensht.masterclock.*) for store submission — reinstall needed if updating from an older version."),
                Note("Added a privacy policy page."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.2",
            date = "2026-07-20",
            notes = listOf(
                Note("Omni: added optional auto-cutoff per level (Phase/Turn/Round/Game/Session).", COMPLETE_ONLY),
                Note("Fixed sound and voice feedback missing on several timer modes.", FULL_MODES),
                Note("Fixed FIDE Periods delay bonus not applying on the US preset.", FULL_MODES),
                Note("Fixed Phases mode getting stuck instead of waiting for confirmation.", FULL_MODES),
            ),
        ),
        ChangelogEntry(
            version = "0.8.1",
            date = "2026-07-20",
            notes = listOf(
                Note("Fixed dark mode not applying to the e-ink navigation bar.", E_INK_ONLY),
                Note("Refined e-ink design components to match Mudita guidelines.", E_INK_ONLY),
                Note("Changelog & credits popup now has separate tabs."),
            ),
        ),
        ChangelogEntry(
            version = "0.8.0",
            date = "2026-07-20",
            notes = listOf(
                Note("Initial release."),
            ),
        ),
    )

    /**
     * An asset or document shipped in the app, and whoever it belongs to.
     *
     * [completeOnly] and [eInkOnly] do for assets what [OssLicense.completeOnly] does for libraries.
     * That mechanism existed for code and for nothing else, so every build rendered this whole list
     * and claimed credit for files it does not contain -- Mini crediting the Cburnett chess pieces,
     * which live in `app/src/complete/assets/pieces/`, and paper crediting them too while itself
     * bundling the one font nothing else does.
     */
    data class CreditEntry(
        val title: String,
        val detail: String,
        /** Shown under the detail line when set; the README already carried these links. */
        val url: String? = null,
        val completeOnly: Boolean = false,
        val eInkOnly: Boolean = false,
        /** For what only the builds with an Audio tab ship: Complete and Standard. */
        val audioTabOnly: Boolean = false,
    )

    val CREDITS = listOf(
        CreditEntry(
            title = "Logo icon",
            detail = "Knight: Tabler Icons, Paweł Kuna — MIT License",
            url = "https://tabler.io/icons",
        ),
        CreditEntry(
            title = "Chess pieces",
            detail = "\"Cburnett\" style, Wikimedia Commons — GFDL and CC BY-SA 3.0",
            url = "https://commons.wikimedia.org/wiki/Category:SVG_chess_pieces",
            completeOnly = true,
        ),
        CreditEntry(
            // Checkers, as values/ says: this is text no values-en-rGB reaches, so it is American
            // like the rest of what this file shows. "Pieces" is the source's word.
            title = "Checkers pieces",
            detail = "Antonsusi, Wikimedia Commons — public domain (too simple a shape to be copyrighted)",
            url = "https://commons.wikimedia.org/wiki/Category:SVG_Draughts_pieces",
            completeOnly = true,
        ),
        CreditEntry(
            title = "Emojis — OpenMoji",
            // CC BY-SA asks for changes to be stated: the font is cut down to Unicode's own emojis.
            detail = "OpenMoji 17.0, HfG Schwäbisch Gmünd — CC BY-SA 4.0. Font reduced to the Unicode emojis.",
            url = "https://openmoji.org/",
            completeOnly = true,
        ),
        CreditEntry(
            title = "Audio — Gong",
            detail = "Zen Gong, Alex_Jauk (Pixabay)",
            url = "https://pixabay.com/sound-effects/film-special-effects-zen-gong-199844/",
        ),
        CreditEntry(
            title = "Audio — Beep",
            detail = "Beep, u_edtmwfwu7c (Pixabay)",
            url = "https://pixabay.com/sound-effects/film-special-effects-beep-329314/",
        ),
        CreditEntry(
            title = "Audio — Final Beep",
            detail = "Public Domain Beep Sound, qubodup (Pixabay)",
            url = "https://pixabay.com/sound-effects/public-domain-beep-sound-100267/",
        ),
        CreditEntry(
            title = "Audio — Switch",
            detail = "Light Switch, RutgerMuller (Freesound, on Pixabay)",
            url = "https://pixabay.com/sound-effects/film-special-effects-light-switch-82388/",
        ),
        CreditEntry(
            // The README credited it from the release that added the sound, and this list did not:
            // the one place a player can read whose work they are hearing.
            title = "Audio — Tick-tock",
            detail = "Clock Tick (Tik Tak), KaosMakinesi (Freesound, on Pixabay), cut into its tick and its tock",
            url = "https://pixabay.com/sound-effects/household-clock-tick-tik-tak-76043/",
            // The two files are packaged where the ticking clock's switch is, and nowhere else.
            audioTabOnly = true,
        ),
        CreditEntry(
            title = "E-Ink interface",
            detail = "Built with Mudita Mindful Design (MMD), Mudita's own component library for its E Ink devices.",
            url = "https://github.com/mudita/MMD",
            // Only the E-Ink build links the library; its licence is listed with the others.
            eInkOnly = true,
        ),
        CreditEntry(
            title = "Fonts — Noto Sans, Noto Sans Mono",
            detail = "The Noto Project Authors — SIL Open Font License 1.1. Bundled by every build, for the font setting.",
            url = "https://notofonts.github.io/",
        ),
        CreditEntry(
            title = "Font — Lato",
            detail = "Łukasz Dziedzic — SIL Open Font License 1.1. Bundled by the E-Ink build, through MMD.",
            url = "https://www.latofonts.com/",
            // The faces come in MMD's own res/font now, and only paper links MMD, so no other
            // build carries any of them.
            eInkOnly = true,
        ),
        CreditEntry(
            // The licence by its name, which is spelt one way everywhere: the noun alone is
            // "Licence" to the phones whose tab above this entry says "Licences".
            title = "MIT License",
            detail = "Project licensed under the MIT License.",
        ),
    )

    /**
     * The rules documents bundled in `core`'s `res/raw` and opened from the Rules screen.
     * Each credit is the attribution printed in, or embedded in, that document itself.
     */
    val RULES_CREDITS = listOf(
        CreditEntry(
            title = "Chess — Laws of Chess",
            detail = "FIDE, compiled by Alex Holowczak",
            url = "https://www.fide.com/",
        ),
        CreditEntry(
            title = "Checkers — FMJD Annexes 2024",
            detail = "Fédération Mondiale du Jeu de Dames — Ada Dorgelo, Frank Teer, Jacek Pawlicki",
            url = "https://www.fmjd.org/",
        ),
        CreditEntry(
            title = "Checkers (64) — Official Rules",
            detail = "International Draughts Federation",
            url = "https://idf64.org/",
        ),
        CreditEntry(
            title = "Shogi — FESA Rules",
            detail = "Federation of European Shogi Associations",
            url = "https://fesashogi.eu/",
        ),
        CreditEntry(
            title = "Nine Men's Morris",
            detail = "The game is in the public domain. Rulebook and \"Stacking Morris\" © 2022 Kanare Kato",
        ),
        CreditEntry(
            title = "Tafl — Historical Hnefatafl",
            detail = "World Tafl Federation",
            url = "https://aagenielsen.dk/",
        ),
    )

    /**
     * A third-party library shipped in the app.
     *
     * Hand-maintained on purpose: Google's play-services-oss-licenses plugin would drag Play
     * Services into an app distributed on F-Droid.
     *
     * [completeOnly] marks what only the Complete build ships, so no other build claims credit for
     * code it does not contain. Coil and ZXing are declared for Complete alone, in
     * `app/build.gradle.kts`; for the rest, which build ships what is settled by R8, which drops
     * what nothing in a variant calls, not by the dependency blocks. Check this list against the
     * `mapping.txt` R8 writes per variant, never against `build.gradle.kts`.
     */
    data class OssLicense(
        val name: String,
        val copyright: String,
        val license: String,
        val url: String,
        val completeOnly: Boolean = false,
        val eInkOnly: Boolean = false,
    )

    val OSS_LICENSES = listOf(
        OssLicense(
            name = "Noto Sans, Noto Sans Mono",
            copyright = "The Noto Project Authors",
            license = "SIL Open Font License 1.1",
            url = "https://notofonts.github.io/",
        ),
        OssLicense(
            name = "AndroidX / Jetpack Compose",
            copyright = "The Android Open Source Project",
            license = "Apache License 2.0",
            url = "https://developer.android.com/jetpack",
        ),
        OssLicense(
            name = "Kotlin & kotlinx",
            copyright = "JetBrains s.r.o. and Kotlin contributors",
            license = "Apache License 2.0",
            url = "https://github.com/JetBrains/kotlin",
        ),
        OssLicense(
            name = "Material Components for Android",
            copyright = "Google LLC",
            license = "Apache License 2.0",
            url = "https://github.com/material-components/material-components-android",
        ),
        // Built on Material 3, whose copyright its sources keep beside Mudita's.
        OssLicense(
            name = "Mudita Mindful Design (MMD)",
            copyright = "Mudita Sp. z o.o., The Android Open Source Project",
            license = "Apache License 2.0",
            url = "https://github.com/mudita/MMD",
            eInkOnly = true,
        ),
        OssLicense(
            name = "Coil",
            copyright = "Coil Contributors",
            license = "Apache License 2.0",
            url = "https://github.com/coil-kt/coil",
            completeOnly = true,
        ),
        OssLicense(
            name = "Accompanist Drawable Painter",
            copyright = "Google LLC",
            license = "Apache License 2.0",
            url = "https://github.com/google/accompanist",
            completeOnly = true,
        ),
        OssLicense(
            name = "Accompanist Permissions",
            copyright = "Google LLC",
            license = "Apache License 2.0",
            url = "https://github.com/google/accompanist",
            completeOnly = true,
        ),
        OssLicense(
            name = "AndroidSVG",
            copyright = "Paul LeBeau",
            license = "Apache License 2.0",
            url = "https://github.com/BigBadaboom/androidsvg",
            completeOnly = true,
        ),
        // No OkHttp entry. It arrived with Coil 2, which bundled its network fetcher; Coil 3 moved
        // networking into separate modules this app does not take, and R8's mapping for the Complete
        // build has had no okhttp3 class since the move. An HTTP client was never something an app
        // that makes no network call should have been shipping. Okio stays: Coil 3 still reads files
        // through it.
        OssLicense(
            name = "Okio",
            copyright = "Square, Inc.",
            license = "Apache License 2.0",
            url = "https://square.github.io/okio/",
            completeOnly = true,
        ),
        OssLicense(
            name = "ZXing Core",
            copyright = "ZXing Authors",
            license = "Apache License 2.0",
            url = "https://github.com/zxing/zxing",
            completeOnly = true,
        ),
        // Reached only through CameraX, which the QR scanner and the notebook's photo notes pull
        // in. A handful of classes each -- ListenableFuture, Dagger's lazy-init helpers and the
        // Provider interface they implement -- but shipped all the same, so credited all the same.
        OssLicense(
            name = "Guava",
            copyright = "The Guava Authors",
            license = "Apache License 2.0",
            url = "https://github.com/google/guava",
            completeOnly = true,
        ),
        OssLicense(
            name = "Dagger",
            copyright = "Google LLC",
            license = "Apache License 2.0",
            url = "https://github.com/google/dagger",
            completeOnly = true,
        ),
        OssLicense(
            name = "javax.inject (JSR-330)",
            copyright = "The JSR-330 Expert Group",
            license = "Apache License 2.0",
            url = "https://github.com/javax-inject/javax-inject",
            completeOnly = true,
        ),
    )

    /** The libraries actually shipped by the running build. */
    fun ossLicenses(): List<OssLicense> =
        OSS_LICENSES.filter { lib ->
            when {
                lib.completeOnly -> FlavorConfig.currentFlavor == AppFlavor.COMPLETE
                lib.eInkOnly -> FlavorConfig.isEInk()
                else -> true
            }
        }

    /** [CREDITS], less anything this build does not ship. */
    fun credits(): List<CreditEntry> = CREDITS.filter { entry ->
        when {
            entry.completeOnly -> FlavorConfig.currentFlavor == AppFlavor.COMPLETE
            entry.eInkOnly -> FlavorConfig.isEInk()
            entry.audioTabOnly -> FlavorConfig.hasFullSettingsTabs()
            else -> true
        }
    }

    /**
     * [RULES_CREDITS], or nothing at all outside the Complete build.
     *
     * The rulebooks live in `core`'s `res/raw` and so are compiled into every consumer, but the
     * Rules screen that opens them is `app/src/complete` only -- the reduced source set has a stub
     * and paper has no such screen -- so the resource shrinker strips every PDF from the other four
     * APKs. Their `resources.txt` says `raw:rules_chess... is not reachable`. Crediting a rulebook
     * that a build does not contain is the same mistake as crediting a library it does not link.
     */
    fun rulesCredits(): List<CreditEntry> =
        if (FlavorConfig.currentFlavor == AppFlavor.COMPLETE) RULES_CREDITS else emptyList()
}
