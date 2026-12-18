# Collisions

For the in-progress #643 overhaul see [ADR-0180](decisions/0180-measured-collision-loads.md)
and [live Endeavour evidence](../verification/progressive-collisions/README.md).
The ideal solver admission is an upper bound. Inspect the response loss and releases alongside
committed joules. A spent opening patch can now feed a connected structural front across ticks.
The sections below describe the underlying stages and their original qualification runs.

The collision material and retained-wear contract is specified in
[ADR-0175](decisions/0175-mechanical-hull-materials.md), including the versioned calibration table.

This is the living reference for the collision and destruction work (epic #643, master plan
[`docs/design/collision-destruction-master-plan.md`](design/collision-destruction-master-plan.md), owner decisions
[`docs/design/collision-owner-decisions.md`](design/collision-owner-decisions.md), ADR-0161). It starts with what
Issue #660 (A7) built: the configuration and the one joule-to-EU boundary every later collision issue reads.
Later issues extend it with their own sections. **With the default settings collision damage is on** (owner decision
D-18, wired 2026-12-12): hull damage in both dimensions and a default calibration. Before that date a stock jar
had every gate off and no calibration, so ships flown into the ground or each other took nothing.

The [Endeavour investigation](design/collision-impact-investigation.md) documents the live limits of
the current footprint, energy accounting and propagation. The inspector separates generated impact
and slide joules before caps. A pending balance alone does not show whether a driver has a live cursor.

## CONTACT damage ingress (Issue #663)

[ADR-0177](decisions/0177-contact-damage-ingress.md) defines the server path from a B2 crush slice into the damage
engine. The caller offers the plan, current frame and per-layer defense dispositions in P7, commits the exact
admission in P8 and settles the episode from that receipt. A stale cell, exhausted budget, nonresident section
or protection denial leaves the whole patch pending with the caller. The live collision claim authority
remains closed pending C3. B4 and C2 own the terrain and ship collision producers.

## Configuration (`CollisionConfig`, Issue #660)

`CollisionConfig` (module `voidcraft-model`, package `dev.voidcraft.model.collision`) is one immutable, validated
object. `CollisionConfigHolder` (bootstrap) reads `config/voidcraft-collision.properties` once at boot and again only
on `/voidcraftdev collision config reload`. It is server-only: no value is replicated to a client, and a client can
neither read nor set it.

### Fail closed

A missing file is the defaults. A file that is unreadable, not UTF-8, larger than 64 KiB, not a regular file, from a
newer version, holding an unknown key, a bad value, a value above a ceiling, or a gate turned on before its behaviour
exists is **refused whole**: collisions stay off, the boot line says why, and the server keeps running. Nothing is
clamped, nothing is partly applied, and nothing falls back to "on".

`-Dvoidcraft.collision=off` (also `false`, `0`, `no`) is the operator's kill switch: it overrides a valid file. Any
other value except `on`/`true`/`1`/`yes` is refused and leaves collisions off.

The boot line (logger `voidcraft/collision`) reads, for example:

```
Collisions: ON; gates on: crewEffects, kineticShields, scrapeDamage, shipShipDamage, shipTerrainDamage, structuralShock; calibration v1; no voidcraft-collision.properties, defaults
Collisions: OFF; gates on: none; no calibration (conversion refuses); ./config/voidcraft-collision.properties was refused, collisions are off: collision config version '2' is not 1; it was written by a newer build
```

### Gates

Nine independent gates. The survival defaults in `CollisionConfig.DEFAULT_GATES` include hull damage.
World edits require `gate.terrainDeformation=true` in addition to hull damage. A file turns any gate off
with `gate.<key>=false`. Configuring a gate outside `CollisionGate.IMPLEMENTED` to true refuses the file.

| Key | Behaviour | Implemented by |
|---|---|---|
| `gate.shipTerrainDamage` | ship against world blocks, crush damage | B4 #651 |
| `gate.shipShipDamage` | ship against ship, coupled crush | C2 #669 |
| `gate.terrainDeformation` | the world's blocks removed by a crash | B9 #667 |
| `gate.kineticShields` | bodies against shield bubbles | C5 #672 |
| `gate.shieldOnShield` | bubble against bubble | C6 #673 |
| `gate.scrapeDamage` | scrapes and glancing blows | C9 #676 |
| `gate.structuralShock` | shock to components | D3 #679 |
| `gate.crewEffects` | acceleration effects on crew | D5 #681 |
| `gate.collisionVfx` | particles, sound, shake | E1 #683 |

Per-dimension enablement: `dimension.overworld` and `dimension.space` (default `true`; a gate acts only where its
dimension is on, and no other dimension ever has collisions). `CollisionConfig.allows(gate, dimension)` is the question
a collision issue asks.

**D-18 (owner, 2026-11-14; ADR-0161 D3):** collision damage is on for survival and off in Fleet Battle. Until
2026-12-12 no implementing issue had flipped its default, so the owner's Windows playtest of the release jar crashed
ships into the ground and saw nothing. Survival now enables hull damage. A match or scenario may **narrow** what the server allows and never widen it: `CollisionConfig.narrowedTo(set)`
keeps only gates that are on and permitted, and `forFleetBattle()` is the empty narrowing. `MatchRuntime` has no
collision consumer yet, so nothing is wired to it.

### Caps

Read by later issues. Each has a hard ceiling in code; a value above its ceiling refuses the whole file. The defaults
are placeholders, not tuning.

| Key | Default | Ceiling |
|---|---|---|
| `caps.max_joules_per_episode` | 100,000,000,000 J | 1,000,000,000,000,000 J |
| `caps.max_cells_per_patch` | 256 | 4,096 |
| `caps.max_pending_per_ship` | 8 | 256 |
| `caps.max_pending_server` | 64 (at least the per-ship cap) | 4,096 |
| `caps.max_impact_speed` | 300 m/s (was 100: a faster crash was dropped as out of envelope) | 300 m/s (the fastest speed the A6 range measured; A1 #644 and F3 #688 raise it only with evidence) |

### Calibration and the joule-to-EU boundary

There are two ledgers (plan section 5.2): mechanical **joules** and game **EU**. `Joules` is its own type and never
shares a variable or field with EU. `MechanicalToGameEnergy` is the only place one becomes the other.

* One configurable rate, separate from weapons and never 1:1 (owner decision D-06): `calibration.eu_per_rate` EU for
  every `calibration.joules_per_rate` J, each at most 2^31, and a rate whose two numbers are equal is refused.
  `calibration.version` (1 or more) is required with them; `calibration.max_eu` (default 1,000,000,000, ceiling 2^53)
  is the most one conversion may grant. The value of the rate is still to be tuned (D-06); with no `calibration.*` keys
  a server uses `CollisionCalibration.SURVIVAL_DEFAULT`, 1 EU per 1,000 J (at most 1,000,000,000 EU), the rate every
  live range run since B4 has used.
* **Uncalibrated means refused.** A configuration with no calibration (a refused file, the kill switch) uses
  `MechanicalToGameEnergy.REFUSING`, which answers every conversion with `Refused`, so it deals no collision damage
  rather than wrong damage.
* **Rounding.** EU is `floor(joules * eu_per_rate / joules_per_rate)`, capped at `max_eu`: round toward less damage.
  `consumed` is the fewest joules that grant that EU, and `remaining = authorized - consumed` stays on the joule
  ledger. So `consumed + remaining == authorized` exactly, for every input, and nothing disappears or is counted twice.
  The conversion is deterministic, monotonic and saturating; the kernel is primitive arithmetic that cannot overflow.
* **Versioning.** Every `Converted` carries the `calibrationVersion` it used. A4 stores the converted amount with that
  version, so a reload with a new calibration never rewrites an episode's stored conversion.

Converting for B1/B4: call `config.energy().convert(new Joules(work), CollisionLayerKind.SHIELD|HULL_FIELD|MATERIAL)`,
hold the returned `MechanicalToGameEnergy` between reloads, and store the whole `Converted`.

### File format (version 1)

```properties
version=1
gate.shipTerrainDamage=false
dimension.overworld=true
dimension.space=true
caps.max_cells_per_patch=256
calibration.version=1
calibration.eu_per_rate=1
calibration.joules_per_rate=1000
calibration.max_eu=1000000000
```

Every key is optional. An unknown key refuses the file. A calibration is all of `version`, `eu_per_rate` and
`joules_per_rate` (with `max_eu` optional) or none.

## Inspecting it

`/voidcraftdev collision config` prints the effective values, each with its origin (`default`, `file`, or the
override) and its ceiling; `/voidcraftdev collision config reload` reads the file again first. It needs
`-Dvoidcraft.devCommands=true` and permission level 4 like the rest of the suite.

## Verification

* Unit and property tests: `MechanicalToGameEnergyTest` (reconciliation over 10,000 random inputs against an exact
  `BigInteger` reference, monotonic, saturating, extremes, a primitive-only kernel), `CollisionConfigTest`
  (defaults, premature gates, ceilings against a hostile file, calibration, narrowing, origins),
  `JouleEuSeparationTest` and `CollisionConfigHolderTest` (missing, corrupt, oversized, newer, premature, kill switch,
  reload).
* `scripts/collision-config-smoke.sh` boots a real dedicated server five times (missing, corrupt, newer-version,
  premature-gate files, and the kill switch) and checks the boot line each time. `scripts/dedicated-server-smoke.sh`
  also requires the line in every boot.

## Engine contacts (Issue #644, A1)

[ADR-0166](decisions/0166-engine-contact-feasibility.md) records what the pinned engine reports about contacts,
measured on the A6 range ([`verification/collision-feasibility/`](../verification/collision-feasibility/README.md)):

* Valkyrien Skies has public but `@VsBeta` collision start/persist/end events with a point, a normal, a separation and
  a relative velocity. **None carries an impulse.** On the default backend, `KRUNCH_CLASSIC`, they never fire; on
  Jolt and PhysX they do, with the limits the ADR lists.
* The body states either side of each physics step are observable and bracket the response, so an impulse can be
  derived from the change of momentum (minus the step's known impulses).
* The measured envelope (D-03): detection is supported to 300 m/s closing speed against a 3-block wall or a hull,
  30 m/s against a 1-block wall; at 1,000 m/s every backend embeds, fuses, tunnels, caps or loses momentum, and a
  witness refuses. This matches
  `caps.max_impact_speed`'s 300 m/s ceiling above.
* A2's witness (#645) is built from Voidcraft's own body states and swept geometry, with engine contacts as optional
  corroboration: ADR-0166 D2 is its schema and D3 its refusals. The owner answered D-02 with
  this (2026-11-17), so A2 can start.
* Damage-on-contact stays blocked while #599 is open (ADR-0166 D5).

## Collision witnesses (Issue #645, A2)

The server collects a complete physics callback's body states in a bounded ring. P1 drains the ring after lifecycle
reconciliation. P3 checks the incarnation, actuator generation, motion generation, frame version, dimension and
step continuity before reading any geometry. Geometry reads use resident world chunks and the A8 hull surface index.
During a skipped simulation tick the ring keeps recording. On overrun the reader fences continuity, reports lost steps
and drains the surviving consecutive suffix within the per-tick limit.

The broad phase compares swept transformed occupied bounds within one dimension and skips empty terrain sections.
It uses the occupied hull index wherever the index has current coverage. The narrow phase queries exterior cells
within the overlap and computes the first contact of two oriented one-metre boxes. Fixed-orientation motion uses
the overlap interval along the separating axes. For rotation, conservative advancement bounds each voxel's
displacement by its distance from the measured centre of mass and the angular step. The estimate supports at most
0.12 rad per body per step and refuses steps it cannot resolve within 48 advances. Partial collision shapes such
as slabs, fences and hull slopes are deferred. Breach fields have no collision geometry.

A witness carries the contact point and unit B-to-A normal in world and model coordinates, the actual inertia
about the ship's model-space centre of mass, the pre-contact point velocity, the bracketing frames and velocities,
and the body response after subtracting gravity and Voidcraft's applied force. The resulting impulse describes
the net step and is shared evidence across patches. The pinned engine reports no impulse per contact. Classic can
deliver its response one physics step after geometric entry. In that case the witness keeps the original
first-contact geometry and identifies the separate response window. One missing step or a change to either hull
invalidates that association.

The detector publishes validated witnesses, uncertainty with a reason, near misses, non-damaging rest and
unavailable results. A geometric hit with no agreeing velocity response cannot become a validated witness.
World blocks and other ships are distinct targets. Shield-shell contact belongs to the later kinetic shield work.
The engine configuration in a witness records the configured backend at launch. ADR-0001 describes the limits of
inferring the active native backend from the configuration.

The initial speed limits in ADR-0166 apply before any contact leaves the tracker. The maximum is 300 m/s at a
three-cell axial wall or against another ship, and 30 m/s at a one-cell wall. The server may set a lower cap.
Above the thin-wall limit, a measured response can also qualify with local evidence of loading.
For the adjacent-step compression case, revalidate the swept hull and terrain cells, verify
solid backing through the start of the response, and track the same material point. If the point
keeps moving inward, it must slow down and advance inside that same solid voxel. Its normal
travel must lie between the distances allowed by the final and initial speeds with the existing
contact tolerance. Keep the independent reaction test and the operator's speed cap. An overlap
without an earlier sweep, an air gap or a through-pass does not meet this test.

A measured ship pair can take several callbacks to reach a deeper layer. At each
intermediate step the tracker must see the same two overlapping occupied cells,
unchanged revisions and consecutive samples. Their centres must approach along the
entry normal faster than the rest threshold and remain in the original order.
The tracker carries this evidence only to check a new sweep on an adjacent cell with
an aligned normal. The new sweep still needs a measured response. Overlap alone
earns no work, and the episode retains its single opening impact.

For a rotating ship pair, the first edge can withdraw while the other end
hits fresh cells. Check whether both entering cells were clear at the start
and whether their projections are disjoint from the measured bearings on
both hulls. Require an aligned normal and either an already matched response
on the same step or the previous bearings moving apart. An overlap with no
validated entry cannot supply this evidence. The original bounds on patch
count, sweep budget and response attribution still apply. Multiple points
on the same response never multiply the pulse.

When a watched ship hits terrain twice, the second response can be sampled before
damage from the first hit reaches the game thread. The adapter remembers one successful
damage cut of up to 128 distinct full cubes, including its generation and the monotonic
time before its first write. Larger edits still execute. Their earlier samples stay fenced.
Both samples must predate the cut, agree on generation, mass and inertia, and pass the
usual continuity checks. A mixed edit, intervening revision, occupied replacement or
possible ship collision rules out this recovery path. Reconstruct the removed cells as
obstacles within the existing query and sweep budgets. Only a new measured contact
on a surviving cell away from the cut and its direct neighbours can qualify. No forecast,
slide, support or delayed contact can be created from that history. The ordinary episode
rules still decide whether the measurement contributes any work.

The tracker makes no block, shield, force or network changes. The damage gate in ADR-0166 D5 remains in force
while #599 is open.

### Work bounds

The ring retains 64 complete dimension callbacks with up to 128 bodies each. A game tick drains at most
32 callbacks, checks 2,048 nearby bounds and processes up to 128 candidate body pairs. Per physics step the
limits are 65,536 cell pairs, 16,384 detailed sweeps and 32,768 query cells. Those three limits also apply
cumulatively at four times their per-step value per game tick. The coarse terrain query inspects up to 8,192
sections per pair.

For two ships whose candidate lists could exceed the cell-pair limit (#1006), a second spatial index
filters the ordered sweep. Each of 64 rows represents a range of possible lower endpoints on another axis.
A right cell can touch a left cell only if the left endpoint lies between the right minimum minus the
maximum left span and the right maximum. Round outward and include boundary rows. Each row preserves
the original order by storing bits at the ordered cell indices. Candidates still need the full overlap
and contact checks. This removes disjoint rows from the budget without changing contact order.
A pair preserves up to 128 simultaneous patches. An exhausted budget produces an explicit refusal. The tracker
builds no whole-hull contact list, and the world queries take no chunk tickets.

The [verification record](../verification/collision-witness/README.md) contains the measured speed matrix,
raw traces and local-query costs for the named hulls.

## Contact mathematics (Issue #646, A3)

`ContactMath` (module `voidcraft-model`, package `dev.voidcraft.model.collision`) is the pure, deterministic kernel
later collision issues use to turn one contact patch into physics: point velocities, closing and slip speed, effective
mass, the ideal normal impulse and a joule ledger. It reads no engine type, no world and no block, mutates nothing,
holds no state, and nothing in the game calls it yet. It computes physics; it deals no damage.

### Inputs and conventions

`ContactInput` is two `ContactBody` values, the world contact point, the unit normal **from B toward A**, a candidate
restitution `e` in [0, 1], and the physics step. `ContactMath.solve(CollisionWitness, e)` builds the input from an A2
witness's own pre-contact samples, placed by its frame at first contact.

* `ContactBody.Free`: mass (kg), world centre of mass, linear velocity (m/s) and angular velocity (rad/s) on world
  axes, the model-to-world rotation, and `ShipKinematics`' inertia tensor: about the centre of mass, on **model** axes,
  row-major.
* `ContactBody.Fixed`: terrain, or a hull the engine holds static (a witness body with no derived impulse). Inverse mass
  and inverse inertia are exactly zero; it is never a pretend heavy ship.
* `ContactBody.Absent`: no physics view. Refused, never treated as zero velocity.

**The inertia convention.** Every lever-arm product is taken in model space: `c = r × n` is rotated onto model axes
and `c_m · I_m⁻¹ c_m` is evaluated by the adjugate. That equals the plan's `c · I_w⁻¹ c` for `I_w = R I_m Rᵀ`;
`ContactMathRotationTest` checks it against an independently rotated world tensor (Gaussian elimination) over 2,000
random bodies and against hand cases for quarter turns about two axes.

### Formulas (master plan sections 3.1 to 3.3, Appendix A)

```text
r_X = p - c_X                      v_X,contact = v_X + ω_X × r_X
v_rel = v_A,contact - v_B,contact  u = max(0, -v_rel · n)   (zero at or below the resting noise floor)
slip = |v_rel - (v_rel · n) n|     kept for shear (C9 #676), never normal crush
μ = mA mB / (mA + mB)              translational; mA against a fixed B
1/m_eff = 1/mA + 1/mB + (rA × n)·IA⁻¹(rA × n) + (rB × n)·IB⁻¹(rB × n)
J_n = (1 + e) m_eff u              +J n on A, -J n on B; estimated, never applied
E_n = ½ m_eff u²                   available, NOT a damage budget
rebound = e² E_n                   dissipated = ½ m_eff u² (1 - e²)
```

The restitution is a candidate tuning, not the engine's response. A measured impulse (from a witness, the whole step's
net response shared across patches) is compared with the ideal one and reported as an implied restitution; it never
replaces the model and never changes what is authorized.

### The joule ledger and what it authorizes

`ContactTrace.Ledger` holds `priorNormalEnergy`, `idealRebound`, `idealDissipated`, `tangentialAvailable` (the slip's
energy, for shear), an optional measured side, the `basis`, and `authorizedDissipated`: the ceiling on crush work any
later solver may assign to the patch, **A and B together**.

| Situation | `basis` | Authorized |
|---|---|---|
| closing at or below the noise floor, separating, resting support | `NOT_CLOSING` | 0, whatever was measured |
| no measurement | `IDEAL_ONLY` | the ideal loss |
| measured loss within tolerance of the ideal | `CONSISTENT` | the smaller |
| measured loss below the ideal (a stiffer rebound, a shield storing energy) | `MEASURED_BELOW_IDEAL` | the measured loss |
| measured loss above the ideal | `IDEAL_BELOW_MEASURED` | the ideal loss; the excess is `unattributed` (friction, damping, other patches) |
| the pair gained energy no known force supplied | `ENERGY_GAINED` | 0 |

A measurement is `ContactObservation`: both bodies after the response (each with its own mass, so a body that lost
blocks is valued as it now is; B8 #666) and the known external work (thrust, gravity, tractors) in the window. The
measured identity `pre + external = post + observedDissipated` is exact by construction, and
`authorized + unattributed = max(0, observedDissipated)` whenever energy was not gained. The tolerance is
`1e-6 × max(pre + |external|, post) + 1 J`.

`authorizedJoules` floors the authorization to whole `Joules` (toward less damage) and saturates at `Long.MAX_VALUE`
with `saturated` set. `ContactWorkBudget` (from `ledger.budget()`) grants work to A and B all or nothing, only when
the sum fits: the same joule cannot go to both ships. How the work divides between them is C2/C4's (plan section 5.3),
not a mass ratio. Joules become EU only through `MechanicalToGameEnergy` (#660), which refuses until calibrated.

**Simultaneous patches.** Each solve is one isolated patch. Two patches of the same bodies each report their own ideal
energy, and their sum can approach twice what the bodies have (`ContactLedgerTest` shows it). Dividing one body's loss
between patches is C4 #671's constrained solver: never sum traces.

### Refusals

`ContactSolution.Refused` with a `Refusal`: `PHYSICS_VIEW_ABSENT`, `NO_FREE_BODY`, `NON_FINITE_INPUT`,
`NON_POSITIVE_MASS`, `OUT_OF_RANGE`, `DEGENERATE_NORMAL` (zero, or more than 1e-8 from unit length: never normalised),
`INVALID_INERTIA` (asymmetric beyond 1e-9 of the trace, singular at its own scale, its symmetric part not positive
definite by Sylvester's criterion, or a negative normal or tangential compliance), `RESTITUTION_OUT_OF_RANGE`, `INVALID_STEP`, `OBSERVATION_INCONSISTENT`, and
`WITNESS_INCONSISTENT` (a witness whose point velocity or closing speed does not follow from its own bodies). The
kernel never throws for bad numbers and never returns a NaN, an infinity or a negative energy (`ContactMathRefusalTest`
fuzzes 20,000 hostile inputs, nearly-symmetric indefinite tensors among them, and checks every double in the trace). An
implied restitution that is not finite (an enormous measured impulse on a tiny effective mass) is reported as outside
the range with no implied value.

**One known approximation.** When A2's response arrives a physics step after first contact, the witness's derived
impulse was taken with the response sample's mass, while the kernel reads the first-contact sample. A mass change in
that one step makes the impulse comparison slightly off; it changes nothing authorized, because the impulse is
reported, never used.

### Numeric policy

| Bound | Value | Why |
|---|---|---|
| Resting noise floor | 6.0e-5 m/s | A1's measurement, not a choice: a hull resting 1,200 ticks on the pad showed at most 0.00006 m/s on Krunch Classic (ADR-0166, "Resting"). A2 admits a witness only above 0.35 m/s, so validated witnesses are far above it |
| Mass | 1e-4 to 1e12 kg | the top is about 800 times a damaged Cosco (1.2e9 kg); the bottom keeps 1/m finite |
| Centre-of-mass speed | ≤ 1e4 m/s | ten times the fastest A6 launch |
| Spin | ≤ 100 rad/s | |
| Lever arm | ≤ 1e5 m | |
| Coordinates | ≤ 1e8 m | |

Within those bounds every intermediate is finite: point speed at most about 1e7 m/s, energy about 1e26 J, impulse about
2e19 N·s. A damaged Cosco at 1,000 m/s onto rock is 6e14 J, exact to 1e-15 relative in doubles. At 3e7 m from the
origin a lever arm carries about 4e-9 m of rounding, under 1e-6 m/s of point speed even at 100 rad/s;
`ContactMathRefusalTest` solves 500 random contacts near the origin and again at x = z = 2.9e7 m and finds the same
answers.

### Cost

O(1) per patch, no scene, voxel or block read: about 300 floating-point operations, and the only allocation is the
immutable trace. `ContactMathBenchmarkTest` measures the worst case (two free bodies with full tensors, slip, a
measurement and an impulse) over 1,000,000 solves; on the development container (Linux, JDK 17) it ran at 0.44 to
0.74 µs and allocated 992 to 1,072 bytes per solve.

### Verification

* `ContactMathGoldenTest`: Issue #646's golden table (reduced mass 2,474,658.904 kg; head-on energies at 10 to
  1,000 m/s; the 9.8592 m/s inelastic common speed; the Endeavour onto rigid ground; 0/30/60/90 degree fractions;
  500 and 866 m/s at 60 degrees; 10x speed is 100x energy; a stationary centre with a spinning tip).
* `ContactMathRotationTest`: hand-calculated off-axis, turned-axis, opposed-spin and nacelle cases; A/B swap symmetry;
  the model-space product against an independent world tensor; and, over 2,000 random pairs, that applying the ideal
  impulse conserves momentum, leaves `v_rel · n = e u`, and loses exactly the ideal energy.
* `ContactLedgerTest`: e = 1 and e = 0, the identities over 10,000 random contacts, zero work when not closing, every
  measured basis, authorized never above the ideal or measured loss, the budget over 20,000 random requests, the EU
  boundary, simultaneous patches and the impulse report.
* `ContactMathRefusalTest`: every refusal, saturation, large coordinates and the fuzz.
* `CollisionWitnessTrackerTest.aValidatedWitnessIsWhatTheContactMathReads` (adapter-fake): a witness the A2 tracker
  produced is solved, agrees with its own closing speed and point velocity, reads its 1,020 N·s derived impulse, and a
  tampered witness is refused.
* `python3 scripts/collision-contact-golden.py`: the issue's golden table and the hand cases recomputed from their
  closed forms in exact rational arithmetic, independent of the kernel (some rows, such as the cos² fractions and the
  e-identity, check the formulas themselves rather than the kernel).

## Contact episodes and the work ledger (Issue #647, A4)

[ADR-0169](decisions/0169-contact-episodes-work-ledger-and-the-two-ship-coordinator.md) records the decisions. The
book is `ContactEpisodeBook` (module `voidcraft-domain`, package `dev.voidcraft.domain.collision`); its values are in
`voidcraft-model` (`EpisodeId`, `EpisodeState`, `EpisodeRecord`, `WorkLedger`, `ContactEpisodeCodec`). It runs on the
server thread in P3, right after A2's tracker, and publishes an immutable `Snapshot` other threads may read. It deals
no damage itself: the crash drivers (B4, C2) spend its admitted work, and while a target's gate is off every pulse's
joules are released `GATE_OFF` the moment they are admitted.

### Episodes, pulses and separation

* One **live episode** per ordered pair (A the smaller ship key, terrain always B). A validated witness for a pair with
  no live episode opens one and admits **one impact pulse**: the joules A3 authorizes (`ContactMath.solve(witness, 0)`,
  floored), fixed at admission and never recalculated. Two patches of one step are one pulse of the larger patch's
  work, never the sum.
* Everything else the pair reports while it has not separated (touching, rest, uncertain, further validated witnesses)
  continues the episode and mints nothing; validated ones are counted as `continuing`.
* **Separation needs evidence:** on 3 consecutive dimension steps, the poses A2 reports for the watched ships put every
  anchor more than 0.10 m apart along the first contact's normal. A step without a pose (an overrun, a skipped tick,
  an unloaded body) neither separates nor touches. The next validated witness after separation is a new episode.
  After a measured hit the tracker retains later poses in that same batch, even when
  the episode did not exist at the start of the server tick.
* Reaching the backing of a removed layer within the continuation window normally
  admits only an increase in closing speed. A rotating ship can instead lift the
  original edge clear and strike new terrain on its opposite edge. After the usual
  three clearance steps, require every old anchor to be above the separation threshold
  and moving outwards at the new contact. All old and new cells must be disjoint
  across the contact plane on both hull and terrain. The response intervals cannot
  overlap. Require complete retained entry evidence, one responding pair and positive
  measured normal work. The new episode uses its own measured loss ceiling.
  A slide or change in mass alone cannot supply that evidence.
* States are the plan's Appendix B.1 names: `OBSERVED` (opened, no work yet or A3 refused), `VALIDATED`, `PLANNED`,
  `PARTIALLY_PENDING`, `COMMITTED`, `DEFERRED`, `CANCELLED`, `CLOSED`. Each transition has a monotonic sequence, a
  reason, a tick and the physics step that caused it.

### The ledger

`generated == pending + reserved + consumed + released` holds for every value, in whole joules (`long`, checked).
P7 `reserve(episode, toA, toB)` makes a numbered slice for both participants; P8 `acknowledge(Receipt)` settles it
once (`COMMITTED`, `ROLLED_BACK` or `REFUSED`); a repeat is `DUPLICATE`, a misfit `REJECTED`. Work leaves without
being consumed only by name:

| Release | When |
|---|---|
| `GATE_OFF` | the target's collision gate is off |
| `EPISODE_CAP` | above `caps.max_joules_per_episode` |
| `BACKPRESSURE` | `caps.max_pending_per_ship` or `caps.max_pending_server` full: refused, not queued |
| `REFUSED` | a protection refused the commit |
| `CANCELLED` | a participant retired, was forgotten, or changed dimension |
| `EXPIRED` | nobody planned it within 1,200 simulation ticks |
| `DORMANT_EXPIRED` | a participant stayed nonresident beyond 72,000 simulation ticks |

Every slice stores the EU it was granted and the `calibration.version` that converted it. Ledger entries carry their
type: `IMPACT` now, `SLIDE` reserved for C9 #676.

### Files: `<world>/voidcraft/collision/`

* `generation`: the boot generation, incremented on storage before use. Episode identities are `ce-<generation>-<n>`.
* `ship-<key>.episodes`: the live episodes whose participant A is that ship (at most 64, 256 KiB), written atomically
  every 20 simulation ticks (once a second at full speed) and at shutdown, **deleted when empty**: a despawn, a match
  reset or a closed contact leaves no file.
* A corrupt, truncated, oversized or misnamed shard is renamed `.unreadable`; a newer schema is left byte for byte and
  its ship is fenced for the boot (no episode involving it); an episode naming a fenced ship that sits in another ship's
  shard is kept and written back unchanged. Neither stops any other ship. An unreadable `generation`
  leaves the run without a book, logged on `voidcraft/collision`.
* At boot every reserved slice is reconciled through a `CommitProbe` (the damage side's durable record of the slice's
  cause, `collision:<episode>:<slice>`), and the probe is asked for causes at or above the saved `nextSlice` that the
  ledger never saw; each is credited once and its sequence never reused. With no damage consumer yet it answers "not
  committed", and the slice's work returns to pending. A damage consumer must make the cause durable no later than its
  blocks (ADR-0169 D6). The match crash sweep's ships end their episodes at boot.
* Ship epochs restart every boot, so a rehydrated episode compares epochs only after this boot has bound them.

### Bounds

1,024 live episodes on the server, 16 per ship; per episode 8 anchors, 8 entries, 16 slices (4 outstanding) and 16
transitions; 4,096 pair floors; 256 trace events; A2 reports at most 4,096 poses, only of ships in live episodes.

`ContactEpisodeBookCostTest` measured, on the development container (Linux, JDK 17), 64 resting contacts each
reported on three physics steps a tick: p50 0.235 ms, p95 0.502 ms a tick; 1,024 (the cap): p50 1.9 ms, p95 3.3 ms
(about 3 µs an episode). One episode's shard is 525 bytes; the heap is about 1.7 KB an episode with 1,024 open.

### Inspecting it

`/voidcraftdev collision episodes` prints the generation, the counts of every event kind, each open and recently ended
episode (state, pulses, continuing witnesses, the ledger) and what the boot read; `... episodes trace` prints the last
256 events (opened, pulse pending/gated/capped/backpressure/suppressed, refusals by cap, reserved, committed, rolled
back, deferred, separated, closed, cancelled, expired, duplicates, stale epochs, reconciliations). Neither prints a
cell, block or component of either hull. With `-Dvoidcraft.bridgeDiagnostics=true` every event is logged at INFO on
`voidcraft/collision`.

### Verification

* `ContactEpisodeBookTest`: one resting contact over 10,000 steps (with "validated" jitter) mints one pulse; release
  and reimpact opens a new episode while jitter and a two-step lift do not; a step without poses breaks the run;
  `timescale`-style skipped and overrun ticks over 2,000 ticks mint nothing; duplicates, older steps, stale epochs and
  a closed pair's late fact change nothing; 200 shuffled, duplicated streams end in identical state; three bodies and
  two patches are separate bounded episodes; reservations settle once and the ledger balances; caps and backpressure
  refuse by name; retirement cancels with accounting and leaves no shard; nonresidency holds then expires; fenced
  ships get nothing.
* `ContactEpisodeRestartTest`: saved before P8, around a commit (power lost before or after the ledger write), after a
  partial commit, while nonresident, after close, and cancelled with a reservation outstanding, each restarted in the
  next generation; and the codec's round trip, every single-bit flip and every truncation refused.
* `WorkLedgerTest`: the identity over 200,000 random operations against a `BigInteger` count, overflow and negative
  refusals, the cap, and the state machine's table. `FileContactEpisodeStoreTest`: generations, deletes, corrupt,
  newer and oversized shards. `CollisionWitnessTrackerTest.theContactEpisodeBookReadsTheTrackersWitnessAndPoses`: a
  real A2 report opens an episode with A3's joules and A2's poses close it.
* `scripts/collision-range-smoke.sh a4-ground a4-ships` (`COLLISION_REPEATS=1`): on a dedicated server with the real
  backend, a hull dropped on stone and rested 600 ticks, and a hull rammed into another at 10 m/s, each read back
  through `collision episodes` and judged PASS/FAIL: one pulse per impact, none from the rest, the ledger balances,
  every joule `GATE_OFF`, the range's reset ends it, and no file is left.

## Authorized soft contact (Issue #664, B6)

Many workflows put a ship in contact with something on purpose, or make her appear where she overlaps it. Each could
wreck ships on a server once collisions deal damage. `ContactAuthorizations` (domain) is the one place that classifies
a contact, **once, when its episode opens**; the decision (`ContactAuthorization`: kind, cause, tolerance, closing
speed, whether it was exceeded) is stored on the episode (shard schema 2; a schema 1 shard reads as an ordinary
impact), so a restart never reclassifies it. `inspect collision` prints it as `authorization #664: ...` and the grants
the ship holds as `grants #664: ...`.

| Kind | Granted by | Scope | Tolerance | Ends |
|---|---|---|---|---|
| `RECOVERY` (`CREATED`) | ship lifecycle `DISCOVERED -> ACTIVE` (assembled, spawned, copied, built from content, launched, loaded) | any body | 12 m/s | seen with no contact for 10 consecutive steps after at least 20, or 200 ticks |
| `RECOVERY` (`TELEPORTED`, `DIMENSION_CHANGED`, `NEW_INCARNATION`) | A2's tracker refusing a step for that reason (`/vs teleport`, `space go`, a dimension change); a scenario turning a ship in place; `WarpRuntime` letting a held hull go; `PlanetRuntime` ending an arrival's crew hold | any body | 12 m/s | as above |
| `RECOVERY` (`INITIAL_OVERLAP`) | A2 seeing a ship begin a step in overlap with a body it was never seen to reach; **once per ship per boot** until a teleport, dimension change or new incarnation | that body only | 12 m/s | as above |
| `RECOVERY` (`BAY_LAUNCH`) | `HangarService` when a launch completes | her carrier only | 12 m/s | as above |
| `RECOVERY` (`MATCH_STAGING`) | `MatchRuntime` when a ship is sided at staging, again when the countdown starts and again at reset; each time her open episodes end `FORGOTTEN` first | any body | 12 m/s | as above |
| `SUPPORTED` (`SPAWN_PAD`, `DRYDOCK`) | a scenario, spawn or drydock clamp letting a held ship go (`holdStill(false)`) | the world | 10 m/s (a 4 m drop is 8.9 m/s) | seen clear of everything (lifted off) as above, or 600 ticks |
| `CONTROLLED` (`BAY_RECOVERY`) | `HangarService` each tick a recovery runs | craft and carrier | 5 m/s and up axes within 30° | 40 ticks after the last refresh |
| `CONTROLLED` (`TRACTOR_DOCK`) | a tractor link latching or changing into DOCK | emitter ship and that target | 5 m/s and up axes within 30° | that link leaving DOCK or ending (12,000 ticks at most) |

Rules: a grant only ever removes impact work, only for its ship and scope, only until it ends, and only while the
closing speed at first contact is at or under its tolerance. Above it the episode is an **impact** with
`exceeded=true` (a 60 m/s "docking" is a ram). A grant a tracker result started is never kept alive by the same
result repeating. A soft episode never hides a later real impact on the same pair: when a validated witness arrives
that the grants in force no longer cover (expired, or above tolerance), the soft episode (which holds no work) ends
`CANCELLED` with reason `AUTHORIZATION_ENDED` and that witness opens an episode of its own. TOW grants nothing: a towed ship striking her tug is an impact. A
grant named by either participant covers the pair. Anything unrecognized is an impact, classified by A2. A soft
episode admits no pulse and stays open until the bodies separate, so nothing in the same contact can admit one later;
`EpisodeRecord` refuses a soft record that carries work. Resting, sleep and wake, chunk loads and `timescale`-skipped
ticks never open an episode by themselves (A2 classifies them as rest or refuses them). Grants are server state only,
never persisted or replicated, written by server systems through `SoftContactGrants` (bootstrap); no client packet or
player command reaches it. Bounded: 8 grants a ship, 4,096 ships, O(grants of the two participants) per opened
episode, and a settle pass over ships holding a grant only.

A `CONTROLLED` contact must also be aligned: the two ships' up axes at first contact (from the witness's own pre-contact
frames) may differ by at most `CONTROLLED_TILT_DEGREES` (30°). Heading is free, because a craft may be docked turned.
An alignment nobody measured (terrain, or an unknown frame) does not authorize a dock. Kinetic shields (#672) ask the
same question with the two hulls' frames, so a docking craft passes her carrier's raised bubble only slowly and level.
A level `CONTROLLED` grant within its tolerance wins over a wider `RECOVERY` grant the ship also holds (a craft just
launched or built still settling), so a slow, level dock is classed as a dock and not as settling.

Known limits: a recovering ship (at most 200 ticks) takes no damage from any body closing at 12 m/s or less (the issue
asks for "no impact energy from any overlap"); a pad or clamp grant covers the whole world, not a region, for 10 m/s
or less until she is seen clear of everything.

Verification: `ContactAuthorizationTest` (every rule positive and negative, the 60 m/s dock, a third body ramming a
recovering ship, expiry by observed state and by timer, a soft contact followed by a real hit on the same pair, a
repeated overlap granted once, resting ships purging expired grants, per-target DOCK revocation, the codec and a later
boot, schema 1, the inspector, bounds).
Alignment: `aDockIsControlledOnlyWhileTheShipsAreAligned`. Integration, over every production system in process:
`HangarServiceTest.issue664ALaunchAndARecoveryAreSoftOnlyAgainstHerCarrierAndOnlySlowly` (a bay launch is recovery
against her carrier only, a recovery is controlled only slow and level, a 60 m/s launch and a third ship are impacts),
`CaptureScenarioIntegrationTest.theCapturesDockAloneIsAControlledContact` (the capture's DOCK grants its pair, its TOW
grants nothing, and no DOCK grant outlives its link) and
`MatchRuntimeIntegrationTest.theCountdownAndTheResetStartEveryMatchShipOverAsRecovery` (staging, countdown and reset each
end the ships' episodes and grant afresh; a 40 m/s crash in the countdown is still a crash).
The live list in #664 section 7 (sandbox, spawn, hangar, capture, copy, teleport, restart, match, `timescale 0.25`)
needs the A6 range's cases and has not been run: live Minecraft testing was skipped at the owner's request.


## Kinetic shields (Issue #672, C5)

[ADR-0179](decisions/0179-kinetic-shield-barrier.md). `KineticShieldBarrier` makes a charged bubble a physical
barrier to another ship's hull, behind `gate.kineticShields`, per dimension, and only with a calibration.

- **When.** P8, after the damage commit. For every ship with a face that can resist (enabled, not collapsed,
  emitters, capacity, at least 1 EU of charge), each other ship in the same dimension is tested. A contact is where
  the nearest point of her occupied box meets the true bubble within 0.1 s. Closing under 0.05 m/s is ignored until
  the hull is through the shell, where any closing counts.
- **How much.** The closing kinetic energy `½ μ v²` (reduced mass) becomes EU through the `SHIELD` layer and drains
  the contact face through `ShieldPowerSystem.planImpact`/`commitImpact`, the shield system's own accounting.
  Absorbed whole: the closing motion stops (`HELD`). Overflow or a frequency bypass: the face collapses by the
  existing rule and the hull keeps the speed the unabsorbed energy is worth (`OVERLOADED`), reaching the hull as an
  ordinary ram whose energy is what is left.
- **Frequency.** ADR-0161 D2: the hull meets the bubble at the frequency her own raised face toward the defender
  radiates; with no raised face she meets it unmatched.
- **Force.** Equal and opposite impulses along the shell's normal through both centres of mass, carried as the
  actuator frame's one-time `impulse` and applied on that frame's first physics step only. No restitution: the
  shield never gives energy back.
- **Exemptions.** B6 controlled contacts within tolerance only: a level tractor DOCK, bay recovery and a bay launch
  against her own carrier. A spawn, teleport or pad grant never exempts a pair. A hull whose box already holds the
  centre of a bubble that was not holding it is inside-origin and passes.
- **Crush gating.** With the gate on, a ship-against-ship crush is refused only while the barrier is holding that
  pair (40 ticks of memory). A ground crush can reach a shielded hull. Local polarization applies there (#674).
- **Order.** Contacts in a tick are resisted one after another on the velocities earlier impulses leave, starting
  from a rotating ship, and an impulse is counted as applied until physics has observed it (two steps), so lag does
  not push twice. A hull already through the shell is eased out at no more than 0.25 m/s. A face is remembered only
  while it is holding.
- **Bounds.** 1,024 pair tests and 32 resisted contacts a tick, 4,096 remembered faces.

`collision stats` prints `kinetic shields #672: held= overloaded= exempt= face-down= refused= inside= pairs=
truncated= uncalibrated= remembered=` and the last four contacts (`shield HELD ship#… face=… closing= joules= eu=
absorbed= impulse= remaining= intruder= tick=`).

### Verification

`KineticShieldBarrierTest`: the 10 m/s hold, overload and collapse of only the contact face, no rebound or energy
gain, 2,000 ticks of low thrust, a face losing its charge, a lowered shield, the gate and calibration, inside origin,
exemptions, separating or distant hulls, an impulse for its own tick only, the frequency match, a lagging server, a
second hull behind a held one, a deep first contact, and the Stage 1 table
in ADR-0179. `VsActuatorFrameExpiryTest` pins the impulse to the first step of a held frame.

### Not yet covered

- The live range cases and `verification/collision-kinetic-shield/`, the two-client stop position, and the shield
  smokes re-run with the gate on: not run (live Minecraft testing was skipped at the owner's request).

## Local polarization (Issue #674, C7)

Once contact reaches either hull, each exterior column offers its apportioned joules to the exact struck cell.
A cached bit mask identifies at most 63 covering emitters. Only a working projector whose activation wave reached
that cell and whose polarization demand received power can couple the blow to the section. Interior paths, transmitted
structural loads, unpowered cells and empty breach seals bypass this check.

The strongest covering projector's served fraction times its current health fraction determines the accessible
fraction of the section's capacity. The inaccessible portion stays reserved at the bottom of the charge range,
so splitting a hit across slices cannot unlock extra capacity. Each column draws whole EU using the operator's
collision calibration. Unconverted joules and excess work continue to the material planner.

P7 shares a tentative balance per section. P8 checks the cell, live emitter, coverage and charge again. The damage
engine reverses all section withdrawals if the contact commit fails. Success publishes at most six section impacts
using the existing heat, regeneration delay, power demand, persistence and ripple handling. A fully absorbed slice
reports `FIELD` and queues no topology change. The coordinator records the combined work once. Polarization adds
no second physics impulse.

## Ground contact policy (Issue #650, B3)

`GroundContactPolicy` names how a ship met the world from what was measured: the solved contact normal (B toward A),
the closing and sliding speed at the contact point (#646), the authorization the episode opened under (#664) and the
world cell's own material and collision shape (`CollisionMaterialPort`). It decides no work and admits no pulse:
ContactMath and the episode book still do, and #649's planner still picks the cells. It is printed by
`/voidcraftdev inspect collision <ship>` as `ground #650: <kind> facing=<facing> surface=<surface> closing=… sliding=…`.

| Kind | Rule |
|---|---|
| `TRANSIENT` | the episode opened under a recovery grant (teleport, assembly, dimension change, overlap, staging) |
| `SUPPORTED` | it opened under a pad, clamp, bay or tractor-dock grant |
| `REST` | closing speed under 0.25 m/s: support, never impact |
| `SLIDE` | sliding more than three times faster than closing: a scrape |
| `FLOOR_IMPACT` | closing onto a surface whose normal is within about 25° of up |
| `OVERHEAD_IMPACT` | closing onto one within about 25° of down: an overhang struck from below, however the centre moves |
| `WALL_IMPACT` | the normal is within about 17° of horizontal |
| `SLOPE_IMPACT` | anything between |
| `UNKNOWN` | not terrain, or the kinematics were refused |

Surfaces: `SOFT` (a full cell of hardness 0.6 or less: dirt, sand, grass, gravel, snow), `RIGID` (any other full
cell), `PARTIAL` (a slab, stair, fence or other partial shape, never treated as a flat floor), `UNBREAKABLE` (hardness
below zero), `NONE` (no collision shape: fluids, decoration) and `UNKNOWN` (not read: unloaded or refused, never air).
There is deliberately no "safe below N m/s" rule here: whether a contact does damage is the work ContactMath admits
against the materials #649 plans, and landing gear (#665) is where a mechanical tolerance belongs.

What B3 inherits rather than re-implements: a ship resting on the ground opens one episode and admits one pulse, and
10,000 ticks of rest add none (A4's separation rule); a parked ship dropped or driven into the ground again opens a new
episode with one new pulse; a teleport, assembly, pad, clamp, dock or bay contact is soft (B6); unloaded or unread
ground is refused by the witness (A2), never treated as air. World edits require the extra B9 permission below.

The range's `b3-*` cases (`scripts/collision-range-smoke.sh b3-drop-stone-10 …`) drop a hull at 10, 30 and 100 m/s
onto stone, at 30 m/s onto dirt and at 10 m/s onto a slab pad, drive one up into an overhang at 30 m/s and along a
ramp at 20 m/s, and fly one 10 m over a pad at 100 m/s. The driver reads each new terrain episode's `ground #650`
line from the live inspector and prints PASS/FAIL against the expected kind and surface, and that the pass opened
no ground episode at all.

## Ground-crash damage (Issue #651, B4)

`GroundCrashDriver` (domain) is the one path by which a ship hitting the world's terrain damages her own hull. It
consumes only work the episode book (A4) has already admitted, and it changes blocks only through the damage
engine's contact ingress (B5, ADR-0177). It never calls `setBlock`, sends a blast sphere or casts a ray.

**P7**, before the damage queue resolves, it takes at most four open terrain episodes with pending work per tick:

1. It refuses while `shipTerrainDamage` is off, the dimension is switched off, or the episode is deferred, waiting
   for settlement or ended.
2. With `kineticShields` disabled, a charged, enabled shield face gates contact. With it enabled (#672),
   the bubble does not hold a ship off the ground. Local polarization can still absorb work on the keel.
3. It measures the footprint (`GroundContactColumns`). The witnessed exterior cell and the eight cells beside it on
   the contact plane are each clipped against the world cell beneath them, using both cells' resident collision
   shapes (a slab is half a cell). This is done at the compression pose: the first-contact pose advanced by the
   pre-contact point velocity for one physics step. A cell with air beneath it contributes nothing.
4. It loads every column with the measured impact force spread over the measured area:
   `pressure = effective normal mass × closing speed / step / area`. The effective mass is A3's trace value when
   there is one, otherwise the body's mass. A heavier or faster hull therefore crushes more, and a broad keel
   spreads the same blow thinner. Hull plate yields at 500 kPa on impact, so a soft touchdown yields nothing.
5. It previews one bounded crush slice with the engine's own planner (`DamageEngine.contactPlanner()`, up to 256
   scans and 64 mutations).
6. It converts the slice's joules to EU through the one calibration (`MechanicalToGameEnergy`). Without a
   calibration nothing is reserved or damaged.
7. It reserves exactly the slice's joules under the cause `collision:<episode>:<slice>`, and admits the slice.

**P8**, after the damage commit, it commits each admitted slice. It then acknowledges the slice `COMMITTED` with
the joules consumed and the EU granted, and adopts the plan's next cursor. A refused commit is acknowledged
`ROLLED_BACK`: the slice's work returns to pending and the cursor keeps its pre-preview frontier
(`retryAfterRollback`).

An episode whose patch finished, or that has no footprint, is not planned again. Its remaining work stays in the
ledger until the book closes the episode.

`/voidcraftdev collision stats` prints the line
`ground crash #651: committed=… joules=… cells=… rolledBack=… cursors=… lastRefusal=…` and the last six outcomes.

### Verification

- `GroundContactColumnsTest`: a flat keel gives nine columns, a one-cell tip one, a ledge six, a slab its own half
  cell, and a ship against a ship none.
- `GroundCrashDriverIntegrationTest` (adapter-fake) runs the real `DamageEngine`, the real B2 planner and a real
  episode book:
  - a 20 t hull landing at 60 m/s loses keel blocks, and the slice's work is conserved and settled;
  - later ticks carry the same episode on;
  - without the gate or a calibration nothing is reserved;
  - a raised shield gates the crash off;
  - a 1.5 m/s touchdown crushes nothing.
- Live: `COLLISION_CLIENT=1 COLLISION_VIDEO=1 scripts/collision-range-smoke.sh b4-drop-stone-40 b4-drop-stone-1 ...`
  (see [`collision-range.md`](collision-range.md)).

### Not yet covered

- Ship-against-ship damage: C1 and C2.
- The issue's material matrix, three hull sizes, two-client and restart acceptance: these are tracked on #651
  itself.

## Terrain fracture (Issue #667, B9, experimental)

Set `gate.terrainDeformation=true` in `config/voidcraft-collision.properties` to allow excavation.
Leave it off on servers whose land claims do not veto anonymous actors through Fabric's before-break event.
A player-placed stone block is indistinguishable from natural stone. Protect builds even when made of plain rock.
The same opt-in covers ordinary non-persistent vanilla leaves. The server refuses persistent
leaves, including those placed normally by a player. A state change or protection veto stops
the ray at that leaf. A cut pays the material cost even when the next cell is air. A tree trunk
does not inherit permission to break from its canopy.

The opening ground slice and new slide witnesses can spend work on world cells. Several physics steps
can arrive together. If they include both the strike and separation, the first slice may still share the
measured work with the ground during that same server tick. After separation, a later tick, another slice
or a sliding contact cannot start a new excavation from that observation.

Each clipped hull column
traces its centroid from contact along one 60 Hz step of pre-response point motion. Leading columns go first
so a trailing column cannot hide fresh rock ahead. A pitched hull may leave air between a
column centre and the first contact plane. A rotated hull can supply the separating axis even when
it strikes a world-aligned face. If the contact point lies on the terrain voxel boundary along the
dominant normal axis and the ray enters that face, measure clearance along the ray to the fixed
boundary. Keep the measured plane for ambiguous axes and contacts inside a voxel. Count this
approach against the same travel.
Stop at gaps behind the plane, unpaid blocks or unavailable data.
Each column receives its area fraction of the available work. The terrain fraction of that share is the
hull yield divided by the sum of the two yields. Both use the mechanical catalog. A block needs the full
crush or shear work and enough pressure to yield. Only that integer cost comes out of hull work.

The server checks resident, ordinary ground from the explicit `TerrainFracture` list. Shipyards, match
arenas, protected spawn, outside the border, unbreakable blocks, fluids and block entities are excluded.
Only a committed hull slice can spend a world reservation. The server rechecks the gate, exact block state,
protection and Fabric break veto before each removal. Failure stops that ray. Vanilla replicates the air
changes. Drops and neighbour cascades are suppressed. Journal schema 3 records the world stage and spent
joules, reads versions 1 and 2, and refuses the remainder on partial or uncertain commits. A server crash
can lose edits in unsaved chunks. Recovery never reapplies them to replacement terrain.

`collision stats` includes `terrainJ`. The [test evidence](../verification/progressive-collisions/terrain.md)
covers the transaction and footprint. This approximation uses a measured response after VS has already
resolved motion. It does not couple excavation into the substep or simulate unsupported terrain collapse.

## The slice coordinator and its journal (Issue #668, C1)

Every collision slice's damage is committed through `ContactSliceCoordinator` ([ADR-0169](decisions/0169-contact-episodes-work-ledger-and-the-two-ship-coordinator.md)
"D9 as built"): one reservation for both sides in P7, journalled before anything is staged; in P8 a preflight of every
side in ship-key order (`DamageEngine.preflightContact`, which mutates nothing), then each side's commit in ship-key
order, each recorded in the journal as `COMMITTING` before it runs and `COMMITTED` after. A transient fault on either
side rolls the whole slice back; a protected, nonresident or absent side has its share refused by name and the other
side commits only its own share. The ground-crash driver (#651) commits through it too.

The journal is `<world>/voidcraft/collision/slices/slice-<generation>-<ordinal>-<n>.journal`, one small text file per
slice in flight, deleted once the episode shards hold the settlement. At boot it answers the book's commit probe, so
a slice committed before a crash is settled from what committed and never committed again; a side whose commit never
started goes back to pending. An unreadable file is set aside as `.unreadable` and its episode's reserved slices are
refused in full. `collision stats` prints the coordinator line (`committed`, `rolledBack`, `refused`, `journalHeld`,
`journalWrites`, `journalMeanMs`, `journalBytes`).

`-Dvoidcraft.collision.faultPause=after-reserve|between-commits|before-acknowledge|before-publish` (with the developer
flag only) blocks the server thread at that point of the first slice to reach it and logs
`collision fault pause reached`, for a `kill -KILL` harness.

## Terrain residency on approach (#1008)

A server weather update in VS 2.4.11 projects a shipyard precipitation column into world space. The VS adapter's
`ShipWeatherMixin` checks that the projected height and possible biome columns are already resident. Otherwise it
skips that precipitation sample with VS's below-world marker. Checking the marker before biome lookup also
prevents projecting an occluded sample a second time. Resident samples continue through VS. This changes neither
terrain collision permissions nor physics ownership. See the [ridge probe](../verification/helm-impacts/README.md#projected-weather-during-the-lower-ridge-approach-1008).

## Broad flat landings (live finding, 2026-12-12)

A flat keel that lands off the block grid touches up to four ground cells under every hull cell in the same instant.
The tracker used to discard a pair whose simultaneous first-contact patches exceeded `MAX_PATCHES_PER_PAIR` (128) as
`BUDGET`; a 7x7 test hull dropped at 38 m/s was therefore never witnessed, and only its 1.4 m/s rebound was. It now
keeps the first 128 in its fixed visiting order and witnesses the impact from them
(`CollisionWitnessBroadFaceTest`, a 12x12 keel making 576 patches).

## Ship-against-ship crush (Issue #669, C2)

`ShipCrashDriver` is the two-hull counterpart of the ground-crash driver, behind its own gate
(`gate.shipShipDamage`, `CollisionGate.SHIP_SHIP_DAMAGE`). For each open episode between two ships with pending work:

1. **Measure both hulls.** `ShipContactColumns` clips the witnessed exterior cell of each hull, and the eight beside
   it on the contact plane, against the other hull's resident shapes. For two full-cell faces, `ContactTiles`
   clips the occupied pieces of the opposing layer at a common compression pose within one physics step of relative
   motion. Each target cell contributes one column. Its area is the sum of the pieces, its centroid their area-weighted
   centre and its depth the occupied volume divided by area. Gaps supply no load. The same calculation handles full
   cells against terrain. Partial shapes retain the individual shape probes. Each hull gets its own patch on the
   same episode patch ordinal.
2. **Divide the work once.** `ContactCrushPlanner.front` reads each layer’s remaining integrity work and
   lowest impact yield. Rigid and protected material cannot yield. The initial force estimate uses effective normal
   mass and closing speed over one step. Each hull has its own measured bearing area. The pressure on a spreading
   load uses the surveyed layer area, including candidates outside the current page.
   `CoupledCrushFront.split` tests each layer against its own pressure. A lower ratio of yield pressure to
   applied pressure means the layer needs a smaller fraction of the applied load to fail. For the same force on
   both sides this compares yield pressure times area. The lower ratio takes work first. Within 1% the layers
   share by inverse resistance. Remaining work stays in the episode until a later page, exit, or refusal.
   Capped pressures and discrete layer updates make this an approximation. The split affects damage only.
3. **One slice, both sides.** Each tick each hull's cursor previews one bounded slice; the coordinator (C1) reserves
   both shares under one sequence, both are admitted, and in P8 each side commits at most once in ship-key order. A
   hull whose share is refused for good (protected, not loaded) stops; the other's damage stands. A slice neither
   commits returns to pending and both cursors retry. A hull that spent nothing in a slice its partner committed is
   carried to the next sequence (`ContactCrushPlanner.resequence`).

A raised shield face on **either** ship gates the episode off (`gated: A shield up`). With
`kineticShields` on (#672), a shield gates it only while that ship's bubble is holding the other hull off; once the
face overloads and the hull reaches hull, the remainder crushes as an ordinary ram. Local polarization (#674)
applies independently to each side.

`collision stats` prints `ship crash #669: committed= joulesA= joulesB= cellsA= cellsB= rolledBack= cursors=
lastRefusal=`, then each episode's split (`split <rule> retained= pressure= joulesA= joulesB=`) and each slice.

### Verification

- `CoupledCrushFrontTest`: equal materials split to the joule, a rigid side sends everything to the soft one, the
  weaker front crushes first then armour behind it shares evenly, below both yields nothing deforms, a passed-through
  hull retains the rest, 5,000 random fronts never create or lose a joule, and swapping A and B mirrors the split.
- `ShipCrashDriverIntegrationTest` (real `DamageEngine`, fake ships): two plate hulls both lose integrity in the first
  slice, split evenly; plate into belt armour puts the work on the plate and leaves the armour untouched; a target
  moving away generates less work; no gate, no damage; a shield on either hull gates the ram; every consumed joule is
  one side's committed slice.
- Live: `scripts/collision-range-smoke.sh c2-ram-plate-40 c2-ram-armor-40 c2-ram-plate-2` rams a plate hull at 40 m/s
  into a resting plate hull (both must commit), into a belt-armour hull (the plate rammer must take more) and at
  2 m/s (nothing commits), judged from `collision stats`.

## Scrapes and glancing blows (Issue #676, C9)

With `gate.scrapeDamage=true`, a contact that keeps sliding does sliding work every step it slips, and that work wears
the surface it slides over (`W_slide`, master plan §3.4).

- **The witness.** A hull resting on a full ground cell (or two hulls already overlapping flank to flank) meets no new
  cell as it slides, so the swept test sees only the standing overlap. `CollisionWitnessTracker` witnesses that as a
  `VALIDATED` result with reason `SLIDING` when the measured slip at the contact is at least 0.5 m/s, motion along the
  normal is under 1 m/s, and the engine's measured response holds them together: the ground supporting at least half
  the hull's weight over the step, or a separating response of at least 0.01 m/s between two hulls. The keel's own
  overlap of the next cell of the same floor layer is that floor, not an obstacle; a step whose top is above the layer
  is kept. A sliding witness's closing speed is a 1 mm/s floor, so it puts no measurable impact work on an episode.
- **The work.** `ContactEpisodeBook` admits each slipping step's `SlideMeasure` (friction 0.45 times the measured normal
  force times the slip over the step, capped at the pair's measured tangential energy loss) as a rolling `SLIDE` ledger
  entry. No slip, no work; a resting hull under static friction admits nothing.
- **The wear.** `GroundCrashDriver` (and `ShipCrashDriver` for pairs) plans a scrape patch over the surface columns under
  the contact and spends the admitted work in shear (`MechanicalWork.Mode.SHEAR`). A sliding surface touches only at its
  asperity tips, whose real contact pressure is at yield whatever the nominal pressure (Archard), so any loaded slide
  abrades; the work and each cell's shear work decide how much, surface layer first.

### Verification

- `CollisionWitnessTrackerTest`: a keel sliding a centimetre into a floor is witnessed from its slip and support; one not
  held up is not; two hulls sliding flank to flank are witnessed from their slip and separating response.
- `GroundCrashDriverIntegrationTest`: a hard belly slide wears only the keel layer and balances the ledger; a slide under
  the hull's own weight still wears the keel; capital armour wears less than plate; a hull resting without slip is never
  scraped.
- Live: `scripts/collision-range-smoke.sh c9-slide-stone-12 c9-graze-ships-30`. The first live run (2026-12-12) found
  both gaps above: no sliding witness at all (every step was an initial overlap or a seam "hit"), and at 30 m/s the
  hull left the 33 m pad, so the slide case runs at 12 m/s.

### Not yet covered

Frictional heat: hull cells have no thermal seam, so frictional work warms nothing (a named gap, as the issue allows).

## Collision events and effects (Issue #683, E1)

A committed collision is drawn on the struck hull, from authoritative outcomes only.

- **Cue.** In P8, `GroundCrashDriver` and `ShipCrashDriver` feed committed slices to `CollisionCueBook`.
  The first cell debited for polarization anchors a field cue. A fully absorbed hit stops there. Only the remaining
  material work contributes to crush or scrape severity. A rolled-back, refused or protected slice offers none.
  - A material cue identifies the ship and episode.
  - `CRUSH` indicates crushing and `SCRAPE` indicates wear.
  - The anchor is the broken cell centre nearest the contact patch centroid, falling back to the patch centroid
    if no cell broke. A dent sends no fracture material.
  - The normal points out of the struck face.
  - Crush severity sums five ticks of committed material work on this hull in this episode.
    The bands in joules are `LIGHT` < 1 MJ ≤ `MODERATE` < 10 MJ ≤ `HEAVY` < 100 MJ ≤ `SEVERE`;
  - A scrape track runs up to 6 m along the slide.
- **Book cap.** The book holds 64 cues a tick. Past that a decorative cue is dropped first, then the newest, and
  every drop is counted.
- **Wire.** `CollisionEventWire`, `voidcraft:collision_event`, server to client: a version byte, then 1 to 16
  events. Each event carries the client-facing ship id, never the server key, and the episode's generation and
  ordinal. Ship-local points are doubles: shipyard coordinates sit near 28 million, where a float resolves only 2 m.
  Version 3 adds one byte for the original fracture class. Both sides must update together.
  The decoder rejects a fracture on any kind except crush and scrape. It also refuses:
  - a wrong version;
  - a bad ordinal;
  - a non-finite coordinate;
  - a normal that is not unit length;
  - a track end on anything but a scrape;
  - a short or long buffer;
  - anything over 1,554 bytes.
- **Who is sent it.** `CollisionEventProjection` (bootstrap) drains the book every server tick. It sends each player
  in the ship's dimension within 160 m of the anchor at most 16 events a tick (`overflow` counts the rest). A ship
  her stealth field hides is not shown to anyone who is not aboard her, the same rule as ADR-0148's hull field
  events. The D1 crack overlays (`DentProjection`) now follow that rule too. Nothing is replayed to a late joiner;
  the world already shows the damage.
- **Drawing.** `CollisionEffectsClient` carries the anchor into the world with the ship's current render transform,
  so a burst lands on a moving, turning hull.
  - `CollisionEffectPlan` asks for at most 16 particles an event: sparks and smoke for a crush; for a scrape, sparks
    at up to 8 points along the track. Sparks leave the face and follow the slide. Heavy ground impacts
    blow dust back from the terrain. Material fragments spend the same grant and start at the fracture anchor.
    Plating, armor, stone, machinery and glass use representative vanilla textures.
  - The particles come out of the shared hull-spark budget (`HullImpactSparkBudget`, capped per tick by the
    graphics preset's `hullSparksPerTick`), so a burst of collisions costs no more than a burst of weapon hits.
  - The layout is seeded by the event, so two clients draw the same burst.
  - A shield contact and an absorbed blow ask for nothing here. Their own presentations draw them when C5 and C7
    send those kinds.
  - The first 64 effects of a session are logged on `voidcraft/collision` (`collision vfx CRUSH HEAVY ship=…
    at=(…) particles=…`), as evidence of where they were drawn.
- **Kill switch.** `-Dvoidcraft.collisionVfx=off` draws nothing and changes nothing else.
- **Diagnostics.** `collision stats` prints `collision cues #683: offered= dropped= drained= pending=; sent= bytes=
  overflow= unplaced=` and the dent presenter's line.

### Verification

- `CollisionEventWireTest`: a full batch of every kind round-trips under its ceiling, and a shipyard anchor keeps its
  half block. A wrong version, too many events, a bad kind, a non-unit normal, a NaN, a stray track end, and a short,
  long or oversized buffer are each refused.
- `CollisionCueBookTest`: a 100-contact burst keeps 64 cues and every crush over every scuff; a full book refuses
  and counts.
- `CollisionEffectPlanTest`: no kind or band asks for more than 16 particles; a crush gets only its grant and bursts
  out through the struck face; a scrape trail runs from its anchor to its end over 8 points; the same event gives
  the same burst.
- `GroundCrashDriverIntegrationTest`: a hard landing gives one crush cue at the keel facing down, and a belly slide
  gives scrape cues whose tracks run the way the hull slid.
- Live: the filmed collision range run carries a real client. Its log holds the drawn effects and the server's
  `collision stats` holds what was sent.

### Not yet covered

- `BREACH` and `CONTACT_CUE` are defined but not yet emitted. `SHIELD_CONTACT` awaits C5.
- Frame-time percentiles with effects on and off on an Endeavour and a Tempest crush.
- The renderer matrix (vanilla, Sodium, Iris) needs a real GPU display, not this container's Xvfb.
- A graphics-page switch: only the system property turns the effects off for now.

## Structural shock (Issue #679, D3)

A hard impact shakes the machinery near it even where no block is crushed. With `gate.structuralShock=true` (and
`gate.shipTerrainDamage`), the first slice of a ground crash reserves `caps.shock_permille` thousandths of the episode's
pending work (default 20, ceiling 250) *before* the crush is planned, so crush plus shock never exceeds what the episode
generated. `0` leaves the crash exactly as it is with the gate off.

Issue #682 (D6) adds the inertial dampers' ratings to the same file: `damper.standard_acceleration` and
`damper.capital_acceleration` (m/s^2, refused below the 24 m/s^2 ordinary-flight floor), `damper.standard_pulse` and
`damper.capital_pulse` (m/s of velocity change), `damper.recovery_permille` (a second) and `damper.transient_joules`
(per absorbed m/s). See [ADR-0079](decisions/0079-artificial-gravity-and-inertial-dampers.md) Amendment 4.

`StructuralShock` spends that share in the same P7 plan and P8 commit as the crush (`ContactDamagePlan.withShock`):

- the wave starts at the patch's exterior cells and travels breadth-first through **occupied cells only**, at most
  `MAX_RADIUS` (8) steps and `MAX_CELLS` (256) cells, in a fixed cell order, so the result does not depend on the order
  witnesses or columns arrived in;
- each cell passes on 600 thousandths of what reached it, a structural rib or bulkhead plating 850, and air nothing: a
  gap stops it;
- a component cell takes integrity points at its block's sensitivity (reactors 1000, computers and arrays 900, engines
  and thrusters 800, emitters 700, consoles and seats 600, conduits 300, other machinery 500) and its own crush work per
  point, and its components lose the same points as health (`ComponentStrike.healthAfterCellDamage`);
- a shock never takes a cell's last point, so it removes no block, and it strikes no cell the same slice's crush already
  changes;
- at most `MAX_STRIKES` (8) components, each strike's joules taken from what is left of the share, nearest first; what
  the strikes do not spend stays in the episode's ledger as unspent work.

Only the first committed slice of an episode carries a shock: a hull resting or re-witnessed on the same episode adds
none. Every strike is one `shock <block> at <cell> distance=<n> components=<key>:<before>-><after>` outcome in
`/voidcraftdev collision stats`, and the driver's line counts `shocks=` and `shockJoules=`. Revalidation at P8 rechecks
each struck cell (protection, occupancy, material, integrity and the same strikes); any change re-plans the slice.

### Verification

- `StructuralShockTest`: attenuation with distance, an air gap stops the wave, a rib carries further than plate, the
  last point is never taken, the strike cap, and 200 random hulls whose strikes sum to the result's spend, never exceed
  the share and do not depend on seed order.
- `GroundCrashDriverIntegrationTest.aHardLandingShakesTheEngineAboveTheKeelWithoutRemovingABlockOfIt`: a 60 m/s
  landing through P7 and P8 costs an engine on the deck health, leaves its block, conserves the ledger, and a repeated
  witness adds no second shock; `aZeroShockShareIsTheSameCrashAsTheGateOff`.
- Live: `scripts/collision-range-smoke.sh d3-drop-engine-40` drops a plate hull carrying a `voidcraft:main_engine`
  (range hull material `hull_plate_engine`) onto stone with the gate on and judges the engine's strike from the server's
  outcome lines.

### Not yet covered

Ship-against-ship rams carry no shock yet (`ShipCrashDriver` plans none); scrapes carry none by design.

## Crew effects (Issue #681, D5)

`gate.crewEffects` lets an admitted crash pulse reach the players aboard the hull (ADR-0079 Amendment 5). The episode
book queues one `CrewPulse` per hull per admitted impact (the hull's measured change of velocity and spin across the
response, from A2's witness), and `CrewEffectsHook` drains it after P8, so a pulse that the gate, the dimension or damage
protection refused reaches nobody. `CrewEffects` assesses each player once a pulse (`CrewPulseLedger`) and charges the
serving damper (Issue #682) once a pulse a field; `CrewJolt` turns the felt change into a tier. The outcome is logged as
`crew <ship> <player> <tier> <posture> felt= absorbed= health= generator= episode= pulse= tick=` on
`voidcraft/collision`, and `collision stats` prints a `crew effects #681:` line with the tier counts.

- Unit: `CrewJoltTest` (tiers, posture, deck direction, a slow push and ordinary flight feel nothing, the spin lever
  arm, one ram on three dampers), `DamperCapacityTest`, and `DamperBookIntegrationTest` through real discovery and power
  (two crew in one field share one damper charge, a pulse is felt once). `SlideWorkTest` checks one crew pulse a hull.
- Live: `scripts/collision-range-smoke.sh d5-crew-endeavour-40` with `COLLISION_CLIENT=1` boards the real camera client
  onto an Endeavour's bridge (`/voidcraftdev planet board`) as she is dropped onto the ground, and judges its tier from
  the server's `crew` line.

## Collision sound and shake (Issue #684, E2)

Every committed collision event also plays a sound on the clients it is sent to, and a crash D5 judged reached a
player shakes that player's view by what they felt after the dampers (`voidcraft:crew_jolt`, sent to them alone). The
cue table, the voice and loop limits, the listener convention and the settings are in
[`combat-audio.md`](combat-audio.md#the-collision-cues). Both are presentation only: nothing a client hears or feels
changes what happened.

## Crew alerts (Issue #685, E3, first slice)

A committed collision slice (`DamageKind.CONTACT`) raises `HULL_CRUSHED` through `ShipAlertFeed`, not the weapons'
`HULL_BREACH` event: WARNING when the slice crushed a block away, CAUTION when it only dented the hull, nothing for a
slice of component shock alone. It names the first cell changed, lives 200 ticks and is announced to everyone aboard,
so a crash's slices update one alert. The breach condition (`ShipConditionDerivation`) still holds while a crushed hull
is open.

Each hull's share of a committed slice is also an `ImpactReport` (`useImpacts` on both crash drivers), in the words its
Helm is answered with, in the manner of a fire result: `IMPACT: FWD HULL 12.4 m/s`, or `SCRAPE: VENTRAL HULL 29.9 m/s`
for a slide's track. The side is the face the blow came through (the patch's outward normal on her own axes, ties as
the shield faces break them) and the speed the closing speed, or the slip for a scrape. The server logs each on
`voidcraft/collision` as `impact ship#N <words> episode= joules= cells=`. `RecentImpacts` keeps each hull's last one for
200 server ticks and the Helm projection carries it (`HelmImpactProjection`, seven bytes); the Helm console draws it
above its panel and in the flight view.

The Helm's collision warning is `CollisionWarning` (pure: two spheres moving straight, the time to first touch and the
closing speed; CAUTION within 15 s and 10 m of margin, COLLISION when they touch within 5 s; the ground by the time to
the first solid cell of a probe along her velocity). `HelmCollisionWatch` computes it at most once a tick, only for a
ship whose Helm readout is being built, from the nearest 32 contacts her crew's sensor ledger discloses
(`SensedCollisionContacts`: a cloaked or unscanned ship is never there, so it never warns, and the contact's token is
not sent) and a probe of at most 64 cells and 256 m (`WorldTerrainProbe`) using the same resident terrain adapter
as impact detection. A ticket alone cannot guarantee that a full chunk is ready. If the queried cell or
a neighbour needed to calculate its shape is unavailable, the ray ends with `TERRAIN NO DATA`. It rides in the Helm projection (`HelmWarningProjection`, seven bytes) and is drawn as
`COLLISION CONTACT 4.8 s 40.0 m/s`. Lumen's `helm_status` renders both, so "computer, are we going to hit anything?"
reads the same feed. Autopilot, `CourseKeeper` and ENGAGE ALL do not act on it (a separate issue).

Still to come under E3: hard landing and gear overload (B7), shield impact (C5), polarization depleted (C7), support
disconnected (D2), the warning on the seat HUD and flight strip, and the Damage Control, Engineering and MSD rows.

## Severed sections (#678, #680)

A committed pylon cut can leave an intact engine without a load path. The server checks the
surviving blocks within a shared per-tick budget. A proven detached region keeps its blocks
and mass on the original VS ship. Its machinery goes offline. The systems schematic tooltip
says “support disconnected”. Replace the missing structural blocks to rejoin it. Repairing
the engine alone cannot reconnect the hull. A temporary breach field seals a leak
without restoring structural support. The developer inspections for collision and
condition list unresolved checks and disconnected boxes.

[ADR-0181](decisions/0181-structural-support.md) describes the observation limits and save
format. [In-process verification](../verification/progressive-collisions/support.md)
covers a committed cut, a surviving brace and a repair. The dedicated Damage Control cause
and live cascade remain open.

Independent fragments require a separate decision on partition selection, block ownership
migration, new bodies and mass and inertia, retained component and crew state, identities,
persistence, spawn limits, salvage rights and atomic multi-ship transactions.
