# ADR-0006: The Voidcraft Ship API — identity, coordinate spaces, snapshots, mutation, lifecycle, and error semantics

- **Status:** **Accepted** — on independent reviews [A](../../verification/issue-6-ship-api/review/independent-review-a.md) and [B](../../verification/issue-6-ship-api/review/independent-review-b.md), under the owner's standing review bar; see [Review](#review)
- **Decision date:** 2026-08-12
- **Owner:** [Issue #6](https://github.com/CrazyMan28/voidcraft-prime/issues/6)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md) ([Issue #2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)), [ADR-0005](0005-vs-runtime-lifecycle-and-backend-support-policy.md) ([Issue #5](https://github.com/CrazyMan28/voidcraft-prime/issues/5))
- **Verification harness:** the API's own unit tests, run by `./gradlew build`; console evidence under [`verification/issue-6-ship-api`](../../verification/issue-6-ship-api/README.md)

## Context

Every gameplay issue from Phase 2 onwards needs the same handful of things from a
ship: what it is, where it is, how it is moving, what blocks it has, how to
change them, how to push it, and what happens when any of that stops being true
underneath the caller. ADR-0002 named those concerns and deferred the signatures
here. ADR-0001 and ADR-0005 constrained what may be in them.

Three prior records set boundaries this one has to be built on rather than
around:

1. **ADR-0001** inventoried the Valkyrien Skies public surface and found no
   server ship-unload event, no assembly, disassembly, create, delete, or
   semantic teleport API, and `SplitEvent`/`MergeEvent` describing connectivity
   components rather than ship identity. It stated the rule this record is bound
   by: *Issue #6 may expose only behavior that a supported adapter can actually
   provide or an explicitly owned Voidcraft contract can implement.*
2. **ADR-0002** fixed the module boundary, the eleven tick phases, thread
   ownership, the physics bridge, the eight lifecycle states, and the three error
   classes. It also handed this issue two explicit deletions — stage 8
   control-version freshness and the operator command-kind surface — and one
   explicit requirement: a proximity port, so command validation stage 7 does not
   need a Minecraft position.
3. **ADR-0005** ran the thing. A ship's id is stable across free fall, force,
   player departure, disconnect, reconnect, and a server restart. Physics is real
   and is not on the server thread. The server does not unload a ship; the client
   does. Splitting a ship in its shipyard changes its mass and moves nothing in
   the connectivity graph. Assembling 49 blocks emits 284 connectivity events in
   about two seconds.

Where a decision could not be made honestly from that evidence, this record
follows ADR-0002's practice: it fixes the **containment** and names the issue
that owns the missing measurement. Two decisions below — D10 and D11 — are
deliberately narrower than ADR-0002's inherited-work list, and say so.

## Scope

**Approved here:** the value types for ship identity, coordinate spaces, points
and vectors, transforms, mass, time and version stamps, block samples and
mutation plans, and the physics bridge payloads; the seven ports that make up
the Ship API; the fault taxonomy and the fault-versus-contract-violation split;
the capability-to-consumer matrix and the list of intentionally absent APIs; and
the mapping from ADR-0001's Valkyrien Skies inventory onto adapter
responsibilities.

**Not approved here:** any adapter implementation (Issue #7), the concurrency
primitives behind the bridge (Issue #7), persistence and the identity schema
(Issue #8), the component registry (Issue #9), force units, cadence, and inertia
conventions (Issue #11), the damage material model (Issue #23), and every
numeric budget (ADR-0003 owns those; this record owns the places they attach).

**Class and method names in this record are the names in the code.** Unlike
ADR-0002, which declared its class names illustrative, this record *is* the
signature set, so its names are approved and changing one is a change to this
record.

---

## Decision D1 — Identity is a key, a reference is a handle, and a client gets neither

| Type | Package | Purpose |
|---|---|---|
| `ShipKey` | `dev.voidcraft.model.ship` | Voidcraft's stable identity for a ship, positive, minted by the adapter |
| `ShipEpoch` | `dev.voidcraft.model.ship` | The lifecycle-transition counter, starting at 1, only ever increasing |
| `ShipHandle` | `dev.voidcraft.model.ship` | `(ShipKey, ShipEpoch)` — a reference to one incarnation |

**Every Ship API call takes a `ShipHandle`, never a `ShipKey`.** A handle names
an incarnation, so a caller holding one across a reload is refused with
`EPOCH_SUPERSEDED` rather than silently addressing the ship that replaced it.
`ShipDirectory.resolve(ShipKey)` is the one place a key becomes a handle, and it
is where a subsystem that persisted an identity last week comes back.

Holding a stale handle is not an error; *using* one is. That distinction is what
makes staleness detectable rather than merely undefined, and it is the direct
answer to the architecture plan's requirement that "returning a nullable live
Valkyrien Skies object and hoping it remains valid is not an acceptable
contract". A null return is that same contract with the object removed.

**`ShipKey` is not a Valkyrien Skies ship id, even though the adapter will
almost certainly derive it from one.** ADR-0005 D4.8 permits keying per-ship
state on the engine's id *behind the adapter*, so that a release which changes
the scheme is one adapter's problem. Issue #8 owns persisting the mapping.

**Nothing here reaches a client.** ADR-0002 requires client-facing identifiers to
be opaque and versioned and to grant no access to live server objects. A
`ShipKey` is a server-side lookup key; the wire token is `voidcraft-contract`'s
and lands with the replication work in Issue #49. This record does not invent it
early.

`ShipHandle.supersedes` compares ships before epochs, so two different ships
never supersede one another however their epochs happen to compare.

**The epoch counts transitions, not incarnations**, and ADR-0002 is the reason:
it bumps on *every* lifecycle transition, so an ordinary unload-and-reload
advances it twice. What the contract needs is that it never goes backwards and
never repeats — that is what makes a stale reference detectable. A reviewer
correctly objected to an earlier revision calling it an incarnation counter,
which it is not.

---

## Decision D2 — Five spaces, four value families, and the point-versus-vector split

`CoordinateSpace` declares five spaces:

| Space | Units | Origin | Value types |
|---|---|---|---|
| `WORLD` | metres, `double` | dimension origin, +Y up, right-handed | `WorldPoint`, `WorldVector` |
| `MODEL` | metres, `double` | the ship's own fixed origin | `ModelPoint`, `ModelVector` |
| `BODY` | metres, `double` | the rigid body's origin, model axes | `BodyOffset` |
| `BLOCK` | whole cells, `int` | ship-local | `BlockCell`, `BlockRegion` |
| `RENDER` | — | — | **none, deliberately** |

Every spatial value implements `SpatialValue` and reports its own space, so an
unlabelled vector cannot exist and cannot be produced by passing a labelled one
along.

### Point versus vector

The planning documents say "point or direction". The code says point or
**vector**, and the vocabulary is fixed here because "direction" reads as a unit
heading and the same rule governs velocities, forces, and torques:

- a **point** names a location. It transforms with translation, rotation, and
  scale.
- a **vector** is free — it has no position. A heading, a velocity in m/s, a
  force in newtons, and a torque in newton-metres are all vectors, and all of
  them transform by **rotation alone**.

The golden tests assert the difference directly: under a translated frame the
same three numbers reach different world coordinates as a point and as a vector.

### MODEL and BODY share axes; their origins differ

There is no `BodyVector`. A body-space force and a model-space force are the
same three numbers on the same axes; what differs is the *point* they are applied
at, and that is a `BodyOffset` or a `ModelPoint`. Declaring two vector types for
one set of axes would create a conversion that is the identity function and a
place for somebody to write the wrong one.

**This is declared, not measured against Valkyrien Skies, and a review was right
to press on it.** The engine's force surface distinguishes `forceInBody` from
`forceInModel`, and ADR-0001 is explicit that its probe proved signatures rather
than semantics — so if those spaces genuinely differed in orientation, a mapping
built on this assumption would be wrong. What makes the assumption harmless today
is that **nothing maps onto it**: the wrench path uses `applyModelForce` and
`applyModelTorque` only, the four BODY-space force methods are intentionally
absent, and `BodyOffset` appears in no port signature. It is a vocabulary the
adapter needs in order to name what it sees, not a conversion anything performs.

**Obligation on Issue #7:** the adapter contract tests must verify that Valkyrien
Skies' body axes equal its model axes *before* any BODY-space mapping is added.
Until they do, this is an assumption with nothing resting on it, which is the only
safe kind.

(At a non-unit scale the two spaces would additionally differ in unit length,
since `toBody` scales. That is contained by D3's refusal — and is one more reason
the refusal has to be airtight.)

### The body origin is not assumed to be the centre of mass

`BodyOffset` is measured from the transform's model anchor — Valkyrien Skies'
`positionInModel`. Voidcraft does **not** assume that point is the centre of
mass. The centre of mass is reported separately in `MassProperties` and moves
when the ship is damaged and repaired; computing a torque arm from a body offset
would therefore produce the wrong torque on a ship that has just lost a reactor,
and would do it silently. Torque arms are taken in model space against the
reported centre of mass, which is what `ModelPoint.minus` and `ModelVector.cross`
exist for.

### Units, and where they are stated

Mass is kilograms. Positions and offsets are metres. Linear velocity is metres
per second, angular velocity radians per second about the world axes. Force is
newtons and torque newton-metres, and those two are named in the field
(`forceNewtons`, `torqueNewtonMetres`) rather than in a comment.

The unit a `WorldVector` holds is fixed by the field holding it, not by the type.
A `Force` type distinct from a `Velocity` type was considered and rejected: it
would double the vector surface to prevent an error the compiler already catches
almost everywhere, since a velocity and a force never appear in the same
signature position.

**ADR-0005 measured that `ShipPhysicsListener.physTick`'s delta, documented as
milliseconds, is in fact seconds.** The adapter owns converting whatever the
backend reports into the units named here. [ADR-0011](0011-force-torque-cadence-and-backend-policy.md)
confirmed that delta is `1/60` s on every backend (~3 physics steps per server
tick).

### Precision, stated as a limit rather than as a hope

- Minecraft's world limit is about ±30,000,000 m, where a `double` resolves
  roughly 4 nm. World arithmetic is exact enough anywhere in the world *provided
  differences are taken before rotation*, which D3's anchoring guarantees.
- Model coordinates stay inside the ship's own extent and are therefore small.
- **Published tolerances:** a model↔world round trip is exact to within 1e-9 m
  for ship-scale offsets, and to within 1e-6 m at the world coordinate limit. The
  golden tests assert both, and assert that the near-origin case is the tighter
  of the two, so the anchoring claim is measured rather than asserted.
- Non-finite components are refused at construction, not at the physics backend.
  ADR-0002 requires the game thread never to hand a backend a value it cannot
  integrate; rejecting NaN where it is produced names the line that produced it.

### RENDER is declared and has no server-side type

Render transforms belong to the client Valkyrien Skies adapter and never cross
the authoritative Ship API. Declaring the space rather than omitting it means
"which space is this in?" always has an answer. `ShipApiSurfaceTest` walks every
type reachable from a port signature, instantiates each spatial value, and
asserts none of them reports a client-only space.

---

## Decision D3 — The transform is anchored, and scale is refused

`ShipFrame` is `(DimensionKey, ModelPoint modelAnchor, WorldPoint worldAnchor,
Rotation rotation, double scale)` and means:

```text
world = worldAnchor + rotation * (scale * (model - modelAnchor))
```

This is Valkyrien Skies' own parameterisation — `position`, `positionInModel`,
`rotation`, `scaling` — and it is kept rather than collapsed to a translation
because the anchored form is numerically better. A raw translation rotates a large
number and subtracts afterwards; this form takes the difference first, while both
operands are large and close together.

**Measured, because an earlier revision of this record asserted a figure that was
wrong by five orders of magnitude and cited a test that could not have shown it.**
A review compared both formulations against a `BigDecimal`-exact reference over a
±128 m grid:

| model anchor | world anchor | anchored | stored translation |
|---|---|---:|---:|
| (0, 0, 0) | world limit | 2.4e-9 m | 2.4e-9 m *(bit-identical)* |
| (2e5, 64, 2e5) | world limit | 2.4e-9 m | 2.6e-9 m |
| (2e7, 64, 2e7) | world limit | 3.7e-9 m | 7.5e-9 m |
| (2e7, 64, 2e7) | (0, 320, 0) | **2.8e-14 m** | 7.5e-9 m |

Two corrections follow, and both matter. The advantage is **nanometres** at the
world limit, not micrometre-versus-millimetre. And it comes from a large **model**
anchor — which is what Valkyrien Skies actually produces, since shipyard
coordinates sit far from the origin — not from a large world one. With a zero
model anchor the two formulations are bit-identical, and the old golden tests used
exactly that, so they demonstrated nothing. The tests now use a non-zero model
anchor and compare against an explicit stored-translation reference, asserting the
anchored form is orders better; a second test pins the bit-identical case so the
reason the old one proved nothing stays visible.

The published tolerances — 1e-9 m at ship scale, 1e-6 m at the world limit — are
bounds rather than measurements, and the measured figures sit roughly 17,000× and
270× inside them respectively.

`Rotation` is a unit quaternion with exactly two operations: `rotate` takes a
`ModelVector` to a `WorldVector`, `unrotate` takes it back. There is no general
quaternion algebra, no `compose`, and no `inverse` returning another `Rotation`.
No approved consumer composes rotations, and an unused composition operator is
exactly where a silent convention error lives. The constructor refuses a
non-unit quaternion; `Rotation.normalized` exists so that normalising is a
deliberate act an adapter performs on a backend's value, not something the
constructor does quietly to a gameplay bug.

**A ship whose scale is not exactly 1.0 is refused with
`UNSUPPORTED_SHIP_SCALE`, which is `FATAL_FOR_SHIP`.** The scale field is carried
so an adapter can report what it observed. Nothing has ever measured how a scaled
Valkyrien Skies ship reports mass, inertia, or force, and a wrong transform there
is wrong hit mapping and wrong thrust — invisible until a shield absorbs a shot
that should have penetrated. Quarantining the ship preserves its state and makes
the problem diagnosable.

The scaling arithmetic is nevertheless implemented, and **all four scale-bearing
conversions** — `toWorld(ModelPoint)`, `toModel(WorldPoint)`, `toBody`, and
`fromBody` — are golden-tested at scales 1.0, 2.0, 0.5, and 8.0, in both
directions and against absolute expected values rather than only round trips. An
earlier revision tested scale on the first of the four; a reviewer deleted the
scale factor from the other three and the whole suite still passed. Nothing about
this is reachable while the ports refuse a scaled ship, which is precisely why it
needed a test rather than a reader.

**The refusal is not merely caution: it is what keeps the vector algebra
closed.** A review supplied the sharper argument and it belongs in the record.
Under a scale *s*, a model-space **velocity** of a material point maps to world
space as `s · R · v` — displacement per unit time inherits the scaling that
displacement gets — while a **force** maps as `R · F`, unscaled. So D2's rule that
free vectors transform by rotation alone is universally true *only at s = 1*.
Allowing scale would not require one more conversion; it would require splitting
free vectors into scale-variant and scale-invariant families, which is a different
type system from the one this record approves.

Nothing depends on the answer today, because `ShipKinematics` reports velocity on
world axes and Voidcraft has no model-space velocity at all. Whichever issue
measures scaled ships owns settling it, and **must not read D2's rule as having
settled it already.**

**The refusal has to be airtight rather than advisory, and an earlier revision's
was not.** A review deleted the `isUnitScale` check outright and every test stayed
green — nothing anywhere drove a scaled ship through a port, so D3's flagship rule
was dead code. Worse, refusing only in `frameOf` left the identical frame
reachable through `kinematicsOf(ship).frame()`, because a snapshot embeds a frame.
The containment is now three things rather than a sentence:

1. `ShipKinematics` **cannot be constructed** around a non-unit-scale frame, so
   the physics view is structurally unable to carry one.
2. Both `frameOf` and `kinematicsOf` refuse with `UNSUPPORTED_SHIP_SCALE`.
3. `UNSUPPORTED_SHIP_SCALE` is `FATAL_FOR_SHIP`, so detection quarantines the ship
   as `MISSING` in the same tick — which is what contains it in
   `ShipLocatorPort`, whose methods have no fault channel because an absent answer
   is a normal one there. A quarantined ship is not `ACTIVE`, and the locator only
   returns `ACTIVE` ships.

**And the window between detection and quarantine is an obligation on the
adapter, not an accident.** A reviewer verifying the fix found the one path that
remains: while a scaled ship is still `ACTIVE`, `shipManagingChunkAt` will answer
for it, because the locator converts internally and has no fault to return. No
frame value escapes there and the conversion itself is now golden-tested at
scale, so the answer is at least arithmetically right — and D6's mandated
follow-up, `frameOf` then `sample`, refuses at its first step. **Issue #7's
adapter must therefore report the scale fault during phase P0's reconciliation,
so that the quarantine happens before the tick proceeds to any phase that
queries the locator.** A ship must not be observed as `ACTIVE` at scale for a
whole tick.

A scenario drives a scale-2 ship through every state-reading port, observes the
refusal, quarantines it, and observes it leave the locator. The reviewer's
mutation fails at two independent layers: deleting all three checks fails two
tests, and deleting only the port checks while keeping the constructor still
fails one — so neither test is riding on the other's check.

`ShipFrame` also owns the model↔body conversion (`toBody`, `fromBody`), because
the body origin is a property of the transform rather than a separate frame.

---

## Decision D4 — Snapshots are immutable records, fixed for the tick, on the game thread

`ShipKinematics` is `(ShipHandle, ShipFrame, MassProperties, WorldVector
linearVelocityMetresPerSecond, WorldVector angularVelocityRadiansPerSecond,
TickStamp sourceTick, long physTickIndex)`.

**Two clocks, because there are two.** `physTickIndex` is the *backend's* own
counter and is meaningful only to ADR-0002's rules R4 and R5, which use it to
detect a renumbered or replayed physics stream. `sourceTick` is a *server* tick —
the tick whose committed state produced the actuator frame the observation was
integrated under — and it is the one a gameplay consumer wants, because it
answers "how old is what I am looking at?" in the units the rest of the tick
pipeline is stated in. An earlier revision carried only the backend counter,
which meant a snapshot could not be placed on the server's timeline at all, and
the inventory row promising that the adapter "stamps a version the engine does not
supply" was unfulfilled. Every `ACTIVE` ship has a frame published in P10 of every
tick — a ship with no thrust publishes a zero wrench — so `sourceTick` is always
available and never more than a tick behind.

It is a record of records with no collection and no reference to anything
mutable, so ADR-0002's immutability gate has nothing to refuse and the physics
thread can publish one without the game thread copying it. `MassProperties` is
`(double massKg, ModelPoint centreOfMassInModel)`.

**The inertia tensor is deliberately absent from `MassProperties`.** ADR-0001
records the getter as stable, but a wrong convention is wrong angular control
rather than a visible error. [ADR-0011](0011-force-torque-cadence-and-backend-policy.md)
landed the tensor on `PhysicsForceSnapshot` (positive trace, identical across
backends on the measurement fixture) and refused to invent a Ship API consumer.
Which point a solver should take it about is Issue #12's.

**Thread ownership is on the types.** `@CalledOn(ThreadRole...)` and
`@CalledIn(TickPhase...)` are retained at runtime, and `ShipApiSurfaceTest`
asserts that every port declares a thread and that the set of phase-scoped
operations is exactly a pinned list. Adding a port without declaring its thread
is a failing test rather than a review somebody has to remember to do.

**No Ship API operation is callable from the physics thread, and a test asserts
it.** ADR-0002 forbids any Minecraft object, mutable Voidcraft object, graph,
journal, or network access there, which leaves nothing a port could legitimately
do. The physics thread's entire interface is the immutable `ActuatorFrame` on one
side of the bridge and the `PhysicsResultFrame` it writes on the other.

`ShipStatePort` splits `frameOf` from `kinematicsOf` because they fail
separately: a transform is readable whether or not a physics result has arrived,
and a consumer mapping a hit into ship-local space should not be blocked by a
backend that has not reported yet. Both answer from the view phase P1 fixed for
the tick, so ADR-0002's guarantee G5 holds for every caller without any of them
coordinating.

---

## Decision D5 — Reads are bounded queries; writes are one atomic plan in P8

Issue #138 extends the read side with `occupiedBlockCountOf(ShipHandle)` for
shipyard lint's ADR-0003 conformance check. The count is exact only when the
adapter can answer from resident, bounded block storage; an empty result means
the check is unavailable and lint reports `WARN`. The fake adapter counts its
resident block map. The Valkyrien Skies adapter counts occupied palette entries
in resident shipyard sections under a fixed 512-section ceiling and never loads
chunks to answer. This remains a game-thread read and does not widen the P8
mutation surface.

`ShipBlockPort` reads with `extentOf(ShipHandle)`, `sample(ShipHandle,
BlockCell)`, and `sampleRegion(ShipHandle, BlockRegion)`, and writes with
`commit(BlockMutationPlan)` and nothing else.

**`extentOf` is where an index build starts, and it exists because a reviewer
found that nothing else could tell one where to begin.** ADR-0002 gates
`DISCOVERED -> ACTIVE` on an index build actually publishing, and ADR-0005 O4
observed a ship loaded at server start with no player nearby — so a rehydrated
ship has no accumulated structure events to rebuild from and must be read from
scratch. Without this, Issues #9, #10, and #28 would each have had to be handed a
region out of band, which is how an API gets reached around. The region is a
bound rather than an occupancy map; a caller walks it in
`maxSampleRegionCells()`-sized pieces, which is what keeps an index build
proportional to a bounded job rather than to a mega-ship. A scenario walks it.

**There is no method that changes one block.** An interaction resolves into one
`BlockMutationPlan` that commits whole or not at all. ADR-0002 reached that shape
after a revision in which individually deferred mutations let a hit deferred at
tick *T* commit at *T+2* and silently revert a repair that completed at *T+1* —
with no rejection, no journal entry, and a journal that still said the repair
succeeded. Deferring the interaction rather than its mutations removes the
failure at the root, and that is only possible if the interaction has a single
object to defer.

`BlockMutationPlan` copies its mutation list, refuses an empty plan, and refuses
two mutations naming the same cell: a plan containing its own ordering dependency
is a plan whose outcome depends on iteration order, which ADR-0002's G7
prohibits. It exposes `affectedRegion()` so P8 can dirty derived topology in the
same phase, which is expectation C4.

`commit` is `@CalledIn(P8_COMMIT)`. Committing anywhere else would change
structure that phases P3 through P7 have already read as frozen.

**Bounds are visible before the call.** `maxSampleRegionCells()` is on the port.
ADR-0003 owns the number; this record owns the facts that there is one, that a
caller can read it, and that exceeding it is `REQUEST_TOO_LARGE` rather than a
slow answer. A bulk read with no bound is the all-block-per-tick scan every
governing document here prohibits, wearing an API's clothes.

**What this port deliberately does not do:** protection, grief limits, salvage,
and rollback policy. ADR-0002 D7 makes those a Voidcraft-owned gate on every
mutation plan, and a gate inside the adapter is a gate the domain can route
around. The application admits a plan; the port applies an admitted one.

`ShipStructureListener` delivers `ShipStructureChange` in P2 for a world-authored
edit and in P8 for a Voidcraft commit — the only two phases structure may move
in. Each event names a **bounded region** as well as the ship it belongs to, and
the region is the point: a subscriber is told which cells changed, never merely
that something did. ADR-0005 D4.4 requires Voidcraft
topology to derive from Voidcraft's own block observations because the engine's
connectivity graph did not move when the fixture was cut in half; this event is
those observations. ADR-0005 D4.5 measured 284 connectivity events in about two
seconds during a 49-block assembly, so a subscriber must be dirty-driven and
bounded.

`BlockSample` is `(BlockCell, BlockTypeId, boolean solid)` and nothing more.
Hardness, component identity, capability, health, and seal behaviour belong to
Issues #23, #9, and #28; a Ship API that answered them would be deciding them.

---

## Decision D6 — Locating a ship from world space, and the claim-is-not-occupancy rule

`ShipLocatorPort.shipManagingChunkAt(DimensionKey, WorldPoint)` returns
`Optional<ShipHandle>`. Empty is a normal answer meaning "this is ordinary world",
not a fault: nothing went wrong.

**The method name carries a warning because the underlying engine call does.**
ADR-0001 recorded that Valkyrien Skies' managing-block and managing-chunk lookups
answer "which ship owns this shipyard chunk", not "there is a block of that ship
here". A consumer that treats a non-empty answer as a hit will register hits on
empty air inside a ship's bounding volume. The correct follow-up is always to
convert the point with `frameOf` and sample the cell, and a scenario test asserts
exactly that sequence against a point inside the claim with nothing in it.

`shipsIntersecting(WorldAabb)` is bounded by `maxIntersectionEdgeMetres()` and
refuses an oversized box rather than truncating the answer, because a truncated
answer to "what did the blast hit?" silently spares a ship.

Every world-space query carries a `DimensionKey`. A world point without one would
match ships in another dimension, and the dimension is part of a ship's identity
snapshot under ADR-0002.

---

## Decision D7 — One net wrench per ship per tick, in ship axes

`ActuatorFrame` is `(ShipHandle, long frameVersion, TickStamp sourceTick,
ActuatorGeneration, Wrench)`. `Wrench` is `(ModelVector forceNewtons,
ModelVector torqueNewtonMetres)`, the torque taken about the centre of mass.

**One wrench, not a list of thruster forces.** A rigid body integrates a set of
forces exactly as it integrates their resultant, so submitting the resultant
makes the cross-thread payload a fixed size no matter how many actuators the ship
has. That removes a whole class of bound: there is no queue to declare a capacity
for and no allocation that grows with a mega-ship. Composing the resultant
happens on the game thread, where the centre of mass is known and the causal
journal can record which actuators contributed — which is where it has to happen
anyway if a destroyed thruster is to be visible in the explanation.

**Ship axes, because thrusters are mounted on the ship.** A world-space assist
rotates into this space with the frame the game thread already holds. Choosing
one canonical space rather than offering the engine's eight force methods means
there is exactly one place the space mapping can be wrong, and it is inside the
adapter.

**The mapping onto the engine, and the assumption it rests on.** The adapter
delivers a `Wrench` as `applyModelForce(forceNewtons, centreOfMassInModel)`
followed by `applyModelTorque(torqueNewtonMetres)`. Applying the net force *at
the centre of mass* contributes no torque of its own, so the pure torque call
carries the whole rotational term and the two are independent — which is what
makes one wrench reproduce any set of forces.

That is correct **provided the engine computes a force's torque contribution
about the centre of mass rather than about the body origin**, which is what every
rigid-body integrator does and what the method's shape implies. ADR-0001 was
explicit that its compile probe "proves signatures, not units, cadence, force
accumulation, wake behavior, or torque semantics", and Issue #11 owned confirming
this mapping — a ship that yaws when it is asked to translate is what a wrong
answer looks like. [ADR-0011](0011-force-torque-cadence-and-backend-policy.md)
measured it: a through-CoM force did not add yaw, an off-centre force produced
the expected sign, and `applyModelForce` at a point agreed with
`applyModelForce` at CoM plus `applyModelTorque` within a factor of two.

**Cadence.** The physics thread runs faster than the server tick — ADR-0005
observed the default 60 Hz physics rate against a 20 Hz tick — so the same frame
is read several times before it is replaced. Applying the same force on each
physics step is the correct reading of a continuous force held for a tick, and it
is the only reading available given that an unread frame is replaced rather than
queued. [ADR-0011](0011-force-torque-cadence-and-backend-policy.md) confirmed that
cadence (~3 physics steps per server tick, delta `1/60` s) and that the engine
treats the held wrench as replace-per-step of the command.

### Two residual errors this contract has, named rather than discovered later

A review identified both. Neither is a defect in the contract — they are
consequences of holding one wrench for a tick — but an unnamed residual is one a
gameplay issue will rediscover as a bug.

**A world-fixed force rotates with the ship across the hold.** The wrench is
expressed on ship axes and held for roughly three physics substeps. For a
thruster that is exactly right: the thruster is bolted to the ship and turns with
it. For a *world-fixed* intent — a flight assist damping world-space motion, which
is Issue #13's — the vector is rotated into ship axes once at tick time and then
turns with the ship for the rest of the hold. The error is on the order of
`ω · 50 ms` and cannot be expressed away, because model-space submission is the
only submission there is. Issues #11 and #13 own bounding it; a world-space
submission channel is the obvious remedy and is deliberately not added on
speculation.

**Whose centre of mass.** The torque is about the centre of mass the game thread
last observed. After a phase P8 commit changes the ship's mass distribution, that
figure lags the engine's actual centre of mass by at least one bridge round trip,
and the delivered wrench errs by `(COM_observed − COM_actual) × F_net` until it
catches up. One tick of that on a large ship that has just lost a reactor is a
real transient, not a rounding error. [ADR-0011](0011-force-torque-cadence-and-backend-policy.md)
measured that a P8 trim moves the game-thread centre of mass and the lever arm;
Issue #12 owns whether control allocation needs to compensate for the one-tick
lag.

`publish` is `@CalledIn(P10_PERSIST_AND_PUBLISH)`, because expectation C5
requires a published frame to reflect state committed in P8 of the same tick.
`drainResults` is `@CalledIn(P1_INGEST_PHYSICS_RESULTS)`, because G5 fixes the
physics view for the whole tick there and a later drain would change it
underneath a solver. A frame version that does not advance throws
`ShipApiContractViolation`: ADR-0002 is explicit that this is a defect in the
game thread rather than backpressure.

`PhysicsResultFrame` echoes handle, frame version, and actuator generation so
rules R3 through R6 have something to test, and reads `physTickIndex` off the
snapshot rather than storing a second copy that could disagree with the first.
`PhysicsResultRejection` carries all seven ADR-0002 rules with their rule ids
(`R1`…`R7`) on the constants, so a metric, a trace, and the decision record can
be read against one another without a translation table.

**The rules are applied by the application, not the adapter.**
`PhysicsResultConsumer` receives raw frames, because R1 through R7 test lifecycle
state, an epoch, a per-ship ordering watermark, and an actuator generation — all
authoritative Voidcraft state the adapter neither owns nor may see.
`PhysicsDrainSummary` reports frames the bounded ring discarded, so a starving
bridge does not look identical to a healthy idle one.

---

## Decision D8 — Proximity answers a question and never returns a position

ADR-0002 requires this port by name so command validation stage 7 does not need a
Minecraft position, which would put a Minecraft type inside
`voidcraft-application` and destroy the property that makes the whole tick
pipeline testable without a game runtime.

`ProximityQuery` is `(ActorKey, ShipHandle, BlockCell station, double
radiusMetres)`. `ProximityVerdict` is `WITHIN`, `OUT_OF_RANGE`,
`NOT_ON_THIS_SHIP`, `NOT_PRESENT`.

Returning a verdict rather than a position is the security property: handing back
"the actor is at (x, y, z)" would let any caller with a proximity check compute
where every crew member on the ship is standing. These distinctions are safe to
publish even though ADR-0002 merges "no such target" with "not discovered" at
stage 9 — stage 7 runs after stage 6 has already established that the actor is a
member of this ship with permission for this station, so nothing is learned that
was not already entitled.

`ActorKey` carries no kind. ADR-0002 D5 permits actor kinds to differ only in
transport, authentication, and rate policy; an API that could tell a player from
an NPC would offer somewhere to put a difference that is not allowed to exist.

---

## Decision D9 — Faults are returned, contract violations are thrown

`ShipResult<T>` is a sealed interface with `Available` and `Unavailable`. Every
port that can fail recoverably returns one. **There are no nullable returns in
the Ship API**, and that includes the state machine: `ShipLifecycleState`'s
`commandRefusal()` returns `Optional<FaultCode>`, because "this state refuses
nothing" is exactly the case a null would otherwise have been used for. An
earlier revision returned null there and a reviewer found it on the path a caller
takes to answer "why can I not talk to this ship?".

A **fault** is something a running server does routinely and a caller is expected
to handle. A **contract violation** is a defect in the caller — committing
outside P8, publishing a non-advancing frame version, calling a port from a
thread it does not declare — and is thrown as `ShipApiContractViolation`.
Returning a fault for a defect would invite handling code to be written for it,
and the defect would ship.

**What is enforced, and what is declared.** The non-advancing frame version is
enforced by the port implementation and demonstrated by a scenario. `@CalledOn`
and `@CalledIn` are **declarations, not enforcement**: they are retained at
runtime so a test can assert that every port declares them and that the set of
phase-scoped operations is exactly a pinned list, and nothing checks the calling
thread or the current phase at the call site. ADR-0002 already makes entering a
phase out of sequence an error in the tick driver, and Issue #7 owns the
concurrency tests for the bridge; a decorator reading these annotations against a
phase clock belongs with the adapters it would wrap. This record does not claim
an enforcement it has not built.

`ShipFault` is `(FaultCode, Optional<ShipHandle>)`. There is deliberately no
free-text detail field: a per-call string is an allocation channel a caller can
drive, and ADR-0002 spent five revisions removing those. Provenance belongs in
the causal journal, which has a declared schema and a bounded retention.

Every code declares a class, which is what ADR-0002 D4 requires, and tests assert
that no class is declared without a code that uses it and that the fatal set is
exactly the one published here.

**Every code names the operations that produce it**, and the whole map is pinned by a test. A code
no operation can return is a placeholder wearing a taxonomy's clothes; an independent review found
three of those in an earlier revision of this record — `SNAPSHOT_STALE` (nothing takes a snapshot),
`DIMENSION_MISMATCH` (no ship-scoped query takes a dimension), and `CAPABILITY_UNAVAILABLE` (no
port could raise it) — and they are deleted rather than justified.

| Code | Class | Produced by | Meaning |
|---|---|---|---|
| `SHIP_NOT_LOADED` | `TRANSIENT` | any port taking a handle | quiescing or suspended; expected back |
| `LIFECYCLE_BUSY` | `TRANSIENT` | any port taking a handle | discovered or reconciling; not settled |
| `EPOCH_SUPERSEDED` | `TRANSIENT` | any port taking a handle | the handle's incarnation has ended |
| `PHYSICS_VIEW_UNAVAILABLE` | `TRANSIENT` | `ShipStatePort.kinematicsOf` | no result ingested this tick |
| `REGION_NOT_RESIDENT` | `TRANSIENT` | `ShipBlockPort.sample`, `sampleRegion`, `extentOf` | answering would require loading chunks, and G8 forbids blocking on I/O |
| `SHIP_UNKNOWN` | `DEGRADED` | `ShipDirectory.resolve`, `stateOf` | no Voidcraft record for that key |
| `SHIP_QUARANTINED` | `DEGRADED` | any port taking a handle | missing or retired |
| `REQUEST_TOO_LARGE` | `DEGRADED` | `ShipBlockPort.sampleRegion`, `ShipLocatorPort.shipsIntersecting` | beyond the port's declared bound |
| `UNSUPPORTED_SHIP_SCALE` | `FATAL_FOR_SHIP` | `ShipStatePort.frameOf` | scale is not exactly one (D3) |
| `IDENTITY_COLLISION` | `FATAL_FOR_SHIP` | `ShipDirectory.resolve` | two structures claim one key |
| `ADAPTER_CONTRACT_BROKEN` | `FATAL_FOR_SHIP` | any adapter-backed port | the adapter returned a value its contract forbids |

**`SHIP_QUARANTINED` is separate from `SHIP_NOT_LOADED` because the classes differ.** An earlier
revision refused a `MISSING` or `RETIRED` ship with `SHIP_NOT_LOADED`, which is `TRANSIENT` — so a
caller obeying the taxonomy would retry a quarantined ship forever, and a tombstoned one after
that. ADR-0002 D4 puts fatal-for-ship errors in `MISSING` precisely so a subsystem stands down for
that ship; the fault code has to say so.

`ShipLifecycleState` carries the eight ADR-0002 states, their job policies, the
refusal code each publishes, and the legal transition table, all executable. A
`ShipLifecycleTransition` that is not in the table, or that does not bump the
epoch, cannot be constructed. `LifecycleReason` records why each one happened, and
a test asserts that **no reason names player proximity, distance, or range** —
ADR-0005 D4.1 forbids assuming a ship stops being tracked because nobody is near
it, and this is that rule in a form that fails.

**Two consequences of ADR-0005 that this record inherits rather than resolves.**
First, on the qualified release there is *no observed server-side trigger* for
`ABSENT_FROM_LOADED_SET`: the fixture stayed in the server's loaded set with both
players two thousand blocks away and after a restart with nobody connected. So
the `ACTIVE -> QUIESCING -> SUSPENDED` path is specified and testable but is not
expected to fire in production today. ADR-0002 accepted that containment — the
loaded-set reconciliation costs nothing when the set never shrinks and is the
right shape if a later release adds an event — and this record keeps it rather
than pretending the trigger exists. Second, the disappearance ADR-0005 *did*
observe was client-side, and D4.2 requires that not to read as destruction; that
is a replication concern and belongs to Issue #49, not to a lifecycle state.

---

## Decision D10 — Stage 8 is specified here and switched on by Issues #8 and #49

ADR-0002 deleted control-version freshness after three revisions, because the
value it measured against was one the solvers rewrote every tick — no client with
latency could ever satisfy it, and the scenario passed only because a test helper
read the value out of the server. It handed this issue a choice: land the check
together with the replication and persistence it depends on, proved by a scenario
driven only by wire payloads, or record its own decision not to have it.

**This record does neither of those two things exactly, and says so plainly.** It
specifies the token and its two properties, and leaves the check switched off.

- `ControlVersion` is a monotonic counter, maintained by the server per ship. It
  carries no ship identity of its own, deliberately: it must survive an epoch
  bump and a restart, so binding it to a `ShipHandle` would make it die with the
  incarnation it was minted under. Issue #8's save schema owns the association.
  It is distinct from the aggregate versions ADR-0002 Decision D6 requires the
  causal journal to capture at mutation time; those belong to the journal, which
  does not exist yet, and this record deliberately does not declare a type for
  them in advance of it.
- `ControlVersionCause` has exactly two constants, `COMMAND_APPLIED` and
  `STRUCTURE_CHANGED`, and `advancedBy` requires one. There is no argument-free
  advance, so a solver that wanted to move this version would have to add a
  constant — a reviewable change to an enum rather than a line inside a solve
  loop. A test asserts there are two constants and that no argument-free advance
  exists.
- `ControlVersion.acceptsEcho(current, echoed, window)` refuses an echo from the
  future outright, because a client cannot have seen a version the server has not
  published, and accepts an echo inside the window, because every real client is
  at least one tick behind.

**What is not claimed.** Stage 8 is not implemented, no wire payload carries the
token, and no scenario drives it from a wire payload — which is what ADR-0002
requires before the check exists. Issue #8 must carry the token in the save
schema and Issue #49 must replicate it; the check lands with the second of those,
against a scenario driven only by wire payloads.

The reason for specifying now and enabling later is that the token's *semantics*
are the part ADR-0002 got wrong three times, and they are settled by this record
and executable today. The part that is missing is carriage, and carriage belongs
to issues whose scope is carriage. Enabling the check here without it would
reproduce the exact defect ADR-0002 deleted.

---

## Decision D11 — The operator command-kind surface is delegated, and this contradicts ADR-0002's inheritance list

ADR-0002's inherited-work section hands Issue #6 "the full operator command-kind
surface (heading, power priority, shield allocation, weapon fire, doors, repair,
scan, warp, station claims), each kind landing together with its handler and its
scenario, never before".

**That assignment cannot be carried out inside Issue #6, and the reason is
ADR-0002's own rule.** A command kind exists only together with its application
logic; the application logic for weapon fire is a weapons system, for shield
allocation a shield system, for warp a warp state machine. Issue #6's non-goals
forbid implementing gameplay components. So the assignment resolves to one of
three things: implement nine gameplay systems inside an API specification issue,
declare nine kinds with no handlers — the fake success path ADR-0002 deleted and
`AGENTS.md` prohibits outright — or delegate.

This record delegates, and records the conflict rather than quietly satisfying
the easier reading. **No command kind is declared here.** What this record owns is
the Ship API capability each kind will need, so that the issue landing a kind
does not have to invent a port:

| Command kind | Owning issue | Ship API capability it needs |
|---|---|---|
| Station claim / release | #18 | `ShipProximityPort`, `ShipDirectory` |
| Helm heading and throttle | #13 | `ShipStatePort`, `ShipPhysicsPort` |
| Power priority | #16 | `ShipStatePort`, `ShipStructureListener` |
| Shield allocation | #21 | `ShipStatePort` |
| Weapon fire | #25, #26 | `ShipLocatorPort`, `ShipStatePort`, `ShipBlockPort` |
| Door and bulkhead | #30 | `ShipBlockPort` |
| Repair | #33 | `ShipBlockPort`, `ShipStructureListener` |
| Scan | #35 | `ShipLocatorPort`, `ShipStatePort` |
| Warp | #43 | `ShipLifecyclePort`, `ShipStatePort` |

Issue #18 is the natural owner of the command framework itself, since its scope
is already "shared station commands, permissions, and control leases". Each
gameplay issue adds its own kind with its handler and its scenario, under the D5
idempotence discipline — action kinds never coalesce, desired-state kinds may.

**This partially supersedes ADR-0002 Decision D5's bullet** that the remaining
operator surface "is Issue #6's Ship API contract". That sentence stands as to
*where the capability comes from* — this record's capability table is that
contract — and is superseded as to *who declares the kinds*. ADR-0002 D8 requires
a change of decision to be recorded rather than reinterpreted, and this paragraph
is that record.

**It is still a deviation from an accepted record and needs the reviewer's
attention.** If the reviewer disagrees, the remedy is a superseding ADR that moves
the assignment explicitly, not a silent reinterpretation.

---

## Capability-to-consumer matrix

Every capability is here because a named issue needs it. A capability with no
consumer is not minimal, and a consumer that would have to bypass the API is a
hole in it.

| Capability | Port and operation | Near-term consumers |
|---|---|---|
| Read a ship's block extent | `ShipBlockPort.extentOf` | #9 index build, #10 incremental discovery, #28 compartments |
| Resolve a persisted identity | `ShipDirectory.resolve` | #8 persistence, #9 components, every subsystem after a restart |
| Read a lifecycle state | `ShipDirectory.stateOf` | #10 diagnostics, #13 helm, #43 warp |
| Iterate active ships | `ShipDirectory.activeShips` | the tick driver's P5/P6 working set, #47 fleet fairness |
| Observe lifecycle transitions | `ShipLifecyclePort` + listener | #8 identity migration, #9 index build, #28 compartments, #43 warp |
| Read a ship's placement | `ShipStatePort.frameOf` | #20 shield hit mapping, #25/#26 weapons, #34 sensors, #19 viewscreen |
| Read mass and motion | `ShipStatePort.kinematicsOf` | #12 thrusters, #13 assists, #42 navigation, #43 warp |
| Locate a ship from world space | `ShipLocatorPort.shipManagingChunkAt` | #20 hits, #24 explosions, #18 station reach, #45 NPC pathing |
| Find ships in a volume | `ShipLocatorPort.shipsIntersecting` | #24 explosions, #34 sensor contacts, #36 target locks |
| Sample one cell | `ShipBlockPort.sample` | #9 components, #20 penetration, #33 repair |
| Sample a bounded region | `ShipBlockPort.sampleRegion` | #10 incremental discovery, #28 compartments, #15 conduits |
| Commit an atomic plan | `ShipBlockPort.commit` | #24 damage, #33 repair, #30 bulkheads |
| Observe structure changes | `ShipBlockPort.addStructureListener` | #10 dirty invalidation, #27/#28 atmosphere, #14/#15 power topology |
| Publish an actuator frame | `ShipPhysicsPort.publish` | #12 thrusters, #13 helm and assists, #43 warp |
| Drain physics results | `ShipPhysicsPort.drainResults` | the tick driver's P1, #11 force verification |
| Evaluate proximity | `ShipProximityPort.evaluate` | #18 stations and leases, validation stage 7 |
| Command freshness token | `ControlVersion` (specified, D10) | #8 save schema, #49 replication, stage 8 |

`ConsumerScenarioTest` executes six of these end to end — shield hit mapping,
force at a position, block damage, component lookup, atmosphere rebuild, and warp
transfer — against a working implementation rather than merely compiling against
the interfaces. A scenario that cannot be *expressed* is a hole in the
specification, which is why they were written before the ports were.

## Intentionally absent APIs

Each of these was considered and left out. The issue that owns it is named, so
the absence is a deferral rather than an oversight.

| Absent | Why | Owner |
|---|---|---|
| Create, assemble, disassemble, or delete a ship | ADR-0001 found no supported public API; ADR-0005 confirmed against a running server that a ship exists because a player used the assembler | upstream |
| Teleport or set a transform | `unsafeSetTransform` is not a teleport transaction (ADR-0001) | #43 with its own containment |
| Inertia tensor | Recorded on `PhysicsForceSnapshot` (ADR-0011); still absent from `MassProperties` until a consumer exists | #12 |
| Per-actuator force submission | A resultant is equivalent and fixed-size; per-actuator would be an unbounded payload | — |
| World-space or BODY-space force submission | One canonical space means one place the mapping can be wrong | — |
| Component identity, capability, or health | The Ship API answers *where*; the registry answers *what* | #9 |
| Block hardness or material class | A damage material model is a gameplay decision | #23 |
| Compartment, conduit, or component spatial index | A derived Voidcraft index, not a ship-boundary capability | #9, #15, #28 |
| Connectivity queries and events | ADR-0005 D4.4: the engine's graph did not move when the fixture was cut | — |
| A render-space value type | Client only; never crosses the authoritative API | #13 client work |
| Actor position | Proximity answers a question instead; a position is a crew-tracking oracle | — |
| Command kinds | D11 | #18 and each gameplay issue |
| Client-facing ship token | Belongs with the replication that carries it | #49 |
| Scaled-ship support | Refused as `UNSUPPORTED_SHIP_SCALE` until measured | unassigned; needs an issue |

## Valkyrien Skies inventory, mapped onto adapter responsibilities

ADR-0001's inventory, with the Ship API surface each row is allowed to serve. No
row reaches a Voidcraft module other than an adapter, and no row appears in a
public signature anywhere — which the boundary gates enforce and Issue #6's
seeded-defect experiments 6 and 7 demonstrate.

### Stable, approved adapter inputs

| ADR-0001 capability | Adapter responsibility | Ship API surface it feeds |
|---|---|---|
| `ValkyrienSkies.api()` / `VsApi` | Entry point held inside `voidcraft-adapter-vs` | none directly |
| `VsApi.getServerShipWorld`, `ServerShipWorld` | Game-thread ship-world access | `ShipDirectory`, `ShipLocatorPort` |
| `loadedShips`, `allShips`, `getById`, `getByChunkPos`, `getIntersecting` | Loaded-set reconciliation in P0; distinguish loaded from persisted | `ShipDirectory.activeShips`, `ShipLocatorPort.shipsIntersecting` |
| `getShipManagingBlock`, `getShipManagingChunk`, `getShipsIntersecting`, `getShipById` | Chunk-claim lookup, **not occupancy** (D6) | `ShipLocatorPort.shipManagingChunkAt` |
| `Ship`, `ServerShip`, `id`, `slug`, chunk claim, dimension, AABBs | Mint and maintain `ShipKey`; detect dimension change | `ShipKey`, `ShipHandle`, `DimensionKey` |
| `BodyTransform`, `position`, `positionInModel`, `rotation`, `scaling`, `toWorld`, `toModel` | Build `ShipFrame`; refuse non-unit scale | `ShipFrame`, `Rotation` |
| `positionToWorld`, `positionToShip`, JOML transforms | Cross-check the adapter's own conversions in contract tests | `ShipFrame` golden cases |
| `Ship.velocity`, `Ship.angularVelocity` | Stamp with a version the engine does not supply | `ShipKinematics` |
| `ServerShip.inertiaData`, `BodyInertia` | Upcast the deprecated binary return immediately; take mass and centre of mass only | `MassProperties` |
| `PhysShip.mass`, `momentOfInertia` | `@PhysTickOnly`; not currently surfaced | deferred to #11 |
| The eight `PhysShip` force methods | Map one `Wrench` onto `applyModelForce` at the centre of mass plus `applyModelTorque` | `ActuatorFrame` |

### Beta or experimental, adapter-only

| ADR-0001 surface | Rule this record adds |
|---|---|
| `Ship.kinematics`, `BodyKinematics`, Core builders (`@VsBeta`) | May inform `ShipKinematics`; never re-exported |
| `VsApi` kinematics/transform factories (`@VsBeta`) | Adapter-internal only |
| `ShipPhysicsListener`, `PhysLevel` (`@VsBeta`) | The physics side of the bridge; hands over `PhysicsResultFrame` and nothing else |
| Attachment registration (`@VsBeta`) | ADR-0005 D4.3: namespace them, never enumerate expecting only Voidcraft's; cannot define `ShipKey` by itself |
| Server `ShipLoadEvent`, client load/unload (`@VsBeta`) | Feed `LifecycleReason.APPEARED_IN_LOADED_SET`; do not infer a server unload from a client one |
| `PhysTickEvent` (`@VsBeta`) | Physics thread only; delta is seconds (ADR-0005 O6, ADR-0011) |
| `unsafeSetTransform` (`@Experimental`) | Not exposed at all |
| `PhysShip.centerOfMass`, sleep, buoyancy (`@Experimental`) | Measured by Issue #11; still not used as the wrench application point |
| Connectivity queries and events | Not exposed; ADR-0005 D4.4 requires Voidcraft's own block observations |

### Prohibited everywhere, including inside the adapters

`org.valkyrienskies.core.internal`, `.core.impl`, `.mod.common`, `.mod.api_impl`.
Unchanged from ADR-0001 and ADR-0002; this record adds no exception and needs
none.

---

## Verification

### What runs, and when

Every check below runs on **every build**, because the Ship API's tests live in
the modules they test rather than in a separate harness. That is the difference
between this record and ADR-0002's: there was no module tree to put tests in
then, and there is now.

```bash
JAVA_HOME=/path/to/jdk-17 ./gradlew build
```

| Suite | Tests | What it establishes |
|---|---|---|
| `CoordinateGoldenTest` | 62 | translation, rotation with asserted axis mapping, an off-axis inverse asserted componentwise, block-to-model-to-world-to-block composition across a whole plate, large coordinates against the published tolerance **and** against an explicit stored-translation reference, point versus vector, all four scale-bearing conversions at four scales in both directions, the scale refusal, block centres and corners, negative-coordinate flooring, integer-range and overflow refusals, value discipline |
| `ShipLifecycleStateTest` | 12 | the eight states, the transition table, job policies, refusal codes including the quarantine split, and the fence rule, all against ADR-0002 D4 |
| `ShipIdentityTest` | 9 | key, epoch, handle, supersession, mass validation, and that a snapshot carries both a server tick and the backend's counter |
| `ShipFaultModelTest` | 11 | the whole taxonomy pinned code by code, no dead class, only transient is retryable, result algebra, faults versus contract violations, fixed-shape faults |
| `PhysicsBridgeValueTest` | 10 | one-wrench frames, monotonic versions, the seven rejection rules, and a walk of the whole cross-thread payload graph asserting no collection or array anywhere in it |
| `ControlVersionTest` | 9 | two causes only, no argument-free advance, window arithmetic, future echoes refused |
| `ConsumerScenarioTest` | 28 | the six compile-contract scenarios, a bounded index build over a rehydrated ship, a scaled ship refused and quarantined, and a torque arm that fails if taken from the body anchor — all executed |
| `LifecycleSequenceTest` | 17 | save and restart, player departure and return, split and merge, stale physics results and a bounded result ring that really overflows |
| `ShipApiSurfaceTest` | 11 | surface invariants: threads declared, phases pinned, no engine type, no client-only space, unmodifiable returns |

**Result: 169 tests, 0 failures** across `voidcraft-model` (113) and
`voidcraft-domain` (56), on Ubuntu 24.04, OpenJDK 17.0.19, alongside the existing
`voidcraft-build-tools` suite. See
[`module-test-report.txt`](../../verification/issue-6-ship-api/evidence/module-test-report.txt).

### Mutation evidence

Two independent reviews demonstrated their findings by mutation rather than by
argument, which is the standard this record is held to. Every survivor became a
finding, and each fix was re-run against the mutation that found it:

| Mutation | Before the fix | After |
|---|---|---|
| Delete the `isUnitScale` refusal entirely | whole suite passed — **D3's flagship rule was dead code** | `a physics view cannot be built around a scaled frame at all` **FAILS** |
| Declare `CoordinateSpace.BODY` client-only | whole suite passed | `no client-only coordinate space reaches a Ship API signature` **FAILS** |
| Delete the scale factor from `toModel`, `toBody`, `fromBody` | whole suite passed | **12 scale cases FAIL** across all three conversions |
| `unrotate` reuses the forward formula | caught (6 tests) — but the vector round trip walked past it, using a pure +Y vector under a +Y rotation | the round trip is off-axis and asserted componentwise |

Eight further mutations — a truncating `containingCell`, a non-normalising
`BlockRegion.between`, a scale-applying vector transform, a zero-mass
`MassProperties` — were caught before either review ran.

The BODY mutation was possible because the surface closure walked erased types,
so it never saw `BodyOffset` — the ship's own body-space value type — nor the
payload of any `ShipResult<T>`. The closure now walks generic type arguments,
wildcard and type-variable bounds, sealed permitted subtypes, and the methods of
Voidcraft types, and deduplicates on the `Type` rather than the erasure, which is
what stops `E extends Enum<E>` from expanding forever.

### Dependency-direction enforcement

Three seeded-defect experiments were added to
[`scripts/gate-failure-experiments.sh`](../../scripts/gate-failure-experiments.sh),
against the real module tree rather than a fixture directory:

| Experiment | Seeded defect | Required outcome |
|---|---|---|
| 6 | a domain port whose return type is a Valkyrien Skies type | `checkArchitectureSources` fails with `VS_OUTSIDE_ADAPTER` |
| 7 | an adapter class returning a raw Valkyrien Skies object | `checkArchitectureSources` fails with `VS_IN_PUBLIC_SIGNATURE` |
| 8 | an inward module importing an adapter module | `:voidcraft-domain:compileJava` fails before any checker runs |

Experiment 8 is the strongest of the three and is why ADR-0002 made the eight
inward modules ordinary Java subprojects: their dependency rule *is* their
compile classpath, so the boundary holds even if every checker is deleted.
Bytecode-level detection of an inferred leak is already established by Issue #4's
experiment 5, which uses the same engine and the same rules file.

### One change to ADR-0002's rules file

`external * org.junit` was added to
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt).
Issue #6 is the first issue to put source files in an inward module at all, and
the source scan walks `modules/` by path, so it sees test sources; the bytecode
gate does not, because it reads main output only.

Keeping tests in scope is deliberate — a test that pulls Valkyrien Skies or
Minecraft into an inward module is exactly the leak these rules exist to stop,
and it is the kind that arrives as "just for the fixture". The declaration cannot
weaken production code, because JUnit is a `testImplementation` dependency and an
inward module's main source set physically cannot see it. That is the same
classpath argument ADR-0002 already makes when it leaves the open modules open to
platform APIs.

It is nevertheless an edit to D1's enforcement artifact, and it is called out
here so a reviewer sees it rather than finding it.

---

## Rejected options

| Option | Reason rejected |
|---|---|
| Ports take a `ShipKey` rather than a `ShipHandle` | A stale reference would silently address the ship that replaced it, which is the failure epochs exist to prevent |
| Nullable returns instead of `ShipResult` | The architecture plan already rejected this shape; a null is a nullable live object with the object removed |
| A free-text detail string on `ShipFault` | A caller-driven allocation channel; ADR-0002 spent five revisions removing those |
| Return a fault for a wrong-thread or wrong-phase call | Invites handling code for a defect, and the defect ships |
| Store `ShipFrame` as a translation plus rotation | Algebraically identical, numerically worse: rotates a world-scale number before subtracting |
| Normalise a non-unit quaternion in the constructor | Quietly repairs a gameplay bug; adapters normalise deliberately instead |
| A general quaternion algebra with `compose` and `inverse` | No approved consumer composes rotations, and an unused operator is where a convention error hides |
| Support scaled ships | Nothing has measured how a scaled ship reports mass, inertia, or force; wrong hit mapping is invisible until it matters |
| Assume the body origin is the centre of mass | Silently wrong torque on any ship whose mass distribution has changed — which is every damaged ship |
| A distinct `BodyVector` type | MODEL and BODY share axes; the conversion would be the identity function and a place to write the wrong one |
| Separate `Force`, `Velocity`, and `Direction` vector types | Doubles the surface to prevent an error the compiler already catches, since they never share a signature position |
| Include the inertia tensor now | Its reference point and axes are unmeasured; a wrong convention is invisible wrong angular control |
| A single-block mutation method | ADR-0002 deleted exactly this: deferred individual mutations reverted a completed repair with no journal entry |
| An unbounded `sampleRegion` | The all-block-per-tick scan every governing document prohibits, wearing an API's clothes |
| Truncate an oversized intersection query instead of refusing it | A truncated answer to "what did the blast hit?" silently spares a ship |
| Put protection and grief policy inside `ShipBlockPort` | ADR-0002 D7 makes it a Voidcraft-owned gate; inside the adapter it is a gate the domain can route around |
| Treat a non-empty `shipManagingChunkAt` as a hit | ADR-0001: it answers chunk ownership, so hits would register on empty air inside the bounding volume |
| Expose the engine's eight force methods | Eight ways to say one thing, and eight places the space mapping can be wrong |
| Submit one force per actuator | An unbounded cross-thread payload that grows with the ship |
| Apply rules R1–R7 inside the adapter | They test authoritative Voidcraft state the adapter neither owns nor may see |
| Expose a `ShipPhysicsPort` method callable from the physics thread | ADR-0002 forbids every object such a method could touch, leaving nothing for it to do |
| Return an actor's position from the proximity port | Any caller with a proximity check could then locate every crew member |
| Put `ActorKind` on `ActorKey` | Somewhere to put a difference between actor kinds that ADR-0002 D5 does not allow to exist |
| Enable stage 8 now against a server-internal token | The exact defect ADR-0002 deleted; no wire carries the token yet |
| Declare the nine command kinds without handlers | The fake success path ADR-0002 deleted and `AGENTS.md` prohibits |
| Implement the nine command kinds' handlers here | Nine gameplay systems inside an API specification issue, against this issue's non-goals |
| Exclude `modules/**/src/test` from the boundary scan | Loses the case where a fixture drags Valkyrien Skies into an inward module |
| Put the Ship API tests in a separate `verification/` harness | They would run once; in the modules they run on every build |

---

## Consequences and inherited work

- **Issue #7** implements `voidcraft-adapter-vs` and `voidcraft-adapter-fake`
  against these interfaces, and both must pass the same contract tests. It owns
  the concurrency primitives ADR-0002 D3 names, and it inherits five obligations
  from this record: refuse a non-unit scale, **report that fault during phase P0
  so the quarantine lands before any phase queries the locator** (D3), convert
  backend units into the ones named in D2, **verify that Valkyrien Skies' body
  axes equal its model axes before any BODY-space mapping is ever added** (D2),
  and never apply R1–R7 itself.
- **Issue #8** carries the `ShipKey`-to-engine-id mapping, the `ControlVersion`
  token, and ADR-0002's P7 admission cursor in the save schema, and owns the
  split/merge reconciliation policy behind `LifecycleReason.IDENTITY_CHANGE_HINT`.
- **Issue #9** owns the component registry and the spatial index this API
  deliberately does not provide, built on `ShipBlockPort` and its structure
  events.
- **Issue #11** measured force units, cadence, off-centre torque, changing centre
  of mass, and landed the inertia tensor on `PhysicsForceSnapshot`. See
  [ADR-0011](0011-force-torque-cadence-and-backend-policy.md). `Wrench` is in
  newtons and newton-metres by measurement, not only by declaration.
- **Issue #18** owns the command framework; each gameplay issue lands its own
  kind (D11).
- **Issue #49** replicates `ControlVersion`, at which point stage 8 can be
  enabled with a wire-driven scenario (D10).
- **Unassigned:** scaled-ship support. `UNSUPPORTED_SHIP_SCALE` quarantines the
  ship today; somebody who needs scaled ships opens the issue that measures them.
- **Accepted risk:** this API is validated against unit tests and a test-local
  implementation, not against a running Minecraft server with Valkyrien Skies
  behind it. It proves the value semantics, the coordinate maths, the lifecycle
  table, the fault taxonomy, and that six planned consumers can be expressed
  without an engine type. It does **not** prove that a real adapter can supply
  every value at the cadence or in the units declared. Issues #7 and #11 own
  that, and this record must be revisited by a superseding ADR if either
  contradicts it.

---

## Review

ADR-0002 Decision D8 requires independent review before a record is marked
Accepted, and cross-model review for any `priority:critical`
`type:architecture` issue. Issue #6 carries both labels.

| Review | Reviewer | Revision reviewed | Brief | Verdict |
|---|---|---|---|---|
| [A](../../verification/issue-6-ship-api/review/independent-review-a.md) | Claude Opus 5, separate context | commit `0c4d60c` | Adversarial: acceptance-criteria audit, minimality, engine leakage, thread and phase claims, evidence honesty | **BLOCKERS** — 5 blocking, 8 major, 11 minor |
| [B](../../verification/issue-6-ship-api/review/independent-review-b.md) | Claude Fable 5, separate context | commit `0c4d60c`, deltas re-verified at `c669f14` | Coordinate and physics semantics measured rather than argued; adversarial abstraction review; mutation testing | **APPROVED WITH FINDINGS** — 1 blocking, 4 major, 7 minor; **moved to APPROVED** on the coordinate and physics scope after verifying the fixes by execution |
| C | GPT-5.6-Sol (Codex), max effort | — | Cross-model | **NOT RUN, AND NOT REQUIRED.** Dispatched, but the Codex account was over its usage limit. The owner's standing bar makes independent same-family review sufficient; cross-model review happens on request |

**Both reviews found real defects, and between them ran eleven mutations.** Every
survivor became a finding and every fix was re-run against the mutation that
found it.

Review A established that the coordinate maths, the lifecycle transcription, and
every one of the nine test counts were correct, and then found that no consumer
could obtain a ship's block extent, that a kinematic snapshot could not be placed
on the server's timeline, that the surface test's own signature closure walked
erased types and would have passed `ShipResult<SomeEngineType>`, that three fault
codes could never be produced, and that the plan document claimed an Accepted
status this record does not have.

Review B derived the quaternion algebra by hand, measured the anchored transform
against a `BigDecimal`-exact reference, and found the blocker A had missed: **D3's
scale refusal was dead code.** Deleting it left every test green, and refusing only
in `frameOf` left the identical frame reachable through `kinematicsOf`. It also
established that the record's stated precision advantage was wrong by five orders
and that the test cited for it could not have shown anything, since a zero model
anchor makes both formulations bit-identical. Its numbers are now in D3.

Every finding's disposition — changed, or rejected with a reason — is in
[`review-disposition.md`](../../verification/issue-6-ship-api/review/review-disposition.md).

### The review standard this record was accepted under

ADR-0002 Decision D8 requires a cross-model review for any record on a
`priority:critical` `type:architecture` issue. **This record does not have one,
and did not need one.** The repository owner set the standing bar on 2026-08-12:
independent review by a separate context is sufficient, including from the same
model family, provided it finds real issues and those issues are fixed and
re-verified by execution. Cross-model review happens when the owner asks for it.

This record clears that bar with room to spare. It is accepted on **two
independent reviews, both from Claude models in separate contexts, which between
them ran eleven mutations, returned six blocking findings, and re-verified the
fixes by execution.** Review A found that the surface test walked erased types;
review B found that D3's scale refusal was dead code and that a precision claim
was wrong by five orders. Neither found what the other did, and neither found what
the author had convinced himself was fine — which is the property review is for.

Review B is *not* relabelled as the cross-model review. It is a second
independent review and is recorded as one. The distinction costs nothing to
maintain and an earlier ADR-0002 revision claimed a status on reviews it did not
have and was correctly refused for it.

**ADR-0002 D8's text still says cross-model review is required**, and this record
does not amend another record. If the owner's standing bar is to hold
permanently, a superseding record should say so in D8's own terms — D8 requires a
change of decision to be a new record rather than an edit, and this paragraph is
a note on what happened here, not that record.

---

## Primary sources

- [ADR-0001: toolchain, dependency, public API, and native baseline](0001-toolchain-vs-physics-baseline.md)
- [ADR-0002: boundaries, authority, tick phases, thread ownership](0002-boundaries-authority-tick-thread-model.md)
- [ADR-0005: Valkyrien Skies runtime lifecycle and backend policy](0005-vs-runtime-lifecycle-and-backend-support-policy.md)
- [Architecture Plan](../ARCHITECTURE_PLAN.md)
- [Agent working agreement](../../AGENTS.md)
- [VS coordinate spaces](https://docs.valkyrienskies.org/coordinate-spaces.html)
- [VS physics listener guidance](https://docs.valkyrienskies.org/how-to-use-a-physics-tick-attachment.html)
