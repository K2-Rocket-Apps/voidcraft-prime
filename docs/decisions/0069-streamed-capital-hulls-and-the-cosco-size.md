# ADR-0069: Streamed capital hulls, section reads, tiered topology, and the USS Cosco's size

- **Status:** **Accepted** for the infrastructure (D1–D5). D6, the Cosco's size, is **provisional**:
  it is chosen from a probe hull's live measurements, and the binding check is a live run of the real
  Cosco, which has not been made yet.
- **Decision date:** 2026-09-28
- **Owning issues:** [#270](https://github.com/CrazyMan28/voidcraft-prime/issues/270) (scale
  infrastructure, commit `c8d9b04`); its first consumer is
  [#279](https://github.com/CrazyMan28/voidcraft-prime/issues/279) (the USS Cosco generator).
- **Extends:** [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md) (its Mega tier
  made real), [ADR-0012](0012-incremental-power-network-topology.md) (tier budgets),
  [ADR-0058](0058-one-command-combat-scenarios.md) (scenario builds).
- **Verification:** `HullSourceTest`, `SectionReadParityTest`, `SectionReadDiscoveryTest`,
  `ScaleProbeScenarioTest`, `CoscoBuildScenarioTest` and the `cosco` package's static tests on every
  `./gradlew build`; `scripts/cosco-scale-probe.sh` live (the numbers below).

## Context

The owner asked for an "absurdly large" flagship — 500k to 1M+ blocks, "do not downscale because it
is difficult". Every one of these broke a hull of 250k blocks or more before Issue #270:

- a scenario committed a whole ship as one `BlockMutationPlan` in one tick, with ±48 blocks
  force-loaded round it;
- discovery and the atmosphere mirror walked the whole bounding box cell by cell at 4,096 cells a
  tick — about twenty minutes for a 900 × 450 × 250 box;
- power topology was capped at tier S (8,192 nodes plus edges) and compartment topology at 8,192
  occupied regions, so a big ship was never powered and never had rooms;
- the arena was at most 512 wide and 128 high.

A size could not be picked from intuition: it had to be measured, on this machine, with the engine
doing the work it does for a real ship.

## Decisions

### D1. A hull is a stream of sections, not a map

`HullSource` gives a hull's `bounds`, its occupied 16-cube `sections`, `fillSection(key, sink)` and
`blockCount`. `Blueprint.asSource()` keeps every existing hand-authored hull on the same path. A
generated hull (`ScaleProbeHull`, `CoscoHull`) paints one section on demand from a plan of a few
numbers per feature, so its memory is proportional to its features, not its blocks, and the same
section always yields the same blocks.

### D2. `ScenarioBuild.streamedShip`: force-load in slices, commit in slabs, watch progress

- The whole shipyard footprint is force-loaded in slices of at most 512 chunks, all or nothing, and
  released with the run. `FabricScenarioStage` refuses to hold more than **6,144** chunks at once, by
  name.
- Sections are committed keel-up as whole `BlockMutationPlan`s within a per-tick mutation budget
  (`-Dvoidcraft.scenario.buildMutationsPerTick`).
- Fitting and discovery are watched by a no-progress watchdog (`StepOutcome.PROGRESS`), not a fixed
  timeout, so a big ship that is still making progress is never failed for being big.

### D3. Ships are read a section at a time

`ShipBlockPort.readSection` answers a whole chunk section: all-air, or a palette plus indices. The
Valkyrien Skies adapter reads one chunk section per call; the fake world stores 16³ sections.
Discovery and the atmosphere mirror walk regions with it in exactly the per-cell x-y-z order, skip
empty sections and rows nothing can change, map each palette entry to its rule once, and spend their
budget on work done rather than cells visited. A structure change drops the mirror's section cache,
so no stale read wins. Ports without the capability keep the per-cell path.

### D4. Each ship gets the smallest topology tier its graph fits

Power and compartment topology schedulers choose ADR-0003's S, L or M budget per ship, with
hysteresis. Every existing patrol hull stays exactly tier S; a capital hull is no longer refused. A
job's snapshot is copied only when a job is actually needed.

### D5. Limits

Arena span 512 → 1,536 and height 128 → 320; the survey force-loads in slices; the in-process plate
claim is sized like a real shipyard claim.

### D6. The Cosco's size: about a million blocks

**The probe.** `/voidcraftdev scenario scaleprobe <kblocks>` builds `ScaleProbeHull` — the Cosco's
silhouette at a length calibrated to a block count, with a probe's density of decks, walls, lights,
conduit trunks, reactors, lift engines, mounts and emitters — through `streamedShip`, waits for
discovery, the mirror and both topologies, and logs `SCALEPROBE` lines. `scripts/cosco-scale-probe.sh`
drives it on a dedicated server with a real client that walks the hull's ends.

**Measured** on the development host (4 CPUs, 15 GB, no swap; a dedicated server at `-Xmx6G` and a
development client on the same machine), on the silhouette as committed in `c8d9b04`:

| Probe | Blocks | Length | Components | Discovery | Mirror classified | Compartments | Power graph | Idle tick p50 / p95 / p99 | Heap |
|---|---:|---:|---:|---:|---:|---:|---:|---|---:|
| 1,000k | 1,059,324 | 582 | 21,847 | 92 ticks | 1,409 ticks | published at tick 1,411, 8,868 regions | 36,599 of 65,536 (tier L) | 23.8 / **46.0** / 67.9 ms | 2.6 GB |
| 250k | — | — | — | — | — | — | — | p95 **53.8** ms | — |

The 250k run's p95 is *higher* than the 1M run's. With a client rendering on the same four cores, the
tick percentiles carry that much noise; the fair reading is that idle tick time did not grow with hull
size across this range, not that a bigger hull is faster.

**The rule** (from the plan): the largest size where the build settles in five minutes, no tick
exceeds ten seconds, idle p95 ≤ 50 ms, flying p95 ≤ 60 ms, reload ≤ 2 min, heap ≤ 6 GB, the ship stays
loaded everywhere aboard, every axis accelerates and stop completes. The 1M probe meets the idle-tick,
heap and settle terms above. **Flying p95, reload time, the load-distance walk, per-axis
acceleration and stop time are not in this record**: they were not captured in the numbers this ADR
was written from, and are not claimed.

**Decision.** The Cosco is sized for about a million blocks: `CoscoSpec.LENGTH = 520`, which the
generator turns into **1,179,928 blocks, 266 × 156 × 523**, 29 decks (`CoscoHullDimensionsTest` counts
her own output and holds her to 900k–1.2M). She is denser than the probe — real decks and rooms
rather than a grid — so the same block budget is a shorter ship.

**Why provisional.** She is 11% more blocks than the probe that was measured, and once the systems
pass (Issue #279, M5b) fits her, she carries more components than the probe's 21,847: a door component
for every one of her ~3,000 blast doors, and a conduit component for every conduit block. Tick cost
follows components and power nodes more than blocks. The binding check is a live run of the fitted
Cosco through the same script's measurements; if it misses the rule, `CoscoSpec.LENGTH` is the one
number to lower.

**The probe follows the final silhouette.** The Cosco generator reshaped the silhouette after these
measurements (a full-height rim band, a bridge module, an impulse deck, a blunter secondary hull), so
the probe was refitted: `lengthFor` is now blocks ≈ 216k × (length / 300)^2.61, and `scaleprobe 1000`
builds about 540 long and a million blocks again.

## Consequences

- A hull of a million blocks is built, discovered, classified and topologised without any per-tick
  whole-ship scan: every stage is budgeted and progress-watched.
- The size is one constant, measured rather than guessed, and the ADR says which measurements have not
  been taken yet.
- **Stated limits.** Valkyrien Skies' `shipLoadDistance` (128 m by default) is shorter than the ship;
  the live scripts set it, as `scripts/combat-scenario-smoke.sh` already does, and the mod never edits
  Valkyrien Skies' configuration.
