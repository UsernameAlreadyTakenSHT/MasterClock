## v0.8.54 — 2026-12-30

The bar between the clocks can be locked while a game runs, the translations were read again in ten languages, and a round of fixes from a second reading of the whole app.

### Added

- **Lock controls during a game** (Complete, Standard): a switch under Settings › Behavior › Tournament Rules, off by default. With it on and a clock running, Presets, Reset, the arbiter's panel, Settings and Back do nothing but say so, and Pause is held three seconds to stop the game, a ring filling around it meanwhile. A paused game is unlocked. Berserk and the faces are left alone.

### Changed

- **Settings › Behavior** (Complete, Standard): the 3 and 4 players buttons are the size a finger needs; every explanation is one text size; **Keep running in the background** no longer carries a paragraph that read as Berserk's.
- **Translations** (Complete, Standard, Lite, Mini): German, Spanish, French, Italian, Dutch, Polish, Portuguese, Brazilian Portuguese, Turkish and Ukrainian read again: one word for the game played on a board, players in lower case, and the lines that addressed the reader informally.
- **Credits and changelog**: Checkers in the credits; no FULL badge on builds that never had one.
- **Dependencies**: Kotlin 2.5.0, KSP 2.3.16. The release workflow's actions: wrapper-validation 6.5.0, setup-java 6.3.0, action-gh-release 3.1.1. GitLab CI builds on `v*` tags only, as GitHub does.
- **Inside**: the clock's logic is five files where it was one, and what the voice says is a function tested in `core`. Nothing a player sees.

### Fixed

- **Export** (Complete): a settings file or a backup written over a longer one no longer keeps the old file's tail, which made it unreadable on import.
- **Backup** (Complete): a backup holding another app's settings is refused, where it restored factory settings.
- **Connected boards** (Complete): a king's step and the reply arriving in one report are no longer read as a castle, which left the clock a press behind.
- **Notebook** (Complete): a photo brought back by restoring a backup is no longer deleted with the note it was first taken in, nor replaced by a new take.
- **Voice** (Complete, Standard): "Byoyomi" is not said at the flag when no period is left to enter.
- **Berserk** (Complete, Standard): a Berserk after Clear history is saved with the game.
- **Omni** (Complete, Standard, Lite): the pause durations stay on screen while the last one is retyped, in the same visit or a later one.
- **Table clocks** (Complete, Standard, Lite): a face touched before Play, where only Play starts the game, no longer dates the game nor names who began it.

## v0.8.53 — 2026-12-28

A game interrupted is offered again at the next launch, British English beside American, and a long list of fixes found by reading the whole app and by a hundred new tests.

### Added

- **Resume at launch** (Complete, Standard, Lite): when the app was closed during a game, the next launch asks whether to resume it. It stays in Last Games too, until another game replaces it. Mini brings its game back by itself, paused, having no list to keep it in.
- **British English**: "English (United Kingdom)" beside English in Android 13's list of app languages. The app's English is American; the British one spells colour, licence, grey and centre its own way and plays draughts where American plays checkers.
- **Notebook** (Complete): a colour swatch says its name to a screen reader, and a custom colour its code.

### Changed

- **Display** (Complete, Standard): Theme, Colors and Font are three blocks of one **Appearance** section, the colours with a title of their own. A row of choices stays on one line, with uneven buttons, before it breaks in two.
- **Some rules** (Complete): the Laws of Chess, the Tafl and Morris sheets, the IDF draughts rules and the FESA shogi rules are their publishers' own files, where they were prints made from a browser. A search in the Laws of Chess finds its words again. The FMJD annexes stay a print.
- **Last Games** (Complete, Standard, Lite): an empty list says a game is kept from its first move.
- **Store listing**: ten screenshots with a title each, in place of six.

### Fixed

- **A game waiting to be resumed** (Complete, Standard, Lite): Reset and a re-roll over a fresh clock ask before they end it; a Berserk before the first press no longer replaces it; settings that cannot be stored no longer discard its save; a shortcut launched over it applies before anything is offered.
- **A long sleep** (Complete, Standard, Lite): a phone that slept through several phases, pauses or Omni turns goes through each of them on waking, where it ended one and lost the rest; a move clock with a reserve and a table's countdown stop where the game ends.
- **Phases** (Complete, Standard, Lite): correcting a phase's name during a game does not end it.
- **Omni** (Complete, Standard, Lite): a turn clock switched off no longer keeps the screen redrawing a hundred times a second, nor warns of its limit; deleting a turn asks first; the pauses stay open while a duration is retyped; the digits are Western on every device, as the chess clock's are.
- **Voice** (Complete, Standard): it follows the app's language when that changes.
- **Dialogs** (Complete, Standard, Lite, Mini): an export, a colour being picked and a menu survive a change of theme or font.
- **Statistics** (Complete): Staircase games are counted under Staircase, which were Fast Move's.
- **Import, export and restore** (Complete): a screen recreated while an export is written no longer deletes the file; a note taken in the same session is not restored twice; a history limit from an import is among the choices.
- **Notebook** (Complete): a list's marks are taken in one pass, and taking one off leaves the cursor on its line; the formatting stays above a text note on a short screen where both fit; a drawing with a sticker out of all proportion, from an import, opens where it closed the app; a photo background still being copied as the screen is left is kept; the camera is granted the file it writes into.
- **QR scanner** (Complete): a camera that cannot start says so, where the app closed.
- **Rules** (Complete): leaving while a rulebook is copied is not reported as a failure to open it.
- **Boards** (Complete, none of it tried on a real board): Bluetooth switched off is said so; a scan Android refuses says so at once; pieces moved after the flag are nobody's moves; two players with a piece in the air at once are two moves; a DGT board is asked where its pieces are after a move it cannot name; a Certabo played from its far side is read the right way round.
- **English**: "Triple beep when time's up", "share or back up your data", "Text color", and the credits' "MIT License" and "Checkers pieces".
- **E-Ink**: TalkBack says a stopped clock as the face shows it, which was a second under; the window resizes for the keyboard; on Android 8 and 9 the navigation bar follows reversed colours.

## v0.8.52 — 2026-12-22

Material 3 Expressive, the app's own colours, and larger digits on the clock.

### Added
- **Colors** (Complete, Standard, Lite, Mini): the interface is drawn in **Blue**, the app's own and the same on every phone, in Material's **Violet**, or in **Dynamic**, the wallpaper's, on Android 12 and later. Blue by default: a phone on Android 12 or later, which had the wallpaper's colours without being asked, has Blue until Dynamic is chosen. Under Theme in Display; on Lite and Mini, at the foot of the settings page.
- **Digit size** (Complete, Standard): **Small**, **Large** or **Fit**, in Display. Small is what a one- or two-player clock always had, Large half as large again, and Fit grows each reading until it fills its face. Large by default.
- **Ticking clock, a preview** (Complete, Standard): a sixth button in Audio's Sound Previews plays a tick, then a tock.

### Changed
- **Material 3 Expressive** (Complete, Standard, Lite, Mini): its motion and its light palette; the settings' rows as a segmented list, with a full-size switch; a choice as a row of connected buttons, the chosen one told by its fill and its shape, with no check mark.
- **The clock's digits** (Complete, Standard, Lite, Mini): 96sp for one and two players, up from 64sp, with 24dp between a reading and the sides of its face.
- **Settings** (Complete, Standard): one page fades into the next, and a page comes back where it was scrolled.
- **Dependencies**: Compose BOM 2026.12.00 (Material 3 1.5.0), compiled against Android 37.1, activity-compose 1.13.1, core-ktx 1.20.0, ZXing 3.6.0, Coil 3.7.0.
- **The documentation** was read against the app and corrected: the reference's Display, Audio, Modes, Home and More pages, the listings of Standard, Lite and Mini, which said "arbitre mode", and Complete's, which promised a KIF export the app does not have.

### Fixed
- **Ticking clock** (Complete, Standard): silent in the last seconds of the clock the beeps count down, in Overtime, Phases and a table's Chrono as elsewhere; its preview stops when the app is left; and its sound is in the Credits, which did not name it.
- **A clock on its side** (Complete, Standard): the reading is fitted to the half it lies along, where a large one ran under the control bar on a short screen.
- **Low battery** (Complete, Standard, Lite, Mini): a game started by Play is warned of too, not only one started by a press on a face.
- **Android 8 and 9** (Complete, Standard, Lite, Mini): the navigation bar follows the app's theme.
- **Presets** (Complete, Standard, Lite): the question before ending a game in progress outlives a change of theme or language made while it stands.
- **Omni** (Complete, Standard, Lite): a pause ended with I AM READY is ended in the saved session too, which came back still paused.
- **Notebook** (Complete): under a voice, photo or video note's title, the page scrolls once the keyboard leaves it too little room, where the caption and the buttons went out of reach; on a board note, a piece is dragged to the right square after the keyboard has changed the board's size.
- **QR** (Complete): a scan arriving just after Back no longer closes the screen behind the scanner.
- **Import** (Complete): a file giving fewer than two players is read as two.
- **Boards** (Complete): letting go of a board stops the search for one. Not tried on a board.
- **In-app changelog**: Standard, Lite and Mini were told in 0.8.50 how a shared copy of the app is named, and only Complete can share it.

## v0.8.51 — 2026-12-14

A black theme for OLED screens, a ticking clock, and a word before a long game on a low battery.
The first release F-Droid is to pick up by itself, from the tag.

### Added
- **Black** (Complete, Standard): a fourth theme beside Light, Dark and Auto, in Display. The background is true black, so an OLED screen's pixels are off; cards, dialogs and the clock's toolbar keep their dark grey. The waiting player's half turns black too while it is still the default grey, and gets its grey back when the theme is left.
- **Ticking clock** (Complete, Standard): in Audio, off by default. A tick and a tock a second while a clock runs, on one steady beat across moves and standing still in a pause; silent in a clock's last ten seconds, which are the countdown's. The sound is Clock Tick (Tik Tak) by KaosMakinesi, from Pixabay as the other four.
- **Low battery** (Complete, Standard, Lite, Mini): a new game of an hour or more, started with the phone unplugged at 20% or less, says so and asks for a charger. Nothing stands between the players and the clock: it is a passing message, which TalkBack reads. Plugged in, nothing is said.

### Changed
- **More modes** (Complete, Standard, Lite): the folded modes go by what they are for -- Chronos and Move Counts first, then Fast Move and Staircase, then Random and Hidden, then Gong beside Phases, and Omni last. The six modes in sight do not move.
- **Dependencies**: Gradle 9.9.4, Android Gradle Plugin 9.5.3, Lifecycle 2.11.1, Navigation3 1.2.2, KSP 2.3.14, kotlinx-serialization 1.13.0, CameraX 1.7.0.

### Fixed
- A device test still waited for the four bundled sounds of before the ticking clock, and failed on its two.

## v0.8.50 — 2026-11-29

A release for F-Droid: Complete's version number loses its suffix, so that F-Droid can follow
each release by itself.

### Changed
- **Complete's version number** is the bare `0.8.50`, where it was `0.8.49-complete`. F-Droid's automatic updates find the tag and the release's APK from the version number, and the suffix named neither. Standard, Lite and Mini keep theirs (`0.8.50-lite`…), and so does the E-Ink app.
- **Sharing the app** (Complete): the file is named `MasterClock-complete-0.8.50.apk`, the build first, then the version.

## v0.8.49 — 2026-11-28

Four new languages in every build, Omni's shared reserve made a reserve, and a build F-Droid can
reproduce byte for byte.

### Added
- **Polish, Turkish, Russian and Ukrainian**, in all five builds, the voice included. Each was translated, then read through by three independent reviews, twice over, and checked on screen.
- **Omni, the time bank explained** (Complete, Standard, Lite). Under the choice, a line says what Per-player and the shared reserve do.
- **Ticking clock (soon)** (Complete, Standard). Its place in Audio, greyed, as In Japanese (soon) keeps the Japanese byoyomi's.

### Changed
- **Omni, the shared reserve** (Complete, Standard, Lite). It was handed whole to whoever played next: the player after a quick one got time they had not saved, and a slow one could take what the whole table had put by. Now unspent turn time still goes into it, but nobody is given it: a player runs on it once their own turn time is out, the turn clock running on, and the turn ends only when the reserve is gone too. What they do not use stays for the others.
- **Omni, saved time** (Complete, Standard, Lite). The setting reads "Saved time lasts": a turn, a round, a game or the session. Saved for one turn or one round, it is what the turn saved of its own time, so it no longer builds up from turn to turn.
- **Omni, the turn clock off** (Complete, Standard, Lite). The Turns step still sets whether a round loops and how many turns each player has.
- **Omni, resuming an edited session** (Complete, Standard, Lite). The question says the changes made since apply from where the session stood.
- **Scoreboard** (Complete). The two names start empty and show "Player 1" and "Player 2" in the app's language.

### Fixed
- **Omni** (Complete, Standard, Lite):
  - Snake and Rotate turn at every pass round the table, in a looping round and at each new game, not only at a new round.
  - A pause deducted from the round or the game is taken from that clock only when it is the same on both sides of the pause: the round still to come no longer paid for the pause before it.
  - With a pause between turns and none between rounds or games, the last turn of a round or game is followed by that pause too.
  - Time drawn from the bank lengthens a phaseless turn's phase as well as its clock: the end no longer sounded early.
  - Next does nothing before a session has started.
  - TalkBack hears whose turn it is, the pause and what comes after it.
- **Game log** (Complete). The column beside Spent is the time left, in every language: it was translated as the direction "left".
- **Connected boards** (Complete). TalkBack calls the refresh icon Refresh, as the message sending you to it does.
- **Reproducible build.** DataStore's native library is packaged as AndroidX built it, so an APK built anywhere matches the published one. F-Droid checks exactly that.
- **Tests.** Over a hundred new ones: screen tests for the E-Ink app, the small tools, the clock's Display and Audio settings and Omni's combinations; unit tests for the least-tested modes; and a test holding every language to English's placeholders.

## v0.8.48 — 2026-11-25

A font setting in every build, a hundred small corrections to the E-Ink app, and a long list of
fixes: the arbiter's Save and Resume, the notebook, connected boards, and the sound of the flag
with the screen off.

### Added
- **Font.** System, Noto Sans or Noto Sans Mono, for every text and the clock's digits. System is the phone's own font, and Lato on E-Ink, as before; the two Noto fonts ship with the app, so the clock looks the same on every phone. In Display on Complete and Standard, at the foot of the settings on Lite, Mini and E-Ink.

### Changed
- **E-Ink, a finished game.** A clock that ran out says TIME, where a slash stood, and the middle button then starts the next game, after Reset's question. A paused clock still shows whose move it is. The face rounds its seconds up, so 0:00 and the flag come together.
- **E-Ink, messages.** One at a time, the newest; read to TalkBack; never in the way of a press on the clock below. The second Back waits until its message has been heard.
- **Store listings.** New screenshots for the five builds, and banners that show each build's own icon and name.

### Fixed
- **Screen off, the flag.** The phone stays awake long enough for the flag's sound: a spoken "time is up" could come late, or not at all.
- **Arbiter.** What Save kept survives Clear logs. A correction that changed nothing is not logged; one on a table clock is, and the log names the clock corrected. Resume is offered only with something to resume, and leaves the panel as it was.
- **A game waiting behind Resume** is asked about before a settings change, a preset, an import, a scanned code or Reset settings ends it, and the question says it is that game.
- **Saving.** A full disk no longer closes the app. Berserk and a phase's tap are saved as they happen. A resumed game's log is cut back by its moves, not by the phone's clock.
- **Move Counts, Count Down.** Nobody is shown flagged before every player has played.
- **Clock.** On a narrow screen the button bar gives way rather than push Settings off the edge.
- **Notebook.** The board editor's pieces stay in reach on a small screen, and a text note shows its text with the keyboard up. Headings, centring and numbered lists behave; a letter typed in front of its like keeps the style it was typed in; a voice note stops recording when the app is left; an imported note can no longer stall the editor.
- **Sharing.** A file for someone else no longer names your custom sounds in its games either.
- **Connected boards**, still not tried on a real one. A Certabo over Bluetooth LE keeps its protocol; a DGT Pegasus is read raw rather than not at all; a refused Bluetooth permission is said; the frame log marks what the board refused.
- **E-Ink.** A label too wide is made smaller rather than cut in two; the About screen's title and tabs fit; the buttons of a question are 48dp like every other; German Resume reads "Weiter".
- **Smaller things.** A file picker or a camera that no app answers is said, not a crash; the QR scanner says when the camera cannot be used; Omni no longer deletes a game or a round on one stray tap; Statistics and Game Logs wait for the history to be read; a slider taken up again keeps its value; a backup restore reads no more games than an import keeps; "no voice" is said once.

## v0.8.47 — 2026-11-20

A new icon for the five apps, and the E-Ink app brought into line with Mudita's design guide before
it is offered to Mudita's store.

### Changed
- **A new icon.** A knight in a clock's ring, across the clock's two halves: the plain clock said neither chess nor which build. The colour tells the build as a medal would -- gold for Complete, silver for Standard, bronze for Lite, iron for Mini -- and replaces the small word each icon carried. The E-Ink app has the same figure in black, in the frame the icons of Mudita's own apps have.
- **E-Ink, version and credits.** The version, the changelog, the credits and the licences are a screen of their own, with a back arrow, opened by a button at the foot of the settings. They were a dialog, reached by two lines of small print that nothing showed could be pressed.
- **E-Ink, buttons.** Reset, Start and Settings are 48dp tall, and a button's label is never set smaller than the smallest size the design system has; one too long takes a second line.
- **E-Ink, messages.** *Press Back again to exit* is said at the foot of the screen in the app's own style, not in the system's bubble, which fades in and out and ignores reversed colours.

### Fixed
- **E-Ink, motion.** A page that scrolls stops where the finger lifts and does not stretch at its ends, and a dialog appears at once, without the system's fade: on E Ink every frame of an animation leaves a trace.
- **Credits**, in every build: the logo is credited to Tabler Icons, where it is from, and the switch sound to its author, RutgerMuller.
- **Documentation.** Thirty-five sentences of the online reference that said what the app does not do, or left something out, are corrected.

## v0.8.46 — 2026-11-19

What two read-throughs of the whole app found, corrected: nothing serious, and a good many small
things. The arbiter's Save and Resume do what they say, and a clock that speeds up counts a long
absence as it would have counted it in play.

### Changed
- **Arbiter, Save and Resume** (Complete, Standard, Lite). **Save** keeps the clocks as they stand, apart from the save a closed app comes back to, and **Resume** brings them back after asking, taking the moves played since out of the game's log. Save used to write the save every move, pause and correction writes again, so Resume brought back the clocks the correction had just left. With nothing kept, Resume still brings back the game the app was closed on.
- **Arbiter** (Complete, Standard, Lite): every correction is in the game's log, as the manual said. Only one that cost a period or a flag left a trace.
- **Flag behavior** (Complete, Standard): changed with a game in play, it ends that game, after asking, as a change of mode does. An overrun begun under one rule was wrongly shown and counted under another.
- **Move Counts, Count Down** (Complete, Standard, Lite): a player's last move is no longer sounded, said and logged as a flag, and marks nobody the loser. *Finished* is said once the table's moves are played.
- **Sharing a configuration** (Complete): a file or a QR code made for someone else no longer carries the location of your custom sounds. An export kept for yourself and the full backup still do.
- The E-Ink listing no longer names a make of device.

### Fixed
- **Fast Move, Accelerate** (Complete, Standard, Lite): a game closed by surprise, or left out of sight with no notification, was charged its whole absence at the speed it had when it began. Five minutes away during the grace period cost five, where play would have cost about fourteen at the default rates. The time is now split where the game's own settings change the speed.
- **Random and Hidden** (Complete, Standard, Lite): retyping the maximum of a range emptied its minimum. Each field keeps what is typed in it, and a range typed the wrong way round is the same range.
- **Notebook** (Complete):
  - A drawing shrank each time the toolbar opened a row, and every other shape drawn in a row was lost.
  - A long text note cost more at every keystroke the longer it grew.
  - A heading set on several lines at once comes off them at once; an insert refused for want of room leaves Undo and Redo alone; a drawing's replaced background photo is removed from the disk.
- **Tools** (Complete): the variants generator's two buttons are on a 360 dp screen; ten straws fit, and say to TalkBack which was drawn; *Name the square* and the Omni face scroll where they do not fit; the precision reading and Omni's turn clock stay on one line; sharing a very large game says so rather than closing the app.
- **Connected board** (Complete; still not tried on a real board):
  - A king slid to its castling square castles, and a castling rook that rests on its way is still the castle's.
  - A first move taken back, or a knight gone home, is a move, not a new game.
  - A DGT board played from the other side is read the right way round.
  - The open protocol's commands are no longer cut to fit the link.
  - A USB serial bridge says it needs a driver, rather than *Connected* and silence.
  - A device with no USB service no longer closes the app at launch.
  - The board's screen scrolls, and its log marks what could not be sent.
- **Questions that vanished**: the questions before an import, a scanned code, Reset settings, Clear logs and an Omni session close no more when the theme changes or a tablet turns. On E-Ink, the question before a settings change that ends the game stays when the font size or the language changes.
- **Voice** (Complete, Standard): a voice installed after the app said it had none is found without restarting the app.
- A slider no longer shows a value the settings refused; a screen tapped twice opens once; *More modes* tells TalkBack whether it is open, and is no button over a mode in use.
- The notes of 0.8.44 and 0.8.45 told Lite of an Omni-Timer fix it does not have.

## v0.8.45 — 2026-11-18

The modes screen shows what it is set with, a connected board can say what it said, and the
translations stop contradicting themselves from one screen to the next.

### Added
- **A board's log, to share** (Complete). The board's screen keeps what the board and the app said to each other in the last minutes, and a share button in its bar hands it over as a text file: what to send when a board does not work, or for a make the app does not know. It names the app's version and the phone's model, and neither the board nor its address.

### Changed
- **Modes** (Complete, Standard, Lite). The six most played stay in sight -- Sudden Death, Bonus, FIDE Periods, Byoyomi, Move Timer, Hourglass -- and **More modes** opens the nine others, staying open while one of them is in use. What a mode is set with now shows without scrolling. FIDE Periods was ninth and is third.
- **Translations.** Eighteen read-throughs of the seven languages found no broken text and a number of words that disagreed between two screens. Spanish says *retardo* for the delay everywhere, and no longer has two buttons reading EMPEZAR; Portuguese abbreviates a turn T, for Turno; French, German and Italian lose a stray word each; Brazilian loses two European turns of phrase. Off, in the Omni settings, is *Sans*, *Sin*, *Sem* rather than "no". The manual names Cumulative Transfer as each language's screen shows it.

### Fixed
- **Omni-Timer, screen off** (Complete, Standard): the phone was kept awake for the turn's clock alone. A round's, a game's or the session's limit ending first was slept through, and with the turn clock off nothing kept it awake at all. It is kept awake for whichever clock ends first.
- **Connected board** (Complete; still not tried on a real board, and read against other people's drivers instead):
  - A piece slid from one square to another that rests on a square on its way is one move. It was two, and passed the turn twice.
  - A Certabo's lines carry a mark before their numbers, and every one of them was set aside: connected, and no move ever.
  - A Millennium that lost one Bluetooth notification said nothing more until it was reconnected.
  - A pawn put on its last rank and then changed for a queen: no move was read after it.
  - A piece picked up while another was played named the wrong move.
  - A DGT that lost a message named moves nobody played.
  - The open protocol's commands were sent with a newline its boards do not expect, and two at once for draughts.
  - A board with a long name pushed Disconnect off its card.

## v0.8.44 — 2026-11-18

A byoyomi read aloud as at a shogi board, and a game closed by surprise that comes back where it
stopped rather than at its last save.

### Added
- **Spoken byoyomi** (Complete, Standard), in Audio. In Japanese byoyomi the voice reads each period as a shogi timekeeper does: the time gone, then a count. A minute a move is "thirty seconds, forty seconds, fifty seconds, one, two ... nine"; thirty seconds a move, "ten seconds, twenty seconds, one ... nine". Ten is never called: it is the period going, or the flag. It also says that the byoyomi has begun and how many periods are left, and works with Voice announcements off.

### Changed
- **A game closed by surprise comes back where it stopped**, on every phone build. It came back from its last save, up to two seconds earlier -- two seconds given back to whoever was on the move. A running clock now notes that it is still running five times a second, ten where the face shows tenths, and a game brought back is run on from its save to that moment: to within a fifth of a second, a tenth in the last ten seconds.
- **Save game every is gone** (Complete, Standard). It set how much a game closed by surprise could lose; that is now a fifth of a second, whatever it was set to.
- A text note's insert panel gives way to the keyboard when it comes back, as the keyboard does to the panel (Complete).

### Fixed
Found by going over the whole app before this release.
- **Move Counts, Count Down**: the game ended as the first player reached zero, a move short for whoever moves second. It ends once every player has played their moves. Only Flag waited for them.
- **Move Timer Global under Flag**: a clock whose total was gone kept counting its move time down under FLAGGED. It stays at 0:00.
- The arbiter's correction of a move count stops at the Flag Cap, as their correction of a time does.
- **Omni-Timer**: with the screen off, a session came back late from the pause between two turns and from the launch countdown, the phone having slept through them; it is kept awake for both. A time bank no longer fills from turns that have no clock. A turn the clock ended is saved as one ended by Next is.
- A game imported from a file and started again from Last Games could open already flagged or in byoyomi. It starts as a game starts.

## v0.8.43 — 2026-11-17

Fixes found by going over the whole app before it: the screen under the keyboard, and three
sounds that were late, silent or never explained.

### Changed
- **Each screen is laid out above the keyboard.** In the settings the tab bar sits above it while a field is being typed in.
- A text note's insert panels -- pieces, annotations, emojis -- put the keyboard away as they open (Complete).
- Complete and Standard ask for one more permission, to keep the phone from sleeping. Android grants it without a prompt; it is used only while a game is kept running in the background, see below.

### Fixed
- **The keyboard no longer slides the screen under the status bar.** On a narrow phone a text note's title bar was drawn over the clock and the icons, and the first row of its toolbar left the screen while typing.
- **The flag's sound is on time with the screen off** (Complete, Standard). With Keep running in the background, the phone slept and the beep waited for whatever next woke it. It is now kept awake until the running clock's end, and no longer.
- **A custom sound that cannot be played is no longer silent** (Complete, Standard): the default sound plays in its place. A file that opened but would not decode left its sound mute for good.
- **The app says when there is no text-to-speech voice** (Complete, Standard), as soon as the announcements are turned on or the app is opened with them on. Only the volume test said so.

## v0.8.42 — 2026-11-17

A cap on how far a clock runs past zero, a game in play that survives the app being closed on
every phone build, and a clock that wakes once a second when seconds are all it shows.

### Added
- **Flag Cap** (Complete, Standard): under Flag Behavior, for Negative and Reverse, how far a clock may run past zero. At 10:00 it stops at -10:00 or at 10:00, the flag's sound is heard once, and play goes on, the player keeping their turn on a clock that no longer moves. Empty, there is no limit. An arbiter's penalty stops at the cap too, and the Scrabble preset sets it to 10:00.
- **Save game every** (Complete, Standard), in Behavior's Advanced section: 10s, 5s, 2s or 1s, two seconds unless set. It was fifteen, fixed. It is what a game loses at most if the app is closed by surprise; the clock itself is exact whatever it is set to.
- **Mini keeps the game in play.** Closed by Android, it comes back by itself at the next launch, paused. It was lost.

### Changed
- **A move is saved as it is played**, on every phone build, besides each pause.
- **The clock ticks once a second while it shows whole seconds alone**, instead of ten times: about a quarter of the processor time of a running game. The last ten seconds, a delay, an overrun and the modes that move two clocks tick as before.
- Audio shows two switches marked "soon", a spoken byoyomi and reading it in Japanese. They do nothing yet.
- Omni-Timer is marked "(beta)" in the mode picker, no longer "(alpha)".

### Fixed
- A game closed with a clock running came back a tick earlier than its save.
- Under Flag with US Delay, a player already flagged was still given a delay at each of their turns.

## v0.8.41 — 2026-11-16

Flag plays on past the first flag as a chess clock does, the screens keep their words whole at a
large font size in every language, and the arbiter sees the clock they are correcting.

### Added
- **The arbiter's panel shows each player's clock and move count** (Complete, Standard, Lite), and each pair of buttons says what it changes: 1 min, 1 s.
- A reference of every screen and setting, in `docs/reference/`.

### Changed
- **Flag behavior: the game goes on after the first flag** (Complete, Standard). The first clock to run out is flagged and turns to the loss colour; turns still alternate, the flagged player's clock stays at 0:00 on their turn, and their press starts the next clock. A clock that reaches zero afterwards stops there without being flagged, and the game is over when every clock has run out. With two players Flag used to end the game at the first flag, exactly as Freeze does; Freeze is unchanged.
- **Large font sizes and long words no longer break the layout.** Two buttons stack when their labels do not fit side by side; a row of choices breaks into lines of equal length; a row of tabs shrinks together to stay on one line; a mode card grows for a title on two lines, and a row of them breaks for a long word; a long title takes two lines. No word is cut in the middle, in any of the eight languages.
- Omni: the last step keeps one button to start the session, Launch Game.
- French calls the Display tab "Aspect". German resumes with "Fortsetzen". Spanish, Italian and Brazilian reset settings in Android's own words. Dutch calls your own presets "Eigen".
- E-Ink: the three buttons under the clock and the mode cards fit their labels at a large font size, and a switch's label keeps off the switch.

### Fixed
- Omni: a looping round whose clock was already at zero, after a paused session was edited, never ended.
- The Scrabble preset described a countdown instead of a reversed flag in Italian, Portuguese and Dutch.
- French punctuation no longer starts a line on its own.

### Notebook (Complete)
- Voice notes are recorded at 44.1 kHz, 64 kbit/s.
- An emoji on a drawing is drawn from OpenMoji's vectors and stays sharp at any size.

### Rules (Complete)
- The rulebooks of Quoridor, Abalone, Hex and Santorini are removed: their rights holders did not answer the request to bundle them. Chess, draughts, shogi, Tafl and Morris stay; the FMJD has since allowed its Annexes.

## v0.8.40 — 2026-11-15

The notebook becomes an editor -- colours, highlighters, pieces and emojis in text, shapes, pieces
and a photo under a drawing, captions and zoom on media -- Shrink becomes a mode of its own that can
climb as well as fall, an Omni session survives the app being closed, and a review of the whole app
fixed what it found.

### Added
- **Staircase** (Complete, Standard, Lite), a mode of its own: Fast Move's Shrink, where a move takes a fixed step off the time down to a floor, now beside **Up**, a fixed step more a move up to a ceiling. Presets and backups holding Shrink open as Staircase Down; an older version plays Up as Down.
- **An Omni session is kept** (Complete, Standard, Lite). Closed by Android or swiped away, it comes back paused where it was, and Launch offers to resume it. With Keep running in the background on (Complete, Standard), a running session keeps a notification as a game does: the player on turn, their time, a Pause.

### Changed
- **Omni: every player plays each turn of a round.** Two turns set up for four players made a round of two, and players 3 and 4 never played in it. Rounds already set up with several turns are now played by everyone.
- **A preset shortcut tapped with the app open** reaches the clock already there, and asks first with a game in play, instead of opening a second clock over the first.
- **The buzz answers a press that did something**: the side not on the move no longer buzzes like a move.
- **Four clocks keep apart.** With four players, two clocks side by side ran into each other and read as one number. The Display tab's Orientation and threshold put their label above the choices, and translated labels keep to one line.
- E-Ink: the clock wakes once a second, which is what its face shows, rather than ten times.
- The speech engine starts when there is something to say, not at every launch.
- The mode guide's One for All, Fast Move Transfer and Omni entries are corrected.

### Fixed
- **An arbiter's correction given and the app then closed came back gone**, or on the clock with no trace in the log; a penalty that ended the game could be resumed as though it had not. TalkBack could reach the control bar under the arbiter's panel and start the clock.
- **The background notification went on counting** after Android closed the game it kept, and flipped between two clocks opened from a shortcut.
- Turning a tablet or changing the theme closed Reset's, the redraw's and Berserk's questions as if Cancel had been pressed, sent the Omni wizard back to its first step, and could cut a restore short with its media half written. On E-Ink it paused the game.
- Omni: a turn could go to a player removed since ("player 6 of 3"), and Shared (Auto) and Gong passed only one of the turns a phone asleep ran through.
- The scoreboard, and imports past their limit, dropped the newest games and presets rather than the oldest. A very long game's log lost what ended it.
- Sliders and the scoreboard's names wrote the settings at every frame or key, and dragging a Fast Move rate restarted the game.
- Reset settings kept the leave to read the custom sounds it forgot.
- The low-time flash ran at every frame of the game, flashing or not. Statistics, the history and the QR code were worked out as their screens opened, and froze them with a long history.
- E-Ink: TalkBack did not say which mode is selected.

### Notebook (Complete)
- **Text notes:** the toolbar shows whole and names its headings; a line can be centred; highlight in yellow, orange, pink, blue or green; black, blue, red and green text, or a colour of your own, kept on a line apart; pieces, annotations and every emoji (drawn in OpenMoji) to insert; Undo goes back word by word, and Redo is there; Clear takes one step; a checkbox ticks only when tapped.
- **Drawing notes:** shapes; chess and draughts pieces and emojis; a stroke width of ten steps; eleven colours by family behind one palette button, and your own; an eraser that removes strokes rather than painting over them; a photo note's photo or a board note's position to draw over; Redo. A drawing shows whole on a screen of another size.
- **Photo, voice and video notes** take a caption and show their media unframed; a photo zooms with a pinch, a drag or a double tap.
- TalkBack names each symbol and each piece.
- The notebook is stored apart from the settings, and drawings and text are no longer rebuilt at each frame or key.

### Board (Complete)
Still never tested with a real board.
- A Bluetooth or BLE connection's last data could be read into the next one, or show a connected board as disconnected.

## v0.8.39 — 2026-11-09

A game can keep running in the background with a notification, Berserk asks first, the arbiter's
penalties are heard and logged, the board reads castling however it is played, and each build's
changelog now speaks of that build alone.

### Added
- **Keep running in the background** (Complete, Standard), in Behavior, off by default and only with "Pause when in background" off. A game left running shows a notification -- whose turn it is, their time counting down, a Pause button -- so that Android does not close the app while you are away. It goes as soon as you come back or the game stops. The notification permission is asked for when you switch it on; refused, the game still keeps running. Hidden shows no time in it.
- **Each build's changelog lists its own changes.** A release that changed nothing in a build says so in one line, rather than listing another build's notes.

### Changed
- **Berserk asks first** (Complete, Standard), turned towards the player whose button it is, and says what it costs: half the time and the increment, or at 1+2 the increment alone. It goes through only when the clock can pay all of it, and TalkBack names each player's button.
- **The arbiter's penalty is heard and logged as the time running out would be**: a FIDE period gone, byoyomi periods lost, a flag. A player it flags no longer keeps a delay, and one it takes into the next period gets that period's.

### Fixed
- Turning a tablet or a foldable, or changing the theme, paused a running game and an Omni session.
- TalkBack said "Paused" for a reserve run out in Global or Global Shared under Freeze or Flag. On E-Ink, the first announcement after Start or Reset could go unspoken.
- A game resumed without its log recorded the interruption's clocks as its start.
- On large screens the digits jumped while a face turned.
- The voice prefers an installed voice in a language the app speaks over one it does not.

### Board (Complete)
Still never tested with a real board.
- A castle made with both pieces in hand is read, and the board goes on being read after it. A castle started with the rook goes into the record as the king's move.
- A Certabo promotion to a piece the calibration has not learned is written as a queen, and a pawn misread off the last rank is no promotion. These were 0.8.38's known issues.

## v0.8.38 — 2026-11-08

Berserk arrives, the arbiter's corrections and the moment a clock reaches zero were reworked
against thousands of simulated games, a game survives the app being closed far better, TalkBack
says much less and more of what matters, and the clock is silent until asked.

### Added
- **Berserk** (Complete, Standard), in Behavior, off by default. As on Lichess: before their first move a player gives up half their time and their increment, 1+2 keeping its minute, never at 0+1 or 0+2. Sudden Death and Fischer only. The log records the choice; the extra point is the players' to count.
- **Large screens.** Android ignores the portrait lock from 600 dp, so on a tablet or an open foldable the clock's digits now grow with the face, up to three times, and Phases sits in the middle. Phones are unchanged.
- **Omni:** Launch on a paused session asks whether to resume it or start a new one with the settings just edited. It resumed the old one, silently.

### Changed
- **Opening Settings or Presets pauses a running game, and editing the time control during a game asks before ending it**, as Reset and presets do. On E-Ink too.
- **The arbiter's corrections act on the clock that needs them.** Taking more time than a player has is an overrun under Negative and Reverse and a flag under Freeze and Flag, no longer a silent 0:00. In byoyomi and FIDE periods it runs on as the time would: into byoyomi, or into the next period. In Global, Global Shared and Overtime, time given goes to the move clock when that is the one run out, and a player brought back from a move-clock flag gets a whole move.
- **The clock is silent until asked.** The beeps for a FIDE or byoyomi period run out and for each Phases stage sounded whatever the settings said; they follow "Triple beep when times up" now, which is the single sound switch on Lite, Mini and E-Ink. The gong of the Gong mode still sounds: it is the mode.
- **TalkBack.** A running clock is read to the minute, then to ten seconds in its last minute, rather than anew every few seconds. Every switch is one stop that says its state, mode cards say which is selected, colour swatches say their colour, and the Reset and Reroll dialogs hold the clock behind them.
- **The voice** uses any voice the speech engine has before giving up, finds an engine the user installed, and keeps the phone's language only when the app is translated into it. Overtime's warnings count the reserve, and no "thirty seconds" follows a move that lowered a clock (Shrink, Transfer).
- **Gong:** the first press chooses who moves first. Count Up stops at zero, and neither Gong nor a table's Countdown names anyone as flagged.

### Fixed
- **A game paused and then closed came back up to fifteen seconds earlier**, with the moves since cut from the history; closing it again before Resume left nothing to come back to. Writes still queued as the screen closed were lost.
- **A corrupt settings file crashed the app at every launch**, and one unreadable setting reset them all. An imported game too large for the database did the same to the history; one from a newer version emptied a game or refused a resume.
- **Reset settings put the history limit back to 100**, and the next game deleted every game past the hundredth. Two restores at once lost media, and a restore cut short left up to 4 GB behind.
- A Berserk before the first press made the game come back Berserk from Last Games, and a new game could overwrite the interrupted one still on offer.
- Clocks at zero: an Overtime move clock at exactly zero stayed in play a tick, Accelerate miscounted its last tick and lost fractions on every one, Move Count Down never ended under Negative or Reverse and its last move under Flag started the next clock, and a delay ending exactly on zero showed 0:00 without a flag.
- Japanese byoyomi brought a player back at "0 periods"; three or four players under Flag kept naming a player brought back; Simultaneous Gong per player sounded only player 1's phases.
- The log recorded the player's own field after a move: nothing in a table's Chrono, the move clock alone in Global, 0:00 in Overtime with reserve left and for a move count. It records the clock that was running out, or nothing.
- FIDE periods showed a second move count, a count of 40 on the last period, 1' for 1:30, and "Add a period" made a Fischer period on a delay control.
- "-" and "." in a time field set it to zero. Two switches on Player 2's tab did nothing. Lite could be left on Reverse by a built-in preset, with no way back.
- **Omni:** a transition with no pause stopped on "I AM READY", a bank in Round scope never paid out, a looping round read TURN 1 throughout, a turn and its phase ending together beeped twice, and a session went on counting with the phone locked whatever Pause when in background said.
- Three and four players' faces, Hidden and Move Counts were cut at large fonts; the arbiter panel scrolls and fits FIDE's move row at 360 dp; a turned face no longer runs off a large screen.
- Sharing settings with games froze the screen and could hand over a file no import would read. Last Games said "no games yet" while the history loaded, and a "Last game" shortcut to a game since deleted did nothing.
- Notebook: Undo after Clear, or a letter typed and deleted, saved the wrong drawing or text; a voice note left while recording lost its take; a video sat in its card's corner; a recording's length was up to a second short; a refused microphone or camera left a button that did nothing.
- E-Ink: Settings left the game running behind it. The app now holds only its two screens, the clock and the Modes page.

### Board (Complete)
Still never tested with a real board: everything below was checked against frames built to each
protocol's description.
- Bytes from a device the app does not recognise were taken for moves: a keep-alive could switch the clock.
- Certabo was read upside down, and a ChessLink with its cable on the left was not understood.
- A castle played one piece at a time charged the opponent a move. En passant with the capturing pawn put down first stopped moves being read. Setting up the pieces starts a new game.
- In Gong, Shared (Auto), a table's Chrono and Phases a move is noted and passes no turn; in Phases it ended a pause or skipped a phase. A move held for a press no longer goes into the next game.
- Connections: a failed Bluetooth attempt kept its socket, a Bluetooth LE error left the link open, USB opened on the main thread, and one board on two connections switched the clock twice. A connection's error is in your language.

### Known issues
- Board: a castle started with the rook goes into the record as the rook's move, and one made with both pieces in hand at once stops moves being read until the starting position is set up again. A Certabo promotion to a piece the calibration has not learned is written "e7e8?".

### Translations
- Time control labels on Last Games and launcher shortcuts are translated. Portuguese says "Repor" throughout, Brazilian Portuguese keeps "Zerar", and Spanish says "bonificación".

## v0.8.37 — 2026-11-01

Two of the timing modes work differently, every mode had another review, the backup can hold any
history, and every language had its strings checked.

**Backups.** A full backup now keeps the game history in several parts, so that one of any size can be
restored. A version before this one reads only the first part, and refuses a backup larger than
50 MB: to restore a large backup on another phone, update the app there first. Backups made with an
earlier version restore as before.

### Changed
- **Fast Move › Accelerate is one clock for the whole game.** It was refilled to the starting time after every move. The acceleration starts again with each move: the grace period, then the faster rate, then the full one.
- **Fast Move › Transfer gives each move its move time plus the time the opponent just spent.** With "cumulative" on, what was left from earlier moves is kept as well; off, it is lost. It gave the time spent alone.
- **FIDE periods: the arbiter can correct a player's move count**, from the arbiter's panel. Reaching a period's count starts it, with its time; going back below it undoes it.
- **FIDE periods: a count typed per period is understood.** 40 then 20 is read as 40, then 20 more, the period editor says so, and adding a period suggests the next count from the total.
- **Sharing the app** offers an APK or a ZIP: some phones refuse an APK over Bluetooth.
- The mode guide is corrected on Hidden, FIDE periods and Fast Move.

### Fixed
- **Picking a preset ended a game in progress without asking**, and lost its autosave. It asks first, as Reset does.
- **A backup could be written that its own restore refused**, with "Backup successful": about a thousand games were enough. Backups are checked as they are written, and one that would not restore is not kept.
- **Restoring a backup on a new phone cut its history to 100 games.** The longer of the two history limits is kept.
- **A backup made just after the app was restarted could hold default settings and no games.**
- **A file from a newer version failed to import whole**, and one unreadable game in a backup took every other with it.
- **Photos, recordings and videos in a backup were lost** when restored under another user, a work profile or another build. They are found by name now.
- **A text note lost what was typed just before Back.** Deleting a note no longer leaves it listed, pointing at a deleted file, and two notes no longer share one media file.
- **Global Shared with three or four players got stuck** on a player eliminated by their move clock.
- **A table's Chrono countdown under Negative or Reverse said Finished but kept running.**
- **FIDE periods:** a built-in preset could follow the "forced move counter" switch against its own name; switching that, or the Fischer first-move bonus, ended any game in progress; a flag that was paid off still read PERIOD FLAG; and the 120'/40 + 60'/20 + 15' + 30s preset gave the 30 seconds from the first move rather than move 61.
- **Phases** named "Player 1" in TalkBack and the voice, logged a normal finish as a loss on time, and was not kept in the history when stopped before its first phase ended.
- **Omni:** the phase cutoff switch did nothing, a looping round could never end, a cutoff during a pause gave the next player a free turn, and any change in the setup threw away a paused session.
- **Random and Hidden** could draw a clock of 0:00; player 2's range was offered though the draw is player 1's.
- The low-time flash followed the wrong clock in Global modes, and the bigger-side option grew player 1's half in a Chrono run for the table.
- The variant generator keeps its position when the screen turns or the theme changes.
- TalkBack reads the variant board by piece, announces the coin, the die and the card, and no longer says "Player 1 to move" on a clock that is everyone's.
- Launcher shortcuts no longer spend their places on the same time control twice.
- E-Ink: the scrollbar no longer appears a moment after the page, which redrew the screen.

### Translations
- Every language was checked: mistranslations corrected, one form of address per language, mode names left as on their cards, labels shortened where they were cut, and Brazilian Portuguese completed.

## v0.8.36 — 2026-10-31

The E-Ink build, reviewed on its own: on a small E Ink screen, with a larger font, with TalkBack and
in reversed colours. The other builds have no changes in this release.

### Fixed
- **The clock's digits overflowed with a larger system font.** At 90sp a reading was about 270dp against the Kompakt's 288: from a font size just above the default the seconds broke onto a second line or were cut, and a time past 99 minutes did not fit. The digits now take the room the screen has, on one line, whatever the font size.
- **A turn switched when the finger lifted**, and a quick press that slid on the panel did not count. It switches on touch, as the phone app does, unless "trigger on press" is off.
- **Every change of screen faded over 700ms**, which E Ink draws as a grey, ghosting change. Screens change at once.
- **Reversed colours started white**: the window, then the screen, flashed white at every launch before turning black. They start black now, and so does the splash screen on Android 13 and later. The navigation bar's buttons follow the reversed colours too.
- The labels of the buttons under the clock broke over two lines in Dutch and French.
- The game area ran under the navigation bar, where a hard press could land on Home.
- A second tap on Settings opened it twice, and the first Back seemed to do nothing.
- Each switch was two stops for TalkBack, the label and an unnamed switch; it is one, with its state. The time fields name their time and unit, and take digits only.
- The keyboard could cover the time fields. The mode cards and the scrollbar's arrows are larger to tap, and a long press on an arrow reaches the real end of the page.
- Dialogs no longer grey the screen behind them, and the reset confirmation and version dialog survive a change of font size or language.
- A credit link says when there is no browser to open it.

## v0.8.35 — 2026-10-30

A large release: a full review of the app, every mode and option, settings and screens, found close
to a hundred things to put right. Most are in how the clock behaves at the edges — a flag, a pause,
a game resumed — and in what the app keeps.

**Stored data.** The game history is converted once, on the first launch: the notebook is taken out
of the games it was being copied into. Nothing you can see is lost, and the history takes far less
space.

### Fixed
- **Starting a game with Play charged its first move the time since the phone was switched on.** It showed in the statistics, Bronstein refunded the whole delay, and Fast Move Transfer could hand the opponent hours. US Delay gave that first move no delay at all.
- **Resuming a saved game brought back every setting from the moment of the save** — notes written since were lost, notes deleted since came back, colours and sounds reverted. Only the game's time control comes back now.
- **"Reset all settings" erased the whole notebook.** It keeps your notes now.
- **A finished game kept running**: under the "flag" behaviour, with three or four players down to one, or in Phases, the clock kept ticking, showed Pause, and was offered for resuming. It stops when the game ends.
- **The Omni setup could crash** when switching to a game with fewer rounds in its Turns or Phases step.
- **The arbiter's ±1 minute / ±1 second did nothing in Phases** and nothing meaningful in Move Counts, and could not bring back a player who had flagged after a clock fault. They now adjust the clock on screen, are off for move counts, and give time back to a flagged player.
- **Turning per-player settings off**, or turning on more players, brought back an old time control and lost Player 1's.
- **Built-in presets reset the game and the table**: a draughts player was put back to chess, four players back to two. They keep yours now.
- **Settings that could not be read cost the whole notebook.** A value from a newer version now falls back to its default, and the notebook is kept in any case.
- Under the "flag" behaviour with three or four players, the turn now passes on by itself when a player is eliminated.
- A Gong phase set to zero ended on every tick; each phase lasts a second at least.
- Omni: the time bank in each player's own bank now reaches their next turn; the launch countdown starts at 10, not 11; Play on a finished session starts a new one; leaving the screen pauses the session.
- FIDE periods run as a FIDE clock does: the increment is added before the move, so 90 + 30 starts at 90:30; a final period with no move count ends on its time; reaching a new period beeps and is logged.
- Byoyomi: a period of 0 seconds or 0 periods no longer crashes or misbehaves; a lost period beeps and is announced.
- Hourglass time pays an overrun off instead of deepening it, and a flagged clock no longer counts down.
- Shared (Auto) hands the turn on as a move, lights every box and takes the arbiter's adjustments on the table's clock. Global Shared works under "flag", and the reserve is counted down when it is what runs out first.
- Phases: no gong any more (it is Gong's), the first phase is announced, the pause between phases can last until a tap, and the end of a phase was reworked.
- Fast Move follows the flag behaviour, hands its transfer to the right player, and Player 2 follows Player 1's variant.
- Hidden's reveals, Gong's moves in the history, Chrono as the table's clock and Overtime's reserve warnings are fixed.
- Game history and statistics: moves, pauses, imports and the notebook are recorded as they happened; dates are written year first everywhere (2026-10-30).
- Presets, Last Games tiles and launcher shortcuts name each mode by what it uses ("Gong 30s / 5s", "Phases (3), 60 min", "40 moves").
- Notebook: deleting a note and resetting the scoreboard ask first; Back from a note goes back to the list; formatting a selection made leftwards no longer crashes; a lone "#" or "*" stays visible; Undo after Clear brings a drawing back, and text notes have an Undo.
- Media notes: a retake replaces the old one only once it exists; photos and videos can be deleted; videos stop at one minute and no longer play by themselves.
- On a 360dp-wide phone the colour rows and the boards fit the screen.
- Chess960 starts on a real Chess960 position, and only Chess960 and Double 960 claim castling rights in the FEN.
- Electronic boards: Bluetooth boards are handled on the main thread, ask for a larger packet size so the open protocol's boards can start a game, and say when a connection fails; USB boards get their line settings on the right interface and notice being unplugged; open-protocol messages sent together are read one by one; a DGT stream recovers from noise at once.
- Imports are bounded: durations, scoreboards and game ids.
- The volume keys follow where the beeps are played; the launch screen is black under a dark system theme; the navigation bar's buttons follow the app's theme.
- One vibration per press with two players and in Phases, not two; the vibration countdown follows the same clock as the beeps in Global.
- The rulebooks open without freezing the screen, and an updated rulebook is shown after an update; the Wikipedia link no longer closes the app on a phone without a browser.
- A custom sound replaced or cleared gives its file access back. A camera refused for good can be granted from the QR screen.
- The paired-boards list fills on the first visit and scrolls.
- E-Ink: the "Haptic feedback" switch now does something; the player tab survives a recreation.

### Changed
- **Back on the clock leaves the app on a second press** within two seconds; the first says so. With the arbiter's panel open, Back closes it first.
- Texts that were in English in every language are translated: the arbiter's buttons (which TalkBack now reads with the player's name), Left and Right, the short player name, and Omni's turn, player and reserve.
- The English interface says "Arbiter", not "Arbitre".
- The shogi export is plain text, which is what it is.
- Built with AGP 9.5.0.

## v0.8.34 — 2026-10-17

Three small corrections found while testing v0.8.33 on a device.

### Fixed
- **A Phases game that ran through all its phases read as a loss.** It showed "FLAGGED" in the loss colour and the voice said time was up, even with "flag on end (defeat)" off on the last phase — the setting that exists to tell the two apart. It now reads "FINISHED" in a neutral colour, TalkBack says the game is over and the voice says "Finished". A phase set to flag at its end still flags.
- **A Random or Hidden time could be drawn below the minimum you set.** With rounded time on, the draw rounded the minimum down to ten seconds: a 1:05–10:00 range could give 1:00, and 12–15 seconds always gave 10. The minimum now rounds up, a range with no ten-second step in it is drawn to the second, and the result always stays in the range. The increment's draw had the same flaw and is fixed too.
- **TalkBack went on saying "your turn" after the game was over** — "Player 1, out of time, your turn". It now stops once play has stopped. Under negative time, and under the "flag" behaviour while more than one player is left, play goes on after a flag, and so does "your turn".

## v0.8.33 — 2026-10-16

Mostly the clock itself: what it charges, when, and what it says about it. The E-Ink build is now
built with Mudita's own interface library.

### Fixed
- **Pauses were counted as thinking time.** The time spent paused went into the move that was paused. In Bronstein it was even paid back: think a second, pause a minute, and the full delay came back every move. Every game history and statistic counted pauses as moves too. A move now only counts the time its clock actually ran; games recorded before this keep their old durations.
- **A move was charged up to the last tick, not up to the press.** Whatever had run since the last refresh of the clock was charged to no one — about three seconds a player over a sixty-move game — and a player with a few hundredths left who pressed in time could escape the flag. When a delay or a byoyomi period ran out mid-tick, the rest of that tick was lost too. The clock now charges exactly the time that passed.
- **Hidden mode gave its time away** through the countdown beeps and vibrations, the voice, the low-time flash, and TalkBack, which read out the exact time the screen was hiding. It now says only "time hidden", and stays quiet until the flag.
- **A game that plays on after a flag could not be resumed after a pause** — under negative time, or with three or four players under the "flag" behaviour. Resume did nothing and only Reset got out of it.
- **Negative time**, the flag setting that lets a clock run on below zero, now works in byoyomi, FIDE periods, Hidden, Global and Overtime, shows its minus sign, and counts as negative time when the move is made.
- **Phases**: no more pause before a phase that does not exist; a tap skips the pause between phases; the gong and the phase's name are heard at each change; and everything about the time on screen follows the clock Chrono and Phases actually show.
- **Gong** has its countdown beeps and its "Move" and "Reflect" voice lines.
- **FIDE periods**: a period that ended on its move count no longer flags, and reaching one by move count is announced.
- **Voice announcements** are heard every time the clock comes down through a threshold, not only the first time.
- Running out of moves in Move Counts is now the flag it is.
- The hourglass moves time exactly, and only from a clock that has some to give.
- In Global Shared, an inactive player keeps their own flag. Under the "flag" behaviour, an eliminated player's turn is skipped, and the first player to flag is recorded in every mode.
- A settings file can no longer give the other players a different mode from Player 1's. With Player 2 in Random or Hidden, their time was never drawn and they flagged at once.
- Pressing Play and then Reset no longer adds an empty game to the history and the statistics.
- A saved clock remembers how far into its move it was.
- **Omni**: a fixed round stays fixed, with its duration and phases on the round; a turn with no phases is no longer cut short; the time bank of a turn reaches the next turn; and a clock at zero no longer keeps the app refreshing at full speed.
- An autosave can no longer bring back a game just cleared by Reset.
- QR codes carry accented and non-Latin text intact, scanning reads cameras that pad their frames, and a configuration too large for a QR code now points to sharing it as a file instead.
- Sharing the app shares every part of a split install. Sharing a settings file says so when it fails.
- A custom sound the app could not keep access to is refused, with the reason. A retaken photo or recording no longer leaves the old file behind.
- TalkBack names the play button by what it does — start, resume or pause — in the app's language. It was an English "Resume" everywhere.
- The E-Ink build's first button press reads Start, not Resume.

### Changed
- **Voice announcements speak the device's language** when a voice for it is installed, English otherwise. They were English in every language, and silent altogether on a device with no English voice. The voice test now says when there is no voice at all.
- **The E-Ink build is built with Mudita Mindful Design (MMD)**, Mudita's own component library for its E Ink devices: its theme, its type and its buttons, switches, fields, tabs and bars. The library is credited, with its licence, in the version dialog. Unselected tabs and the version footer are in full ink rather than grey, which E Ink renders as a dither.
- Note titles and texts, and phase names, stop at the length the app keeps. Longer text was accepted, then quietly shortened at the next launch.

## v0.8.32 — 2026-10-16

Most of this is about what the app kept, and what it quietly failed to keep: games that never
reached the history, a notebook that an import could empty, a backup that left your photos behind.

### Fixed
- **A game that did not end with Reset was never recorded.** The history only received a game when someone pressed Reset. Flagging and then closing the app, the phone reclaiming it overnight or a crash lost the game outright; changing the time control mid-game appended the next game to the previous one, under the old settings; and a re-roll in Random or Hidden threw the game away. A game is now written to the history as it is played, and every way of ending one stores it.
- **Resuming a saved clock lost every move made before it.** It started a new record whose starting times were the mid-game ones, so a five-minute game came back in Last Games as 3:12. Resuming now continues the same game.
- **Importing a settings file or a QR code emptied your notebook.** None of them carries the whole notebook — a QR code carries no notes at all — and an import replaced it with whatever they held, including when you imported your own export. An import now only ever adds notes.
- **The full backup did not contain your photos, recordings or videos**, though it said it did — nor your saved presets or your Omni setup. It now holds all of them, and restoring it on a new phone brings them back. Nothing already on the device is overwritten.
- **Saving a preset just after opening the app could erase every other preset.** For the first moments after launch the screens were live before your settings had loaded, and whatever you tapped acted on the defaults: the arbitre panel shut itself, a game started and vanished, a setting changed and changed back. Nothing can be tapped now until loading is done.
- **The scoreboard emptied whenever the app closed.** It is kept now.
- **A launcher shortcut re-applied itself** whenever the screen was rebuilt — switching to dark mode, resizing the window — and reset the game in progress.
- **Importing someone else's settings could cut your game history to their limit.** How much history to keep is now always your own setting.
- With history kept for one day, a game finished more than a day after it started was deleted the moment it was saved.
- Imported games dated in the future pushed every new game out of a full history.
- The notebook let you write a 501st note and then deleted it at the next launch. It now tells you it is full.
- A Random range with its minimum above its maximum quietly became a fixed time after a restart. Each bound now moves the other along.
- PGN export now produces files chess software accepts: the standard tags, a result, and no "???" for moves that were never recorded.

### Changed
- Importing a file now asks first, as scanning a QR code already did.
- The export option says it includes text notes, which is what it has always included.
- The arbitre panel's "Save Clock" button is now just "Save".
- Statistics are in the Complete build only, beside the game logs and the settings that clear and limit the history behind them. Standard and Lite showed them with no way to do either.
- Mini and the E-Ink build no longer record games or save the clock in the background. Neither has a screen that shows a game history or resumes a saved clock.
- The E-Ink build's time input stops at 60:00. Its two fields were limited separately, which let them reach 60:59.
- The Complete build no longer ships an HTTP client. It never connected to anything, but the image library brought one along; that library has been updated and the client is gone.
- The toolchain, libraries and build tools are on their current releases.

## v0.8.31 — 2026-09-10

Two small things on top of v0.8.30, one of them a consequence of it.

### Changed
- **Save & Cap shows its ceiling rather than its bank.** The bank is the clock minus one move, so under a two-minute cap with thirty-second moves it settled at 1:30 — a number nobody typed, sitting directly beneath a clock that was in fact stopping at 2:00. Since the last release put the ceiling on the clock, the ceiling is the figure worth showing: it is the one you set, and it is the limit of the number right above it.
- The E-Ink build credits the design its interface is modelled on. Its buttons, switches, dialogs and scrollbar are built in the shape of MMD, the design language Mudita's own software uses — written from how that interface behaves rather than adapted from their code, which is why there is no third-party licence riding along with them. The rest of this app credits its pieces, its font, its sounds and its rulebooks; this was the one borrowed thing that went unnamed.

## v0.8.30 — 2026-09-10

The largest thing here is that connecting an electronic board has never worked in a released build,
on any phone. Most of the rest is the same shape: things that were wrong from the first version
that shipped them, and that nobody reported because nothing about them looked like a fault.

### Fixed
- **Connecting a Bluetooth board has never worked.** The app asked for the connection through a part of Android that no phone has yet, so the attempt failed instantly on every device that has ever run this app. It now uses the call that has been there since Android 6 wherever the newer one is missing, which today is everywhere.
- **Importing the wrong file destroyed your notebook.** Any JSON file at all was accepted as a settings export — a file belonging to another app, an exported contact list, anything — and so was any .zip that held no backup. Both replaced your settings with factory ones and reported "Import successful", and because your notes and drawings live inside your settings, they went too. An import now has to carry something this app recognises.
- **Last release's fix for the notebook shredder only protected clean installs.** Settings were checked on the way in and never on the way out, so an install that had already taken a bad file kept it: the poisoned note was read back at every launch, and deleting it still overwrote every setting, preset and note you had. What comes out of storage is now checked as well, once, and repaired in place.
- **Your game history could be deleted at the end of every game.** A stored history limit of zero was refused when the history was read and obeyed when it was trimmed — so the deletion happened, and the check on the other side hid why.
- **The QR scanner left the camera running after you left it.** Backing out without scanning kept the camera open and analysing for as long as the app was, indicator lit and battery going — and a code that entered the frame later still raised the "apply these settings?" question, from whatever screen you had reached by then.
- **Resuming a saved clock gave you a clock that never moved.** It looked like it was running — the right side lit, the pause button showing — and counted nothing, because nothing had been started. The first press then charged the mover for the time since the phone was switched on.
- **Pause and play handed back a delay you had already spent.** In US Delay, tapping pause and then play refilled the delay in full, as often as you liked; and with "pause in the background" on, which is the default, locking the screen did the same without anyone touching the clock.
- **A FIDE period with a delay gave no delay on the first move.** It only appeared from the second move on. On the built-in US 80'/40 + 30' + 30s preset that is thirty seconds each, taken from the main clock on the one move you have nothing to compare against.
- **Save & Cap counted its bank twice.** From the second move on the bank re-credited itself: with thirty-second moves and ten seconds spent it banked sixty where forty were left, and kept compounding until it hit the ceiling. The bank on screen had stopped meaning anything.
- **Bluetooth going away crashed the app.** Turning it off with a board connected, or revoking the permission during a scan, raised an error nothing caught. And on a device with no Bluetooth hardware at all the app crashed before drawing its first frame — including in the builds that ship no Bluetooth feature at all.
- The mode guide described Overtime backwards. It does not add unused move time to the reserve; it draws on the reserve when you go past your move time.
- The confirm button on "Reset all settings" was in English in every language.

### Changed
- **Save & Cap's ceiling is now on the clock rather than on the bank.** With thirty-second moves and a two-minute cap the clock stops at two minutes. Before, the cap applied to the bank alone, so a fresh move sat on top of a full bank and the clock could reach two and a half.
- **The four builds with no board screen no longer reach for the hardware.** Every build resolved a Bluetooth adapter, took hold of the USB service and registered a USB receiver at launch — including the ones whose Bluetooth permissions are stripped from the manifest and which have no way to open a board at all.
- The QR library is gone from the four builds that cannot use it.
- Credits list only what your build actually contains. Chess pieces, rulebooks and the E-Ink font were being credited by builds that ship none of them.
- The E-Ink build's settings no longer carry an import and export that could not be reached. That screen only ever shows one page, so none of it was ever on offer.
- Sharing the app no longer leaves a copy of it in the cache for good.
- Release signing on GitHub is limited to tags, both build pipelines verify what they download before running it beside the signing key, and both now run the tests and the linter before building.

## v0.8.29 — 2026-09-02

A security release. Nothing here is reachable without importing a file, scanning a code or restoring
an archive that somebody else gave you — but all of it survives a restart once it is in, which is
why it is now stopped at the door rather than cleaned up afterwards.

### Fixed
- **An imported note could aim the notebook's shredder at your settings.** A note's media path was accepted anywhere inside the app's own storage, and the app's settings file lives there too — so a crafted settings file, backup or QR code could point a note at it, and deleting that note overwrote every setting, preset and note you had with random bytes. Unrecoverably, with nothing on screen to say so. A media path now has to look like a file the notebook itself wrote.
- **A crafted import could make the app crash on every launch afterwards.** Three separate ways: a board note whose square list did not match its variant crashed on the first tap; a phase list left empty crashed the clock on the first press; and a game log large enough to exceed the database's row limit made the history fail to load at startup, where nothing caught it. In each case the poisoned settings were saved, so the crash came back on every launch until app data was cleared.
- **An imported file could silently delete your entire game history.** The history limit was the one number that reached the database unchecked, and a value of zero turned the end of every game into "delete everything".
- **A scanned QR code is no longer applied without asking.** Pointing the camera at a code was the whole of the interaction: whatever it carried replaced your settings and added its games immediately, with no preview. A code on a poster works as well as one on a friend's screen. It now shows what it will do and waits for you.
- Custom sound files are kept only if the app actually holds permission to read them, rather than only looking like a valid address.
- **The E-Ink build's import and export were a release behind.** They ran on the drawing thread and said nothing at all, whichever way they went — the phone app's fixes for both had not been carried across.

### Changed
- **The Complete build no longer asks for a network permission.** Nothing in this app declares it; it arrived through a camera library, and the three smaller builds each stripped it while Complete did not. This app makes no network call at all, and now its permissions say so.
- Sharing your settings writes to a fresh location each time. The same path was reused for every share, and a read grant lives as long as the app that received it, so an earlier recipient could read whatever the next share put there.
- A backup archive that fails to export is no longer left behind in the cache in the clear.
- A library that was declared but never used is gone from the Complete build, and its credit with it.
- Ceilings on several things a connected board controls: how much of a game it can record, how many pieces it can teach the app, and how many replies can queue up behind it.
- The backup exclusion rules were missing a required attribute and were most likely being ignored. Backup was already switched off outright, so nothing was ever exposed — but the file now says what it meant.
- The release signing job no longer runs for unprotected branches on GitLab.

## v0.8.28 — 2026-08-31

A whole release of things found by reading the app rather than by using it. Most of them had been
there a long time.

### Fixed
- **A voice note recorded for a full minute was always lost, and the microphone stayed on.** The one-minute limit only ever changed the label: the button went back to "Record", the timer stopped climbing, and the recorder went on recording, because nothing had told it to stop. The take was never attached to the note, and pressing record again started a second recorder on the same file while the first carried on holding the microphone. The ceiling now ends the recording, which is what it always claimed to do.
- **Leaving a voice note while it was still recording threw the recording away.** It was released without being stopped, and those are not the same thing: the file left behind has no index and will not play, and the note kept no reference to it. Walking away now finishes the recording properly and keeps it. A take of under a second is still discarded, because there is nothing in it, but its leftover file is deleted rather than left in place.
- **Importing a JSON file said nothing at all, whether it worked or not.** An unreadable file, a format neither parser recognised, or a perfectly good import all looked identical: the picker closed and the screen was unchanged. Both outcomes are now reported, the way the backup import beside it always has.
- **The precision trainer measured with the wrong clock, and scored the wrong instant.** It used wall-clock time, so a clock correction mid-attempt corrupted the result — on the one screen where the measurement is the whole exercise. And the result it kept was whatever its polling loop had last written, up to a poll old, on a reading it colours in ten-millisecond bands. It now counts from a clock that cannot be set, and takes its reading at the moment you tap.
- **Retaking a video kept showing the old one.** The player was pointed at the file once and never again, and a retake writes over the same file, so nothing about the note changed to tell them apart.
- **A board going out of range could cost the phone a Bluetooth connection slot even when the app had the permission taken away.** Three places skipped closing the connection when the permission was missing, but cleared the reference to it anyway, so nothing was left that could ever close it. They now try, and accept a refusal.

### Changed
- **The clock no longer stops to serialise the notebook mid-game.** The fifteen-second autosave encoded settings — every note and every drawing in them — on the same thread that draws the clock. So did loading the game history at startup, which also had no ceiling in the "unlimited" case: it loaded every game ever played, while the same code elsewhere had settled on ten thousand. Both now happen off the main thread. The JSON export and import move off it too; the backup pair beside them always had.
- **Typing in a note no longer rewrites the whole notebook on every keystroke.** Saving a note re-serialises every note and every drawing stroke, and the editors did that per character, per brush stroke, per piece placed. They now wait for a pause, and still save immediately if you leave.
- The clock's tick rate and what the display actually shows are now decided by one function instead of two conditions in two modules. They had already drifted: with hundredths enabled but shown only near the end, the clock still ticked a hundred times a second from the first move.
- A debug build no longer replaces an installed release build. Nothing changes for anyone installing from a release page; this only affects builds made from source.
- The last four strings the app still spoke English regardless of language are translated: two buttons in the voice note editor, and two error messages that used to show a raw Java exception.

## v0.8.27 — 2026-08-30

### Fixed
- **A phone correcting its own clock could hand a player time, or take it away — and this has been true of every release so far.** Both timers measured with wall-clock time, which answers "what time is it" rather than "how much time has passed". The two differ every time the phone adjusts itself: an NTP sync, a manual change, a carrier correction. Backwards, the player on move was handed however far the phone had drifted; forwards, the whole gap was deducted in a single tick, which is enough to flag somebody who had minutes in hand. Nothing warned, and nothing put it back. Timing now comes from a clock that counts from boot and cannot be set by anyone. The per-move durations written into an exported PGN are measured the same way.
- **The Link board screen could report an error and then take away the only button that could clear it.** Scanning with Bluetooth switched off said "Bluetooth is disabled. Please enable it." and then hid the scan button, so doing exactly what was asked left no way to act on it — reopening the screen was the only way out. The button is now offered whenever nothing is connected, and tapping it clears a failed attempt on all three transports first. A stale USB or serial error could otherwise sit on the status card indefinitely, hiding a Bluetooth scan that was working perfectly well underneath it.
- **A board dropping out could cost the phone a Bluetooth connection slot, permanently.** Going out of range or being switched off left the GATT client open, and Android hands out a fixed number of those; only closing one gives it back. A few disconnections and no further Bluetooth connection would succeed — not in this app, and not necessarily in others — until the phone was restarted. Nothing reported it, which is what made it the worst of the faults found.
- **A move read from the board could be recorded under a game it did not belong to.** With auto-switch off, a move waits for the player's own press to claim it; if the board went out of range in between, the notation simply sat there and was taken by the next press, which could be minutes later or in another game entirely. It is dropped now as soon as no board is connected.
- **Connecting to a second board while one was already connected leaked whatever the first was holding** — a GATT client over Bluetooth, a claimed interface over USB (leaving the device unusable until the app was killed), a socket with a thread parked in a read on it over serial. Each transport now closes what it had before opening anything new.
- **On Bluetooth, an acknowledgement could be silently dropped and the board would fall quiet.** Android permits exactly one outstanding GATT operation and discards a second without a word — no exception, no error, no callback — and the open protocol owes the board an acknowledgement after every move. Subscriptions and writes now go through one queue, so nothing competes; and an operation that never answers no longer blocks every one behind it forever.
- **Two races on the Bluetooth Classic path**, both intermittent by construction: a read loop that could decide it was already obsolete and stop before its first read, leaving a board connected and silent; and a session on its way out closing the socket of the one that had just replaced it. A departing USB read loop could likewise still be feeding frames into the next connection's board position — one board's frames decoded into another's is a wrong move recorded, not merely a wasted one.
- **A Certabo now says what it is waiting for.** It reads a chip under each piece and cannot name a piece type until it has been shown the starting position, so before that it is connected, reporting continuously, and producing nothing — on screen, indistinguishable from a board that does not work. It is also recognised over USB now: protocol matching there went by vendor and product id alone, which a board built around an off-the-shelf serial chip can never claim, so it fell through to raw capture over a cable while working over Bluetooth. Ids are still tried first and still win.
- The credit for the draughts pieces pointed at Wikimedia's chess piece category, where they are not. Anyone checking the public-domain claim would have found a page of GFDL chess pieces instead.

### Changed
- **The clock no longer redraws a hundred times a second.** It ticked every 10 ms whatever was on screen, mostly to redraw digits that had not changed — paid in battery, on a device meant to sit awake on a table for hours. The rate follows the display now: 10 ms while hundredths are showing, 100 ms otherwise, which is most of most games. The accounting is unaffected, since elapsed time is taken from the difference between two readings rather than counted up tick by tick.
- Autosave runs every fifteen seconds instead of every five. At five it was around 1,400 database writes across a two-hour game, for a recovery that almost never happens; fifteen still bounds what a crash costs to fifteen seconds of one clock.
- A Bluetooth scan now stops itself after thirty seconds. It used to run until it was stopped or the screen was left, keeping the radio working for as long as the app was open — and a scan that has found nothing in half a minute will not find it in ten.

## v0.8.26 — 2026-08-29

### Added
- **Link board now does something — but nothing here has ever met a real board.** Every part of it is written and tested against frames built to each protocol's description; not one byte has been exchanged with a physical device, because there is none to test with. Treat it as an experiment, and please report what happens, whichever way it goes. It is the only way this gets better.
- Five protocols are understood: the open BLE board protocol used by Lichess-compatible and home-built boards, Chessnut, DGT, Millennium ChessLink and Certabo.
- Three ways to connect: Bluetooth LE, USB cable, and Bluetooth Classic for the older DGT e-Boards, which present themselves as a serial port rather than as a BLE device.
- Moves read from a board are recorded with the game and reach the PGN export, and "Auto switch turn on move" presses the clock for you. With it off, the board still names the move your own press records.
- Draughts is covered by the open protocol, which carries moves as text and never interprets them — including the ten-by-ten international game. No manufacturer sells an electronic draughts board any more, so a home-built one is the only route.
- A Certabo learns its pieces from the starting position, the way its own software does: the chips are stuck under the pieces by whoever owns the set, so no table can be shipped.

### Fixed
- The Link board screen previously connected and then sat in silence forever: no notification was ever subscribed to, so nothing a board said could arrive.

## v0.8.25 — 2026-08-29

### Added
- **A board note can hold a draughts position.** Chess is still what a new note opens as; beside it are international draughts on 10×10 and, for the Russian, Brazilian and English games, 8×8. Switching between the two draughts boards keeps every piece that still has a square to stand on.
- **The board note has an undo button.** It takes back clearing the whole board too, which used to be the one mistake that cost the entire position.
- **Pieces can be dragged**: out of the tray onto a square, from one square to another, and off the board altogether to remove one.

### Changed
- Shogi is no longer offered when choosing a game. Nothing is removed — a game already recorded as shogi still opens, still exports as KIF, and its rules document stays. It is withheld because no electronic shogi board is made, so the board-linking work it sits beside has nothing to offer it.
- The Licenses tab lists what each build actually ships rather than what the project depends on. Standard, Lite and Mini were crediting four libraries they do not contain, and three that are shipped were missing.

### Fixed
- **A single piece could not be removed from a board note.** Once a piece was picked from the tray it stayed picked, and an empty hand was the only thing that cleared a square — so wiping the whole board was one tap away while removing one piece was impossible. Tapping the held piece again puts it down, and so does tapping the space around the pieces.
- Standard, Lite and Mini no longer carry the chess and draughts artwork, which only the Complete build can display.

## v0.8.24 — 2026-08-28

### Added
- **Every release now ships a `SHA256SUMS.txt` beside the APKs**, so you can check that what you downloaded is what was published: `sha256sum -c SHA256SUMS.txt`.
- **Release tags are signed from this one on.** The public key is in the repository at `docs/signing-key.asc`, fingerprint `210B 5FD0 0E17 66BB 8797  3EDC A286 94BC BC91 9301`. Tags up to v0.8.23 are unsigned and stay that way — signing them now would mean recreating published tags. [docs/VERIFYING.md](docs/VERIFYING.md) explains what each check proves and what it does not.
- APKs now carry an APK Signature Scheme v3 block alongside v2. The certificate is unchanged, so updates are unaffected; what it adds is the ability to replace the signing key later, which without v3 would have been impossible.

### Changed
- **MasterClock Light is now MasterClock Lite — and if you have it installed, this update will not reach you.** The rename went all the way down to the app's identity, which Android treats as a different application: your existing copy will simply stop being offered updates, silently and for good. To carry on, install the new one from the release page and remove the old one. Nothing else does this — Complete, Standard, Mini and E-Ink update normally. Your settings and history do not transfer automatically; export a backup from the old build first if you want to keep them.
- The Complete build's icon no longer carries a FULL badge. It is the plain clock now: the badge made the main app look like one variant among four, and its own store listing has always called it simply MasterClock.

### Fixed
- Restoring a backup no longer copies the whole file into the cache before checking its size. An archive far past the limit was written to disk in full and rejected afterwards; it is now refused as it arrives, and a failed import no longer leaves its copy behind.
- The Lato typeface used by the E-Ink build is credited in Credits and in the README, alongside the icon, the chess pieces and the sounds.

## v0.8.23 — 2026-08-27

### Fixed
- **A shared settings file could make your game history unopenable.** Imported games were told apart by their start time, so two carrying the same one crashed the history and the "Last games" tab the moment either was opened — and since imported games are stored, it kept crashing after a restart. Clearing the whole history was the only way out. They are told apart by their own identifier now. This affected anything you could import: a `.json` file, a scanned QR code, or a `.zip` backup. Nothing was ever read or sent anywhere; the damage was confined to making your own history unreachable. If a file you were given has already done this, update and your history opens again — you do not need to clear it.
- The same weakness in the scoreboard is closed too, and imported scoreboards now get fresh identifiers.
- **E-Ink: the Close button is back in the version dialog.** On a 4.3" screen the changelog took all the room it asked for and left none for the button, which was not merely cramped but absent from the layout — the dialog could only be dismissed by tapping outside it. The entries give way to the button now.
- **"Time Parameters" no longer appears with nothing under it.** Chronos' Count Up and Move Counts' Count Up have no parameter at all, and both showed the heading anyway. The spacing above it is even across every mode as well.
- The mode options for Hidden, Random, Phases, Gong and Chronos have rounded corners, like every other option in the app.

## v0.8.22 — 2026-08-26

### Added
- **Four more languages: German, Italian, Portuguese and Dutch.** 2695 strings and 54 plural forms, every screen of every build, phone and E-Ink alike. With French and Spanish that is seven languages besides English.
- **Brazilian Portuguese ships alongside European Portuguese.** It is not a second full translation: it carries the 131 strings where the two actually differ and falls back to the European wording for everything else, string by string, the way Android resolves resources. A Brazilian phone gets `usuário` and `tela`; a Portuguese one keeps `utilizador` and `ecrã`.
- **The E-Ink build's settings and changelog scroll with a scrollbar.** E Ink has no fling, no overscroll stretch and no scrollbar that fades in under a finger, so a page that continues below the fold had nothing on screen to say so. The scrollbar carries chevrons that page up and down, long-press to jump to either end, and tap anywhere on the track to seek — and it appears only while the content actually overflows, giving the width back to the page otherwise.
- Timing mode names stay in English, as they have since the first translation: `Sudden Death`, `Fischer`, `Byoyomi`, `FIDE Periods` and the rest are the vocabulary printed on tournament clocks and written in federation rulebooks. Their descriptions are translated.
- **None of the four new translations has been reviewed by a native speaker.** Each was checked by lint, by comparing every format placeholder against the English, and on screen on all four phone builds and on E-Ink — but the wording has had no native reader, and neither has the Spanish from v0.8.21. Corrections are the most useful thing anyone can send: see [TRANSLATING.md](TRANSLATING.md).

### Fixed
- **E-Ink: the settings page no longer buries the time fields.** The system-behaviour switches and the version footer were pinned below the scrolling area, and being unweighted they were measured first — on a 4.3" Mudita screen they took everything, leaving about 95dp for the rest. The mode buttons were followed straight by the System behavior divider, and the hour/minute/second boxes could not be brought into view at any scroll position. The page scrolls as one now.
- **Changes, Credits and Licenses each open at their own first line.** The three tabs shared one scroll position, so leaving one halfway down dropped you into the middle of the next.
- **The launcher icon no longer crowds its mask.** It filled the adaptive-icon safe zone exactly, which is not the same as fitting: a round mask left 3dp of margin and the black stroke ran to the edge. Beside Gmail, Maps or Contacts in the app drawer, ours were visibly the oversized ones. The clock now takes three quarters of the visible area, the proportion its neighbours use. Android 7's unmasked icons are deliberately unchanged.

### Changed
- Android Gradle Plugin updated to 9.3.2, the newest stable release. It changes R8 and the resource shrinker rather than any app code; APK sizes are unchanged.

## v0.8.21 — 2026-08-22

### Added
- **MasterClock speaks French and Spanish.** Every screen of every build, phone and E-Ink alike: 1281 strings and 26 plural forms. On Android 13 and later you can set the language for this app alone, under Settings › Apps › MasterClock › Language; on older versions the app follows the phone's language, so a French phone already gets a French clock.
- Timing mode names stay in English on purpose — `Sudden Death`, `Fischer`, `Byoyomi`, `FIDE Periods` and the rest are the vocabulary printed on tournament clocks and written in federation rulebooks. Their descriptions are translated.
- **The Spanish has not been reviewed by a native speaker.** It was checked by lint, by comparing every format placeholder against the English, and on screen for layout, but the wording has had no native reader. Corrections are the most useful thing anyone can send: see [TRANSLATING.md](TRANSLATING.md).
- Portuguese, Italian, German and Dutch remain open for contributors, and the French and Spanish files are there to copy the shape from. Partial translations work — Android falls back string by string.

### Fixed
- Restoring a backup no longer closes the app when the archive is too large. It is refused with a message, as it always should have been. Archives are also read more carefully: entries the app has no use for are skipped instead of being loaded into memory, while still counting against the size limits.

## v0.8.20 — 2026-08-17

### Changed
- **The clock pads its numbers now: 09:56 where it used to read 9:56.** Display settings has a new "Leading zeros" choice between `01:09:08`, `1:09:08` and `1:9:8` — the first is the new default, the second is what the clock did before, and the third drops every padding zero. It sits with the "always show hours" and "always show minutes" switches, which decide *which* units appear; this one decides how each is written.
- E-Ink, Light and Mini are fixed on the two-digit reading they have always shown, and have no setting to change it.
- Compose, navigation3 and the adaptive layout libraries updated. The last of those had been running on a release candidate; it is on the final release now.

## v0.8.19 — 2026-08-09

### Fixed
- **The web addresses in Credits and Licenses are real links now.** They were printed in the accent colour, so they looked tappable, and nothing happened. Every rulebook source, asset credit and bundled library is now one tap from its page. Screen readers announce them as links too.

### Changed
- Gradle, KSP and navigation3 updated to their current versions. No change you can see; it clears the last outstanding build warnings.
- The World Tafl Federation's permission to bundle their Hnefatafl rules is now recorded in `docs/permissions/`, along with the conditions attached to it.

## v0.8.18 — 2026-08-08

### Fixed
- **The sounds work again.** The four bundled audio files — beep, gong, end of time and the switch click — were corrupt, so the clock played nothing at all where it should have beeped. They have been replaced with working ones. Custom sounds you picked yourself were never affected.

### Changed
- Internal hardening: two places that could have crashed after a future change now fall back gracefully instead.

## v0.8.17 — 2026-08-07

### Added
- **Fullscreen for Light, Mini and E-Ink.** The option existed and worked, but only Complete and Standard had a screen offering it. It now sits in System behavior, just under "Keep screen awake".

### Fixed
- **E-Ink: the row of buttons no longer shifts when you start the clock.** Starting a game added an invisible element above the clock, which pushed the layout down by a few pixels and moved the buttons under your thumb. Introduced in v0.8.13 alongside the screen reader support.

## v0.8.16 — 2026-08-03

### Changed
- **Standard, Light and Mini shrink again — 4.0 MB down to 2.8 MB.** v0.8.15 stopped shipping them the rulebooks; this release stops shipping them the code behind the tools they cannot open either — the notebook, the QR scanner, the Bluetooth board, the trainers and the mode guide, along with the camera and image libraries those need. The saving is larger on the device than the download suggests: Android compiles an app's code when installing it, so unused code costs several times its own size. Expect roughly a third less space used once installed.
- Complete is unchanged and keeps every tool, rulebook and setting.

### Fixed
- Internal cleanup: removed two leftover files and a batch of stale comments referring to a document that was never part of the repository.

## v0.8.15 — 2026-08-03

### Changed
- **Standard, Light and Mini are about three times smaller — 13.1 MB down to 4.0 MB.** All four builds shipped the ten bundled rulebook PDFs, 9.3 MB of documents that only Complete can open: the rules screen is reached from the More tab, which Complete alone has. The three smaller builds no longer carry them. Complete is unchanged and keeps every rulebook.
- The move list in a game log is now drawn as you scroll rather than all at once, so opening a long game no longer builds every row up front.

## v0.8.14 — 2026-08-02

### Changed
- **Standard, Light and Mini no longer ask for the camera, microphone, Bluetooth or location permissions.** All four builds shared one manifest, so every one of them requested permissions that only Complete has a feature for: the notebook's audio, photo and video notes, the QR scanner and the Bluetooth board are reachable from the More tab, which Complete alone has. Complete is unchanged.

### Fixed
- Importing a settings or backup file is now bounded. An oversized or malformed file is rejected instead of being read whole into memory, and a recorded game carrying impossible values can no longer freeze the log screen.
- A game log could show the wrong time against a move when a recording was incomplete.

## v0.8.13 — 2026-08-02

### Added
- **Screen reader support.** The player areas published no accessibility node at all, so with TalkBack running the clock could be read but the turn could never be passed — the app's central function was unreachable. They are labelled buttons now, and flags, turn changes and pauses are announced aloud.
- **Statistics screen.** Games played, total time on the clock, average and median move, slowest move, and the share of moves made under time pressure. Every recorded game also gets a time-per-move chart and a per-move time column in its log.
- **Launcher shortcuts.** Long-press the app icon to start straight from one of your two most recent games or a saved preset; 3+2 and 15+10 pad the list on a fresh install.
- **Groundwork for translation.** The interface now lives in resource files instead of being hardcoded, and French, Spanish, Portuguese, Italian, German and Dutch are ready for contributors to fill in — see TRANSLATING.md. On Android 13 and later the language can be picked per app. No translations ship yet, so every locale still shows English.

### Changed
- **Rename or delete a saved preset by long-pressing it**, instead of two cramped icon buttons crowding the tile.
- **The Fischer mode was misspelled internally.** Correcting it changes a stored value, which **resets your settings to their defaults and clears the recorded moves of older Fischer games.** The games themselves are kept.

### Fixed
- The clock digits no longer get cut off when the system font size is turned up.
- The chess, shogi and both draughts rulebooks opened as blank pages. Replaced with the real federation documents.

## v0.8.12 — 2026-08-01

### Added
- **Custom presets.** Save your current time control under a name from the new "My Presets" tab, then load, rename or delete it. Your presets survive restarts.
- **Re-roll button for Random and Hidden.** Reset deliberately keeps the drawn time so restarting a game does not move it under the players; a dice button now draws a fresh one, without having to switch modes away and back. It hides while the clock runs and returns on pause.

### Changed
- **Presets no longer reset your other settings.** Tapping a built-in preset used to silently restore colours, sounds, theme and every other preference to their defaults. Presets now change the time control only.

### Fixed
- The credits popup's first tab no longer cut its own label.

## v0.8.11 — 2026-08-01

### Added
- The bundled rulebooks now open **offline**. Six buttons on the "Some rules" screen (Morris, Tafl, Quoridor, Abalone, Hex, Santorini) did nothing at all when tapped; they now open their document, and the four federation documents (chess, draughts ×2, shogi) open without a network connection too.
- Every rules document is credited — author or publisher, and a link where there is one — in the credits popup and in the README.
- New **Licenses** tab in the credits popup, listing the open-source libraries the app ships, with their copyright and license.

### Changed
- Replaced the Abalone, Hex, Morris, Quoridor, Santorini and Tafl documents with better sources; Abalone alone drops from 7.4 MB to 192 KB.
- Removed an unused Google Play Services declaration left over from the project template.
- Fixed the project's MIT LICENSE file, which was missing a clause and contained a typo.

## v0.8.10 — 2026-07-25

### Added
- Omni: each player's color is now yours to pick, in the wizard's Players & Order step (P1 blue, P2 red, P3 yellow, P4 green, P5 orange, P6 purple by default). The running session uses your colors instead of a fixed palette that never matched.
- Omni: the Random turn order gained real sub-options — shuffle once per round (new default, everyone plays exactly once) or draw a fresh player every turn, a "never the same player twice in a row" block, and for the per-turn draw a "balance the draw" toggle that favors whoever is behind on turns.

### Fixed
- **No sound at all on some phones**: the volume rocker now adjusts the media stream while in the app. Sounds already played on that stream, but the rocker controlled the ringer instead, so a muted media volume silenced everything with no way to notice or fix it from inside the app.
- Sound loading failures are no longer silent, the sample pool no longer leaks on every volume-slider drag, and Omni now follows the Audio tab's volume and custom sounds live instead of only at app start.
- Omni: the phase clock is reset on every turn, round and game change — it used to freeze at 00:00 from the second turn onwards.
- Omni: leftover turn time is banked only when the turn actually ends, instead of being re-banked at every phase change.
- Omni: a round set to loop now ends when its own clock runs out, instead of looping forever.
- Omni: "Close session" now really ends the session, so Play starts a fresh one instead of resuming a finished one with every clock at zero.
- Omni: the per-phase "Auto advance" toggle is now honored — a phase whose time ran out used to freeze regardless.
- Omni: the Game progress bar uses the current game's own duration, and rounds set to a fixed turn count no longer run extra turns left over from an earlier custom-sequence setup.
- Omni: end-of-level sounds and cutoffs also fire for clocks that run out during a pause between turns, rounds or games.

## v0.8.9 — 2026-07-25

### Fixed
- Light/Mini's System behavior toggles (Keep screen awake/Sound/Haptic feedback) are now in the same order as paper's, and their card now has rounded corners matching Complete/Standard's style instead of a flat rectangle.

## v0.8.8 — 2026-07-25

### Changed
- Light/Mini/paper's "Sound" toggle now also controls the time's-up/flag sound, not just the player-switch sound.
- Omni-Timer is now labeled "(alpha)" in the mode picker.
- "Link board" now reads "not implemented yet" instead of "untested yet".

### Fixed
- Byoyomi's Japanese/Canadian/Progressive sub-modes are now all on one row instead of Progressive being split onto its own line below.
- Mini's Sudden Death/Bonus/Move Timer mode cards are now all on one row instead of Move Timer being split onto its own line below, matching paper's layout.

## v0.8.7 — 2026-07-22

### Fixed
- FIDE Periods now has a real "US Delay" option, distinct from Sudden Death — previously non-Fischer periods silently applied a per-move delay with no way to see or edit it; the editor only offered Sudden Death/Fischer and hid the delay field entirely.
- Mini no longer shows a Bonus Type or Move Timer Type sub-panel with a single, unchangeable option (Fisher-only / Standard-only) — those panels now only appear when there's an actual choice.
- Loading a "Last Games" preset for a Random/Hidden game, then hitting Reset, no longer reverts to a stale random roll from an unrelated earlier game — it now keeps the loaded game's own roll.

## v0.8.6 — 2026-07-21

### Changed
- Each flavor's launcher icon now prints its own short word (FULL/STD/LITE/MINI) in small black text inside the clock face, so the icons are visually distinct too, not just the label.
- **ExtraLight renamed to Mini** everywhere, including the package ID (`...app.extra_light` → `...app.mini`). Like the `io.github.*` rename in v0.8.3, this is a one-time break in the update path: existing ExtraLight installs won't upgrade in place and need a fresh install.

## v0.8.5 — 2026-07-21

### Added
- Each flavor (Complete/Standard/Light/ExtraLight) now shows its own name in the launcher (e.g. "MasterClock Light") instead of all four sharing the plain "MasterClock" label.
- Standard and Light now have access to Omni-Timer, like Complete already did.

### Fixed
- Move Timer (Global Shared) no longer flags every player out of time just because one player's own move timer expired — only the shared pool running out affects everyone now.
- Games played in Gong, Phases, Move Timer (Shared), and Chrono (one-for-all) modes are now correctly saved to game history — they were silently never logged before.
- Gong's "time to move" background now uses the same active-player green as every other mode instead of its own separate color.
- Random/Hidden: hitting Reset now keeps the time already rolled for the current session instead of picking a new random value; switching modes away and back still rerolls, as intended.
- ExtraLight's Bonus and Move Timer submenus no longer expose Bronstein/US Delay or Save & Cap/Overtime/Global/Shared — only Fisher and Standard, matching the flavor's intended scope.
- Labeled the Bluetooth board link as untested, since it can't yet receive real moves from a connected board.

## v0.8.4 — 2026-07-20

### Added
- Light and ExtraLight now show a small "System behavior" section (Sound, Haptic feedback, Keep screen awake) on the Modes page, matching the minimum floor of options the E-Ink (paper) build already had. Previously these two flavors had zero behavior/audio settings at all.

## v0.8.3 — 2026-07-20

### Changed
- Package ID changed from `com.masterclock.*` to `io.github.usernamealreadytakensht.masterclock.*` — required for store submission (F-Droid, Google Play, Accrescent all expect an application ID rooted in a namespace you actually control, and `masterclock.com` isn't owned by this project). This is a one-time break in the update path: earlier installs (e.g. v0.8.2) won't upgrade in place and need a fresh install.
- Added a privacy policy page at https://usernamealreadytakensht.github.io/masterclock-website/, covering data collection (none) and what each runtime permission is used for.

## v0.8.2 — 2026-07-20

### Added
- Omni: configurable auto-cutoff per level (Phase/Turn/Round/Game/Session) — when enabled, that level's own clock reaching zero cuts short whatever turn/round/game is still in progress instead of only advancing on a manual tap.
- Modes: FIDE Periods now supports a per-move delay (US Chess Delay-style) on non-Fischer periods, fixing the "US 80'/40 + 30' + 30s" preset's bonus, which never applied before.
- Modes: Phases gained an "Allow manual skip" setting to let a tap advance the current phase early; without it, tapping only confirms a phase once its own time is already up.
- README: Obtainium badge/deep link.

### Fixed
- Six timer modes (Phases, Move Timer Shared, Move Timer Global Shared, Hourglass, Chrono Countdown, Chrono Countup) previously bypassed all audio/voice feedback entirely; extended to all of them (Gong was already correct and untouched). Negative/Reverse flag behavior also extended to Hourglass and Chrono Countdown, where it maps cleanly onto a single counter.
- Phases: a non-auto-advancing phase reaching zero used to end the game outright, bypassing the Loop and "Flag on end" settings entirely. It now freezes and waits for confirmation instead.
- Phases: tapping the clock always skipped to the next phase regardless of any setting; gated behind the new "Allow manual skip" toggle.
- Paper (E-Ink): 201 Lint warnings resolved (duplicate audio/PDF assets already provided by `core`, unused strings/colors archived or removed).
- Paper: dead QR-share code path cleaned up (was unreachable, referenced screens that do not exist in this module).

### Removed
- Paper: dead `onOmniClick` parameter and a handful of comments that only restated the code below them.

## v0.8.1 — 2026-07-20

### Fixed
- Paper (E-Ink): navigation/top bar ignored the color theme — dark mode ("Reverse colors") now applies everywhere, not just the screen content.
- Paper: disabled switches looked identical to enabled ones — now visibly dimmed.

### Changed
- Paper: typography now uses one consistent weight across all text roles instead of alternating bold/regular.
- Paper: color scheme's secondary/tertiary/inverse roles now match the official Mudita Mindful Design spec.
- Paper: text fields redesigned with an animated focus/error indicator line, replacing the static box border.
- Paper: simplified the ripple-suppression mechanism to a single, non-redundant implementation.
- Version/changelog/credits popup now uses separate Changelog and Credits tabs instead of one long scroll (app + paper).

### Removed
- Unused animation-related imports in the paper module.

## v0.8.0 — 2026-07-20

### Added
- Initial versioned release: Sudden Death, Fischer, Bronstein, US Delay, Byoyomi, FIDE Periods, Hourglass, Gong, Hidden/Random time, move counters, fast-move variants, Omni multi-phase engine.
- Notebook, Scoreboard, mini-games, game history with PGN/PDN/KIF export, QR share/receive, ZIP backup/restore, Bluetooth board connectivity, presets, mode guide.
- Version/changelog/credits popup, accessible from Settings for every flavor.
- CI: automated signed APK builds for all flavors (complete/standard/light/extraLight) + paper on tag push, published as GitHub/GitLab releases.

### Fixed
- Security/build audit: untrusted import paths (QR/JSON/ZIP) sanitized, FileProvider scope restricted, backup exposure closed, ZIP-bomb protection added, release signing configured, dependency versions pinned.
- Flavor gating: More tab restricted to complete; Modes tab now always visible (was hidden entirely for extraLight/eink); Behavior/Display/Audio tabs restricted to complete + standard.
- Adaptive app icon clipped by the OS's mandatory safe-zone inset — rescaled to fit.
