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

Issue #23 adds `dev.voidcraft.contract.damage`: aggregate-only last-hit
energy, mutation units, and partition. There is no cell list on the wire.
Unauthorized observers receive `omitted()`.
