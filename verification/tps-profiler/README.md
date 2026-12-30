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
a separate client-only fixture, creates an isolated world, hides its window and captures a public
graph, settings preview, authorized systems, ships and a revoked view. Inspect the PNGs in the
reported run directory. The marker means the five captures completed, not visual acceptance.
The fixture is absent from the shipped mod.

## Fleet cost

One staged Endeavour plus three corvettes in the real scenario harness, with 60 warmup and
500 measured ticks per mode, rotating order every tick. Baseline uses no-op probes. Off includes
the sample ring without viewers. The other modes subscribe one viewer and encode live frames.
The lease clock advances by at least 50 ms per trial. Cost uses real elapsed nanoseconds. The
fixture asserts successful renewals, at least 25 frames and all 560 detail ticks accounted for,
including the final partial interval. This measures the harness's nested flight and damage
callbacks plus collection and encoding. It excludes the Fabric network, renderer, full bootstrap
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
