# ENGAGE ALL from the Tactical console, in a real client

The owner's report of 2026-10-01 (task #53, [ADR-0096](../../docs/decisions/0096-console-engage-all-weapons-free-and-screenless-server-seats.md)):

> "ENGAGE ALL text flashes and glitches in and out, and it doesn't fly to the target."
> "Even in the Tactical panel the text keeps flickering in and out when I press ENGAGE ALL."

`capture.sh` copies `EngageTour.java.txt` into the client for one run, takes it out again, and films the run.
The tour acts as a player on the Endeavour (`/voidcraftdev scenario sandbox ship endeavour`):

1. It sits at Tactical, designates the sandbox drone, waits for the lock, and opens the View.
   - The drone has never fired, so it reads NEUTRAL.
   - It then watches the View for ten seconds.
2. It shows the panel and presses **ENGAGE ALL**, as the mouse presses it (`Button.onPress`).
   - It watches the panel for ten seconds, opens the View again, and watches that for forty.
   - Every five seconds it sends `inspect combat here` and `inspect flight here`.
3. It closes the console ("clicking out") and, for twenty seconds, asks `inspect combat here` and `inspect flight
   here` every five.
4. It right-clicks the Tactical console again. Since ADR-0096 D5 that seats it to watch.
5. It presses the same key, which now reads **DISENGAGE**.

## What each sample reads

Every client tick it reads what the Tactical screen last drew:

- ENGAGE ALL's phase, from the console's status words, and the line it puts on the alert band;
- the target its own seat's Science report designates, and that report's knowledge version;
- how many lines the View's read-out had;
- whether each overlay mark was drawn faint, as behind the hull;
- where the alert strip stood, and which alert rows it drew.

A `SIG` line is logged only when what the eye sees changes: the phase, the target, the read-out's line count, a
faint mark, the alert strip or its rows. A range or a version moving on is not counted. A report older than the
last one shown is counted apart, as a regression: only a second seat's stream interleaved with the player's
own produces one.

## The checks

- **Setup:** the Endeavour was built; the drone was designated and locked; ENGAGE ALL was pressed.
- **Each watch held steady.**

  | Watch | Most visible changes |
  |---|---|
  | locked | 4 |
  | engaged panel | 6 |
  | engaged View | 12 |

- **No regressions:** each watch showed one seat's reports only.
- **ENGAGE ALL fought.** All of this is read from the server's own `inspect` replies:
  - it chose a target and engaged it;
  - her Helm flew to it (ORBIT, FOLLOW or APPROACH);
  - she moved faster than 1 m/s;
  - she fired energy volleys.
- **Clicked out:** while the console was closed, every `inspect combat` reply read ENGAGING, the energy volleys
  rose, the autopilot read ORBIT, FOLLOW or APPROACH, and she moved faster than 1 m/s.
- **Came back:** opening the console again showed `ENGAGE ALL has the controls` on the action bar, and ENGAGE ALL
  was still engaging while the player watched.
- **The key stood it down:** the same key, now reading DISENGAGE, was pressed, and `inspect combat` read `OFF`,
  ended `DISENGAGED`.

```
verification/engage-console/capture.sh [out-dir]   # needs JDK 17, Xvfb, ffmpeg
```

## Runs

All on 2026-10-01, on the Endeavour, from a real development client under Xvfb.

**Before ADR-0096 (at `77e70ff`): 7 failures.**

- **The flicker.** After ENGAGE ALL was pressed, the View changed 264 times in 41 s.
  - The target flipped between `#1` (the player's seat, knowledge v48) and `none` (the automation's Helm seat,
    v9) several times a second.
  - The read-out jumped between 4 lines and 2, and the alert strip moved with it.
  - The panel changed 73 times in 10 s.
- **No fight.** ENGAGE ALL read `COMPLETE under HOSTILE rules ... holding station`: 0 m/s, 0 volleys. The
  drone the player had locked reads NEUTRAL.

**ADR-0096 D1–D3: 1 failure.**

- **Screen.** No regression in any watch. The target held at `#1` throughout, and the panel did not change
  once in 10 s.
- **The fight.** ENGAGE ALL engaged under WEAPONS_FREE, flew ORBIT round the drone (TRACKING, 0.4 m off the
  circle), moved at up to 1.5 m/s, and fired 98 energy volleys.
- **What still changed.** The View's alert strip changed 42 times in 41 s.
- **A second run of the same code, with alert rows sampled.** It counted 84 changes in 41 s and named the row:
  `WEAPON_OVERHEATED/WARNING`, on for about 32 ticks and off for 10 with each beam fire cycle. That is what D4
  holds.

**ADR-0096 D1–D4: 0 failures.**

| Watch | Visible changes | Regressions |
|---|---|---|
| locked | 0 in 10 s | 0 |
| engaged panel | 1 in 10 s | 0 |
| engaged View | 0 in 41 s | 0 |

- The panel's one change was the beam's first overheat warning appearing. It then held, as D4 means it to.
- ENGAGE ALL engaged under WEAPONS_FREE and flew ORBIT round the drone (TRACKING, 0.4 m off the circle).
- She moved at up to 1.5 m/s and fired 98 energy volleys.
- DISENGAGE stood it down.

**Clicking out, ADR-0096 D5 alone: 2 failures.**

- **After clicking out.** ENGAGE ALL fired on (112 → 121 → 121 → 129 volleys) and held off nothing. But one
  report read `COMPLETE` and one `autopilot=HOLD`.
- **Why.** Five seconds after the player's seat closed, her seat's copy of the player's analysis of the drone
  went `STALE`. She stood off for about seven seconds, then reacquired it with her own sensors and fought on.
  That is D6.
- **Coming back.** Coming back watched, and DISENGAGE stood it down.

**Clicking out, ADR-0096 D1–D6: 0 failures (22 checks).**

- **After clicking out.** Every report read ENGAGING, volleys rose 112 → 122 → 132 → 142, and the autopilot
  read ORBIT TRACKING throughout.
- **Coming back.** Coming back said `ENGAGE ALL has the controls` and it was still engaging.
- **DISENGAGE.** It ended it `DISENGAGED`, with no target ever lost to her sensors.
- **Not covered.** The watching seat is a new seat, so its own TARGET and LOCK boxes start empty. ENGAGE ALL's
  line at the head of the alert band says what it is doing (`engaging at 110 m, 0 done, 1 held`).
