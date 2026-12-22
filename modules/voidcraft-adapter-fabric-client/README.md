# `voidcraft-adapter-fabric-client`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.adapter.fabric.client` |
| Owns | Client transport and the client entry point. |
| May depend on | voidcraft-model, voidcraft-contract, voidcraft-client, voidcraft-adapter-vs-client, voidcraft-adapter-fabric |
| External policy | open, VS-forbidden, server-type-forbidden |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

This module is declared, not populated. Issue #4 creates the approved structure
and its enforcement; it deliberately adds no gameplay type. Code arrives with
the issue that needs it.

Issue #19 adds the edge to `voidcraft-adapter-fabric`: physical station content
(`Block`, `BlockEntityType`, `MenuType`, and `AbstractContainerMenu` subclasses)
is common code that runs correctly on both a dedicated server and a physical
client, but nothing in the previously approved graph let the client transport
module reach it — its only shared dependency with `voidcraft-adapter-fabric`
was `voidcraft-model`/`voidcraft-contract`, which cannot name a Minecraft type
at all. `MenuScreens.register` needs the exact `MenuType`/`AbstractContainerMenu`
subtype the server registered, not a redeclared lookalike, so a `ResourceLocation`-keyed
registry lookup could not close the gap either. See
[ADR-0019](../../docs/decisions/0019-bridge-stations-alerts-and-external-view.md).

Issue #30 registers the `voidcraft:decompression_state` receiver in the client-only source set.
It retains only newer server versions, erases state on role removal, and resets on join/disconnect;
it never derives pressure, entity forces, or door outcomes. See
[ADR-0035](../../docs/decisions/0035-decompression-effects-and-powered-automatic-bulkheads.md).

`ship/ClientShipEngine` is what this module asks of whichever engine moves and draws ships: transforms, velocities,
extents, ownership, contact, and hiding a ship from a player. `ship/ClientShips` holds the one in use, and
`ship/VsClientShipEngine` is the one class here that names `voidcraft-adapter-vs-client`. Both architecture gates
refuse any other one as `SHIP_ENGINE_OUTSIDE_BINDING`, and `voidcraft-client` may not reach that module at all.
`ClientShipBoundaryTest` holds the tests and comments of both modules to the same.
