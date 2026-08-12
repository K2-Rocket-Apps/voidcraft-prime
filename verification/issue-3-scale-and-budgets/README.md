# Issue #3 scale, budget, fixture, and replication verification

This harness is executable evidence for
[`CrazyMan28/voidcraft-prime#3`](https://github.com/CrazyMan28/voidcraft-prime/issues/3).
It accompanies [ADR-0003](../../docs/decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md)
and exists so the numbers in that record can be run rather than only read.

**It is not gameplay code, it is not a profile of Voidcraft, and no number it
produces is a claim about Voidcraft's tick cost.** There is no Voidcraft
implementation yet; Issue #4 creates the module layout. What this harness
establishes is that the approved specification is internally consistent and
attaches to accepted ADR-0002, that the fixtures are reproducible, that the
measurement instrument works, that the budget vocabulary can express and detect
backpressure, and that the report schema and regression gate refuse the things
they are meant to refuse.

The distinction matters enough to be enforced rather than promised. The
specification names exactly one hardware profile that may assert an absolute
tier budget was met (`ref-server`), the machine this harness runs on declares
`absolute-budgets no`, and both the specification checker and the report
validator refuse a run that claims otherwise.

## What it proves

| Issue #3 requirement | Where |
|---|---|
| Reference hardware, S/L/M/Fleet tiers, and reproducible fixtures with workload scripts and expected outputs | `spec/voidcraft-budgets.txt`, `fixture/FixtureGenerator`, `fixture-determinism`, `fixture-shape` |
| p50/p95/p99 tick, allocation, queue, bandwidth, snapshot/resync, save/load, and soak targets by tier | `spec/voidcraft-budgets.txt`, `spec-consistency` |
| Subsystem envelopes and explicit overload/backpressure behaviour | `budget-attachment`, `topology-burst`, `slow-client` |
| Profiling reports require versions, flags, fixture revision, warm-up, run length, artifacts, and comparable before/after data | `harness/ReportSchema`, `report-schema` |
| Regression thresholds and CI/manual cadence | `spec` `regression`/`cadence`/`retention` records, `harness/RegressionGate`, `regression-gate` |
| A replication contract separating the six stream classes | `spec` `stream-class` records, `budget-attachment`, `slow-client` |
| Harness feasibility proof emitting the required percentiles and a correctness checksum | `harness-feasibility`, `percentile-correctness`, `sample-bounding` |
| Deterministic fixture generation with all seeds recorded | `fixture-determinism` |
| A topology burst and slow-client queue proving the budget format captures backpressure | `topology-burst`, `slow-client`, `late-join-and-resync` |
| ADR-0003 and `docs/PERFORMANCE_TARGETS.md` reflect the approved decisions | `spec/DocumentCheck`, `doc-consistency` |

## Part 1 — the budget specification and its checker

`spec/voidcraft-budgets.txt` is the machine-readable form of ADR-0003. It is the
artifact later issue templates cite: a phase budget, a queue capacity, a stream
policy, or a regression threshold is a value in that file, not a sentence in a
document.

`SpecCheck` evaluates **74 named rules** over it. They do two different jobs:

- **Agreement with ADR-0002.** The eleven phase ids and names, their over-budget
  policies, the three permitted queue overflow policies, the six replication
  stream classes, the two classes that may neither coalesce nor drop, the
  acknowledgement-capacity formula, and the topology completion arithmetic are
  held as constants in `spec/Adr0002.java`. A budget file cannot quietly
  redefine an accepted contract.
- **Internal feasibility.** Per-phase budgets must sum to the tier total; the
  tier total may not exceed half of the 50 ms tick; the non-Voidcraft reserve
  must survive; a late-join baseline must be transferable in its declared time
  over the declared link; a save must be writable at the declared throughput;
  aggregate egress must fit the reference uplink; the idle cost of a full fleet
  must fit inside the lifecycle phase budget; a global journal cap that a
  per-ship sum can never reach is not a cap.

Two rules are there specifically to stop the specification being used
dishonestly. `CADENCE_ABSOLUTE_ON_NON_REFERENCE` refuses a CI schedule that
claims an absolute tier result on a shared runner. `CORRECTNESS_THRESHOLD_NONZERO`
refuses any tolerance on the correctness checksum: a change that improves speed
but changes authoritative outcomes is a correctness change however favourable
the timings look.

### Negative fixtures

Thirty near-copies of a six-hundred-line file would be unreviewable, so each
negative fixture in `spec/negative/mutations.txt` is one surgical edit applied to
the approved file in memory. Each declares the exact set of rule codes it must
produce, and the run fails if the produced set differs **in either direction**.
The run fails again if any declared rule code has no fixture that fires it.

**74 rules, 75 mutations, 74/74 rule codes covered, zero findings on the approved
file.** A few mutations declare a genuine cascade — renaming a phase really does
orphan its budgets, and shrinking a resync buffer really does break both its
declared capacity and its margin — and the cascade is declared rather than
hidden.

### The documents are checked too

`DocumentCheck` compares the budget tables printed in ADR-0003 and
`docs/PERFORMANCE_TARGETS.md` against the specification — 148 and 80 cells
respectively, across the tier composition, phase budget, mutation, memory,
network and snapshot tables — anchored on invisible HTML markers so the parse is
unambiguous rather than a guess about which markdown table was meant.

It exists because of a defect it caught: a derived total — the capital tier's
authored block count — was restated by hand in both documents as 604,000 when
the ship mix gives 600,000. The fixture was right and only the prose was wrong,
which is the failure mode a budget record rots by. An independent reviewer found
the same defect by hand at the same time, which is a fair summary of why the
mechanism is worth having. A positive control corrupts one digit and asserts it
is detected.

## Part 2 — fixtures

`FixtureGenerator` produces a fixture from the specification digest, the fixture
revision, the tier, the workload, and a declared seed. Everything else is
derived; nothing reads the clock, the environment, or a hash container's
iteration order.

A fixture describes **active state** — components with ship-local positions and
compartments, compartments with volume, doors and seal edges, a conduit graph
with capacities and alternate routes, observers with roles and interest sizes,
the six pathological features the Issue #3 scope names, and per-system-kind
cadences — plus the authored block count as a declared number.

**It deliberately does not enumerate blocks.** Enumerating 1.6 million of them
would make fixture generation itself proportional to block count, which is the
exact shape of work the whole specification exists to forbid, and no budget in
the specification is proportional to it.

The `block-independence` scenario measures that: it generates the same fixture at
one and at sixteen times the block count, from the identical random stream, and
asserts that the measured work, the solver work, and the replication work are
**identical**.

Be precise about what that proves. The probe never reads the block count in any
cost-contributing path, so the scenario cannot fail for any input — it establishes
that **the instrument's cost model has no block-count term**, which is what makes
its timings meaningful as a measure of active state. That a real implementation is
block-count-independent is Issue #4 onward's job to prove against real code.

## Part 3 — the measurement instrument

`WorkloadProbe` drives the declared capacities, policies, and budgets with a
deterministic event stream keyed on the tick index, and times a synthetic kernel
whose size is derived from active state. The timing samples, percentiles,
allocation figures, and correctness checksum are real measurements of a real
process. The kernel's cost per work unit is arbitrary.

- **Percentiles** are nearest rank, so an answer is always a value some tick
  actually took. `percentile-correctness` checks the definition against
  hand-computed answers including ties, single samples, p0 and p100, and refuses
  an empty sample set rather than answering zero.
- **Retention is bounded.** A raw buffer capped at 200,000 samples, a log-spaced
  histogram that answers percentiles at any run length, and a fixed-size
  reservoir that is the archived artifact. `sample-bounding` feeds twice the raw
  cap and asserts the truncated buffer **refuses** an exact percentile rather
  than answering it wrongly, that the histogram stays within the approved 1%
  tolerance, and that the reservoir is reproducible from the same stream and
  seed.
- **Warm-up is not workload.** Warm-up replays the same event stream and the
  model state is then reset, so warm-up length changes no counter and no
  checksum. The scenario asserts it.
- **The correctness checksum is timing-independent.** Two runs produce the same
  checksum and identical counters; a different workload produces a different one.
- **An authoritative-only checksum** covers every counter that describes an
  authoritative outcome and none that describes delivery. The slow-client
  scenario compares it to state exactly that a degraded client changed nothing.

### Allocation

Allocation is measured through
`com.sun.management.ThreadMXBean.getCurrentThreadAllocatedBytes`, and the report
names that source. A JDK that does not expose it fails the run rather than
emitting a report with a blank allocation field.

## Part 4 — backpressure

The specification declares, per canonical workload, whether the budgets are
meant to absorb it. `topology-burst` runs all six canonical workloads at all four
tiers and asserts against that declaration: the four absorbed fixtures return
**zero** topology obligations and refuse **zero** submissions at every tier, and
the two stress fixtures really do drive bounded, reported backpressure.

Under a deliberate burst on top of the combat workload:

- every marked dirty region is either scheduled or still dirty — the exact
  identity `marked == scheduled + outstanding` holds, so a refused rebuild
  returned its obligation rather than dropping it;
- whole interactions defer rather than individual mutations;
- a plan larger than one tick's commit budget is still admitted, so backpressure
  is not starvation;
- admission rotation keeps every ship committing under sustained over-budget
  load, with the observed spread archived in the trace;
- the completion queue never refuses, as its capacity arithmetic requires;
- every queue high-water mark stays inside its declared capacity, and the
  topology queue reaches its capacity **exactly** and goes no further;
- every counter the burst moved is a required field of the approved report.

`slow-client` degrades four observers to a fiftieth of the production rate. The
six stream classes are produced at different rates — transforms whenever the ship
is active, durable deltas when a command applied or a plan committed, causal
events only on commit, topology summaries only on republication, sensor knowledge
on its scan cadence, lifecycle snapshots only on subscription — so they reach
their capacities at different times and each declared policy is exercised
separately: coalescing, dropping oldest, and refusing with a resync flag rather
than leaving the client believing nothing happened.

## Part 5 — reports and the regression gate

`ReportSchema` refuses a report missing or blanking any of the 53 required
fields, and `report-schema` proves every one of them is individually
load-bearing by removing each in turn. It also refuses an absolute claim on a
non-reference host, an absolute or relative claim carrying the reserved
`unmeasured` token, a relative claim with no baseline, and an invented assertion
mode.

`RegressionGate` decides in order: incomparable runs, then a changed correctness
checksum, then a metric past its threshold or an absolute run over its tier
budget. The timing threshold is the larger of the approved percentage and the
baseline's own measured variance times the approved factor, so a noisy host
cannot manufacture a regression.

## What this harness cannot do

- It cannot tell you whether Voidcraft will meet any of these budgets. There is
  no Voidcraft. The budgets are allocations to be tested, and Issues #4 onward
  are where the testing starts.
- It has never run Minecraft, Fabric, or Valkyrien Skies. The reports it emits
  carry `unmeasured` for those versions and for every field it did not measure,
  and `assertion-mode instrument`.
- It runs on a shared four-vCPU virtual machine that is not the reference server
  and is declared as such. Its timing numbers describe the instrument.
- The queue and stream models are a **budget-format model**, not an
  implementation. They are deliberately thin: enough to drive the declared
  capacities and policies and to produce the required counters, and no more.
  ADR-0002 owns the mechanisms; Issues #4 through #49 own the implementations.
- `deferred-work` counts deferral **events**, not distinct interactions: a plan
  that stays queued for ten ticks is counted ten times. Queue depth is what
  bounds the backlog, and it is reported separately as a high-water mark.

## Reproduce

On a Linux x86-64 host with JDK 17 installed:

```bash
cd verification/issue-3-scale-and-budgets
JAVA_HOME=/path/to/jdk-17 ./scripts/run-scale-budget-verification.sh
```

The script compiles with `-Xlint:all -Werror`, runs the specification checker and
its negative fixtures, runs every scenario, archives the generated fixture
manifests, hashes its own inputs, and writes everything under `evidence/<label>/`.
It creates one `mktemp` directory, removes only that directory, downloads
nothing, and installs nothing. It takes roughly two minutes on the archived host.

## Archived evidence

[`evidence/linux-x86_64-jdk17`](evidence/linux-x86_64-jdk17) contains the
environment fixture, the compile log, the specification check with all its
negative fixtures, the scenario report, one trace per scenario, the emitted
benchmark results, the fixture manifest with a digest per tier and workload, the
complete body of the smallest fixture as a worked example, and SHA-256 values for
every harness input.

See [ADR-0003](../../docs/decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md)
for the decisions themselves, the rejected options, and the work each later issue
inherits.
