# Bug Recorder live verification (Issue #607, ADR-0159)

`scripts/bug-recorder-smoke.sh` runs a dedicated server (`-Dvoidcraft.devCommands=true`) and one real development
client under Xvfb (`:89`). `RecorderDriver.java.txt` is `verification/player-usability/PlayerDriver.java.txt` with four
verbs added (`rec open`, `rec type`, `rec status`, `frames`); it is copied into the client source tree for the run and
removed afterwards. Every recorder control is pressed through the Bug Recorder screen's own widget (`button <label>`
calls the widget's `onPress`), and every console action is a right-click (`useItemOn`) and a console button press
(`handleInventoryButtonClick`), as the player-usability run does.

`scripts/bug-recorder-judge.py` decides each assertion from the reports the client wrote, the client log and the
server log, and writes `build/reports/bug-recorder/checks.txt` and `overhead.txt`.

## What it records

1. **setup** (not recorded): a fixture plate (the second ship) with two generators, a conduit run, a beam mount and a
   Tactical console, built with `/setblock`; then `scenario sandbox ship endeavour`.
2. **off**: 400 ticks of frame times at the Endeavour's Tactical console and the server's whole tick (`space stats`),
   recording off.
3. **normal**: Start Recording; the same measurement while recording; the Endeavour's Tactical console (next target,
   W1, L1), her Helm (All Stop, Emergency Stop), the plate's Tactical console (W1 twice); expected and observed typed
   into the screen and Mark Bug; Stop; Copy Reproduction Steps; Export Full Bug Report ZIP.
4. **replay**: Replay Latest, which reads the exported `recording.json` back and plays it.
5. **detailed**: Recording Scope to Detailed, the measurement again, the Tactical presses, Stop and export.
6. **refused**: the player deopped; Start Recording must report the server's refusal.

## Results

Run on 2026-11-07 in a cloud container (Xvfb, software rendering, JDK 17), at the PR head plus the two fixes below.
Evidence: [`run-2026-11-07/`](run-2026-11-07/) (`checks.txt`, `overhead.txt`, the driver's `steps.txt`, and the three
reports the client wrote, without their ZIPs and logs).

**26 of 26 checks passed.** Seven console presses on two ships (the Endeavour's Tactical and Helm, the plate's
Tactical) were each joined to the console they reached, their submit and their drain; five fire results were
recorded; the replay pressed all seven again and its outcome chains matched on 13 of 13 actions; the Detailed scope
recorded 32 console data values; the deopped player was refused the server trace by name.

The recording caught something worth a look in its own right: on the Endeavour, Fire W1 was `drained REJECTED
COMPONENT_UNAVAILABLE` while the seat's fire result said `REFUSED OUT_OF_ARC`, and the replay reproduced exactly that.

| Window (400 ticks each) | Frame p50 / p95 / p99 / max (ms) | Server whole tick p50 / p95 / max (ms), ticks over 50 ms |
|---|---|---|
| off | 49.46 / 75.66 / 101.37 / 178.31 | 15.97 / 31.71 / 68.54, 3 |
| Normal | 42.40 / 58.55 / 70.10 / 94.22 | 12.96 / 21.86 / 38.02, 0 |
| Detailed | 44.38 / 59.55 / 69.44 / 78.00 | 12.49 / 22.16 / 31.52, 0 |

The off window runs first, straight after the ships were built, so it carries their chunk loading and is the slowest.
The comparison shows the recorder costs nothing that rises above this run's noise; it does not measure the recorder's
own cost, which `perf.json`'s `recorder_self_ms_total` does: 32.7 ms over the 92 s Normal recording, 16.7 ms over the
replay and 16.2 ms over the Detailed recording, well under a millisecond a second.

The first run (same day) passed 25 of 26: the Detailed scope recorded nothing, because the Tactical menu's one
synced slot did not change. Detailed now records every slot as a console opens. That run also counted Lumen's own
automatic `lumen_request` packets as steps; withheld payloads are no longer steps or replayed.

## What it does not prove

- Determinism. The replay runs in the same world straight after the recording; a matched chain shows the steps
  reproduce the outcome there, nothing more.
- Frame times are software rendering under Xvfb in a container; they compare off, Normal and Detailed with each other
  only.
- Multiplayer reproduction, world snapshots and ship-state restoration (phase 4) are not built.
