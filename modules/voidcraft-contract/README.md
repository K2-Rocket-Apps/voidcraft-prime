# `voidcraft-contract`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.contract` |
| Owns | Shared server/client wire shapes, stream ids, and the protocol version. |
| May depend on | voidcraft-model |
| External policy | allowlist |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

`login.LoginVersion.CURRENT_PROTOCOL` is the client/server login compatibility number. Increment it
whenever a network wire format changes. The build
identity is diagnostic; differing build IDs alone do not make two otherwise compatible clients fail.

Issue #9 populated `dev.voidcraft.contract.component` with `ComponentToken`,
`ComponentProjection`, and `ObserverRelation` — the shapes an entitled observer
may see, not a client-trusted copy of the registry. Approved by
[ADR-0009](../../docs/decisions/0009-component-registry.md).

Issue #20 adds `dev.voidcraft.contract.shield` with per-region and last-hit
projections. Clients cannot name a region on the wire.

Issue #13 adds `dev.voidcraft.contract.helm`: a kinematics projection any
spatial observer may see, and a control-authority projection that unauthorized
observers receive as `omitted()` rather than redacted rows.

Issue #15 adds `dev.voidcraft.contract.power`: bounded per-network declared
aggregate summaries for the `topology-summary` stream class. Members, cells,
and routes have no wire shape at all, and unauthorized observers receive
`omitted()`.

Issue #19 adds `dev.voidcraft.contract.bridge`: `HelmStationProjection` and
`EngineeringStationProjection`, each gated by role (a station-permission flag
the caller supplies) rather than merely by ship relation — the detail an
Engineering-seated crew member's own console shows is not what a generic ally
receives from `ReactorShipProjection`. `BridgeAlertProjection` splits
disclosure the same way: ship-wide severity is crew information every station
shares, individual alert entries are role information. See
[ADR-0019](../../docs/decisions/0019-bridge-stations-alerts-and-external-view.md).

Issue #23 adds `dev.voidcraft.contract.damage`: aggregate-only last-hit
energy, mutation units, and partition. There is no cell list on the wire.
Unauthorized observers receive `omitted()`.
