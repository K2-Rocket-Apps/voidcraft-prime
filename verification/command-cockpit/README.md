# Halcyon cockpit: real-client tour

`capture.sh` is the live evidence for ADR-0131 Amendment 1:

- the Halcyon's glazed, raised cockpit;
- the first-person screen HUD (`SeatScreenHud`) and its conformal targeting marks (`CockpitTargeting`);
- the world-space projections that stay in the cockpit;
- the boot, combat and shutdown sequences.

It runs a real development client with its integrated server under Xvfb, in `voidcraft:space`, against
`/voidcraftdev scenario solo`: the Halcyon and a shielded target drone 72 m off her bow. The whole run is filmed
(`cockpit.mp4`).

```
verification/command-cockpit/capture.sh [out-dir]                       # 1280x720, GUI scale 2
COCKPIT_SIZE=1920x1080 verification/command-cockpit/capture.sh [out-dir] # GUI scale 3
```

Needs JDK 17, Xvfb and ffmpeg. It copies `CockpitTour.java.txt` into the client source tree for the one run and takes
it out again. If a run is killed, `git checkout` the client bootstrap and delete `seat/CockpitTour.java` before the
next one.

## How each action happens

| Action | How |
|---|---|
| Starts the fight | `/voidcraftdev space go`, then `/voidcraftdev scenario solo` |
| Sits | Right-clicks the Conn seat (`useItemOn`), as a mouse click does |
| Designates, fires, changes mode, flies | The seat's own key bindings (`KeyMapping`), as a keyboard does |
| Under fire | The drone's own turret, plus one real `/voidcraftdev shield hit` off her nose per beat. That drains the forward face through the shield system and emits the committed impact the bubble and HUD draw. Command feedback is off while they land |
| Cuts the power | `/fill` removes her three cores and battery |
| Stands up | Holds Shift |

## Beats

| Shots | Beat |
|---|---|
| 01–04 | The Halcyon from outside: bow quarter, side, stern quarter, canopy |
| 05 | Behind the chair, in the cockpit |
| 06–10 | The boot, 0.1 to 1.4 s after sitting |
| 11–13 | Lit: ahead, the dash globe, the port canopy |
| 14–16 | Designate (Y), then the lock acquiring and locked. The tour waits up to 30 s for the seat's own lock report to say LOCKED |
| 17–18 | A salvo (left mouse) and its answer on the reticle |
| 19-0 to 19-3 | Under fire |
| 20–21 | POWER focus, then a sideways burn |
| 22–23 | Third person, behind and in front (Valkyrien Skies' mounted camera stands well off the hull) |
| 22c–22d | The seated chase view (V, ADR-0129 Amendment 2): behind her, then holding behind her through a yaw on the Helm's key, then V again back to the seat. Judged PASS/FAIL from the client's own camera; any FAIL fails the run |
| 24–25 | The plant cut. The tour waits for the systems report to say no generation and no capacity |
| 26–28 | Stand up: the fold, then standing |

Each step logs a `COCKPITTOUR` line. The `where ahead` line gives the camera's position and look direction in the
ship's own frame.

## What it does not prove

- **No frame times.** Xvfb renders in software, so the run says nothing about performance.
- **The target hologram is T1.** It is a class glyph sized by the disclosed size band, not the target's real hull,
  which is milestone M-E.
- **Third person is limited.** With a lit rig it is only Valkyrien Skies' mounted camera; the chase view (V) is the
  one camera behind the ship.
- **The chair model is interim** and waits on the owner's concept approval.

## Last run: the seated chase view, 2026-10-14

Branch `command/p1-seat-chase`, at 1280×720. Three runs, 33 shots each, every one ending `DONE`.

- **Runs 1 and 2: four of five chase checks passed.** The camera stood 47.7 m from the chair, detached, behind her
  bow, with the pilot seated and the screen HUD given way. A second V brought it back 0.8 m from the chair with the HUD.
  The turn check failed both times: her heading read 0.0 when sampled, 38 and then 104 ticks into the yaw, and -11.8
  and then -30.6 degrees 16 ticks later. The integrated server was more than 5 s behind the client under software
  rendering.
- **Run 3, at `3aa3e55`: five of five.** The tour waits until her heading has moved 5 degrees; it waited 34 ticks. The
  camera stayed exactly behind her through the turn (`heading -5.5 offBow 0.0`).

The frames are [`chase/22c-chase-view.png`](chase/22c-chase-view.png) and
[`chase/22d-chase-turning.png`](chase/22d-chase-turning.png).

## Run before

2026-10-14, branch `ccr-d2a5f69c-9le1yv`, at 1280×720 (runs 3–8) and at 1920×1080 (`COCKPIT_SIZE=1920x1080`).

Each run took 31 shots and ended `DONE`.

- **Live lock.** The drone was classified HOSTILE at 59 m and `locked=true`.
- **Salvo.** `fired=3 hit=3`.
- **Shield impacts.** Four impacts landed on her FORWARD region, with 320 energy absorbed each. SHD fell to 75% and
  the face collapsed (`SHIELDS COLLAPSED — FORWARD`).
- **Power failure.** It was reported within 3 ticks of the cut: the HUD showed POWER FAILURE, PWR 0/850 and the
  flicker.
- **Stand-up.** It was seen as the fold.
