# Transporter tour: ship to ship from a real client

`capture.sh` is the real-client check of the transporter's ship-to-ship transport: ADR-0152 Amendment 4 (moving
ships), Amendment 17 (the dissolve and the beam) and Amendment 24 (the SHIPS tab offers what her sensors hold). It
runs a development client with its integrated server under Xvfb, films it, and judges each beat from the client's own
log (`TRANSPORTERTOUR` lines).

```
verification/transporter-tour/capture.sh [out-dir]      # needs JDK 17, Xvfb and ffmpeg
TRANSPORTER_TOUR_TIMEOUT=2400 TRANSPORTER_TOUR_DISPLAY=:89
```

`TRANSPORTER_TOUR_REAL_DISPLAY=1` uses this machine's own `$DISPLAY` (a real GPU) instead of starting Xvfb, and
`TRANSPORTER_TOUR_MODS=<dir>` puts that directory's mod jars (Sodium, Iris) in `run/mods` for the run and takes them
out again. Each run prints frame-time percentiles (`info` lines) for three windows: before the console, with the console
open, and from the second ENERGIZE to arrival. They are recorded, not judged: under Xvfb they measure software
rendering.

It copies `TransporterTour.java.txt` into the client source tree for one run, and takes it out again on exit, as the
other tours do. Run nothing else under Gradle meanwhile: it shares the build outputs.

## What it does, as a player would

1. Creates a superflat creative world and types `/voidcraftdev space go`.
2. Types `/voidcraftdev ship spawn endeavour`, then `/voidcraftdev ship spawn strake` off her bow, in front of her
   search arrays. The survey puts the Strake's near end 24 blocks past the point asked for, so her nearer rooms stand
   inside the 124 m in which a LIGHT core's lock on a landing site is stable (no emitter over a site, plan section
   10.5).
3. Stands at the Endeavour's Transporter Operations console and right-clicks it.
4. Waits for the Strake to appear on the SHIPS tab as a choosable FRIENDLY row. Her sensors must hold her first.
5. Clicks her contact on the hologram's ring round the ship (the SHIPS row is the fallback), then the row if she is
   not chosen yet. The Strake's factory fit-out gives her pads, so the console chooses one; a ship without pads gets
   the green landing marker nearest our pad clicked instead. Presses LOCK and waits for LOCKED.
6. Presses ENERGIZE SELF, closes the console and steps onto the source pad the console names, as a lone crew member
   does.
7. If she did not beam, goes back to the console and reads why. Her own raised shield face blocks the beam on the way
   out (plan section 12.3, `SHIELD_BLOCKED_SOURCE`), and the Strake's on the way in. She clicks REQUEST WINDOW while
   the hologram's shield-path line shows a face shut: each press opens the next face (her own at once, a friendly
   ship's by its policy, 10 s each). She then presses ENERGIZE SELF again and steps onto the pad within them.
8. Waits until the client sees the player inside the Strake's world box.

## What it checks

| Check | From |
|---|---|
| The player was in `voidcraft:space` | the position line |
| An Endeavour and a Strake were spawned and reached the client | the find lines |
| Right-clicking the console opened `TransporterConsoleScreen` | the open line |
| Her sensors put the Strake on the SHIPS tab, choosable | `reached the Strake on the SHIPS tab` |
| Clicking her contact on the hologram's ring chose her | the `view ring` line's target |
| She arrived in the hologram over 0.6 s rather than cutting to her: its zoom came in to framed | the `arrival` lines |
| Clicking her row chose her | the `view chosen` line's target |
| A landing place on her was chosen: her pad (her fit-out has them), or the nearest green landing site | the `landing on her pad` or `markers` line |
| LOCK reached LOCKED | `reached LOCKED` |
| The console's guide (Amendment 27) showed where to, then lock, then energize | the `guide` lines |
| Before the first ENERGIZE the guide named the shut shield face | the `guide locked` line |
| A first ENERGIZE that did not beam named its reason | the `view refused` line's fault |
| After a shield refusal, REQUEST WINDOW opened every face the beam crosses | the last `path` line |
| ENERGIZE SELF beamed the player aboard the Strake | `reached aboard the Strake` |
| No line of the console's text drawn over another; every tab label whole | the `audit` lines (the screen's own record of its text) |
| Every frame was taken, and the run was filmed | the PNGs and the MP4 |

## What it does not prove

- Software rendering under Xvfb: no frame time is recorded and no GPU is used. Sodium, Iris and shader packs are not
  in the run.
- One player: the bystander's view, a second client and a dedicated server are not covered here.
- Ships at rest: neither ship is flown during the beam.
- It judges arrival from the client's own view of where the player stands, not from the server's journal.

## Last run (2026-11-07, 20/20)

The twelfth run passed every check, including Amendment 27's workflow guide:

- **The guide's steps.** It walked WHERE TO (`select`), then LOCK, then ENERGIZE.
- **The shut shield face.** At LOCK (`lock_window`) and again before the first ENERGIZE (`window`), it named the shut
  shield face that later refused the beam.

The tenth run (18/18) passed every check then in place:

- **The hologram's ring.** Clicking the Strake's contact on the ring chose her (`target=2`) before her SHIPS row was
  touched.
- **Her arrival in the view.** The hologram's zoom came in from farther out to framed instead of cutting to her:
  1.00 → 0.66 → 0.82 → 0.95 → 1.00, sampled every two ticks under software rendering.
- **The earlier checks.** Everything below still held.

The ninth run sampled the zoom too late (after a 20-tick wait) and saw only 1.00: that was the tour's timing, not the
camera's.

The seventh run (16/16) passed every check then in place, the console's text audit included. The sixth, before the hover tooltip, passed
16/16 as well. A seeded run against the console screen as it was before the layout fix failed both audit checks: the
PLANETS label overlapped `[LIST]` in four frames, and all seven tab labels were cut.

The fifth run (14/14, before the audit existed) was the first to pass. The first four runs found three bugs and two gaps in the harness:

1. **Judge false passes (fixed).** The first judge matched substrings, so "not reached LOCKED" passed as "reached LOCKED".
   Judged by whole lines, that run was 9/11.
2. **A lock that never stabilised (fixed in the mod).** It sat at LOCKING (53%) with no fault, 180 m out. Range was
   counted twice (ADR-0152 Amendment 26), and the console now says why a lock under 75% waits.
3. **Harness gaps (fixed in the tour).** The Strake's factory fit-out gives her pads, so the console lands on one;
   and the server checks that the operator stands on the *source* pad, which the tour now reads from the console.
4. **Her own raised shields blocked the beam on the way out (correct, plan section 12.3).** The console named it:
   "Our shields block the beam", with REQUEST WINDOW beside it. One press opens one face. The Endeavour's face opened
   at once; the next ENERGIZE was refused at the Strake's face, so the tour presses again while the hologram's
   shield-path line shows a face shut.

In the passing run the lock was 93% at 122 m, on the Strake's pad 1 of 2. The first ENERGIZE was refused
`SHIELD_BLOCKED_SOURCE`. Two REQUEST WINDOW presses opened both faces (`path exit=0 open=true entry=1 open=true`). The
second ENERGIZE SELF beamed the player aboard the Strake, six seconds after the press.

Kept in `captures/`:

- `11-ships-tab`: the SHIPS tab with her own ship and the Strake as `FRIENDLY BRG 180 110 m`;
- `13-locked`: the Strake chosen and LOCKED;
- `17-refused`: the shield refusal and REQUEST WINDOW;
- `20-arrived`: standing on the Strake's pad.

The fifth run's frames showed console layout defects at 1280x720, fixed since:

- the left panel's tab labels were cut to their first letters ("S… P… C… L…"), and its hint was truncated: the tabs
  now take their labels' widths and wrap, and the hint wraps;
- the hologram's header row drew the PLANETS label under the LIST key: the label now ends before the key;
- with nothing chosen the sequence card read "To this ship, pad 0 0 m": it now reads "No destination chosen".

Two lines are still cut to fit at that size, the hologram's keys and the PLANETS label. They are shown whole under the
pointer.

A lone crew member learns that their own shields block the beam only after the five-second countdown. Before then,
the only sign is the hologram's shield-path line.
