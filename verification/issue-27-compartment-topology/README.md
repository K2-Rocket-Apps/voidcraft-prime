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

Incremental results must equal the oracle fingerprint — member partition,
per-compartment volume/boundary/breach aggregates, and conducting connections —
after every fixture and after randomized solid/air/door/vent/breach/bulkhead
edit storms, including storms that cross implicit interior regions and move the
stored-region box, and edits that land while a bounded repair is in flight.

The gate is mutation-tested: seeded defects in neighbour-region seeding,
exterior dissolution, boundary-face counting, and breach flagging each break
the committed suite. The differential storms also caught three real defects
before they ever passed — batched new air mistaken for vacuum, a stale
connection kept when a different-kind connector replaced its endpoint air, and
a full rebuild that forgot to invalidate connections beside dissolved rooms —
and independent review found a fourth (a phantom vacuum compartment left
behind when a batch shrank the stored-region box past an implicit region),
which is now fixed and pinned by two regression tests.

## Committed instrument run (2026-08-23, post-review remediation)

Host: Linux 4 vCPU KVM (Xeon @ 2.10GHz), 15 GiB, Ubuntu 24.04.4, Gradle
toolchain JDK 17.0.19. Visit counts are the comparable metric and include
publication work; wall-clock comparisons pay JIT and GC noise on this host.
Retained bytes are structural estimates, not heap measurements; allocation is
per-edit thread-allocated bytes.

| Workload | Result |
|---|---|
| One wall block in a 7,448-cell hall | region **594** visits, frontier 17,703, oracle 31,295 |
| Worst-case corridor split (320 cells) | region **596**, frontier 10,036, oracle 19,268 |
| Door cycle, 31 repeats, both engines | visits p50=p95=p99=**5**; ns p50 0.06–0.07 ms |
| 324-cell catastrophic breach | both engines **1,298** visits (connection work), oracle 42,868 |
| Idle mega lattice, 10,000 unconditional pumps | **0** visits, ≤1.1 ms total, both engines |
| Checkerboard, 40 random toggles | region 46,330 visits, frontier 52,721; oracle-equal |
| Nested-cavity shell edit (open + reseal) | region **1,234** visits, frontier 17,675 |
| ship-patrol rebuild (30 compartments) | region 12,775 visits / 17.0 KB est.; frontier 37,002 / 27.0 KB; oracle 19,124 |
| ship-capital rebuild (300 compartments) | region 79,226 / 114.8 KB; frontier 278,650 / 208.3 KB; oracle 105,263 |
| ship-mega rebuild (1,200 compartments) | region 280,906 / 416.3 KB; frontier 1,049,407 / 710.4 KB; oracle 356,339 |
| Mega snapshot (shallow region-map copy) | p50 27.6 µs, p95 70.2 µs at 252 regions |
| Per-edit percentiles, capital lattice | region p50 4,162 visits / 1.58 MB alloc; frontier p50 1,424 / 0.36 MB |
| Per-edit percentiles, mega lattice | region p50 3,870 / p95 9,148; frontier p50 1,568 / p95 1,744 |
| Damage burst, 2,000 edits over 50 pumps | region 539,584 visits, frontier 1,453,304; both settle in **0** extra pumps; oracle-equal |
| Async capital job (snapshot rebuild, wall) | 7.2 ms, 300 compartments |

Both cost profiles are real and recorded: the frontier engine is cheaper for a
single-cell edit inside a small room (its repair is the room; the region
engine's unit is a 512-cell region plus a graph walk and republication), while
the region engine wins everything scale-sensitive — large rooms (30x on the
hall), splits, nested cavities (14x), full rebuilds (3.7x at mega), retained
bytes (1.7x), and sustained damage bursts (2.7x) — which is why it is the
selected algorithm and the frontier engine is the fallback. Per-tier per-edit
allocation favours the frontier engine for the same reason; the region
engine's publication map copies are the named optimisation headroom.

Async publication continues the live id lineage: workers are seeded with the
last published view and the live engine's mint watermark, and a scheduler test
pins that ids survive an async publish and the next live one.

See `evidence/harness-host-a.json`. Independent review and disposition live in
`review/`.
