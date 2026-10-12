# ADR-0118: Bounded static meshes for seven bridge monitors

- **Status:** Proposed, pending Issue #427 screens-only review and verification
- **Decision date:** 2026-10-12
- **Owner:** [Issue #427](https://github.com/CrazyMan28/voidcraft-prime/issues/427)
- **Prerequisite:** [Issue #424](https://github.com/CrazyMan28/voidcraft-prime/issues/424) asset pipeline

## Context

The seven physical bridge station blocks need thin, upright glass surfaces with distinct bases.
The Issue #424 Java-block exporter handles boxes, but these authored shapes use connected lofts.
The screen renderer needs a stable front plane on all four horizontal facings.

## Decision

Extend the off-game exporter with one bounded `voidcraft_mesh_v1` format. It validates exact-grid
vertices, closed and outward-facing surfaces, per-source quad budgets, explicit UVs, and complete
alert-level/facing variants. The seven station sources use this format; their generated block and
item models bake into ordinary client quads. The shared loader prepares immutable mesh data from
owned resources and resolves atlas sprites during baking. Client resource preparation may name
Minecraft's shared `ResourceManager` and `Resource` interfaces; the architecture rule continues
to reject server worlds and other server authority types in client modules. The targeted boundary
test checks the exact exception.

Only the seven existing stations are registered. Their hit and collision behavior remains the
existing station block behavior. Inset occlusion and full light blocking avoid hiding the thin
glass or leaking light through the occupied block. No new furniture or machinery registration is
part of this decision. The author script can generate only these seven monitors.

## Verification

`checkAssetPipeline` checks source/export drift and bounded mesh validation. `checkBridgeScreens`
checks the seven authoring sources, four alert levels, four facings, distinct silhouettes, closed
geometry, and the broad glass plane. Client and dedicated-server execution remain required before
acceptance; the integrated source-tree preview is historical evidence for behavior, not proof of
this isolated candidate.
