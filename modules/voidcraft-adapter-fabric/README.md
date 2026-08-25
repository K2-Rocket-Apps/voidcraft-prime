# `voidcraft-adapter-fabric`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.adapter.fabric` |
| Owns | Server transport: the tick hook, and common (server + client) game content — blocks, block entities, and menus — that carries no client-only Minecraft type. |
| May depend on | voidcraft-model, voidcraft-contract, voidcraft-application |
| External policy | open, VS-forbidden |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

This module is declared, not populated. Issue #4 creates the approved structure
and its enforcement; it deliberately adds no gameplay type. Code arrives with
the issue that needs it.

Issue #19 is the first to add content: the physical Helm/Engineering/viewport
`Block`, `BlockEntity`, and `AbstractContainerMenu` classes behind
`dev.voidcraft.adapter.fabric.bridge`. These are common classes — they run
correctly on a dedicated server and a physical client alike, unlike the
`Screen` subclasses that render them, which stay in
`voidcraft-adapter-fabric-client`. `BridgeStationBridge` is this module's one
static seam into `voidcraft-bootstrap`'s per-server-start `StationGateway` and
status callback, the same accepted pattern `VsShipAdapter.attachTo` already
uses. See [ADR-0019](../../docs/decisions/0019-bridge-stations-alerts-and-external-view.md).

Issue #30 adds the bounded common codec and reliable server sender for
`voidcraft:decompression_state`. Recipient selection stays in the composition root; this module
only encodes an already role-scoped contract and queues it to one authenticated player. See
[ADR-0035](../../docs/decisions/0035-decompression-effects-and-powered-automatic-bulkheads.md).
