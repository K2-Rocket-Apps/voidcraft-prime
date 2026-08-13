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
