# Endeavour collision baseline

[Investigation and plan](../../docs/design/collision-impact-investigation.md) ·
[Measurements by episode and ship](matrix.json) · [Reader](measure.py) ·
[Range](../../docs/collision-range.md)

These are recorded outcomes on the dedicated Minecraft 1.20.1 Fabric server with Valkyrien Skies
2.4.11 (configured KRUNCH_CLASSIC), Java 17.0.17, based on `develop` at `2b3aef32e`.
The range spawned the stock Endeavour with live systems and used the existing developer launch path.
A protocol player kept the area simulated. VS integrated the approach, impact and rebound. Gameplay
gates used their production defaults. The operator stood down each ship's shields, left polarization
off, and commanded idle before launch. Each ship started at 2,516,200 kg and 2,436 non-air cells.
The scripted forward command after the recording probes available propulsion. It bypasses station
access and measures allocated forward force. It cannot establish sustained control or crew survival.

## What broke

The pair flew bow to bow in space. Divide its closing speed by two for each ship. The 60 row tests
30 m/s **per ship**. The other two runs use a fixed 45 × 37 × 16 m stone obstacle. Wall is in space
for exact-speed comparisons. Cliff is in the overworld with gravity and drag. It is a controlled
mountain face analogue. At 2 m/s on the cliff the ship also slipped downward at 9.91 m/s. The wall
control has negligible tangential motion. Neither is an authorized dock or a vertical gear landing.

| Test | Launch m/s | Closing m/s | Normal | Generated | Spent | Shock | Pending | Destroyed | Depth | Struck / disabled |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| pair | 2 | 2.000 | 2.516 | 2.516 | 2.480 | 0.000 | 0.036 | 0 | 0 | 2 / 0 |
| pair | 5 | 5.000 | 15.724 | 15.724 | 6.400 | 0.000 | 9.324 | 2 | 1 | 2 / 2 |
| pair | 10 | 10.000 | 62.895 | 62.895 | 6.400 | 0.000 | 56.495 | 2 | 1 | 2 / 2 |
| pair | 30 | 30.000 | 566.052 | 566.052 | 6.400 | 0.000 | 559.652 | 2 | 1 | 2 / 2 |
| pair | 50 | 50.000 | 1,572.367 | 1,572.367 | 6.400 | 0.000 | 1,565.967 | 2 | 1 | 2 / 2 |
| pair | 60 | 60.000 | 2,264.209 | 2,264.209 | 6.400 | 0.000 | 2,257.809 | 2 | 1 | 2 / 2 |
| pair | 100 | 100.000 | 6,289.469 | 6,289.469 | 6.400 | 0.000 | 6,283.069 | 2 | 1 | 2 / 2 |
| pair | 300 | 300.000 | 56,605.225 | 56,605.225 | 6.400 | 0.000 | 56,598.825 | 2 | 1 | 2 / 2 |
| wall | 2 | 2.000 | 5.031 | 5.031 | 3.200 | 0.000 | 1.831 | 2 | 1 | 2 / 2 |
| wall | 5 | 5.000 | 31.442 | 31.442 | 3.200 | 0.000 | 28.242 | 2 | 1 | 2 / 2 |
| wall | 10 | 10.000 | 125.770 | 125.770 | 5.486 | 2.286 | 120.284 | 2 | 1 | 5 / 2 |
| wall | 30 | 30.000 | 1,131.926 | 1,131.926 | 25.771 | 22.571 | 1,106.154 | 2 | 1 | 8 / 2 |
| wall | 50 | 50.000 | 3,144.238 | 3,144.238 | 40.533 | 37.333 | 3,103.705 | 2 | 1 | 10 / 2 |
| wall | 100 | 100.000 | 12,576.950 | 12,576.950 | 40.533 | 37.333 | 12,536.417 | 2 | 1 | 10 / 2 |
| wall | 300 | 300.000 | 113,192.554 | 113,192.554 | 40.533 | 37.333 | 99,959.467 | 2 | 1 | 10 / 2 |
| cliff | 2 | 1.996 | 4.987 | 10.086 | 3.200 | 0.000 | 6.886 | 2 | 1 | 2 / 2 |
| cliff | 5 | 4.957 | 30.348 | 42.929 | 3.200 | 0.000 | 39.729 | 2 | 1 | 2 / 2 |
| cliff | 10 | 9.876 | 120.401 | 134.006 | 5.867 | 2.667 | 128.140 | 2 | 1 | 4 / 2 |
| cliff | 30 | 29.418 | 1,069.329 | 1,086.341 | 24.819 | 21.619 | 1,061.522 | 2 | 1 | 8 / 2 |
| cliff | 50 | 48.597 | 2,921.396 | 2,937.545 | 40.533 | 37.333 | 2,897.012 | 2 | 1 | 10 / 2 |
| cliff | 100 | 95.202 | 11,243.608 | 11,259.143 | 40.533 | 37.333 | 11,218.609 | 2 | 1 | 10 / 2 |
| cliff | 300 | 287.177 | 102,079.953 | 102,079.953 | 40.533 | 37.333 | 99,959.467 | 2 | 1 | 10 / 2 |

Energy columns are MJ for the whole episode. *Normal* is the selected, pre-impact effective-mass
solve. *Generated* includes any separate sliding admission before caps. *Spent* includes shock.
*Pending* is the balance after separation at inspection. The remainder is explicit cap release
(13,192.554 MJ at wall 300 and 2,079.953 MJ at cliff 300), subject to table rounding. All reservations
settled. The full integer totals are in the JSON. These live solves say `IDEAL_ONLY`. Neither the
solver estimate nor the ledger is a measurement of irreversible deformation. The JSON includes
measured pre/post axial velocity, translational kinetic energy, response steps and final spin.

Counts are **per ship**. Depth is one-based from the original forward extent to the deepest destroyed
cell. Struck includes disabled components. Partial integrity loss does not count as destruction.
A stable containment field occupied each pair of openings. In the 30 m/s cliff trace, four conduits
fell to 93 health, one to 96, and one shield emitter to 99. At higher speeds the shock path reached
its eight-strike limit. The front still stopped in one committed slice. A ship that reports 375
component records may have two with zero health. The intact power network and forward allocation
survived even at the highest speeds. These tests do not assert that the ship was steerable through
the observed spin. The forward-axis sample was 10 MN for each participant at all requested speeds.
The extra 2 m/s pair test read 9.43 MN per side. In that test the forward probe itself brought
the ships back into contact at 7.8 m/s after the recording and flight readings. That later episode
(`ce-1-9` in the client log) is excluded from the first-impact totals.

## What the client received

[Five silent clips](impact-comparison.mp4) · [Client audio and particle log](client.log.txt)

The second pass used a spectator client on Xvfb with software rendering and null audio output.
Clips are real-time excerpts at a capture rate of 15 fps, with the window border cropped and
measurements added from that pass. The space footage has raised gamma for visibility. The renderer can repeat frames. The audio log records sound
submissions. No pilot was aboard to measure private camera shake. The wall, pair and cliff episodes
use the same ship physics and damage code as the protocol-only runs. The 30 m/s cliff repeat closed
at 29.398 m/s, slightly slower than the table sample. The sound and particle lines show episode
numbers 1 (wall), 2–8 (pairs in command order), 9 (recontact), and 10 (cliff).

## Reproduction

Run each command from the repository root with exclusive use of Gradle outputs. The script uses
a disposable world and restores the original configuration. The measurements are one clean sample
per row, with some independent repeats. Increase `COLLISION_REPEATS` for variance studies.

```bash
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh c2-hull-endeavour-30
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh endeavour-pair-{300,30} endeavour-cliff-{30,100,300,50,10,5,2} endeavour-wall-{30,300}
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh endeavour-wall-{5,10,50,100,2} endeavour-pair-{5,10,50,60,100,2}
```

The table combines the second command's eleven runs, five wall controls from the third command,
and six pair cases from the filmed repeat below. Epoch and ship identifiers are local to one server.
The camera repeat includes its own 30 m/s wall, pair and cliff checks. Their readings are independent.

```bash
ALSOFT_DRIVERS=null LIBGL_ALWAYS_SOFTWARE=1 LP_NUM_THREADS=2 COLLISION_CLIENT=1 COLLISION_VIDEO=1 COLLISION_REPEATS=1 scripts/collision-range-smoke.sh endeavour-wall-30 endeavour-pair-{30,5,10,50,60,100,2} endeavour-cliff-30
```

The new cases save a feasibility manifest and `endeavour-<run>.json` in
`build/reports/runtime/collision-range`. Run the reader separately with
`python3 verification/endeavour-collisions/measure.py <manifest-path> --check`. Use the manifest
label and actual witness geometry. The generic recorder calls a coordinate launch “miss” even
when the terrain witness is valid. The reader checks shield stand-down, completion, dropped records,
physics continuity, world normal, measured closing speed, opponent, ledger balance and agreement with
commits. It reports cliff speeds deviating by over 2% as warnings. The 50, 100 and 300 launches did
so. This check tests the quality of the measurements. It does not pass judgment on destruction.

Early setup failures were diagnostic only. Gravity interfered with the original cliff launches,
so the final launch stages at altitude in the velocity command. With the short 300 m/s approach
the tracker saw load freeze and initial overlap, then a 0.001 m/s scrape with the wrong normal.
The longer approach produced an axial 300 m/s witness. A wall left by vanilla fill intercepted a
later pair during a repeat series. The fixture registry could not clear it. The script now clears
its stone explicitly, and the reader rejects terrain impacts during a pair test. Only confirmed
hits against the intended target count here.


## Verification on Linux

The following focused checks passed. The Java selection covers 217 domain, 81 model and 20 fake
adapter tests. The Python suites cover 24 existing checks and three new reader checks. The audio
judge here checks the existing audio fixture separately from the new spectator log.

```bash
./gradlew --no-daemon --console=plain checkFormat checkArchitectureSources checkArchitectureBytecode \
  :voidcraft-domain:test --tests 'dev.voidcraft.domain.collision.*' \
  :voidcraft-model:test --tests 'dev.voidcraft.model.collision.*' \
  :voidcraft-adapter-fake:test --tests '*CrashDriverIntegrationTest'
./gradlew --no-daemon --console=plain downloadAssets
python3 -m unittest discover -s scripts -p 'test_collision*.py'
python3 -m unittest discover -s verification/endeavour-collisions
python3 scripts/collision-audio-judge.py verification/collision-audio/client.log.txt
git diff --check
```
