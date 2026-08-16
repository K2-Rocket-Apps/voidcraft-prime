# `voidcraft-model`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.model` |
| Owns | Identities, coordinate frames, units, versions, epochs, and pure value types. |
| May depend on | (nothing) |
| External policy | allowlist |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

Issue #4 created the structure and its enforcement. Issue #6 populated it with
the Ship API's value types, approved by
[ADR-0006](../../docs/decisions/0006-ship-api-coordinate-lifecycle-and-error-model.md):

| Package | Holds |
|---|---|
| `dev.voidcraft.model.space` | `CoordinateSpace`, the typed point and vector families, `Rotation`, `ShipFrame`, `BlockCell`, `BlockRegion`, `WorldAabb`, `DimensionKey` |
| `dev.voidcraft.model.ship` | `ShipKey`, `ShipEpoch`, `ShipHandle`, `ShipLifecycleState`, `ShipLifecycleTransition`, `LifecycleReason`, `MassProperties`, `ShipKinematics` |
| `dev.voidcraft.model.block` | `BlockTypeId`, `BlockSample`, `BlockMutation`, `BlockMutationPlan`, `CommittedPlan`, `ShipStructureChange` |
| `dev.voidcraft.model.physics` | `ActuatorFrame`, `Wrench`, `ActuatorGeneration`, `PhysicsResultFrame`, `PhysicsResultRejection` |
| `dev.voidcraft.model.fault` | `ShipResult`, `ShipFault`, `FaultCode`, `FaultClass`, `ShipApiContractViolation` |
| `dev.voidcraft.model.time` | `TickStamp`, `StateVersion`, `ControlVersion`, `ControlVersionCause` |
| `dev.voidcraft.model.thread` | `ThreadRole`, `TickPhase`, `@CalledOn`, `@CalledIn` |
| `dev.voidcraft.model.actor` | `ActorKey` |
| `dev.voidcraft.model.component` | `ComponentKey`, `ComponentTypeId`, durable `ComponentOrigin`, health, placement, revision, events, causes, results, faults, and extension values |
| `dev.voidcraft.model.topology` | `TopologyInvalidation`, downstream `InvalidationTopic`, and typed `InvalidationSource` |
| `dev.voidcraft.model.power` | `PowerNodeId`, undirected `PowerEdge`, `PowerPublishedView`, allocation contract and P5 view/flows/priorities (ADR-0012, ADR-0016), engineering `PowerResult`/`PowerFault` |
| `dev.voidcraft.model.shield` | six `ShieldRegion`s, field geometry, classifier, independent region state, hit plans/results, faults (ADR-0013) |
| `dev.voidcraft.model.telemetry` | `CausalEntry`, typed outcomes, consumers, kinds, and severity |
| `dev.voidcraft.model.propulsion` | actuator descriptors, samples, named feasibility reduction, alignment cones, the bounded `ControlAllocator`, allocation results/outcomes, solutions, faults (ADR-0014) |
| `dev.voidcraft.model.helm` | validated intent, assist flags/gains, the temporary control token, flight-controller demand, kinematics samples, presentation interpolation/reconciliation, authority snapshots, ingest summaries (ADR-0015) |
| `dev.voidcraft.model.damage` | material profiles with declared balance boundaries, integer penetration, grid/blast occupancy, hit/plan/commit contracts, the two-number tier budget, server `DamageConfig`, `ProtectionPolicy`, secondary-blast proposals, split observation (ADR-0020) |

Everything here is an immutable record or an enum, validates its own invariants
at construction, and names no other module. Issue #9 added the component value
types approved by
[ADR-0009](../../docs/decisions/0009-component-registry.md).
Issue #10 adds the topology and causal values proposed by
[ADR-0010](../../docs/decisions/0010-incremental-component-discovery-causal-topology.md).
Issue #14 adds the power-graph value types proposed by
[ADR-0012](../../docs/decisions/0012-incremental-power-network-topology.md);
Issue #15 adds the engineering-command result/fault pair and the
`POWER_SWITCH` causal outcome; Issue #16 adds the allocation view, conserved
flows, priorities, attached loads, and the `POWER_ALLOCATION` causal outcome.
Issue #12 adds the propulsion value types and the deterministic bounded
allocator proposed by
[ADR-0014](../../docs/decisions/0014-placement-aware-propulsion-and-control-allocation.md),
and consumes the inertia tensor on `ShipKinematics` about the centre of mass
on model axes. Issue #13 adds the Helm value types proposed by
[ADR-0015](../../docs/decisions/0015-server-authoritative-helm-assists-and-replication.md).
Interpolation is presentation-only nlerp; it does not add `Rotation.compose`.
