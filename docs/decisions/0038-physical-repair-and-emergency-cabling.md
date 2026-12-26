# ADR-0038: Physical repair actions and bounded emergency cabling

- **Status:** **Accepted** by Issue #33. The repair contract and its production composition are
  implemented and now proved against the shipped systems rather than against a fixture: a repair
  commits a block and the real power allocation still reports zero on that tick, recovering only
  after ordinary topology and solve passes, and an emergency cable is discovered as the normal
  conduit component at a lower rating and carries real watts through the existing graph — and,
  since the follow-up work recorded in D3, carries **only** its rating: the cable throttles, the
  load it refused is shed as `LINK_LIMITED` with the overloaded link naming the cable's own cells,
  and a cable held above its rating burns out. Evidence is in
  [`verification/issue-33-physical-repair`](../../verification/issue-33-physical-repair).
  Issue #120 adds a server-owned, reloadable ship-claim provider and durable attacker provenance
  to damage admission. D5's live combat-to-repair verification remains open until dedicated-server
  evidence demonstrates that path without a bypass fixture.
- **Decision date:** 2026-08-27
- **Owner:** [Issue #33](https://github.com/CrazyMan28/voidcraft-prime/issues/33)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0010](0010-incremental-component-discovery-causal-topology.md),
  [ADR-0012](0012-incremental-power-network-topology.md),
  [ADR-0017](0017-reactor-heat-coolant-overload.md),
  [ADR-0027](0027-authoritative-production-damage-engine.md), and
  [ADR-0036](0036-authoritative-fire-hazards-and-damage-control.md)

## Context

Damage control is gameplay only when a crew can reach a retained physical failure with the right
tool and material, perform bounded work, and observe the normal topology systems recover. A repair
must therefore never set a graph, pressure, power allocation, or aggregate component state directly.
It must mutate the physical block, component, or retained fault that caused that outcome.

## Decision D1 — The server owns one idempotent repair action contract

`RepairSystem` creates bounded `RepairTask` records from committed damage or from the emergency
cable placement path. The task owns its target, expected component revision, replacement block,
recipe, and cause reference; a caller supplies only an `RepairActionKey` and the target it was
issued. One task permits one active action, and completed/refused/interrupted actions retain their
immutable result by action key. A second actor cannot reserve or commit the same work.

P3 validates actor/context, tool, physical range, protection, target state, and hazards. It then
escrows the exact material with `RepairInventoryPort`. P3 rechecks active work every tick. P8 accepts
only work freshly validated during that tick, rechecks the target, commits its physical outcome, and
only then consumes escrow. Any refusal, disconnect, lifecycle retirement, stale revision, tool loss,
or protection/range change refunds the held material exactly once.

`RepairAccessPort` and `RepairInventoryPort` are the future drone/NPC extension seam. Humans and
automation submit the same action and receive the same validation, escrow, timing, and outcome;
there is no remote or AI-only repair mutation.

Outstanding tasks persist as versioned, checksummed, per-ship snapshots. A restart binds each
snapshot to the ship's new active `ShipHandle`, preserving the server-issued task id, physical
target, issued recipe, replacement block, and provenance without reviving a transient inventory
reservation or active action. A retired ship deletes its retained task file; unreadable or
unknown-schema files
remain in place rather than being overwritten with guessed state.

## Decision D2 — Repairs change the originating physical cause

Hull, conduit, console, coolant-conduit, and emergency-cable tasks commit a normal
`ShipBlockPort` mutation plan. The existing structure listeners then dirty compartment, discovery,
and power topology in their ordinary bounded paths. Component and console repair restores the exact
registered component through its revision-fenced registry update. Hazard suppression uses
`RepairHazardPort`, which removes retained hazard state at the real cell.

A destroyed block and its component part company on the way in, and D2 was incomplete about the way
back. `DamageEngine` commits a destroyed block through `commitWithoutStructureNotification` —
deliberately, so a transaction that may still roll back never publishes blocks it is about to
restore — and marks the component `DESTROYED` through a revision-fenced update rather than removing
it, so discovery never hears the cell emptied. Restoring the block alone therefore left the stale
record occupying the cell and the restored block conducted nothing: a conduit severed by real
damage and repaired through the production path stayed dark. A committed block repair now drops a
`DESTROYED` component at its cell (`RepairSystem.clearDestroyedComponentAt`) and the ordinary
discovery path re-authors it from the block that is now really there — which also means a cell
refilled with a different block, an emergency cable over a lost conduit, is authored as what it now
is. Only a `DESTROYED` record is touched; a merely damaged component remains the `COMPONENT`
family's work and keeps its identity, extension, and history.

Water, lava or fire that got into a hole is not a rebuild (`OpenCells`). The plate that stood there is still owed, a
component is not repaired in a cell that holds only water, and an emergency cable goes into a flooded cell as it goes
into an empty one. A destroyed component keeps its `DESTROYED` record there too, while the water stands in the hole and
after it has drained: discovery asks whether the cell's rebuild is still owed (`RepairSystem.owesRebuild`,
`IncrementalComponentDiscovery.useVacantCells`), so the ship's condition goes on counting the loss.

Nor is a block that lets air past the rebuild of one that did not (`ProductionSealCatalog.closes`). A chest, a fence or
a torch in the hole of a hull plate leaves the plate owed. The repair refuses to start while it stands there, because a
repair never overwrites what a player put down, and starts again once it is gone. Any block that closes the cell settles
the work, and so does whatever is put in the place of a lost chest.

A component block put back by hand is a new component, as one the repair puts back is: it works at once. The `DESTROYED`
record of the one that was lost goes when the block is placed (`RepairSystem.lostBlockAt`,
`IncrementalComponentDiscovery.useLostCells`).

ADR-0017 deliberately represented damaged cooling paths as retained reactor cooling damage until
this issue supplied a physical repair contract. A committed generator strike now raises that fault
without reducing an existing worse value; a `COOLANT_PATH` task repairs the named reactor fault in
P8. Destroyed `coolant_conduit` blocks use the same coolant tool and physically restore their exact
block type. Neither path patches allocation or thermal views: P5 and normal topology publication
produce the recovered behavior.

## Decision D3 — Emergency cabling is a physical low-capacity conduit with bounded lifetime

`voidcraft:emergency_cable` is a placed block discovered as the existing conduit component type,
not a parallel power graph. Its link rating is 4, compared with a normal conduit rating of 16, so
existing topology, isolation, and component removal rules supply the cleanup. The repair system
tracks only cable lifetime and maintenance against the exact ship incarnation and cell.

**The rating is enforced. A link rated below a standard installation is metered.** This is the
narrow qualification of ADR-0012 D6 that criterion 4 needs, and it is deliberately narrow:

- A conducting link whose rating is below `PowerRating.STANDARD_LINK_CAPACITY` (16, the rating
  every normal power block links at) is **metered**. Ordinary infrastructure is unchanged —
  D6's declared-capacity contract still describes every link at or above the standard rating,
  and a ship that carries no under-rated link is not decomposed at all.
- A metered link is enforced only where it is a **cut link**: the sole route between the two
  halves it joins. With an alternate route, deciding how much travels down each path is the flow
  solver ADR-0012 rejected, so a redundant cable is published as no limit rather than as a
  guess. `MeteredLinkDecompositionTest` asserts both halves of that, including that cutting the
  alternate route turns the same cable into an enforced limit.
- P4 publishes the decomposition with the view it was computed from: each affected network's
  segments and the rated links joining them (`PowerDeliveryLimits`). Because every published
  link is a cut link, the segments form a tree, so the watts that must cross each link are
  determined rather than searched for, and P5 serves a demand by walking that tree — never the
  graph. A load refused because every route to supply is saturated is shed as
  `LINK_LIMITED`, which is distinct from running out of watts.
- Two different quantities bound two different costs, and saying "it tracks rated links" would
  conflate them. **Publishing** the decomposition is one bridge search and one segment walk over
  each affected network, so it is proportional to that network: measured at 375 and 1,500 nodes,
  p50 ≈ 1.0 ms and ≈ 3.8 ms. What the rated-link count bounds is the number of **segments** — one
  cable in a 1,500-link chain yields two, though every link in a chain is a bridge — and that is
  what bounds the allocator's per-demand walk. Against an undecomposed run of the same size,
  publishing costs roughly 1.6–2.6× (p50 1.1–1.2 ms against 1.9–2.7 ms) and solving 749 consumers
  roughly 2× (p50 ≈ 1.0 ms against ≈ 2.0 ms). Absolute figures move by up to a factor of two
  between runs on this container, so the ratios and the segment count are the claims;
  `MeteredLinkBenchmarkTest` prints all of them and asserts the shape, not the milliseconds.

**What is still not modelled, stated precisely:** parallel metered links are not enforced *at
all*. Two cables side by side are not throttled to their combined rating, or to anything — neither
is a cut link, so neither is published as a limit and the pair carries whatever the network asks,
exactly as before this record. Nothing prevents that placement: `canInstall` refuses a second
cable at the same cell and enforces per-ship and server-wide counts, and nothing else. A crew that
bridges a severed two-wide run with two cables gets the old unthrottled behaviour.
`parallelCablesAreNotThrottledAtAll` asserts that measured outcome rather than leaving it in
prose, and should be rewritten rather than deleted if edge-limited flow ever covers parallel
routes. Choosing how much travels down each of several paths is the solver ADR-0012 D2's
rejected-options table refuses; the single-cable case this issue is about is the cut-link case.

**Overload is the risk half, and it is an outcome rather than a warning.** P5 reports what each
rated link was asked to carry (`PowerLinkLoad.requiredWatts`, the deficit of whichever side must
import — measured on **both** sides, because which end holds the generation is a property of the
ship and not of the walk) against what it carried. `EmergencyCableSystem` counts consecutive
overloaded ticks per cable; a cable that spends its budget (`overloadTicksToFailure`, default 100
ticks) is marked failed and burns out through exactly the same bounded P8 removal plan an expiry
uses. A *solved* tick inside the rating clears the count — the risk is sustained overload, not a
spike — while a **degraded** tick clears nothing and counts nothing, because it allocated no watts
and is evidence about neither. That distinction matters: the structure churn that dirties a view
is the same churn that surrounds a cable being fitted, so treating it as relief would let the
budget be deferred indefinitely. The count is live risk rather than durable state and starts again
at zero after a restart, which is the same budget a freshly placed cable gets.

**Where this is visible.** `PowerInspector` — the server-side surface that answers "why is this
consumer dark?" — now prints one line per rated cut link: its cells, its rating, what it carried,
what was needed across it, whether it is overloaded, and how many loads its rating refused this
tick. Without it the inspector reported a thin link's presence and the consumer's non-isolation
and connected neither to the other. This is a developer surface; no client projection carries the
decomposition, and a player learns about the cable the physical way, when it burns out.

The default policy permits 64 cables per ship, 512 server-wide, a 1,200-tick lifetime, and at most
16 expiry removals in one P8. Installation and expiry use ordinary block mutation plans. The durable
snapshot stores remaining lifetime, validates unique cells, and restores only when the matching
temporary block still exists after a restart. Retiring a ship deletes its pending cable state.

## Decision D4 — Fabric ingress is authoritative and protection-aware

The Fabric adapter accepts an actual server-side repair-tool block use, resolves the owning
ship/local cell through the Ship API, and queues it for P3. At every start and progress step it
requires a live build-capable level-two operator, the exact server-registered tool in the main hand,
six-metre ship proximity, vanilla interaction permission, and vanilla spawn protection approval.
The client receives feedback only from the recorded server result.

A faction or claim integration must replace the composed access port with its own authoritative
verdict. It must not be approximated in item code, and this record does not authorize bypassing
server protection.

## Decision D5 — Combat damage remains fail-closed until it can prove protection ownership

The production damage engine composes the server-owned claim snapshot described in
[`damage-protection.md`](../damage-protection.md). Requests retain attacker provenance through
weapons, projectiles, queue persistence, and secondary effects. Admission and commit both query
the current snapshot; a missing provider, unknown attacker, unknown claim, or denied claim refuses
damage. This removes the composition blocker, but D5's combat-created repair path needs live
dedicated-server verification before it may be marked complete.

## What this record does not decide

| Deliberately out | Where it belongs |
|---|---|
| Faction integration beyond the world-local ship claims | A future claim-provider adapter |
| Autonomous drones, NPC pathfinding, or remote repair | Later crew issue using `RepairActionKey` and repair ports |
| Crafting, progression, or cosmetic repair effects | Content/progression issue |
| Absolute two-client latency, allocation, and bandwidth percentiles | ADR-0003 reference-host evidence |
