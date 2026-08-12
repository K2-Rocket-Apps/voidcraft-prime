# `voidcraft-adapter-vs`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.adapter.vs` |
| Owns | Server-side Valkyrien Skies adapter. |
| May depend on | voidcraft-model, voidcraft-contract, voidcraft-domain |
| External policy | open, VS-restricted |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

Issue #4 created the structure and its enforcement. Issue #7 populated it with
the live Valkyrien Skies implementation of the Ship API, approved by
[ADR-0007](../../docs/decisions/0007-ship-api-adapters-bridge-and-conformance.md):

| Type | What it is |
|---|---|
| `VsShipAdapter` | every Ship API port over a running server, plus phase P0 reconciliation |
| `VsShipRecord` | Voidcraft's own record of one engine ship — key, epoch, state, bridge |
| `VsConversions` | the one place an engine value becomes a Voidcraft value, and refuses |
| `VsShipApiBackend` | the adapter, presented to the shared contract suite |

Everything the engine offers stops here. Nothing below this module names a
Valkyrien Skies type, and both boundary gates enforce that rather than trusting
it — including two seeded-defect experiments added by Issue #7.

**Status.** This module compiles against remapped Minecraft 1.20.1 and Valkyrien
Skies 2.4.11, which checks every signature it uses. It has **not** been run
against a Minecraft server. ADR-0007's "What is not proven" section lists exactly
what that leaves unestablished, and Issue #7 stays open for it.
