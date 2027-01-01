# ADR-0033: Production compartment topology — seal classification, door state, breach durability, and the P2/P4/P8 wiring

- **Status:** **Proposed** — the production seal table, the door component, the damage-commit
  observer, the bounded P2 mirror update, the P4 publication, the durable breach store,
  and the permissioned diagnostics all run on every
  `./gradlew :voidcraft-domain:test :voidcraft-application:test :voidcraft-diagnostics:test :voidcraft-persistence:test`,
  and the fake-Ship-API integration runs on the root `test` task. Absolute ADR-0003 tick
  budgets remain blocked on the unregistered `ref-server`.
- **Decision date:** 2026-08-23
- **Owner:** [Issue #28](https://github.com/CrazyMan28/voidcraft-prime/issues/28)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md),
  [ADR-0009](0009-component-registry.md),
  [ADR-0010](0010-incremental-component-discovery-causal-topology.md),
  [ADR-0020](0020-authoritative-damage-pipeline.md),
  [ADR-0027](0027-authoritative-production-damage-engine.md),
  [ADR-0032](0032-incremental-compartment-topology.md)
- **Verification harness:**
  [`verification/issue-28-compartment-topology`](../../verification/issue-28-compartment-topology/README.md)

## Context

ADR-0032 chose the cell semantics, the identity rules, the region-graph engine, and the P4
scheduler contract, and proved them against an independent oracle on synthetic grids. It
deliberately left four things to Issue #28, and this record answers exactly those four:

1. **Which real blocks mean what.** ADR-0006 D5 keeps `BlockSample` to cell, type, and solid
   "and nothing more", and the live adapter's own comment records that seal behaviour is Issue
   #28's decision rather than the adapter's.
2. **Where a door's open state lives**, given that the Ship API publishes a block's type and
   occupancy but not its block-state properties.
3. **How damage reaches atmosphere**, given that `LiveDamageHull` commits its blocks through
   `commitWithoutStructureNotification` and therefore publishes no structure event.
4. **What, if anything, is durable**, given ADR-0032's rule that nothing derived is persisted.

## Decision D1 — Seal classification is a block-type table with a sealing default

`SealCatalog` (model) maps a `BlockTypeId` to a `CellState`; `ProductionSealCatalog` (domain) is
the production table, and it is small in the same way `ProductionMaterialCatalog` is. Three rules,
in order: air is air and cannot be registered otherwise; a registered type answers with its
registered state; an unregistered type seals when the sample reports it solid and is open
otherwise.

| Group | Registered as | Why |
|---|---|---|
| `voidcraft:hull_plating`, `voidcraft:viewport_panel` | `SOLID` | Ordinary sealed structure; a viewport differs in material, not in seal |
| `voidcraft:bulkhead_plating` | `SOLID` + bulkhead grading | ADR-0032 D1's no-effect flag, so Issue #30's automatic policy can find its cells |
| `voidcraft:atmosphere_vent` | `VENT` | Authored, permanently conducting |
| `voidcraft:pressure_door` | `DOOR_CLOSED` | Closed is the safe base state (D2) |
| `voidcraft:blast_door` | `DOOR_CLOSED` + bulkhead grading | Same aperture, graded by the hull designer rather than by a command |
| Every vanilla block that no state of can close its cell: plants, torches, signs, banners, buttons, redstone dust, rails, ladders, bars, chains, fences, chests, pots, water, lava, fire and the like | `AIR` | They occupy a cell without filling it; classifying a torch solid would shrink a lit room's volume and add boundary faces for a torch. `VanillaFittingSealTest` holds the list against the blocks' real shapes |
| Everything else, including **vanilla doors, trapdoors, stairs, slabs, panes and snow layers** | the sealing default | Whether these close depends on their state, which the sample does not carry. An unreadable door's safe reading is closed; a ship that wants a working airlock uses a pressure door |

The catalog-wide default may not be a member state — a hull whose *unknown* blocks were all
permeable would seal nothing at all — while a per-block permeable registration is allowed, because
that is a deliberate statement about one block rather than a blanket one.

A block of another mod is not on the list, so it seals whatever its shape is. So does every Voidcraft block that is not
named above, small ones such as the consoles and the captain's chair included.

## Decision D2 — A door's position is component state, and the registry is its only mutation path

`voidcraft:atmosphere/door` is the single atmosphere component type, carrying a one-field
`DoorExtension(open)` behind a one-byte codec. Both door blocks author the same type; what
separates a pressure door from a blast door is the *block's* bulkhead grading, which is hull
design and therefore not something a command may change.

- **A freshly discovered door is closed**, for the reason a freshly placed breaker is closed:
  placing a door must not silently open a path between a pressurised room and whatever is on the
  other side.
- **`CompartmentTopologySystem.setDoor` goes through `ComponentRegistry.update`**, and the
  committed `ComponentEvent` is what writes the cell. A caller therefore cannot open a door that
  no door block backs, and cannot reach the mirror directly — the same shape ADR-0012 gave the
  power breaker. Origin validation, actor authority, and the station lease belong to the calling
  gate. **Bulkhead control policy and automatic closing remain Issue #30's**, per ADR-0032's
  consequences list; this record ships the authoritative state and the validated mutation, not the
  policy that drives it.
- A door cycle costs, measured on the production path, **one authoritative block sample at p50 and
  p99** — the door's own cell — and, by ADR-0032 D2, no partition work.

## Decision D3 — Damage reaches atmosphere through a committed-plan observer, not a structure event

`LiveDamageHull` commits through `commitWithoutStructureNotification` on purpose: a damage
transaction that may still roll back a component or a shield must not publish a structure event for
blocks it is about to restore. So the ordinary `ShipStructureListener` path is silent for damage,
and this record adds `DamageCommitObserver` — invoked in P8 **after the whole transaction
succeeded**, never before, because an observer that saw a plan whose shield half then rolled back
would mint a breach for a cell the hull still holds.

A block that Minecraft itself takes away while the plan is written is not in the plan: a vanilla door falls off when the
block under it is destroyed. The adapter keeps such cells (`VsCommitSideEffects`) and reports them as an ordinary change
on the next tick, for damage and for every other Ship API commit, so the room opens through the empty doorway.

**A committed plan that empties a cell the mirror believed sealed mints a `BREACH` connector
there** — sealed meaning `CellSubstance.sealsGas()`, which is plating *and a closed door*, so
shooting an airlock door opens the room the way shooting the plating beside it does rather than
vacuuming it with no aperture at all. The mirror only gets to rule a cell out when it has actually
read that cell: while an index is still building an unstored region answers air for a cell nobody
has looked at, so an unread cell stages and the dormancy review below discards it if it opened
nothing. A player who mines the same wall by hand produces authored air and the room merges with
the exterior. Those are ADR-0032 D1's two deliberately different behaviours, and this is the
signal that distinguishes them in production.

**A minted breach that the published topology does not use dissolves back into air.** A breach
cluster with fewer than two sides — vacuum counting as a side — conducts between nothing, so at
the first publish after minting (and after any write beside it) the system re-derives the cluster's
endpoints from the published lookup and, if it is dormant, writes the cells back to air. Without
that rule a destroyed conduit in the middle of a room would leave a permanent non-member hole in
it, and a half-penetrated two-layer hull would report a breach that vents nothing. With it, a plan
that removes both layers still publishes **one** breach connection of area 2, because both cells
are minted in the same plan and are face-connected.

## Decision D4 — Breach cells are the only durable atmosphere state

ADR-0032 persists nothing derived, and this record does not change that: membership, boundaries,
volumes, connections, and ids are all rebuilt from authored blocks on load. A breach is the
exception and the reason is precise: a hull cell that damage emptied is, in the world,
indistinguishable from a cell that was always empty. Without a durable record a restart would
silently convert every breached room into open exterior.

- `AtmosphereShipSnapshot` is one ship key and its breach cells; the codec frames them behind the
  same CRC-32 plus schema-version header identity, components, and shields use.
- **The cells are a claim, not a mutation.** On load they are *staged*, and only become breaches
  again where the rebuilt mirror finds the cell empty: a hull repaired while the ship was unloaded
  drops its breach instead of punching a hole in a wall that is physically there.
- **An unreadable file is reported and left on disk.** A corrupt checksum and an unknown schema are
  refused by distinct named exceptions, one ship at a time, so one bad file cannot stop the other
  ships on the server from loading, and a later build that understands the version can still read
  it. The ship it belongs to rebuilds with no breaches, which is the safe direction to be wrong in:
  a room reports itself merged with the exterior rather than sealed when it is not.
- A ship with no breaches keeps **no file at all**; a repaired hull's record is deleted rather than
  written empty, and a retired ship's file is deleted through a retirement acknowledgement, because
  a retired ship is no longer in the dirty set to ask for it — the shape `ShieldPersister` uses.
- The flush is in the shutdown `finally`, beside damage. Every other store's `saveDirty` can throw
  on a full or read-only disk, and giving the only non-reconstructible state weaker protection than
  the reconstructible state above it was backwards.

## Decision D5 — Mirror updates are bounded P2 work; publication stays in P4

`CompartmentTopologySystem` subscribes to Issue #10 structure events, the component registry, the
ship lifecycle, and committed damage plans. Every callback only coalesces a bounded obligation —
a region, a loose cell, or a whole-ship rebuild — and records the cause. Phase P2 then spends an
explicit cell budget sampling those cells and turning each into at most one `CellWrite`; phase P4
publishes through ADR-0032's scheduler unchanged. A second P2-shaped pass runs in P8 after the
damage commit, so a breach reaches the mirror on the tick it was blown rather than the next one.

- **A half-built mirror is never a solvable view.** `published()` answers `dirty` while the ship
  has queued classification work even when the engine itself has converged: the engine can only be
  as current as the mirror, and a consumer that treated a half-built initial index as solvable
  would flow gas through a wall it has not read yet.
- **A job whose region is not resident stays exactly where it is.** The cursor advances only after
  a successful sample batch, so an unloading chunk defers cells rather than skipping them.
- **Distinct dirty regions stay distinct.** Coalescing them into a bounding box would re-read
  everything between two far-apart edits — measured at 1,331 samples for two corner edits on a
  2,197-cell ship. Regions are retained separately up to a capacity and only then unioned, and a
  damage plan schedules the exact cells it names rather than the box around them, so a four-shot
  burst costs four samples.
- **Loose cells collapse.** Beyond a bounded loose-cell list a ship's pending work becomes a
  whole-ship rebuild rather than an unbounded set, exactly as ADR-0010's discovery queue collapses.
  A collapse keeps what was already queued: the rebuild is bounded by the ship's *current* extent,
  and an extent shrinks, so discarding the queue strands mined cells as phantom walls. For the same
  reason the rebuild walks the mirror's own stored box as well as the extent.
- **Leaving `ACTIVE` releases the mirror and the tier slot.** ADR-0002 D4 cancels an unloading
  ship's jobs; holding its admission slot would let ordinary churn fill a tier's bound with ships
  nobody is playing, and publishing a confident view of one would be worse. The mirror is derived,
  so nothing is lost — except the breach set, which moves back into staging and is re-applied by
  the rebuild.
- **A door's position is read back from the registry, not remembered.** `restoreShip` indexes
  without publishing (ADR-0009 D8), so a system that learned positions from events alone would
  publish every persisted-open door as closed after a restart, for ever.
- **Ship split is region migration.** `migrate` moves whole mirror regions, moves the durable
  breaches whose cells go with them, and queues a whole-ship rebuild on both ships, so each
  re-derives from the structure it now owns. Ids never cross ships.
- Every ADR-0002 lifecycle transition bumps the epoch, so the system rebinds the scheduler to the
  live incarnation; a reload unregisters and re-registers, re-staging the durable breaches and
  rebuilding the mirror from blocks.

Measured on Issue #27's own per-ship tier fixtures, which are ADR-0003's per-ship compartment
counts (`harness-host-b`, instrument mode; sample counts, **not** an ADR-0003 wall-clock claim):

| Tier | Compartments | Extent cells | Initial build | Idle, 100 ticks | Localized edit p50 / max |
|---|---:|---:|---:|---:|---:|
| `ship-patrol` | 30 | 2,457 | 2,457 | **0** | **1 / 1** |
| `ship-capital` | 300 | 21,525 | 21,525 | **0** | **1 / 1** |
| `ship-mega` | 1,200 | 82,369 | 82,369 | **0** | **1 / 1** |

The build column equals the extent column at every tier: the whole-extent walk happens once, at
admission. Alongside them: a catastrophic breach of 81 cells in one plan at capital scale costs 81
samples in one pass; 31 door cycles cost p50 = p99 = **1** sample; two edits at opposite corners of
one ship in one tick cost **2**.

## Decision D6 — Diagnostics are bounded, permissioned, and derived

`CompartmentInspector` answers "why is this room not sealed?" from retained authoritative state —
the published view, the mirror's per-cell bytes, and the system's own backlog counters — never from
a fresh traversal. It reports compartments and their volumes and boundary faces, apertures with
kind, state, area, endpoints, and vacuum flag, the published version against the mirror version,
the dirty and ownership flags, the queued-cell backlog, the durable breach count, and the last
cause. Compartment and connection lists are capped and the cap is reported.

The one spatial answer is `visualize(ship, region)`: the compartment of every cell in a region the
caller names, refused above a cell limit as `REQUEST_TOO_LARGE` — deliberately a different name
from a rate refusal, so a caller can tell "ask for less" from "ask less often". That keeps "visualize compartments and
boundaries" bounded by construction — a caller asks for a slice, not for a ship.

`PermissionedCompartmentInspector` gates all of it. Compartment topology is exactly the state an
enemy must not be able to ask for — interior layout, which rooms are breached, where the doors are
— so permission is checked *before* any per-principal rate state is allocated, a forged identity
cannot fill the bounded map, and no refusal discloses whether the ship exists. Nothing here is
replicated to any client; `/voidcraftdev inspect atmosphere` is the operator surface, behind the
suite's existing permission-level-4 and off-by-default flag.

## Rejected options

| Option | Reason rejected |
|---|---|
| Let the adapter decide seal behaviour from `BlockState` | ADR-0006 D5 and the adapter's own comment put that decision here; an adapter answering it would be deciding a gameplay question |
| Read a vanilla door's open property through a widened `BlockSample` | Widening the Ship API for one consumer's convenience is what ADR-0006 exists to prevent; the aperture that needs mutable state is a Voidcraft block with a component |
| Register a long list of vanilla blocks as non-sealing | Rejected at first, since the default seals and sixteen fittings were listed. **Reversed**: a sign, a flower or water standing in a hull hole held the room's air |
| Poll the shared `BoundedInvalidationQueue` for `ATMOSPHERE_TOPOLOGY` | `poll` removes an obligation every other future consumer would also want; a typed observer on the damage engine takes nothing from anyone |
| Mint a breach for every cell a plan empties | A destroyed fitting inside a room would leave a permanent non-member hole; the mirror's previous state gates minting and the dormancy review cleans up the rest |
| Treat every damage-emptied cell as plain air | ADR-0032 D1: a breached room must keep its identity and vent through a connection with an area |
| Persist compartments, connections, or ids | ADR-0032 already rejected it; a rebuild is fingerprint-identical and anchor-plus-volume is Issue #29's rebinding contract |
| Delete an unreadable breach file | It is the only non-reconstructible state; a build that cannot read it must not destroy it |
| Publish a clean view while the initial index is still building | A consumer would flow gas through a wall the mirror has not read |
| Bulkhead-control policy, blast policy, automatic closing | ADR-0032's consequences reserve these for Issue #30; [ADR-0035](0035-decompression-effects-and-powered-automatic-bulkheads.md) now supplies the policy while this record remains the topology mutation owner |
| Deferring the door *command kind* to Issue #29 | **Superseded by Issue #100.** Attempted, and wrong: a crew member opening an airlock is not bulkhead control, and Issue #29 did not scope a command path. Issue #100 filed that gap rather than leaving it implied; [ADR-0035](0035-decompression-effects-and-powered-automatic-bulkheads.md) supplies the machinery through Issue #30's Damage Control path, and Issue #100 owns and proves the command contract in front of it — stage 9 resolves the target *as a door*. `AtmosphereDoorStationPathTest` pins authentication, payload and target shape, role, lease, target resolution, non-coalescing, and every intake fault's translation, and is the only suite that distinguishes a stage-9 refusal from the P3 intake's own; `AtmosphereFakeShipIntegrationTest` pins the observable refusals — role, lease, and a non-door target — end to end against a fake ship, and adds the open/close cycle and the unpowered-door case, but not shape, authentication, or coalescing. The production mutation this reaches is the revision-fenced `CompartmentTopologySystem.setDoorControl`, through `DoorMutationPort` at P8; the older unfenced `setDoor` still has no production caller and is reached only by tests |

## What is still not proven

| Claim | Status |
|---|---|
| Absolute ADR-0003 `voidcraft.tick.p2` and `p4` budgets | blocked on `ref-server` |
| Live Valkyrien Skies identity split as a topology trigger | documented absence (ADR-0005 O5); `migrate` is proved against fixtures |
| Real registered Minecraft blocks for the six `voidcraft:` block ids | none of the gameplay block ids in this repository are registered yet; the classification is keyed by id and is exercised through the fake and stub Ship APIs, exactly as `PowerTypes` is |
| Bounded incremental repair across a moving stored-region box | still a full rebuild (ADR-0032 D5) |
| Pressure, oxygen, flow, decompression, bulkhead control | Issue #29 and Issue #30 |
| A crew member throwing a door on a running server | Resolved by [ADR-0035](0035-decompression-effects-and-powered-automatic-bulkheads.md): the Damage Control station handler stages the command and P8 calls `setDoorControl` |
| A permanently non-resident cell escalating | it does not: the ship stays dirty for ever, which is the safe failure — a dirty view is by contract not solvable — but there is no bounded-attempts escalation of the kind ADR-0006's `TRANSIENT` class describes |
| The shutdown flush order that protects breaches | untested. Review moved the breach flush into `stopRuntime`'s `finally` so a full disk cannot lose the one non-reconstructible store behind four that throw. `stopRuntime` is private and registered on `SERVER_STOPPING`, and no test constructs the bootstrap or drives its shutdown, so the ordering is argued rather than executed |
| The `DamageCommitObserver` dispatch itself | untested. Review made a throwing observer stop escaping past `state.committed`, collecting failures and rethrowing once with the queue draining in a `finally`. No test registers an observer, so the damage suites run the dispatch as an empty loop and the atmosphere tests call `onDamageCommitted` directly; what is proved is the observer's own behaviour, not `DamageEngine`'s delivery of it |

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.atmosphere.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.atmosphere.*'
./gradlew :voidcraft-application:test --tests 'dev.voidcraft.application.atmosphere.*'
./gradlew :voidcraft-diagnostics:test --tests 'dev.voidcraft.diagnostics.atmosphere.*'
./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.atmosphere.*'
./gradlew test --tests 'dev.voidcraft.bootstrap.atmosphere.*'
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
./gradlew build
```
