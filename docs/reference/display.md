# Settings › Display

How the clock looks. In Complete and Standard.

- [Time Format](#time-format) · [Information](#information) · [Layout & Scale](#layout--scale) · [Appearance](#appearance) · [Colours](#colours)

## Time Format

| Setting | Default | |
|---|---|---|
| **Always show hours** | off | On, the hours are shown even when they are zero: `00:09:58`. Off, they appear only from one hour up. |
| **Always show minutes** | on | On, the minutes are shown even under a minute: `00:42`. Off, the last minute shows seconds alone: `42`. |
| **Leading zeros** | `01:09:08` | How each unit is written. `01:09:08` pads every unit to two digits. `1:09:08` leaves the first one as it is. `1:9:8` pads nothing. |
| **Show tenths of seconds** | on, under 10 s | Tenths appear below a threshold: the last **10s**, **20s**, **30s**, **60s**, or **All** the time. |
| **Show hundredths** | off | Available with tenths on. Hundredths instead of tenths, either wherever tenths would show (**Like tenths**) or only in the last ten seconds (**Under 10s**). |

The clock updates as often as the smallest digit on show needs, and no more often.

## Information

| Setting | Default | |
|---|---|---|
| **Show period (1/3)** | on | Japanese byoyomi: on, the face shows the period being played and how many there are (`PERIOD: 2/5`); off, the periods left (`PERIODS: 4`). It does not change FIDE Periods. |
| **Always show moves** | off | The number of moves each player has made, on the face, where nothing else stands in its place: a player in byoyomi, FIDE's moves to go, Phases and a table's Chrono show their own line, and Move Counts' large number is the count already. |

## Layout & Scale

| Setting | Default | |
|---|---|---|
| **Active side bigger** | off | The face of the player on the move takes more of the screen than the other. |
| **Digit size** | Large | How large a one- or two-player clock's digits are. **Small** is the size they always had. **Large** is half as large again. **Fit** grows each reading until it fills its face: the largest of the three, and the one whose size changes as a reading gains or loses a unit, at the hour and when the tenths come in. Three and four players, the shared clock and Phases keep their own sizes. |
| **Orientation** | Vert | **Vert**: the two faces one above the other, the top one upside down, for players across the phone. **Left** and **Right**: the clock turned a quarter turn, for a phone lying on its side, the control bar with it. |
| **Flash on low time (<10s)** | off | The active face flashes in its last ten seconds. Never in Hidden, where it would give the time away, nor on a count-up. |
| **Keep screen awake** | on | The screen does not turn off while the app is open. |
| **Force full brightness** | off | The screen is at full brightness while the app is open, whatever the system setting. |
| **Fullscreen** | off | Hides the status bar and the navigation bar. |

## Appearance

How the interface is drawn, in three blocks: the **Theme**, the **Colors** and the **Font**.

### Theme

**Light**, **Dark**, **Black** or **Auto**, which follows the system into Light or Dark. *Auto* by
default. It colours the settings and the dialogs; the clock's own colours are below.

*Black* is the dark theme on a true black, which an OLED screen shows with its pixels off. It
also turns the waiting player's side black if that side still had its default grey, and gives the
grey back when the theme is left; a colour chosen there is left alone.

### Colors

The colours the interface is drawn in: **Blue**, the app's own
and the same on every phone; **Violet**, Material's; or **Dynamic**, taken from the wallpaper.
*Blue* by default. *Dynamic* is offered on Android 12 and later only. The two sides of the clock
are not among them: those are the colours below.

### Font

**System** or **Noto Sans**, and under Noto Sans a **Noto Sans Mono** switch. *System* by default.
It sets the face of every text in the app, the clock's digits included, and takes effect at once;
each of the two buttons is written in its own face. *System* is the phone's own font, with the clock's digits in its monospace face, as
before the setting existed. The two Noto fonts ship with the app, so the clock looks the same on
every phone. Noto Sans Mono gives every letter the same width, the digits' as much as any other.

Lite and Mini have the font near the foot of their settings page, as a section of its own, followed
there by the Blue, Violet or Dynamic colours under a **Colors** heading. The E-Ink app has the font at the end of
its own page, as three cards, where *System* is the app's usual face.

## Colours

On the screen they come under three headings: **Primary Colors**, **Secondary Information** and
**Special States**.

Each is one of eight ready colours — green, blue, red, yellow, orange, black, grey, white — or a
custom one, set by its red, green and blue values.

| Setting | Default | Where |
|---|---|---|
| **Active side background** | green | The face of the player on the move. |
| **Inactive side background** | grey | The face of a player waiting. |
| **Active clock text** | white | The time on the active face. |
| **Inactive clock text** | white | The time on a waiting face. |
| **Label text color (Moves, Periods, Delay)** | white | The small labels on a face. |
| **Alert text color (FLAGGED, MOVE!)** | white | The alerts on a face. |
| **Loss state background** | red | The face of a player who is out of time. |
| **Gong: Reflection background** | blue | Gong: the face during reflection time, the active colour being the time to move. |
