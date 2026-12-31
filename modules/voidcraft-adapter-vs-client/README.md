# `voidcraft-adapter-vs-client`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.adapter.vs.client` |
| Owns | Client-side Valkyrien Skies adapter: render transforms, client load/unload events. |
| May depend on | voidcraft-model, voidcraft-contract |
| External policy | open, VS-restricted, server-type-forbidden |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

**Engine note (2026-12-22).** Valkyrien Skies 2.4.11 is today's engine and players
still need it. The owner has approved replacing it with Voidcraft's own ship engine.
This module stays until Phase 8 of that work takes Valkyrien Skies out of the build.

Populated by Issue #22's presentation half, recorded as
[ADR-0023](../../docs/decisions/0023-client-shield-impact-presentation.md). It holds exactly what
the row above says it does and nothing else:

- `shield/VsClientShipTransforms` — where the client's ship transforms, extents, velocities and
  ownership are read from Valkyrien Skies. It resolves a client ship's frame-interpolated **render** transform (not
  the last tick's simulation transform, which would leave an effect lagging the hull it is drawn
  on) and answers which ship an entity is aboard. Every method returns a JOML value or a
  primitive, so no Valkyrien Skies type reaches a caller — the `VS_IN_PUBLIC_SIGNATURE` rule.
- `camera/VsDrawnShips` — the loaded ships of a level at their render transforms, for Issue #518's
  presentation-only camera sweep. No VS type escapes this boundary.
- `camera/VsPickBounds`, `defense/VsShipHide`, `drag/VsClientDragGuard`, `space/VsClientShipContact` and
  `particle/ShipAnimateTickBudget` — picking a block on a ship, hiding a ship, letting go of a ship that
  teleported, touching a hull in zero-g, and bounding Valkyrien Skies' own per-ship particle pass.
- `mixin/` — the client mixins whose target is a Valkyrien Skies class, the one that bounds its particle pass, and
  four that hide a ship's entities, blocks, particles and sounds from Minecraft's own code.

Nothing else in the client modules names this one. They ask `ClientShips.engine()` in
`voidcraft-adapter-fabric-client`, a `ClientShipEngine` that names no engine type, and `VsClientShipEngine` there
is the one class that forwards to this module. `ClientShipBoundaryTest` fails the build when anything else names
this module or Valkyrien Skies.

The geometry that never named Valkyrien Skies (the shield bubble's mesh, tracers, tractor beams, exhaust plumes and
wakes, point defense) lives in `voidcraft-client`, and the camera sweep in `voidcraft-adapter-fabric-client`.
