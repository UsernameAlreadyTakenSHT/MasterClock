# Settings › Behavior

How the game itself behaves, whatever the mode. In Complete and Standard.

- [Flag Behavior](#flag-behavior) · [Tournament Rules](#tournament-rules) · [Interaction](#interaction) · [Berserk](#berserk) · [Advanced](#advanced)

## Flag Behavior

What a clock reaching zero means. One choice of four; *Freeze* by default. It is the game's rule:
changed with a game in play, it ends that game -- after asking, when **Confirm reset** is on. The two switches of Tournament
Rules do the same, each during a game of its own mode.

| Setting | At zero | The game |
|---|---|---|
| **Freeze** | The clock stops at 0:00 and the player is out. | Over as soon as one player is out: every clock stops. |
| **Flag** | The first clock to run out is flagged: that player has lost, and their face turns to the loss colour. | Not over. Turns still alternate, as at a chess clock: the flagged player's clock stays at 0:00 on their turn, and their press starts the next clock. A clock that reaches zero after the first stops at 0:00 without being flagged. The game is over when every clock has run out. |
| **Negative** | The clock goes on below zero, with a minus sign. | Not over: play goes on and the overrun is counted. |
| **Reverse** | The clock counts back up from zero, with no sign. | Not over, as under Negative. |

It applies in every mode, and [Modes](modes.md#when-a-clock-reaches-zero-flag-behavior) says how
each one counts an overrun.

**Flag Cap** shows under the choice when it is Negative or Reverse: how far a clock may run past
zero. Empty, the default, there is no limit. Set to 10:00, a clock stops at -10:00 under Negative
and at 10:00 under Reverse; the flag's sound is heard once more, the player keeps their turn on a
clock that no longer moves, and play goes on. An arbiter's penalty stops at the cap too. A preset
of your own, or a saved game, brings its cap with its flag behavior; a built-in preset leaves both as
you set them, Scrabble 25' aside.

## Tournament Rules

Three switches. The first two are each for one mode only; the third is for every mode.

| Setting | Default | Applies to | |
|---|---|---|---|
| **Fischer FIDE (Bonus on move 0)** | off | Bonus › Fischer | On, the increment is on the clock before the first move, as FIDE counts it: 3+2 starts at 3:02. Off, it is first added after move 1. |
| **Forced move counter** | on | FIDE Periods | On, a period ends when its move count is reached, and its time running out first is a flag. Off, a period ends when its time runs out; moves are still counted, but they end nothing. |
| **Lock controls during a game** | off | Every mode | On, the bar between the clocks is locked while a clock runs: see below. |

### Lock controls during a game

In blitz the bar sits where a hand lands on its way to a press. With the lock on and a clock running,
Presets, Reset, the arbiter's panel, Settings and the system's Back do nothing but say "Controls
locked: hold Pause for 3 seconds". A touch on Pause says the same. The buttons are drawn fainter while they are locked.

- **Holding Pause for three seconds** pauses the game; a ring fills around the button meanwhile, and
  the phone vibrates when it is done. Letting go sooner changes nothing.
- A paused game is unlocked, as are a game not yet started, a game that is over, and the arbiter's
  panel while it is open. Starting the clocks again locks the bar again.
- Holding any other button does nothing while the lock is on.
- Berserk stays available: it is a move of the game.
- The faces are untouched: a press ends a move as it always does.
- Omni's screen is not locked.

## Interaction

| Setting | Default | |
|---|---|---|
| **Confirm reset** | on | Reset asks "Reset Game?" before clearing a game. It covers the die of Random and Hidden too, which restarts the game, a preset picked during a game, and any setting changed that ends the game in play. |
| **Trigger on Press (else on Release)** | on | On, a move ends when the finger touches the face. Off, when it lifts. |
| **Pause when in background** | on | Leaving the app, or the screen turning off, pauses the game. |
| **Keep running in the background** | off | Available once the pause above is off. A notification keeps the clock going while the app is in the background, so that Android does not close it. It shows whose turn it is and their time, with a Pause button. With the screen off the phone is kept from sleeping until that clock runs out, so that its flag sounds on time; it costs some battery, and only while a game runs this way. |

With both of the last two off, the game goes on in the background without a notification, and
Android may close the app; the time is still right when it comes back, since it is measured from the
device's own clock.

Android 13 and later ask for permission to show the notification when **Keep running in the
background** is first turned on. Refused, the clock still runs in the background; only the
notification is hidden.

## Berserk

**Allow Berserk**, the last switch under Interaction, off by default. An option of the game, not a timing mode. It is offered in Sudden
Death and in Fischer only.

Before their first move, a player can give up half their time and their increment for the game. A
win is then worth one extra point, from 7 moves on. The clock asks first, and says what it costs:
"Half their time and their increment go, for this game. It cannot be undone."

- It costs the player who chose it only; the other keeps their time and increment.
- It is refused unless the clock can pay it: no clock starts at zero.
- At 1+2, as on Lichess, it keeps the minute and takes the increment alone.
- With **Fischer FIDE** on, the bonus given before the first move goes with the increment.
- The second player can still go Berserk once the first has moved. It cannot be done after one's own
  first move, nor twice.
- A clock with no time of its player's own — a shared one — has none to give.

A saved game remembers it; a game replayed from Last Games starts from the clocks as they stood before any Berserk, which is each player's to choose again.

## Advanced

| Setting | Default | |
|---|---|---|
| **Different settings per player** | off | The two players play the same mode with different times, set on a tab each in Modes. Off again, both play player 1's. Not available with three or four players, nor in the modes with one clock for the table. |
| **Enable more players (experimental)** | off | Three or four players instead of two. Turning it on turns per-player settings off. |

With more players on, two more settings appear:

| Setting | Default | |
|---|---|---|
| **Players** | 3 | Three or four. |
| **Single player at top** | on | With three players: the lone face is at the top, the other two side by side below. Off, the other way round. |

And a section **Visuals**: a drawing of the clock as it will be laid out, showing where each player
sits.
