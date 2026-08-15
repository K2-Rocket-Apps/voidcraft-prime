# `voidcraft-persistence`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.persistence` |
| Owns | Versioned codecs and migrations over a Voidcraft-owned byte form. |
| May depend on | voidcraft-model, voidcraft-contract, voidcraft-domain |
| External policy | allowlist |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

Issue #8 populated `dev.voidcraft.persistence.identity` with the `ShipKey`
mapping, approved by
[ADR-0008](../../docs/decisions/0008-ship-identity-persistence-and-migration.md).

Issue #9 populated `dev.voidcraft.persistence.component` with per-ship component
snapshots and a dirty-only file store, approved by
[ADR-0009](../../docs/decisions/0009-component-registry.md). The catalog file
holds the minting counter and is rewritten only when that counter changes; each
dirty ship is its own checksummed file. A failed load rolls the registry back
to empty. Neither package names Minecraft or Valkyrien Skies.

Issue #10 advances component storage to schema version 2 for durable physical
versus explicit origin while retaining a version 1 decoder. Its asynchronous
persistence boundary captures at most 256 immutable records per game tick,
writes and flattens owned chunks on one serialized worker, and applies
generation-checked acknowledgements back on the game thread. Tombstoned ships
delete their per-ship file. Shutdown waits for one final current snapshot.

Issue #20 adds `dev.voidcraft.persistence.shield`: checksummed per-ship shield
banks (geometry plus six independent region states and emitter keys) written
dirty-only. Hit events are not persisted.

Issue #15 adds `dev.voidcraft.persistence.power`: checksummed per-ship power
graphs — nodes, edges, topology version, and mint counters, per ADR-0012 D7 —
written dirty-only and deleted on retirement. Derived network ids are never
persisted; adoption replays the graph through the scheduler so an engine
rebuilds them. Corrupt or newer bytes are refused and the file is left in
place.

Issue #16 adds allocation persistence beside that store: stored watt-ticks and
non-default priorities in checksummed `VCPA` files under `voidcraft/power-alloc`.
Derived flows are not persisted.
