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
| `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/sensor/SensorSweep.java` | `snap` floors → rounds to nearest, for the position and the velocity reduction alike |
| `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/sensor/TruthReduction.java` | `snap` floors → rounds to nearest on the disclosure grid, in one rounding rather than two; a note on why `bucketOf` still floors |
| `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/ewar/DecoyLauncher.java` | an `@implNote` recording that this construction was examined and why it needs nothing |
| `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/sensor/SensorSweepTest.java` | new nested `ReductionBias`: eight cases over the sweep's own reduction |
| `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/sensor/TruthReductionTest.java` | four cases over the disclosure grid |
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

## What two independent reviews found, and what it cost

Two reviewers were given deliberately different briefs — one numerics and test strength, one scope
and completeness — and neither was told what the other was looking at. Both found the same defect
in the first version of this change, with different counterexamples, and it was a real one.

**The disclosure grid was still rounding half-up underneath the fix.** `TruthReduction.snap`
converted metres to centimetres with `Math.round` and *then* reduced onto the declared grid with
`rint`. `Math.round` is `floor(x + 0.5)`: it breaks a tie upward on both sides of zero, which is a
fixed world direction, which is the entire defect this issue exists to remove — reintroduced
beneath the fix by the conversion under it, two paragraphs from an ADR sentence that names
`Math.round` as exactly that mistake. It broke both of the guarantees below:

- **Symmetry.** `±791.995` m disclosed as `-78 400` cm and `+80 000` cm. The mirror image of a
  contact plotted a whole sixteen-metre grid step away from the mirror of its plot.
- **The bound.** `+23.995` m is 2 399.5 cm, which is 799.5 cm from the 1 600 cm grid line and
  800.5 cm from the 3 200 cm one. Pre-rounding to 2 400 manufactures an exact tie at
  `2400 / 1600`, and ties-to-even then takes the *second* nearest line — 800.5 cm out, past the
  half-grid bound stated here.

Neither of the two original disclosure cases could see it. One stepped in whole ten-centimetre
increments and measured against the already-converted centimetre value rather than the truth in
metres, so it tested the second stage in isolation; the other passed `0.005` — the one tie in its
fixture — as an argument it never asserted on. Scaling into grid units and rounding **once** fixes
it by construction, and `theDisclosureIsOddAboutZero` now pins both counterexamples.

**The negative-zero normalisation bought a cosmetic gain and cost the guarantee.** The sweep's
`snap` ended `* quantum + 0.0`, to keep a coordinate just short of the origin from reducing to
`-0.0`. `WorldPoint` is a record, so `equals` compares doubles by their bits — and normalising made
the mirror of a belief with a zero axis stop being the belief of the mirrored engagement. The first
version of the mirror case knew, and excluded the case with a fixture guard rather than stating it.
The normalisation is gone: a believed `-0.0` metres is the same point and the same error as `0.0`,
and a guarantee with an exception in it is worth less than the wart it removes.
`aBeliefOnAnAxisPlaneMirrorsExactlyToo` now asserts the case that used to be excluded.

**The zero-mean case was leaning on oddness.** `truthAt` alternates the sign of two axes, and for
*any* odd quantiser the ± pairs cancel by construction — so the x and y means were largely
re-testing symmetry, which the mirror case proves exactly and far better. The one genuinely
monotone axis covered about four quanta, which is thin, and the reviewers measured that the same
sample at N = 40 would have gone red against a *correct* quantiser. The two reviewers prescribed
opposite remedies: one asked for a symmetric sample summing to exactly zero, which is the trap
(symmetry makes it exactly zero for free); the other asked for a monotone, sign-stable sweep across
many quanta. The second is right, and `aMonotoneWalkAcrossTheGridAveragesToZeroToo` is it — a fixed
engagement slid bodily through the world, so the quantum is one constant double the case asserts
rather than assumes, and x stays strictly positive across 128 quanta with no cancellation available
to it. The original case is kept, honestly labelled, because a realistic sweep varies its range and
its quantum where the walk deliberately does not.

**And a count that was wrong.** The nested class claimed every case in it fails against
`Math.floor`. Two of them cannot — they exist to guard what the change may *not* alter. The commit
message and this record had it right and the javadoc was the outlier; it now says six of eight.

Findings not acted on, with reasons: `(long) Math.rint(...) * quantum` can overflow where
`floorDiv` could not, at a coordinate around `9.3e16` m — nine orders outside any reachable world,
where the old code was equally meaningless and where `DisclosedValue.Vector` rejects the result
loudly rather than disclosing it. `DecoyLauncher.axis`'s `31L` seed mixing gives the decoy direction
sequence visible structure between consecutive ticks; that is not this defect's shape and belongs in
its own issue if decoy discrimination ever matters.

## The guarantees

Stated in ADR-0031 Decision D3 and asserted by the cases below.

- **Bounded** — half a quantum per axis, rather than a whole one.
- **Signless** — `Math.rint` is odd about zero, so the reduction of a coordinate and the reduction
  of its negation are the same number with opposite signs, the sign of a zero included. The sign of
  the error depends on where the target sits *within* its quantum cell and on nothing else: not on
  which side of the world origin it is, not on the bearing from any observer, not on anything a
  client could learn and correct for.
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
JAVA_HOME=/path/to/jdk-17 ./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.sensor.*'
JAVA_HOME=/path/to/jdk-17 ./gradlew :test --tests '*cascade*'
```

Naming the suites section 8 names, all of which run inside `:voidcraft-domain:test`:
`SensorSweepTest` (41 cases), `TruthReductionTest` (14), `KnowledgeLockQualityProviderTest`,
`DecoyLauncherTest` and `SpoofOverlayTest` for the decoy half, and `KnowledgePersistenceTest` for
the codec half — whose `codecRoundTrip` already asserts `before.estimate()` equals
`after.estimate()`, which is acceptance criterion 3's save/reload half and needed no new case.
`CascadeAuthorityTest` exercises the same reload through the cascade. All green.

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

`aMonotoneWalkAcrossTheGridAveragesToZeroToo` is the stronger of the two, and is the case a review
asked for. It holds one engagement in a fixed formation — same stand-off, same bearing, same aspect
— and walks the whole formation through the world for 200 samples, so the quantum is a single
constant 17.153 m the case asserts rather than assumes, and the x axis stays strictly positive
across about 128 quanta. Nothing there can be satisfied by symmetry:

| | Quantum | mean Δx | mean Δy | mean Δz | asserted bound |
|---|---|---|---|---|---|
| Flooring | 17.153 m | **−8.636 m** | −8.571 m | −8.530 m | — |
| Nearest quantum | 17.153 m | −0.059 m | +0.091 m | +0.046 m | ±0.343 m |

0.35%, 0.53% and 0.27% of a quantum against a bound of 2%, and flooring is 50% — twenty-five times
the bound. The residual is an order of magnitude tighter than the varying-range case because a
constant quantum with an incommensurate step makes the phases a low-discrepancy sequence rather
than a random one.

The magnitude bound is asserted per sample rather than on average. Under flooring the first sample
is already 6.755 m out on y against a 5.177 m half-quantum bound; under rounding no sample on any
axis exceeds its bound. The slack in that assertion is relative rather than absolute, because the
error it absorbs is: `rint(v/q)*q` is the nearest grid point but almost never an exact multiple of
`q` in binary, so the subtraction carries a rounding error proportional to the magnitudes involved.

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

`theDisclosureIsOddAboutZero` pins the five counterexamples the reviews produced, each of which is
an exact tie once scaled into grid units — `±0.045`, `±24.005` and `±100.005` m at `EXACT`,
`±23.995` and `±791.995` m at `BANDED` — plus the magnitude bound `+23.995` m broke. And
`tiesResolveToEven` makes ties-to-even a decision rather than an accident, which nothing asserted
before: 8 m and 24 m are each exactly half a 1 600 cm step from two grid lines, and both go to the
even one, on both sides of zero.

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
| `aMonotoneWalkAcrossTheGridAveragesToZeroToo` | yes, mean −8.577 m on every axis |
| `noAxisIsEverWrongByMoreThanHalfTheQuantumItReports` | yes, sample 0 is 6.755 m out on y |
| `theVelocityReductionIsUnbiasedTheSameWay` | yes, mean −4.403 m/s on x |
| `mirroringTheWholeEngagementMirrorsTheBeliefExactly` | yes, one quantum out on all three axes |
| `aBeliefOnAnAxisPlaneMirrorsExactlyToo` | yes, the zero axis reduces to a whole quantum short |
| `bandedDisclosureRoundsRatherThanFloors` | yes, at the first sample |
| `theDisclosureIsOddAboutZero` | yes, against `floorDiv` and against the `Math.round` conversion alike |
| `tiesResolveToEven` | yes, against `floorDiv` |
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
