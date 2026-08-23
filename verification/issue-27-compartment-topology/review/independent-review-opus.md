# Independent adversarial review — Issue #27, commit 1da5986

- **Reviewer:** Claude Opus (separate agent context, adversarial brief)
- **Reviewed:** commit `1da5986` on `claude/issue-27-127va3`, frozen working tree
- **Date:** 2026-08-23
- **Verdict as returned:** **BLOCKERS** — one blocking finding, five major, thirteen
  minor/notes. Every finding's remediation is recorded in
  [`review-disposition.md`](review-disposition.md); all fixes were re-verified by
  execution and the amended suite is the gate that now pins them.

The reviewer's report is archived below verbatim (HTML entities from the transport
un-escaped; two temporary probe-test sources it quotes inline are reproduced as
delivered).

---

## 1. VERDICT: BLOCKERS

| # | Severity | One-line |
|---|---|---|
| B1 | **BLOCKING** | `RegionGraphEngine` (the *selected production engine*) publishes a phantom compartment made of pure vacuum after a batch shrinks the stored-region box past an interior implicit region — reproduced twice, including through `CompartmentTopologyScheduler` with `dirty=false` |
| M1 | MAJOR | `CompartmentEngine.pump(visitBudget)` is not budget-bounded: measured 138,804 visits from `pump(1)`; 138,804 sync visits in one tier-S `pumpP4` against a declared 8,192 budget (16.9x). Contradicts ADR-0032 D4 and ADR-0012's explicitly rejected option |
| M2 | MAJOR | Every publication rebuilds the **whole ship's** connections/aggregates/lookup: 2.04 ms median per door toggle at 3,260 connections vs 4.2 us at 1 — while `visitCount()` reports `3` in both. Falsifies the ADR's "a publish touches only changed clusters" and the headline "door cycle p99 = 3 visits" |
| M3 | MAJOR | The Issue #29 aggregates (`boundaryFaces`, `breached`) are outside the correctness gate — two seeded defects leave the entire committed suite green |
| M4 | MAJOR | Compartment ids are **not** session-stable across an asynchronous publication (measured id-to-volume flip); D2/VISION claim they are |
| M5 | MAJOR | `verification/issue-27-compartment-topology/review/` is empty, but the README states the independent review lives there; the VISION roadmap box is already ticked |

Everything below MAJOR is listed in section 2. **All committed visit counts and byte
figures reproduced exactly** on this host — see section 4.

## 2. Findings (as returned)

### B1 — BLOCKING: phantom vacuum compartment when the stored-region box shrinks past an implicit region

Files: `RegionGraphEngine.java` (`implicitAssigned`, `seedNodes`/`addRegionSeeds`,
`commit`'s exterior + retire loops, `buildLookup`, `forEachMember`).

`implicitAssigned` and `records` entries for an *implicit* region (unstored, in-bounds,
all-air) are only cleared when the walk claims that region and finds it exterior. The
walk seeds from `seedRegions` plus their six neighbours, and `addRegionSeeds` skips any
region for which `bounds.contains(region)` is false. `recomputeLocal` only removes
`implicitAssigned` for regions that are in `locals` or in `grid.regions()` — an
implicit region is in neither. So when a **batch** of writes shrinks the stored-region
box far enough that a previously-interior implicit region falls *outside* the box,
nothing ever revisits it: the assignment, the `records` volume/boundary row, and the
lookup entry survive forever.

Result: the engine publishes a compartment of 512 cells sitting in open vacuum, with
`dirty=false` and `ownershipValid=true` — exactly the "solvable" state ADR-0032 D6
tells Issue #29 to flow gas through — and `lookup().compartmentAt(cell)` returns a
`CompartmentId` for a cell in open space. `FrontierFloodEngine` handles the same batch
correctly, so this is specific to the **chosen** engine.

Verified by two independent reproducers (engine-level and through the production
scheduler), both failing:

```
PROBE1 region-graph   engineRooms=1 oracleRooms=0 engineLookup(12,12,12)=Optional[compartment#1]
PROBE1 frontier-flood engineRooms=0 oracleRooms=0 engineLookup(12,12,12)=Optional.empty
PROBE9 after publishedRooms={compartment#1=CompartmentAggregates[volumeCells=512, boundaryFaces=384, breached=false]}
       oracleRooms=0 dirty=false lookup(12,12,12)=Optional[compartment#1]
```

Suggested fix: purge implicit assignments outside the box in `pumpPartition`, retire
their ids, and re-seed the surviving neighbours; add both reproducers as tests plus a
storm fixture that actually contains an enclosed implicit region and moves the box.

### M1 — MAJOR: `pump(visitBudget)` is not budget-bounded

`scanConnectors()` (every cell of every stored region) and
`clusterIndex.absorb(clusterDirty, grid)` both run to completion *before*
`visitBudget` is consulted. ADR-0012, which D4 says is mirrored "exactly", lists
"Close the rebuild scope in `onMutations` — Unbounded game-thread walk before the
visit budget" as a *rejected* option.

Measured (1,200-room lattice, 252 regions, both engines):

```
PROBE2 region-graph   pump(1)=138804 regions=252   (= 252*512 scan + 3260*3 cluster absorb)
PROBE2 frontier-flood pump(1)=138804 regions=252
PROBE10 tierS budget=8192 actualSyncVisits=138804 overshootFactor=16.94
```

Suggested fix: a resumable region cursor for the connector scan with the budget checked
between regions; bound the absorb; then either correct D4's prose or keep and enforce
it; add a `pump(n) <= n + oneUnit` test on a mega fixture immediately after `attach`.

### M2 — MAJOR: every publish is a whole-ship connection + aggregate + lookup rebuild, invisible to the visit metric

`rebuildView()` iterates every connector cluster on the ship, probing six faces per
cell; then clones every `records` row; then rebuilds the whole per-region lookup. None
of this is counted in `visits`. The ADR's rejected-options table says a publish
touches only changed clusters; that is not what the code does.

Measured (`RegionGraphEngine`, one door toggle, 201 repeats, median):

```
PROBE3 rooms=2    connections=1    reportedVisits=3 medianNs=4187
PROBE3 rooms=150  connections=365  reportedVisits=3 medianNs=309910
PROBE3 rooms=1200 connections=3260 reportedVisits=3 medianNs=2039123
```

So the flagship "door cycle costs p99 = 3 visits" is measured with a metric that
excludes ~2 ms of game-thread work per toggle on a mega ship. Suggested fix: keep
per-cluster published records and recompute only clusters that changed; keep
compartments/connections/lookup persistent; count the work in `visits`; correct the
headline everywhere it appears.

### M3 — MAJOR: `boundaryFaces` and `breached` — the Issue #29 contract — are outside the correctness gate

`CompartmentChecksum` encodes member groups and connections only. Verified by
mutation: `storedBoundary` returning `boundary + 1` leaves the suite green;
`breached` ignoring `open` leaves the suite green. (Two control mutations the suite
*does* catch confirmed the gate is otherwise real.) An aggregate-equivalence
comparison run across many extra storms found no live defect — a coverage hole, not a
second bug. Suggested fix: put volume/boundary/breached into the fingerprint or the
equivalence assertions.

### M4 — MAJOR: compartment ids are not session-stable across an asynchronous publication

The worker builds a fresh engine from the snapshot, minting ids from 1 in its own
anchor order; `pumpP4` publishes that view; the next live publication flips the ids
again. Measured:

```
PROBE11 submitted=1 publishedOnDrain=1
  liveBeforeAsync    = {1=9, 2=27, 3=27, 4=9}
  afterAsyncPublish  = {1=9, 2=9,  3=26, 4=27}
  afterLiveRepublish = {1=9, 2=26, 3=27, 4=9}
```

A pressure model keyed by id would teleport gas between rooms on any tick the async
path fires. Suggested fixes: reconcile worker results against live identities, seed
the job with live continuity, or drop the async publication path and document
anchor+volume as the only stable key — and correct D2/VISION accordingly.

### M5 — MAJOR: the review evidence the README points at does not exist

`review/` is tracked by nothing while the README says the review lives there; the
commit says `Closes #27` and VISION's box is ticked. AGENTS.md: "When a record demands
a review that did not happen, say so and name what the work was reviewed by."

### MINOR / NOTES

- N1 — retained-byte figures are estimates presented as measured; the region formula
  also omits votes, anchors, and map overhead. Say "estimated" or measure the heap.
- N2 — the idle benchmark guards its pump with `hasPendingWork()`, so zero pumps
  execute; the property holds (verified with unconditional pumps) but the shipped test
  does not exercise it.
- N3 — "8.0 ms CPU" is wall time; rename.
- N4 — `CompartmentTopologyFault.QUEUE_OVERLOAD` is documented but produced nowhere.
- N5 — the reload test restores the derived mirror via `fromSnapshot` rather than
  replaying authored blocks (replay verified correct by probe).
- N6 — queue overload is only tested against a hand-rolled executor; the real
  `ArrayBlockingQueue`/`AbortPolicy` path is never asserted.
- N7 — the "sparse storms across implicit regions and moving bounds" fixture stores
  all in-bounds regions: the storm contains no implicit regions at all. Part of why B1
  went undetected.
- N8 — `apply` rebuilds and re-validates the whole published view on every write
  (~45 us/write at 3,260 connections; ~90 ms of game-thread time across a 2,000-edit
  burst before any topology work).
- N9 — a stale completed job clears `state.inFlight` unconditionally, un-tracking a
  newer live job.
- N10 — a throwing job never reaches `completed`, leaving `inFlight` stuck forever
  (no try/finally in the pool executor).
- N11 — `dissolve`/`splitAfterRemoval`/`largest` dereference `records.get(id)` with no
  null check.
- N12 — `buildLookup` captures the live `cellComponent` array by reference while
  cloning `assigned` — safe today, latent hazard.
- N13 — no fairness cursor: with more dirty ships than the per-tick bound, the tail
  starves (inherited from the power scheduler).
- N14 — stale continuity votes on an EXTERIOR-assigned node could in principle revive
  a retired id (unfalsified after extensive storms; cheap hardening suggested).
- N15 — `Walk.claim` can re-parent a non-root mid-expansion (unfalsified; union roots
  only, defensively).

### On the oracle itself — no findings

Read line-by-line against D1/D2 and cross-checked by an independent brute-force
recount across all storms: internally consistent, consistent with the ADR, no
disagreement found.

### On repo-rule compliance — no findings beyond the above

`checkFormat`, both architecture checks, and the full build are clean; no engine type
appears in `model`/`domain`; thread annotations match the power scheduler; the oracle
in `src/main` mirrors accepted ADR-0012 precedent.

## 3. Acceptance-criteria audit (as returned)

| Issue #27 criterion | Verdict | Evidence |
|---|---|---|
| Semantics + identity documented | Met | ADR-0032 D1/D2/D5; 13 semantics tests |
| >=2 viable algorithms measured on canonical and pathological fixtures | Partially | All six shapes oracle-compared; nested cavities and checkerboard never benchmarked; door-cycle and idle benchmarks single-engine |
| Incremental results match the oracle across randomized edits | Not met | B1 is a reproducible divergence on the production engine; aggregates outside the fingerprint (M3) |
| Per-tick/async work, queue/backpressure, convergence, stale/cancel, memory meet #3 policy | Not met | 16.9x sync-budget overshoot (M1); O(ship) publication (M2); memory an estimate presented as measured; allocation never measured; no per-tier update percentiles |
| Split/merge + identity/persistence policy | Partially | Migrate and split/merge identity tested; reload via mirror snapshot (N5); undermined by M4 |
| #29 contract without per-flow-tick air-block iteration | Partially | Contract shape right; numbers ungated (M3), can be phantom (B1), ids unstable (M4) |
| Rejected approaches + risks in an ADR | Met with corrections | Two rows factually wrong (M1/M2); D5 storm claim falsified by B1 |
| Independent review | Not met | `review/` empty (M5) |

## 4. What was executed (as returned)

Full committed suites (48 domain + model atmosphere tests), `checkFormat`,
`checkArchitectureSources` (957 files, 13,436 references, zero findings),
`checkArchitectureBytecode`, full `./gradlew build`; benchmark re-run reproducing
every committed visit count and byte figure exactly; 16 reviewer probes (B1 twice,
M1, M2, M4 measured; N2/N8/N14/N15 investigated); extra storms — dense noise 20x30,
implicit-region hulls 16x40, moving-box batches 10x24, negative coordinates 8x40,
connector-kind churn 12x50, aggregate+lookup equivalence 8x60 — all passing; four
mutations (two caught by the suite, two not — M3). Probe files deleted, mutations
reverted, `git status` clean at exit.
