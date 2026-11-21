# Collision witness verification for #645

The live source commit was `a5f5c03c67abea0e3131a4c5ee31538a26215d7f`. The range ran on a Linux x86-64
container with two CPU cores of quota on an AMD EPYC 9V45 and OpenJDK 17.0.17. The server booted with the
pinned Valkyrien Skies 2.4.11 and the Classic configuration recorded in `environment.json`. The A2 fixtures used
a 300 m/s configuration cap. Each supported-speed row ran once with two free physics ships or a three-block
stone wall. The load freeze elapsed before launch.

```sh
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh a2-wall a2-ships a2-thin a2-ground a2-timescale \
    drop rest miss speed5 speed10 speed30 speed100 speed300 commands
scripts/dedicated-server-smoke.sh
```

The combined range passed 175 assertions. The 10,000-tick A6 rest trace recorded 29,978 non-damaging
rest results, zero validated contacts and zero witness-ring drops. Its game-thread P3 p95 was 0.593 ms.
The two-ship A6 near miss also produced zero validated contacts. The dedicated server booted, saved
and stopped on a console command.

| Commanded closing speed (m/s) | Three-cell wall | Second physics ship | One-cell wall |
|---:|---:|---:|---:|
| 10 | 1/1 | 1/1 | 1/1 |
| 30 | 1/1 | 1/1 | 1/1 |
| 100 | 1/1 | 1/1 | Refused |
| 300 | 1/1 | 1/1 | Beyond measured limit |
| 1,000 | Refused | Refused | Beyond measured limit |

A supported entry counts one run with a validated witness on the authored contact plane. The judge uses a
0.0001 m position tolerance and a 0.0001 world-normal vector tolerance. The wall-plane and normal errors were
zero at the logged precision. The two-ship position error was at most 2.238e-8 m and the world-normal vector
error was at most 6.2e-20. The pure geometry tests at x = z = 0, 40,000, 2,000,000 and 29,999,000 measured
zero absolute position and normal errors to the printed precision on an axis-aligned fixture with a 2e-7
tolerance. Separate tests cover first contact of opposing hulls, an analytically located rotating tip, a
glancing pass, and a 7-by-7 plate with 49 face contacts. The live ground drop's three measured patches
were within 4.977e-8 m of the pad's y = 81 plane and had the exact upward world normal.

The remaining columns in the table below apply to the full recordings, including steps away from the contact.
P3 and capture timings include the collision work on the game and physics threads respectively. Capture timing
covers the new sample collection in the existing callback. The 1,000 m/s wall run experienced an overrun
after the unsupported strike. The timescale case used ships in two dimensions and confirmed that overrun
discards the incomplete batch. It has no accepted physics capture samples.

case | runs | validated patches | max pairs/tests/cells | ring max/drops | P3 p95 (ms) | capture p95 (us)
---|---:|---:|---:|---:|---:|---:
a2-wall-10 | 1 | 28 | 3/36/60 | 3/0 | 0.699 | 9.245
a2-wall-30 | 1 | 28 | 3/28/32 | 3/0 | 0.218 | 3.124
a2-wall-100 | 1 | 28 | 3/224/160 | 3/0 | 1.051 | 4.857
a2-wall-300 | 1 | 28 | 7/504/288 | 7/0 | 0.150 | 5.909
a2-wall-1000 | 1 | 0 | 19/1260/1120 | 32/34 | 29.020 | 86.280
a2-ships-10 | 1 | 20 | 9/57/42 | 3/0 | 0.375 | 6.889
a2-ships-30 | 1 | 7 | 9/57/42 | 4/0 | 0.275 | 3.565
a2-ships-100 | 1 | 7 | 9/152/70 | 3/0 | 0.147 | 1.543
a2-ships-300 | 1 | 7 | 12/760/196 | 6/0 | 0.437 | 3.125
a2-ships-1000 | 1 | 0 | 0/0/0 | 31/0 | 0.136 | 4.485
a2-thin-10 | 1 | 28 | 3/28/32 | 3/0 | 0.061 | 1.453
a2-thin-30 | 1 | 28 | 3/28/32 | 3/0 | 0.056 | 1.494
a2-thin-100 | 1 | 0 | 3/168/192 | 3/0 | 0.416 | 1.764
a2-ground-drop | 1 | 3 | 5/980/1088 | 5/0 | 4.706 | 3.936
a2-ground-rest | 1 | 0 | 3/588/704 | 3/0 | 3.792 | 2.214
a2-timescale | 1 | 0 | 0/0/0 | 32/336 | 0.007 | 0.000

Each `a2-*.jsonl.gz` archive holds an unmodified recording with world and model witness geometry, both
physics participants where applicable, refusal counters, and the raw kinematics. The witness's impulse estimate
is the body's change in momentum across the response window after removing known linear acceleration.
Valkyrien Skies exposes no per-contact impulse on the pinned backend.

The independent review reproduced false contacts when a reported response was physically unable to reach the
contact plane. It also identified overcounted face tangencies, delayed responses, participant readiness and
support-cache lifecycle problems. The fake-adapter tests cover the false-contact cases, stale actuator and
motion generations, missing terrain, gaps, overflow and a distant overspeed ship. The live range's
duplicate-response check fails on the pre-fix 300 m/s trace and passes on this revision.

## Build, client and capital fixtures

```sh
./gradlew build capitalScenarioTest --tests '*CollisionWitnessHullPerformanceTest'
scripts/client-smoke.sh
```

The build, source and bytecode architecture checks, format gate, all four named hull tests, and the client
rendering smoke passed. The client used Xvfb and Mesa software rendering. Audio was unavailable on this host.
A Linux child subreaper reaped orphaned test subprocesses in this container.

The in-process hull tests used generated hull occupancy with the production surface index and contact tracker.
Each profile produced a validated contact in all 600 repeated three-step batches. Each batch tested two
candidate pairs, ran two voxel sweeps, read ten local cells and read zero additional hull sections.
The ring held three of its 32 slots with zero drops. Allocation is the game thread's reported allocated bytes.

| Hull | Blocks | Hull sections ready | Game p95 (µs) | Allocated per batch p95 (bytes) | Ring offer p95 (µs) |
|---|---:|---:|---:|---:|---:|
| Endeavour | 2,374 | 8/8 | 15.45 | 18,776 | 0.34 |
| Strake | 10,791 | 28/28 | 38.87 | 25,912 | 0.40 |
| Tempest | 243,709 | 160/1,020 | 57.71 | 30,392 | 0.41 |
| Cosco | 1,180,244 | 320/5,940 | 30.45 | 21,136 | 0.41 |

The in-process ring measurement uses prebuilt frames. Backend capture timings come from the live table above.
