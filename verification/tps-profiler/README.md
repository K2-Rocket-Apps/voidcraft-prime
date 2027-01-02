# Server tick profiler verification

The [user guide](../../docs/tps-profiler.md) defines the timing boundary and control paths.
Development started from develop at `0e26635ac` after the plan-only commit `778026b6f`.
The owner requested one feature PR. No matching open TPS issue was found.

## Test-first evidence

The focused loop used Java 17 javac, JUnit Platform and Gradle's local compiled classpath.
The isolated launcher and generated logs are intentionally outside source control. Run the
same test classes through Gradle using the commands below. Each row records the observed
failure before implementation, followed by the passing focused result.

| Slice | RED observation | GREEN |
| --- | --- | --- |
| 1 | TickHistory absent | 2 tests |
| 2 | WorkLedger, page view and attribution ports absent | 5 cumulative |
| 3 | ProfileWatch and versioned wire absent | 9 cumulative |
| 4 | ProfileSession absent | 10 cumulative |
| 5 | Missing observer installation on four fleet drivers | Four-vessel FleetScenario test passes |
| 6 | No timing at the composition root | TickCoverageTest passes |
| 7 | Eight regressions reproduced in rollover, stalls, depth, malformed rows, rate limits and publisher isolation | 16 focused |
| 8 | Fabric operator endpoint absent | 2 adapter policy tests |
| 9 | Missing history, layout and config | 19 focused |
| 10 | Missing generation, elapsed reporting span, selected and slow-solve timing | 19 focused |
| 11 | Client bootstrap did not register controls or HUD | 20 focused |
| 12 | No request correlation or per-interval peak identity | 22 focused |
| 13 | Settings cycle absent and five integration failures covering frozen age, cancellation, scope, callbacks and access | 29 focused |
| 14 | Duplicate lease renewal disabled detail and resumed integrated server received denial | 31 focused |
| 15 | Disabled sensor probe performed three lookups in a fleet tick | Zero disabled lookups in all three fleet reruns |
| 16 | Summary graph reserved five unused detail rows | New compact, graph and short-page placement tests pass |
| 17 | The key guard reported a duplicate GLFW unbound literal | Both unbound keys use Minecraft’s native unknown key and the unchanged key guard passes |
| 18 | Obfuscation inventory missed the new screen | Regenerated one keep rule, all 10 inventory, HUD and key checks passed |

The source guard includes every top-level timing label plus these nested batches and callbacks.
Shared work has no individual owner. Phase totals are an alternative view of the same time.

| Entry point | Assignment |
| --- | --- |
| `runStartTick` P0-P3 | Scheduling, lifecycle, persistence, ingest, topology, station queue, scenarios, AI, per-vessel demand, collisions and flight bind |
| `runEndTick` before the solve gate | Gravity, atmosphere, indicators, navigation, defense, space, seats and other always-on work |
| P4-P6 | Topology publication, power, thermal, environment, shields, weapons, atmosphere, warp, transporter, tractor and flight solve |
| P7-P8 | Observations, fire and launches, projectiles, collision and damage resolution, commit, repair and journal submission |
| P9-P10 and tail | Publisher families, physics frame, effects, planets, warp, collision range and relocation |
| FlightTickDriver, HelmSystem and PropulsionSystem | Existing per-ship ingest, bind, solve, commit and publish batches |
| DamageEngine | Active handle begin and refresh, recipient of each admitted resolution and commit |
| ShieldSystem and SensorSweep | Current handle at bind or crewed sweep |
| ProfileCallbacks | Existing END publishers for appearance, automation, hull fields, drones, match guard, map, power and transport |
| Uninstrumented work | Terrain snapshot, Fabric callbacks outside the meter, asynchronous solver, transport queues and waits outside named scopes |

## Reproduction

Run in a clean checkout. Use `gradlew.bat` on Windows. The test-only environment variable is
read exclusively by the fleet fixture.

```sh
./gradlew :voidcraft-diagnostics:test :voidcraft-contract:test
./gradlew :test --tests '*.profile.*' --tests '*ProfileAttributionTest'
VOIDCRAFT_TPS_BENCH=1 ./gradlew :test --tests '*ProfileAttributionTest' --rerun-tasks --info
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
./gradlew build
```

On Windows, run `.\verification\tps-profiler\smoke.ps1` from the repository root. This compiles
a separate client-only fixture, creates an isolated world with developer commands solely to stage
a four-vessel fleet and hides its window. It drives the overlay, its editor and the dashboard as a
viewer would, checks what they do and takes fifteen pictures. A failed check is kept until the end,
so one run shows every problem. `tps-pass.txt` in the run directory means every check passed and
every picture was taken. Looking at the pictures in its `screenshots` directory remains separate.
The fixture is absent from the shipped mod.

| Pictures | What they show | What is checked |
| --- | --- | --- |
| 01 | The overlay without access: the dial, the graph and why there is no more | No system or ship is sent |
| 02, 03 | The overlay with access at GUI scales 2 and 3 | The systems add up to Voidcraft's time and the parts to the tick, every ship has a name, the costliest system is first, VS2's time is measured |
| 04, 05, 14 | The editor, also at GUI scale 4 (which a 1280 by 800 window caps at 3) | Dragging, sizing and the switches act at once, Escape restores, Done saves to disk |
| 06, 07, 08 | Single systems instead of groups, no background, and only the dial with its shares | |
| 09 to 13 | The dashboard: systems, one group and one system of it, ships, steps, and a small window | As many ships are listed as are loaded, and no name twice |
| 15 | After the grant is removed | Systems and ships are cleared |

The test uses one local player and real server permission callbacks, first denied, then granted and
then revoked. It does not exercise two simultaneous dedicated-server clients.

## Fleet cost

One staged Endeavour plus three corvettes in the real scenario harness, with 60 warmup and
500 measured ticks per mode, rotating order every tick. Baseline uses no-op probes. Off includes
the sample ring without viewers. The other modes subscribe one viewer and encode live frames.
The lease clock advances by at least 50 ms per trial. Cost uses real elapsed nanoseconds. The
fixture asserts successful renewals, at least 25 frames and all 560 detail ticks accounted for,
including the final partial interval. This measures the harness's nested flight and damage
callbacks plus collection and encoding. The three repeat runs also attach the shield and
sensor probes. It excludes the Fabric network, renderer, full bootstrap
dispatch and external VS worker threads.

Initial run on Windows, AMD Ryzen 7 8845HS, Temurin 17.0.20.1, two active JVM processors, 750 MiB
heap, concurrent Gradle work. Wall times are microseconds. Bytes/tick are thread allocations.

| Mode | p50 | p95 | p99 | Max | Bytes/tick | Frame bytes × count |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Baseline | 2458 | 6665 | 9561 | 21143 | 218702 | 0 |
| Off | 2421 | 7601 | 11521 | 18461 | 218715 | 0 |
| Summary | 2544 | 7362 | 12188 | 27158 | 218917 | 114 × 27 |
| Detail | 2640 | 8191 | 13332 | 18229 | 218873 | 272 × 27 |

Total GC was 29 ms. Windows thread CPU quantization reported zero at p50 and 15,625 µs at
p95 in every mode. These data do not establish the proposed 0.10/0.50 ms p95 overhead targets.

### Repeated fleet runs

After stopping the integrated client and waiting for the other test worker to finish, three
separate JVMs each repeated the interleaved fixture. Every detail tick was verified, including
the 60 warmup ticks. Summary and detail frame counts were 27, 28 and 27 respectively.
Total GC times across all four modes per run were 32, 26 and 26 ms. CPU was again quantized
at zero and 15,625 µs for p50 and p95. Table entries give wall times in microseconds.

| Run | Mode | p50 | p95 | p99 | Max | B/tick |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| 1 | baseline | 1768 | 8100 | 17259 | 30857 | 213609 |
| 1 | off | 1831 | 8713 | 22004 | 32815 | 213824 |
| 1 | summary | 1785 | 6613 | 16949 | 34302 | 213930 |
| 1 | detail | 1776 | 10886 | 23308 | 72466 | 214091 |
| 2 | baseline | 2061 | 5367 | 7368 | 18728 | 212501 |
| 2 | off | 2017 | 5428 | 9967 | 24388 | 212715 |
| 2 | summary | 2025 | 6348 | 11374 | 19822 | 212829 |
| 2 | detail | 1965 | 4942 | 7438 | 10903 | 212977 |
| 3 | baseline | 2104 | 4495 | 6623 | 15325 | 218546 |
| 3 | off | 2095 | 4781 | 7798 | 9801 | 218788 |
| 3 | summary | 2116 | 4223 | 6626 | 30904 | 218896 |
| 3 | detail | 2145 | 4449 | 6637 | 12085 | 219035 |

Per-run p95 differences from baseline were +0.613, +0.061 and +0.286 ms off, −1.487, +0.981
and −0.272 ms summary, and +2.786, −0.425 and −0.046 ms detail. The medians fall below the
proposed summary/detail budgets. Individual outliers exceed them. The sign changes and noise
even in the off control make this insufficient evidence of a guaranteed p95 overhead bound.
These are staged fleet measurements. They do not cover sustained combat, idle and single-ship
loads, dedicated server network contention, or other players' hardware.
