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

Not yet recorded: the first run's checks, overhead table and replay comparison are added here when it completes.

## What it does not prove

- Determinism. The replay runs in the same world straight after the recording; a matched chain shows the steps
  reproduce the outcome there, nothing more.
- Frame times are software rendering under Xvfb in a container; they compare off, Normal and Detailed with each other
  only.
- Multiplayer reproduction, world snapshots and ship-state restoration (phase 4) are not built.
