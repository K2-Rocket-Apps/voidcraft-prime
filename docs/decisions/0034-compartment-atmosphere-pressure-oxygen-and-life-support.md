# ADR-0034: Compartment atmosphere — scalar gas state, bounded flow, life support, and durable rebinding

- **Status:** **Proposed** — the gas model, the bounded flow solver, the life-support source/sink,
  the topology reconciliation, the durable store with its v1 migration, and the role-scoped
  projection all run on every
  `./gradlew :voidcraft-model:test :voidcraft-domain:test :voidcraft-application:test :voidcraft-persistence:test :voidcraft-replication:test :voidcraft-diagnostics:test`.
  The fake-Ship-API integration test belongs to the root `test` task; on the development host used
  here that task cannot resolve its LWJGL dependencies — a pre-existing condition reproduced on
  the unmodified base commit `f299133`, unrelated to this change — so it was executed directly
  against the compiled test classpath through the JUnit platform launcher (8 tests, 0 failures)
  and is left to CI to run through Gradle. Absolute ADR-0003 tick budgets remain blocked on the
  unregistered `ref-server`, so the benchmarks here are active-set and work-bound assertions
  rather than millisecond claims.
- **Decision date:** 2026-08-24
- **Owner:** [Issue #29](https://github.com/CrazyMan28/voidcraft-prime/issues/29)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0009](0009-component-registry.md),
  [ADR-0016](0016-power-generation-storage-allocation.md),
  [ADR-0032](0032-incremental-compartment-topology.md),
  [ADR-0033](0033-production-compartment-topology-wiring.md)

## Context

ADR-0032 D6 published `CompartmentPublishedView` as "what pressure simulation gets, without
air-block iteration": per-compartment volume and boundary faces, per-connection kind, open state,
area, endpoints, and a vacuum flag, plus one bounded cell-to-compartment probe. ADR-0032 also
reserved four things for this record by name — the gas model itself, flow rate policy per
connection kind, the dissolution/decompression game-feel policy, and the durable rebinding
contract for gas state — and stated that the rebinding key is the compartment's **anchor cell plus
volume**, not its id, because ids do not survive a reload.

Issue #29 asks for those four plus life support, split/merge conservation, persistence, and
role-scoped replication. What follows is the smallest model that satisfies them and is provably
stable and conservative, rather than the most physical one.

## Decision D1 — Two-species scalar gas at a fixed temperature

One compartment's atmosphere is **two doubles**: `oxygenMoles` and `inertMoles`. Nothing else.

| Quantity | Symbol | Unit | Where it comes from |
|---|---|---|---|
| Oxygen amount | `o` | mol | Stored state |
| Inert amount | `i` | mol | Stored state |
| Total amount | `n = o + i` | mol | Derived |
| Volume | `V` | m³ | `CompartmentAggregates.volumeCells()`; **one cell is one cubic metre** |
| Temperature | `T` | K | **Constant 293.15 K.** Not stored, not simulated |
| Pressure | `P = nRT/V` | Pa | Derived, never stored |
| Oxygen fraction | `o/n` | — | Derived; `0` when `n = 0` |

`R = 8.314462618 J·mol⁻¹·K⁻¹` is the exact CODATA value, so that "one atmosphere of Earth air in a
1 m³ room" is a real number a reader can check rather than a tuning constant: `101325 · 1 / (R ·
293.15) = 41.57 mol`, of which 20.95 % is oxygen.

**Why two species and not one.** A single scalar cannot answer "is this room breathable", which is
the entire gameplay point of an oxygen system: a room at full pressure that life support has filled
with inert gas must be able to kill, and a room at 30 % pressure of pure oxygen must be able to keep
somebody alive. **Why not more than two.** A third species has no consumer: fire chemistry,
respiration detail, and CFD are all explicit non-goals of Issue #29, and every one of them is what a
third species would exist to feed. Adding one later is a schema-version bump on one record, which is
cheaper than carrying an unused axis through every conservation proof today.

**Why temperature is a constant and not a field.** Issue #29's non-goals exclude fire chemistry and
weather; nothing in scope produces or consumes heat in a compartment. A stored temperature that
nothing ever changes is a field that can only be wrong, and it would force every flow to carry an
enthalpy term whose only effect is to make the conservation proof longer. It is a named constant in
`AtmosphereTuning` rather than a literal, so a later thermal issue changes one value and finds
every use of it.

**Why moles and not pressure as the stored quantity.** Pressure is intensive; moles are extensive.
Conservation, split/merge redistribution, and vacuum-loss accounting are all statements about an
extensive quantity, and storing the extensive one makes them exact additions rather than
volume-weighted reconstructions. This is also why a compartment whose volume changes under it — the
ordinary result of a hull edit — keeps its gas and changes its pressure, which is the physically
right answer and falls out of the representation for free.

## Decision D2 — Flow is an explicit step with a per-compartment stability bound

For one connection with `areaCells` cells of aperture, conductance is

```
C = kindConductance(kind) · areaCells        [mol · Pa⁻¹ · tick⁻¹]
```

and the molar transfer from side `a` to side `b` over one step of `dt` ticks is

```
q = damping · C · dt · (P_a − P_b)
```

applied as `−q` to `a` and `+q` to `b`, using `a`'s composition when `q > 0`. Because the same
`double` is subtracted from one side and added to the other, **flow has no conservation error of
its own**: the only drift is floating-point rounding on the additions, which the tests bound at
`1e-9 mol` over tens of thousands of ticks rather than assume away. Nothing in the step invents or
destroys gas — a mole is either in a compartment, in `vacuumLoss`, or in a life-support ledger.

**The damping factor is what makes this unconditionally stable.** Define, per compartment,

```
S_k = (R · T · dt / V_k) · Σ_j C_kj          [dimensionless]
```

summed over the open connections **presented to that step**, vacuum connections included. For a
live ship that is the awake subset rather than all of `k`'s apertures, and that is deliberate: the
proof needs `S_k` over the connections actually applied, so summing exactly those makes the bound
tight instead of conservative.

The cost is that `k`'s damping factor depends on which of its connections are awake this tick, and
that is observable only where damping engages at all ΓÇö which happens only once
`╬ú C > ╬╕┬╖V/(R┬╖T┬╖dt)`. A compartment cannot have more aperture cells than boundary faces, and faces
grow as the square while volume grows as the cube, so at the default tuning the **only** room that
reaches the threshold is a one-cubic-metre closet with an open door on all six faces
(`S = 0.585`, `scale = 0.855`). That is the *unique* geometry rather than merely the smallest case
anyone thought to check: a `1xN` column has `4N+2` faces against `N` of volume and a threshold of
`5.13N`, so `N = 1` is the only solution, and a cube's faces grow as the square against a volume
that grows as the cube. Five door faces on that same closet gives `S = 0.487`, just under. Only a
door reaches it at all ΓÇö a breach would need 10.3 cells and a vent 20.5, both more than six.

So the awake-subset dependence is observable on exactly one buildable room shape, bounds out at
roughly a 15 % difference in flow rate through that one room, and is never a stability risk.
`AtmosphereFlowMathTest` pins all of it ΓÇö the closet engaging, larger cubes and longer columns not,
and the other two kinds not ΓÇö so a later conductance rebalance that moves the boundary fails there
rather than quietly widening what this rule covers. Where damping does engage, a smaller row sum
means less damping and a faster, still-stable step.

Set `scale_k = min(1, ╬╕ / S_k)` with `╬╕ = 0.5`, and give each connection
`damping = min(scale over its sides)`, taking `scale = 1` for the vacuum side. Then for every
compartment the update is

```
P_k' = (1 − S_k) · P_k + S_k · P̄            with S_k ≤ θ ≤ 1
```

where `P̄` is the conductance-weighted mean of the neighbouring pressures. That is a convex
combination, so `P_k'` lies between the smallest and largest pressure in `k`'s neighbourhood: **the
discrete maximum principle holds**. Three consequences, all of which are tested rather than
asserted:

- No pressure can exceed the largest pressure in the system, so nothing can oscillate or diverge —
  the failure mode an undamped explicit step has whenever a small room gets a large aperture.
- No pressure can fall below the smallest, and vacuum is `0`, so **no amount is ever negative**.
- Gross outflow from `k` is at most `θ · n_k`, so removing gas at `k`'s composition can never drive
  either species negative. The implementation still clamps defensively and says why.

**Connections are applied in canonical id order.** Jacobi ordering removes the dependence on which
compartment is visited first; it does not remove the dependence on the order the *caller* iterates
connections, because floating-point addition is not associative. Two servers that reached the same
state by different routes hold their awake sets in different insertion orders, and an independent
reviewer measured a worst-case per-compartment gap of 5.8e-11 Pa over 20,000 ticks from
exactly that. Sorting inside the
step makes the result a function of the state and the conducting set alone, which is what an
authoritative simulation actually needs.

**Sides, not pairs.** A connector cluster may touch more than two compartments — a vent shaft
between three rooms is one cluster — and `CompartmentConnection.endpoints()` is a list for exactly
that reason. An `m`-sided connection decomposes into its `m(m−1)/2` side pairs, each carrying
`C/(m−1)`, so every side still sees a total conductance of `C` and the two-sided case is unchanged.
A star through a virtual junction was rejected: it conserves only when every side's damping is
equal, which is precisely what D2 does not guarantee.

**Rates per kind**, in `mol·Pa⁻¹·tick⁻¹` per cell of area. The time column is
`τ = V / (R · T · C)` at `V = 1 m³` and one cell of aperture, at 20 ticks per second:

| Kind | Conductance | Time to vent a 1 m³ room to space through one cell |
|---|---:|---|
| `DOOR` (open) | `4.0e-5` | 10.3 ticks, ≈ 0.5 s to 1/e |
| `VENT` | `1.0e-5` | 41 ticks, ≈ 2.1 s to 1/e |
| `BREACH` | `2.0e-5` | 21 ticks, ≈ 1.0 s to 1/e |

Because `τ` scales with volume, the figure a player experiences is larger by the size of the room:
a 27 m³ compartment with a one-cell hull breach falls to 1/e in about 27 seconds, and is at a few
per cent of an atmosphere inside three minutes. That is the intended feel — long enough that
closing a blast door is a real response, short enough that ignoring it is not.

A closed door conducts nothing at all — it is not a slow leak — because "sealed" is a topological
claim ADR-0032 already publishes and a leaky seal would make it a lie. A vent is deliberately the
slowest: it is an authored always-open path whose purpose is to keep a ship's rooms equalized over
minutes, not to be a hole. A breach sits between them, so a hull opening vents a room faster than
its ventilation can refill it. These are the three numbers this record expects a balance pass to
move; every one of them is a field of `AtmosphereTuning` and none of them is a literal in the
solver.

## Decision D3 — Life support is a component, and it only works on delivered watts

A life-support unit is a component type (`voidcraft:atmosphere/life_support`) authored by a block
(`voidcraft:life_support_unit`) through the ordinary ADR-0010 discovery catalog, carrying a
`LifeSupportExtension(enabled)`. It follows the ADR-0016 D7 same-tick-transient idiom that shield
emitters and weapon mounts already use, on `PowerPriority.CRITICAL`:

1. **P3** — the unit's compartment is resolved by one `CompartmentLookup` probe on its placement
   cell; if it needs to move gas it reserves its rated watts as a transient against **its own
   component**, so the physical power graph, not this system, decides whether the watts arrive.
2. **P6** — the served share is read back from `PowerAllocationView.attached()`. The unit's output
   is scaled by the served fraction, which is the whole of "life support consumes real delivered
   power": at zero delivered watts a unit adds and removes exactly nothing.
3. The unit is skipped entirely when it is `INOPERATIVE` or `DESTROYED`, when its extension is
   disabled, and when its cell resolves to no compartment — a unit in a corridor that vented to
   space is standing in vacuum, not in a room, and vacuum is not a compartment.

An enabled, powered, operational unit moves gas toward a target: it adds oxygen while the
compartment is below `targetOxygenFraction` of `targetPressure`, adds inert gas while below
`targetPressure`, and **scrubs** — removes — inert gas while above it, each bounded by its own
per-tick capacity in mol·tick⁻¹. It is a source and a sink with named capacities, never a setter:
a unit cannot teleport a breached room back to nominal, and a room venting faster than its capacity
keeps losing pressure with life support running flat out, which is the intended reading of "changes
atmosphere only through explicit source/sink capacity".

**Life support sheds last, and that is a decision rather than a default.** A unit's load takes
`PowerPriority.CRITICAL`, whose own definition in ADR-0016 is "life-support and other loads that
shed only after every other band is gone", so this record is consistent with that enum rather than
inventing a rank. The consequence is worth stating plainly because it is the one a reader would
otherwise discover in combat: life support is currently the **only** `CRITICAL` consumer, so a
hull-damaged ship — every room off target, every unit declaring its watts at once — will brown out
its shields and its weapons before it browns out its air. An independent reviewer asked whether
that was intended. It is: a crew that suffocates with the shields up has lost anyway, and the
alternative ranking makes a breach a death sentence rather than an emergency. A later balance pass
that disagrees changes one band, and the demand is a transient so an equilibrated ship is not a
load at all and displaces nothing.

Conservation accounts for this honestly rather than pretending a closed system: the tick result
reports `lifeSupportAdded`, `lifeSupportRemoved`, and `vacuumLoss` as separate figures, and the
conservation identity the tests assert is

```
before + lifeSupportAdded == after + lifeSupportRemoved + vacuumLoss     (within tolerance)
```

## Decision D4 — Reconciliation is by anchor cell, and it happens before any flow

ADR-0032 D5 fixed the durable rebinding contract as anchor cell plus volume, which requires the
anchor to be readable. The two production engines already compute one — `RegionGraphEngine` keeps
`recordAnchors`, `FrontierFloodEngine` keeps `Record.anchor`, and both feed
`ContinuityPolicy` — but neither published it, so **`CompartmentAggregates` gains an
`anchorCell`**. That is the whole of this record's change to the Issue #28 contract, and it is the
change ADR-0032 said Issue #29 would need.

When a ship's published topology version changes, gas is redistributed **before the tick's flow
step ever runs**, deterministically and conservatively:

1. Every retained compartment carries its last known anchor cell and volume alongside its gas.
2. Each retained record is mapped to a new compartment by probing `lookup().compartmentAt(anchor)`
   — one bounded probe per record, never a member walk.
3. Records whose anchors land in the same new compartment **merge by addition**. Two rooms whose
   dividing wall was mined become one room holding exactly the sum of their gas.
4. A **split** shares the old room's gas across its remnants in proportion to their volume. The
   backward probe in step 2 is what identifies them, so this needs no separate rule: every remnant
   names the room it was cut out of, and the division is by volume among exactly those.
5. A record that neither probe can place has **lost its room**, and its gas is vented to the
   outside and counted as vacuum loss.

   An earlier draft of this record said such a record instead inherits by volume share across
   "the compartments no record claimed". That was wrong in a way that conserves moles and therefore
   hides: those compartments are every *brand new room anywhere on the ship*, so deconstructing a
   room to space teleported its air into a sealed room fifty cells away if one happened to be built
   in the same version bump — the same physical event behaving differently depending on unrelated
   construction. Venting is the rule this codebase uses everywhere else: be wrong in the direction
   of a room reporting itself vented rather than mysteriously full.
6. Only then does the flow step run, on state that already describes the new topology.

**A dirty or ownership-invalid view is not solvable.** The solve degrades with a named reason and
does not touch gas, exactly as ADR-0032 D6 requires and as the power solver already does — flowing
gas across a topology known to be behind is the one failure this contract exists to prevent.

## Decision D5 — Equilibrated compartments sleep; only the active set is stepped

Work is proportional to the *active* connection set, never to compartments, cells, or blocks. A
connection is active while the pressure difference across it exceeds `equilibriumPressurePascals`
(default `1.0` Pa, about 10 ppm of an atmosphere); a compartment is active while it touches an
active connection or hosts a life-support unit that is doing something. Everything else sleeps and
costs one comparison.

Wake is edge-triggered on committed state, never polled: a topology version change, a door toggle
(which is a topology republication), a breach, a life-support command, and a reconciliation each
wake the compartments they touch. `AtmosphereTickResult` reports the active set size, the connection
count considered, the largest pressure change, and the vacuum loss, so a benchmark asserts on work
done rather than on wall-clock.

## Decision D6 — Durable state is gas by anchor, in the file that already exists

The Issue #28 store keeps one file per ship holding durable breach cells. **Schema 2 appends a gas
section** to that same file: for each compartment, the anchor cell, the volume in cells, and the two
molar amounts. Nothing derived is added — no ids, no connections, no membership.

- **v1 files load as-is** and produce a ship with breaches and no gas, which is the correct reading
  of "this file was written before gas existed": its rooms start at whatever
  `AtmosphereTuning.nominalAtmosphere` gives a newly discovered compartment.
- A v2 file whose anchors no longer resolve — a room deleted while the server was down — routes
  through the same D4 rebinding, so a stale record is redistributed or vented rather than dropped
  silently.
- Corruption and unknown schemas are refused by name and the file is left on disk, unchanged from
  ADR-0033 D4. The safe direction to be wrong in is unchanged too: a ship that cannot read its gas
  rebuilds at nominal rather than inventing a vacuum nobody caused.
- **A ship still being built into the world is held** (Issue #279 amendment). Nominal seeding happens at
  a ship's first reconciliation, and a room enclosed after that is newly enclosed space and starts as
  vacuum. A hull a scenario streams in over hundreds of ticks is one ship arriving, but which of her rooms
  existed at her first reconciliation depended on when her compartment topology happened to be clean
  mid-build: a server behind the stream reconciled her half built, and the rooms closed after it were
  vacuum behind doors the pressure interlock would not open. `CompartmentAtmosphereSystem.holdArrival`
  makes her solves degrade as `ARRIVING` and reconcile nothing; `arrived` ends the hold and, if she
  holds no gas at all and has none staged, makes her next clean topology her first reconciliation, so
  every room she has is seeded at once. A ship that already holds gas is never refilled by it.
  `ScenarioBuild.streamedShip` holds a hull from assembly until discovery has authored her.

## Decision D7 — Clients get their own ship's rooms and an enemy's nothing

`AtmosphereProjector` mirrors `PowerProjector` exactly. An `UNAUTHORIZED` observer receives
`AtmosphereShipProjection.omitted()`: no compartments, no counts, no version, no aggregate, and in
particular no "the enemy has a hull breach" flag, which is targeting information. `OWNER` and
`ALLIED` observers receive a bounded per-compartment summary — pressure in pascals, oxygen fraction,
volume, breached, and whether life support is serving it — capped at `MAX_COMPARTMENTS` with the
omitted count reported, plus the ship-level degrade reason so a bridge can say *why* a readout is
stale rather than showing a confidently wrong number.

Deltas are the projection's own: `AtmosphereShipProjection.changedFrom` answers whether an observer
needs a payload at all, so an equilibrated ship with no active connections produces no atmosphere
traffic, which is ADR-0003's "unchanged observers produce no payload" applied to this stream.

## What this record does not decide

| Deliberately out | Where it belongs |
|---|---|
| Decompression forces, entities blown through a breach | Decided by [ADR-0035](0035-decompression-effects-and-powered-automatic-bulkheads.md) |
| Fire chemistry, combustion, respiration detail | Issue #29 non-goal; would need a third species and a heat model |
| Per-block gas, CFD, gas mixing gradients within a room | ADR-0032 D6's whole point is that a compartment is one aggregate |
| Temperature simulation, coolant coupling to room air | No consumer in scope; D1 names the constant so a later issue finds it |
| Bulkhead auto-close policy, blast doors reacting to pressure | Decided by [ADR-0035](0035-decompression-effects-and-powered-automatic-bulkheads.md); this record still owns only the flow that drives it |
| Crew suffocation, damage from vacuum | Needs a crew/entity health owner; the oxygen fraction it will read is published here |
| Absolute millisecond tick budgets | ADR-0003: no `ref-server` is registered, so no absolute claim is admissible |
