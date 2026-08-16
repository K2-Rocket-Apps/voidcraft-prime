# `voidcraft-replication`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.replication` |
| Owns | Per-observer projections, interest sets, delta and event authoring. |
| May depend on | voidcraft-model, voidcraft-contract, voidcraft-domain |
| External policy | allowlist |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

Issue #9 populated `dev.voidcraft.replication.component` with a disclosure
filter, approved by
[ADR-0009](../../docs/decisions/0009-component-registry.md): unauthorized
observers receive no component projections, and allied observers receive the
same core state as owners. The command-origin gate lives in
`voidcraft-domain` (`ComponentCommands`) so the future tick driver can name it
without a replication dependency. The networking stack that will carry those
projections is Issue #49's.

Issue #20 adds `ShieldProjector`: entitled observers receive per-region charge
and the server-classified last hit; unauthorized observers receive an omitted
projection. Frequency is not on the wire. A spoofed client region never appears
because it never reaches the system.

Issue #13 adds `HelmProjector`: two observers share the same kinematics
sample; only owners and allies see saturation and residual. The projector
does not clear dirty flags. Client correction cannot mutate the snapshots
this class reads. The networking stack that will carry those projections
is Issue #49's.

Issue #15 adds `PowerProjector`: owners and allies receive bounded per-network
declared aggregates from the published view, largest networks first with an
exact omitted count; unauthorized observers receive an omitted projection. No
projection ever carries members, cells, edges, or route data, so an opposing
client cannot learn where to cut. Issue #16 adds allocated generation,
consumption, charge, discharge, and unused on the same aggregate shape; zeros
until a P5 solve has run.

Issue #19 adds `dev.voidcraft.replication.bridge`: `HelmStationProjector` and
`EngineeringStationProjector` build the role-gated station detail
`dev.voidcraft.contract.bridge` declares, taking the caller-resolved
`flightPermitted`/`powerPermitted` flag rather than looking up a session
themselves, matching how `ReactorProjector` takes a resolved `ObserverRelation`.
`BridgeAlertProjector` reads `BridgeAlertSystem`'s already-derived view and
applies the same crew/role split. None of the three step a system or clear a
dirty flag.

Issue #23 adds `DamageProjector`: owners and allies receive aggregate energy,
mutation units, and partition; unauthorized observers receive `omitted()`.
There is no cell list on the wire.
