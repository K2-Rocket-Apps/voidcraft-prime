# ADR-0038: Physical repair actions and bounded emergency cabling

- **Status:** **Accepted** by Issue #33. The repair contract and its production composition are
  implemented and now proved against the shipped systems rather than against a fixture: a repair
  commits a block and the real power allocation still reports zero on that tick, recovering only
  after ordinary topology and solve passes, and an emergency cable is discovered as the normal
  conduit component at a lower rating and carries real watts through the existing graph — and,
  since the follow-up work recorded in D3, carries **only** its rating: the cable throttles, the
  refusal names the cable, and a cable held above its rating burns out. Evidence is in
  [`verification/issue-33-physical-repair`](../../verification/issue-33-physical-repair).
  D5 is unchanged and still open: end-to-end **combat-created** work remains fail-closed until
  damage admission receives an authoritative ownership/protection provider.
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
- Measured on this host, a 1,500-node run: publishing costs p50 0.75 ms with no metered link and
  p50 2.10 ms with one cable in it; solving 749 consumers costs p50 0.84 ms pooled and p50
  1.97 ms across the cable's two segments. One under-rated link in a 1,500-link chain yields two
  segments, not 1,500 — the cost tracks rated links, not ship size
  (`MeteredLinkBenchmarkTest`).

**What is still not modelled, stated precisely:** a min cut of several parallel metered links is
not enforced. Two cables rated 4 side by side carry 8, not 4, because neither is a cut link. That
is a flow-solver question ADR-0012 D2's rejected-options table already answers, and no emergency
cable placement produces it — a cable bridges a severed run, which is exactly the cut-link case.

**Overload is the risk half, and it is an outcome rather than a warning.** P5 reports what each
rated link was asked to carry (`PowerLinkLoad.requiredWatts`, determined by the segment tree, not
by the order demands happened to be served in) against what it carried. `EmergencyCableSystem`
counts consecutive overloaded ticks per cable; a cable that spends its budget
(`overloadTicksToFailure`, default 100 ticks) is marked failed and burns out through exactly the
same bounded P8 removal plan an expiry uses. One tick inside the rating clears the count: the risk
is sustained overload, not a spike. The count is live risk rather than durable state and starts
again at zero after a restart, which is the same budget a freshly placed cable gets.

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

The production damage engine still composes `DamageProtectionPolicies.productionDefault()`, which
denies combat damage with `PROTECTION_UNCONFIGURED`. `DamageRequest` currently lacks an attacker
identity and the repository has no authoritative claim provider, so allowing external combat damage
would bypass the invariant this issue must preserve. This is an explicit integration blocker for
live combat-to-repair verification, not a reason to claim the repair loop is complete. A follow-up
must carry authoritative attacker provenance through damage admission and compose a real policy
before enabling that path.

## What this record does not decide

| Deliberately out | Where it belongs |
|---|---|
| Claim/faction ownership and attacker provenance for combat admission | Damage-protection follow-up; production stays fail-closed |
| Autonomous drones, NPC pathfinding, or remote repair | Later crew issue using `RepairActionKey` and repair ports |
| Crafting, progression, or cosmetic repair effects | Content/progression issue |
| Absolute two-client latency, allocation, and bandwidth percentiles | ADR-0003 reference-host evidence |
