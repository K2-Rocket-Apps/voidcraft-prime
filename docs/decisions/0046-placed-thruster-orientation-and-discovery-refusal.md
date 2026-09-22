# ADR-0046: Placed-thruster orientation — block facing as a ship-local thrust axis, and a discovery rule that may refuse

- **Status:** **Proposed** — the placement path Issue #130 specified: `BlockSample` carries the
  facing a block was placed with, `BlockFacingAxes` is the named boundary between a block-space
  facing and a ship-local model axis, `ThrusterDiscoveryRules` authors a `PROPULSION_ACTUATOR`
  from a placed `voidcraft:thruster` or `voidcraft:main_engine` whose thrust axis is the opposite
  of the nozzle's face, and a discovery rule that cannot author a valid component refuses rather
  than authoring a guessed one. Proved by facing, parity, rule, registration, asset and
  fake-adapter integration tests on every `./gradlew build`.
- **Decision date:** 2026-09-22
- **Owner:** [Issue #130](https://github.com/CrazyMan28/voidcraft-prime/issues/130)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md),
  [ADR-0009](0009-component-registry.md),
  [ADR-0010](0010-incremental-component-discovery-causal-topology.md),
  [ADR-0014](0014-placement-aware-propulsion-and-control-allocation.md),
  [ADR-0016](0016-power-generation-storage-allocation.md)
- **Verification harness:** `BlockFacingAxesTest`, `VsBlockFacingParityTest`,
  `ThrusterDiscoveryRulesTest`, `ThrusterBlockRegistrationTest`, `ClientAssetCompletenessTest`
  and `ThrusterPlacementIntegrationTest`, on every `./gradlew build`

## Context

ADR-0014 landed placement-aware propulsion: an actuator is a point the force acts at, a unit
direction it acts in, and a rating, and the allocator has always accepted one at any ship-local
position and orientation. ADR-0015 put a validated Helm intent on top of it. What neither landed
was a way for a *player* to create one. Every thruster in every test and every
`/voidcraftdev` demonstration came from `fixture install`, which authors components directly into
the registry. A player could place a hull, a conduit and a console, and then had no way at all to
make the result move.

The missing piece was not the rule — ADR-0010 D1 always intended "a later gameplay issue registers
its block rule together with the real type it implements". It was orientation. A thruster's
`ComponentPlacement` carries a ship-local forward `ModelVector`; a placed block carries a
Minecraft `Direction`; and `BlockSample` — the only thing a discovery rule is handed — carried
neither. Every discovery rule in the repository therefore authored the same constant
`(0, 1, 0)`, and `EwarDiscoveryRules` says so out loud: "Facing is the blocks epic's to give
these, and until it does, one documented default beats an undocumented one."

An undocumented default is survivable for a jammer's boresight. It is not survivable for thrust.
A default-oriented actuator is not inert: the allocator will fire it, and the hull will accelerate
along an axis nobody chose.

## Decision D1 — `BlockSample` carries the facing, and that is the fourth field it will have

`BlockSample` becomes `(cell, type, solid, Optional<BlockFacing> facing)`.

**This partially supersedes ADR-0006 Decision D5's "three fields on purpose".** That sentence
stands as to *what the Ship API refuses to decide* — hardness, component identity, capability,
health and seal behaviour are still not here and still belong to Issues #23, #9 and #28 — and is
superseded as to the count. ADR-0002 D8 requires a change of decision to be recorded rather than
reinterpreted, and this paragraph is that record.

The distinction that makes facing admissible where hardness is not: facing is **raw placement
geometry the platform already stores on the block**, in exactly the same class as `solid`. An
adapter reading it is copying a fact, not answering a gameplay question on another issue's behalf.
Hardness, by contrast, is a number somebody has to *choose*, which is why it lives in
`MaterialCatalog` and not here.

It is `Optional` because most blocks have no facing, and an absent facing is a real answer a rule
must handle rather than a defect to paper over. `ConsumerScenarioTest` asserts the record's exact
component list, so a fifth field is a deliberate edit with a reason rather than a convenience.

## Decision D2 — `BlockFacingAxes` is the named boundary, and the block's facing is the *exhaust*

`BlockFacing` is a `CoordinateSpace.BLOCK` value living beside `BlockCell`; `ModelVector` is a
`CoordinateSpace.MODEL` one; `BlockFacingAxes.shipLocalAxis` is the conversion, and nothing else
in the repository may reconstruct it inline. AGENTS.md requires exactly this — "never mix world,
ship, block, render, or physics coordinates without named conversion boundaries and tests" — and
the conversion being arithmetically trivial is not a reason to skip the name. It is a relabelling
rather than a rotation only because Valkyrien Skies keeps a ship's blocks in an axis-aligned
shipyard region whose block grid *is* the ship's model grid; when that assumption stops holding,
there is one function to change.

`BlockFacing` is a Voidcraft enum rather than Minecraft's `Direction`, because ADR-0002 keeps
Minecraft out of every inward module. `VsBlockFacings` is the one place the two meet, and
`VsBlockFacingParityTest` proves the mapping against Minecraft's own `getStepX/Y/Z` and
`getOpposite` rather than against a hand-written table — the same oracle discipline
`VsTestShipPlanDirectionParityTest` already applies to the yaw snap, and for the same reason: a
table asserted against the belief it was copied from passes while the whole fleet flies backwards.

**A thruster block's `FACING` is where the exhaust goes, and the force on the hull is the
opposite.** That is the convention a player can see — they aim a nozzle — and it is the one
`ActuatorDescriptor` already documents from the other end ("the thrust direction is the direction
of force on the ship, not the exhaust direction"). `ThrusterDiscoveryRules.thrustAxisOf` is the
single place the negation is taken, and the plume
(`ActuatorPlumeSample#exhaustDirection`, ADR-0042) therefore comes back out of the face the player
pointed, with no second copy of the convention to disagree.

## Decision D3 — A discovery rule may refuse, and a refused cell is an empty cell

`ComponentDiscoveryRule.discover` returns `Optional<DiscoveredComponent>`. Empty means "this
sample authors nothing", and discovery then treats the cell exactly as it treats a block with no
rule at all: whatever it managed there is removed.

`ThrusterTypes` builds both actuator descriptors with `withRequiredExtension`, so an actuator
without a rating is not an actuator. An actuator without an *axis* is worse, because a default
axis is a number nobody chose that the allocator will nonetheless push a hull with. The three
alternatives were all worse than a refusal:

- **Author a default axis.** The failure is silent and it moves the ship.
- **Throw.** One malformed block takes the whole discovery pass down, on the game thread, in P2.
- **Refuse at registration.** Facing is per-sample; there is nothing to refuse at registration.

A refusal is routine rather than a fault, so it must be cheap, deterministic and side-effect free
— discovery re-evaluates the same cell on every revalidation. It is still the difference between a
block a player placed and a component the ship has, so
`IncrementalComponentDiscovery.refusedSamples()` counts them: a bank that authored nothing because
every block was sampled without a facing must not look like a bank nobody placed.

## Decision D4 — Reconciliation matches on placement as well as type, so a rotation re-authors

`IncrementalComponentDiscovery` previously matched an existing discovery-managed component to a
freshly discovered one by component type alone. With a constant forward vector that was
indistinguishable from matching on the whole authored shape. With an axis that comes from the
block, it is not: rotating a thruster in place keeps its type and its cell and changes its thrust
axis, and matching on type alone revalidated the old axis while the hull went on being pushed
toward the heading the nozzle used to have.

Placement is immutable after registration — `ComponentRegistry.update` takes health, operating
state and extension, and nothing else — so the honest reconciliation is removal and re-authorship,
producing a new `ComponentKey`. That is already this repository's stance for a physically replaced
block ("a physically replaced block is a new component, not a resurrected key"), and a rotation is
a replaced block state.

In Minecraft a rotation arrives as an ordinary `Level.setBlock` of a new block state, which is
exactly the hook `LevelBlockChangeMixin` already observes, so no new event path was needed.

## Decision D5 — Uniform ratings, sized against the one hull mass this repository has measured

A freshly placed maneuvering thruster is rated **250 kN**; a main engine is rated **2.5 MN** and
carries a **15°** spinal admission cone about its own thrust axis. Both are uniform, exactly as
`PowerDiscoveryRules` chose uniform watts: per-block rating variation is later content.

250 kN is not arbitrary. `scripts/helm-flight-smoke.sh` records a real 7x7 plate at 122 500 kg —
2 500 kg per block — so 250 kN holds about ten such blocks against one gravity, which makes the
build rule discoverable by building: roughly one maneuvering thruster per ten blocks of structure
to hover, and more to manoeuvre. The defect that script exists to catch was a bank too small to
move its own ship, and a rating that could lift only its own block would have reintroduced it as
content instead of as a bug.

A freshly placed actuator starts at `powerFraction = 0.0`. ADR-0016 attaches actuators to networks
by adjacency, and a thruster bolted to bare hull is attached to nothing; starting at 1.0 would let
a placed block push a ship for one tick on a supply it never had, until P5 corrected it.

## Decision D6 — The rule names `PROPULSION_STATE`, because that is what consumes it

Both rules declare `{PROPULSION_STATE, POWER_TOPOLOGY}`. `PROPULSION_STATE` is the topic
`PropulsionSystem` journals its own solves under and the one whose cached actuator set a new
thruster falsifies; `POWER_TOPOLOGY` is not decoration, because ADR-0016 makes a thruster a load
attached by adjacency, so one appearing beside a conduit changes the power graph and one appearing
beside nothing has to be visibly unpowered.

The issue asked for this explicitly — "do not reuse `POWER_TOPOLOGY` because it is convenient" —
and the existing emitter rule is the reason it had to be asked.

## What this does not decide

- **No change to the allocator, the feasibility reduction, the residual accounting, or the
  inertia tensor.** ADR-0014 stays as accepted. `ThrusterPlacementIntegrationTest`'s oracle case
  installs the fixture-equivalent rig *in the order discovery produced* precisely so that the
  comparison is about the two rigs' geometry and not about the bounded iterative solve's own
  order sensitivity, which this issue does not touch.
- **No change to Helm, assists, or replication.** ADR-0015 stays as accepted.
- **No new actuator types, no per-block rating variation, no fuel, no tiers.**
- **No emissive block state.** ADR-0042 already owns exhaust presentation and derives it from
  committed actuator state.
- **No placeable power source.** Issue #127 registers the generator, storage, consumer, breaker
  and reactor core. Until it lands, a hull built entirely from placed blocks has thrusters and no
  watts, so its actuators report `POWER_STARVED` — correctly, and by the same adjacency rule that
  governs a fixture-installed rig. That is a real gap in Issue #130's "a hull built from placed
  blocks flies" criterion and it is named here rather than worked around; see
  `scripts/block-built-flight-smoke.sh`, which asserts the whole chain up to that point and says
  where it stops.
