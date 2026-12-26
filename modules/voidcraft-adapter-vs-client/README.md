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

- `shield/VsClientShipTransforms` — the only place in the shield-feedback feature that names a
  Valkyrien Skies type. It resolves a client ship's frame-interpolated **render** transform (not
  the last tick's simulation transform, which would leave an effect lagging the hull it is drawn
  on) and answers which ship an entity is aboard. Every method returns a JOML value or a
  primitive, so no Valkyrien Skies type reaches a caller — the `VS_IN_PUBLIC_SIGNATURE` rule.
- `shield/ShieldBubbleGeometry` — the shield bubble's mesh and impact flares (ADR-0063 D10): the
  model-layer `ShieldBubbleShape` ellipsoid carried through a ship's render transform, kept as pure
  functions so they can be tested against translated and rotated transforms with no client running.
  It transforms points as points and directions as directions, and it only turns committed shield
  events into light.
- `camera/VsChaseCameraCollision` and `camera/CameraCollisionGeometry` — Issue #518's presentation-only
  world/ship camera sweep, using public loaded-ship enumeration, explicit render/model conversion and
  actual visual block shapes. No VS type escapes this boundary.

The blaze3d draw calls that consume that geometry live in `voidcraft-adapter-fabric-client`, which
already may name `com.mojang`; splitting there is what let this module stay inside its approved
external policy without a new `permit` line.
