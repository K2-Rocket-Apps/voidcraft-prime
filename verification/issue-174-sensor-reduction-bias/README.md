# Issue #174 — a believed position is displaced, not translated

`SensorSweep.estimateOf` reduced a candidate's true position to what an observer had earned by
snapping each axis onto a quantum derived from range and tier. It snapped with `Math.floor`.

Flooring is not a reduction. It is a translation. Every coordinate moved down and none moved up, so
a belief was displaced by half a quantum on average in a direction fixed in the world rather than
by an amount fixed in an unknown one — and on all three axes at once. Two observers on opposite
sides of the same hull agreed on which way their belief was wrong, each could have added half a
quantum and been closer to the truth than the tier intended, and a guided round steered by such a
belief led systematically short. That is not an uncertainty; it is a known offset wearing one.

Both quantisers on that path now take the **nearest** grid line, `Math.rint`, ties to even.

## What changed

| File | Change |
|---|---|
| `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/sensor/SensorSweep.java` | `snap` floors → rounds to nearest, for the position and the velocity reduction alike; negative zero normalised away |
| `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/sensor/TruthReduction.java` | `snap` floors → rounds to nearest on the disclosure grid |
| `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/sensor/SensorSweepTest.java` | new nested `ReductionBias`: six cases over the sweep's own reduction |
| `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/sensor/TruthReductionTest.java` | two cases over the disclosure grid |
| `docs/decisions/0031-per-observer-sensor-knowledge-and-disclosure.md` | Decision D3 states what the reduction guarantees |
| `verification/issue-31-vertical-slice/README.md` | the cascade section that recorded the bias now records the fix and the re-measured impact cell |

### The second quantiser, which the issue did not name

The issue scoped `SensorSweep.estimateOf` and asked for `DecoyLauncher` and `KnowledgeCodec` to be
checked "for the same shape". They are clean (below). `TruthReduction.snap` is not, and it was not
on the list because nobody had looked: it is the same `floor` on the same believed value one step
later, on the grid `DisclosureMatrix` declares for the precision the observer earned —
`BANDED_QUANTUM_CENTIMETRES`, **sixteen metres**, an order of magnitude coarser than the sweep's own
quantum at the ranges Issue #31 fires at. Every position and velocity a classification disclosed was
eight metres short on x, y and z on average, which is a hull length, and always the same way.

It is fixed here rather than filed, because it is the issue's own Goal — "a believed position is
displaced ... in a direction that carries no information" — applied to the value a client actually
plots. Fixing only the sweep would have left the goal unmet on the path that reaches a player and
met it only on the path that reaches a warhead.

### What the two checks the issue asked for found

- **`DecoyLauncher.decoyEstimate`** does not quantise at all. It takes the observer's own already
  reduced belief and adds an offset of a fixed magnitude, `SpoofTuning.offsetMetres`, in a
  direction mixed deterministically from the launcher key, the tick and the observer id. There is
  no floor and no grid, so the defect's shape is absent. What it inherits is the belief it is
  offset from, so a decoy was displaced by the sweep's bias before this change and is not now.
  `DecoyLauncher.axis` draws each component from `[-1, +0.999999]` rather than a symmetric
  interval, a mean of about `-4.8e-7` per component before the vector is normalised to the tuned
  offset length. That is one part in two million of a direction whose magnitude is fixed, it is
  not a world-direction bias of the kind this issue is about, and it is left alone.
- **`KnowledgeCodec`** writes each estimate component with `DataOutputStream.writeDouble` and reads
  it back with `readDouble`. The round trip is bit-exact and quantises nothing, so it neither had
  the defect nor can reintroduce it. `KnowledgePersistenceTest.codecRoundTrip` already asserts
  `before.estimate()` equals `after.estimate()` and is unchanged.

## The guarantees

Stated in ADR-0031 Decision D3 and asserted by the cases below.

- **Bounded** — half a quantum per axis, rather than a whole one.
- **Signless** — `Math.rint` is odd about zero, so the reduction of a coordinate and the reduction
  of its negation are the same number with opposite signs. The sign of the error depends on where
  the target sits *within* its quantum cell and on nothing else: not on which side of the world
  origin it is, not on the bearing from any observer, not on anything a client could learn and
  correct for.
- **Zero-mean** — over positions spread across the grid, the signed error averages to zero per
  axis rather than to minus half a quantum.
- **Deterministic, unchanged** — `Math.rint` is exactly specified, ties to even. No clock, no seed,
  no observer. Reproducible across a restart, identical for two observers at the same tier, and
  nothing a client could average away by watching a stationary contact.

Ties resolve to even rather than away from zero deliberately: `Math.round` breaks a tie upward on
both sides of zero, which is a bias in a fixed world direction again, smaller and of the same kind.

## The exact commands

```
JAVA_HOME=/path/to/jdk-17 ./gradlew build checkFormat checkArchitectureSources checkArchitectureBytecode
```

`BUILD SUCCESSFUL in 2m 56s`, 78 tasks. That run includes `verifySelectedPins`,
`checkLifecycleEvidence`, `checkForceEvidence`, the Issue #25 weapon-combat evidence check, and
Issue #31's 67 cascade cases.

The suites the issue names, run on their own:

```
JAVA_HOME=/path/to/jdk-17 ./gradlew :voidcraft-domain:test :voidcraft-model:test :voidcraft-persistence:test
JAVA_HOME=/path/to/jdk-17 ./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.sensor.SensorSweepTest'
JAVA_HOME=/path/to/jdk-17 ./gradlew :test --tests '*cascade*'
```

`SensorSweepTest` is 39 cases, 0 failures. The sensor, targeting, lock, decoy, codec and cascade
suites are green.

## The measurements

### The sweep's own reduction

`SensorSweepTest.ReductionBias` sweeps 120 candidate positions past one shipped survey array,
walking outward along the boresight while sliding across it so that every axis crosses many quantum
boundaries. The signed error per axis, averaged over the sample:

| | Mean quantum | mean Δx | mean Δy | mean Δz |
|---|---|---|---|---|
| Position, flooring | 37.485 m | **−19.441 m** | (not reached) | (not reached) |
| Position, nearest quantum | 37.485 m | −0.306 m | +0.666 m | +0.030 m |
| Velocity, flooring | 9.371 m/s | **−4.403 m/s** | (not reached) | (not reached) |
| Velocity, nearest quantum | 9.371 m/s | −0.365 m/s | −0.108 m/s | −0.130 m/s |

Flooring's mean is half a quantum short, which is what a translation looks like averaged over a
grid. The rounded means are what is left of a finite sample: at most 1.8% of a quantum on position
and 3.9% on velocity, against an asserted bound of 10%. "Not reached" means the first axis asserted
already failed and the run stopped there.

The magnitude bound is asserted per sample rather than on average. Under flooring the first sample
is already 6.755 m out on y against a 5.177 m half-quantum bound; under rounding no sample on any
axis passes its bound.

Mirror symmetry is asserted exactly rather than statistically. The case reflects the observer, its
array cell, its facing and the target through the world origin — an exact reflection, which is why
the mirrored array sits in cell `(-1, -1, -5)` and not `(0, 0, -4)` — and requires the belief to be
the exact reflection of the unmirrored belief. Under flooring it is out by one quantum on all three
axes: `(89.192, 53.515, 517.312)` expected, `(71.353, 35.677, 499.474)` produced.

### The disclosure grid

`TruthReductionTest.bandedDisclosureRoundsRatherThanFloors` walks 4 001 positions in 10 cm steps
across 25 grid steps, symmetric about the world origin, and requires the total signed error to be
**exactly zero**, the worst single error to be within half the 1 600 cm grid, and the number of
disclosures that ran long to equal the number that ran short. Under flooring the first sample
already breaks the odd-symmetry assertion: `-200.0 m` disclosed as 19 200 cm where its negation
disclosed 20 800 cm.

### Issue #31's cascade, re-run

The measurement the issue asked for by name. The torpedo boat at the moment it holds its lock, on a
hull whose true anchor is `(2000, 80, 2000)`, at `DEEP` with a quantum of 1.590 03 m:

| | Believed position | Signed error | Displacement |
|---|---|---|---|
| Flooring | `(1998.669, 79.502, 1998.669)` | `(−1.331, −0.498, −1.331)` | 1.96 m, short on every axis |
| Nearest quantum | `(2000.260, 79.502, 2000.260)` | `(+0.260, −0.498, +0.260)` | 0.62 m, two long and one short |

**The round's impact cell moved back.** The committed damage plan's 45 mutations now begin at
`CascadeShip.IMPACT_ARMOUR_CELL`, `(0, 11, 4)`, and run from `z = 2` to `z = 6`, symmetric about
the aim point; under flooring the same footprint sat one cell aft, centred on `(0, 11, 3)`. No
cascade geometry was changed to achieve that — the issue's non-goals forbid it — and all 67 cascade
cases are green with the fix, as they were without it.

The y axis is identical under both quantisers, and that is the shape of the defect rather than a
curiosity: 80 m is 50.31 quanta, so the grid line below it and the grid line nearest it are the
same line. Flooring is not always wrong. It is wrong in one direction whenever it is wrong at all.

## How the measurements above were taken

Every number in the "flooring" rows comes from reverting the one line under test and re-running the
same committed case — `Math.rint(value / quantum) * quantum + 0.0` back to
`Math.floor(value / quantum) * quantum` in `SensorSweep`, and
`(long) Math.rint((double) centimetres / quantum) * quantum` back to
`Math.floorDiv(centimetres, (long) quantum) * quantum` in `TruthReduction`. Every new case fails
against the reverted line, which is what makes them evidence rather than decoration:

| Case | Fails against flooring |
|---|---|
| `theSignedErrorAveragesToZeroOnEveryAxis` | yes, mean −19.441 m on x |
| `noAxisIsEverWrongByMoreThanHalfTheQuantumItReports` | yes, sample 0 is 6.755 m out on y |
| `theVelocityReductionIsUnbiasedTheSameWay` | yes, mean −4.403 m/s on x |
| `mirroringTheWholeEngagementMirrorsTheBeliefExactly` | yes, one quantum out on all three axes |
| `bandedDisclosureRoundsRatherThanFloors` | yes, at the first sample |
| `twoObserversWhoEarnedTheSameTierStillGetTheSameAnswer` | **no**, and must not — it guards what the change may not alter |
| `theSameEngagementReducesIdenticallyEveryTime` | **no**, same reason |
| `exactDisclosureIsUnchanged` | **no**, same reason |

The cascade numbers came from a temporary probe in the cascade package — `CascadeRun.armed()` and
`CascadeHarness.acquireTorpedoLock()`, printing the held contact's estimate and the committed
plan's mutations — run once against each quantiser and then deleted. Nothing about it is committed,
because a permanent assertion on the impact *cell* would pin the fixture's geometry as a
requirement, which is the mistake this directory's sibling record already catalogues.

## What this does not close

Issue #108. The point-sampled contact fuse is why Issue #31's boat stands 159 m off its target at
all, and the sweep's quantum is one hundredth of the observation range, so the 0.62 m of honest
displacement measured above shrinks with the stand-off when #108 is fixed. It was never the cause of
the bias and fixing it would never have removed it.

Nothing here widens or narrows what any tier discloses, changes a quantum, a confidence, or a
`ScanProgression` threshold, or moves the reduction off the server.
