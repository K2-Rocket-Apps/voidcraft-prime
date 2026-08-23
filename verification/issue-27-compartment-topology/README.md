# Issue #27 — Incremental compartment split/merge topology

Evidence for [Issue #27](https://github.com/CrazyMan28/voidcraft-prime/issues/27).
The decision record is
[ADR-0032](../../docs/decisions/0032-incremental-compartment-topology.md).

## What runs, and when

The semantics tests, the offline oracle, both incremental engines, the
randomized differential storms, the async/staleness/scheduler suites, and the
instrument-mode benchmarks run on **every** `./gradlew :voidcraft-domain:test`.
There is no live Minecraft or Valkyrien Skies matrix; this issue is a
cell-topology and thread-ownership decision.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.atmosphere.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.atmosphere.*'
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
./gradlew build
```

Absolute ADR-0003 tick budgets are **not** asserted. The host is
`harness-host-a` class (4 vCPU KVM). Only `ref-server` may claim a phase
budget.

## Algorithms

| Name | Class | Production? |
|---|---|---|
| Region-graph decomposition | `RegionGraphEngine` | yes, Issue #28 |
| Localized frontier flood repair | `FrontierFloodEngine` | viable alternative |
| Offline full flood fill | `FullFloodOracle` | tests only |

Incremental results must equal the oracle fingerprint — member partition plus
conducting connections — after every fixture and after randomized
solid/air/door/vent/breach/bulkhead edit storms, including edits that land
while a bounded repair is in flight. The gate was mutation-tested during
development: removing neighbour-region seeding and weakening exterior
dissolution each broke the suite, and the batched-edit storm caught a real
"pending air mistaken for vacuum" defect in the frontier engine before it ever
passed.

## Committed instrument run (2026-08-23)

Host: Linux 4 vCPU KVM (Xeon @ 2.10GHz), 15 GiB, Ubuntu 24.04.4, Gradle
toolchain JDK 17.0.19. Visit counts are the comparable metric; first-run
wall-clock comparisons pay JIT where noted, exactly as ADR-0012 recorded.

| Workload | Result |
|---|---|
| One wall block in a 7,448-cell hall | region 572 visits, frontier 17,700, oracle 31,295 |
| Worst-case corridor split (320 cells) | region 581 visits, frontier 10,026, oracle 19,268 |
| Door cycle, 31 repeats, nearest rank | visits p50=p95=p99=**3**; ns p50 0.14 ms, p99 0.85 ms |
| 324-cell catastrophic breach | both engines 972 visits (pure connection work), oracle 42,868 |
| Idle mega lattice, 10,000 pumps | **0** visits, 0.82 ms total |
| ship-patrol rebuild (30 compartments) | region 12,585 visits / 17.0 KB retained; frontier 36,818 / 27.0 KB; oracle 19,124 |
| ship-capital rebuild (300 compartments) | region 77,034 visits / 114.8 KB; frontier 276,485 / 208.3 KB; oracle 105,263 |
| ship-mega rebuild (1,200 compartments) | region 271,734 visits / 416.3 KB; frontier 1,040,337 / 710.4 KB; oracle 356,339 |
| Mega snapshot (shallow region-map copy) | p50 16.0 µs, p95 54.2 µs at 252 regions |
| Damage burst, 2,000 edits over 50 pumps | region 447,706 visits, frontier 1,391,241; both converged with **0** settle pumps; oracle fingerprint equal |
| Async capital job (snapshot rebuild) | 8.0 ms CPU, 300 compartments |

The patrol-tier wall-clock row is the JIT-payment case: the region engine ran
first and paid warm-up, so its nanoseconds exceed the frontier engine's there
while its visit count is 2.9x lower. Visits are the honest comparison.

See `evidence/harness-host-a.json`. Independent review and disposition live in
`review/`.
