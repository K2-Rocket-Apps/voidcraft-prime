# Functional machinery kit

[Issue #426](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/426) replaces the interim
machinery assets with original industrial housings, recessed apertures, cooling ribs, containment
bands, service lights and damaged materials. The registered kit covers 51 existing block IDs,
including their light and capital classes. Mount sockets and an unactuated thruster gimbal are
editable source-only assets for #440; neither adds a block or a force capability.

## Source and export

Each `art/blockbench/<id>/` directory contains a generic Blockbench mesh `.bbmodel`, local PNGs
and an explicitly opted-in `voidcraft_mesh_v1` manifest. These are the editable source of record.
`python art/machinery-kit/author_sculpted.py --all --destination <proposal-directory>` generates
original source proposals for review; normal export never regenerates or overwrites an artist's
sources. The earlier `author_sources.py` preserves the rejected cuboid candidate's recipes.
Export and check with:

```text
python scripts/asset_pipeline.py export
python scripts/asset_pipeline.py verify
./gradlew checkMachineryKit
```

The extended manifest declares resolution, quad budget, state-to-model variants, the offline item
model, canonical facing rotations, and source-only ownership. UVs use the source resolution and
export into Minecraft's 16 model units. Every boundary face carries its matching `cullface`.
The sculpted recipes produce closed bells, shaped emitters, recessed sensor dishes and distinct
containment, storage and switching bodies. An exact bounded proof requires one connected outward
embedded shell, rejecting internal, disconnected, intersecting and overlapping surfaces. UV seams
do not split geometric topology. Validation occurs before output writes. The unchanged legacy
cuboid exporter retains its closed-union occlusion checks. Owned exports and their hashes remain
recorded in `asset_pipeline_index.json`. [ADR-0116](decisions/0116-static-mesh-client-resource-boundary.md)
records immutable client resource preparation, static chunk/item baking and the narrow resource API permit.

## Appearance and physical contracts

World models read `condition=active|offline|damaged`. Active means committed availability, including
power, thermal and control state; it does not mean that a weapon is firing or an engine is thrusting.
Offline includes unknown readiness. Damaged means committed integrity below maximum and takes
precedence. Items show offline machinery. Reactor heat, conduit load and breaker open state retain
their existing meaning and combine with condition. [ADR-0115](decisions/0115-machinery-condition-presentation.md)
records authority, bounded reconciliation, lifecycle handling and old-world defaults.

The existing full-cell selection, collision, mass and sealing behavior remains authoritative.
The art has recessed detail within that cell; it does not make the cell passable. No machinery
block gains `noOcclusion`. Property-only projection uses the existing mutation suppression boundary
so appearance does not reauthor components, conduits or compartment topology.
The smaller visible shell reports empty visual occlusion so it cannot remove a full neighboring
wall face. Full-cell light attenuation remains 15 independently of that visual shape.

Directional sources face north (-Z). The mouth/lens axis goes through model (8,8,8), with the
existing blockstate rotations supplying all six facings. Thruster facing names exhaust, opposite
its ship-local force vector. The unchanged plume origin sits 0.55 m along exhaust from the cell
center, 0.05 m beyond the model's front plane. Weapons, launchers and point defense retain their
cell-center physical origins; their axial path exits through the recessed forward aperture.
There is no muzzle translation, new firing behavior or visual gimbal motion in this issue.

The live nozzle check exposed a coordinate publication defect in the existing plume channel:
raw VS shipyard centres exceeded its bounded relative-position encoding and were omitted.
[ADR-0114](decisions/0114-explicit-thruster-plume-publication-origin.md) records the correction:
one retained, explicit quarter-grid raw-model anchor travels with each versioned publication.
Interest checks, rendering and audio reconstruct the same raw point. A mass edit cannot move
held samples by substituting a newer centre of mass. The exhaust axis and 0.55 m origin stay
the same; a real Helm burn is part of the machinery capture's qualification.

## Static budgets

These limits include light/capital variants. All models use static vanilla chunk rendering.
RGBA totals count the kit's unique named texture sprites at the base level, before atlas packing
and mipmaps; the real client's full block atlas is measured separately.

| Family | Texture | Quad limit | Authored range | Base RGBA bytes |
|---|---|---:|---:|---:|
| Power | 32×32 | 80 | 56–80 | 135,168 |
| Reactors | 64×64 | 96 | 96 | 589,824 |
| Shields | 32×32 | 64 | 64 | 36,864 |
| Sensors | 32×32 | 80 | 80 | 73,728 |
| Weapons, launchers, magazines | 64×64 | 80 | 48–80 | 835,584 |
| Engines and fixed thrusters | 64×64 | 112 | 80–112 | 491,520 |
| EWAR | 32×32 | 80 | 64 | 73,728 |
| Mount socket source | 32×32 | 32 | 32 | 12,288 |

The engine total includes the unregistered gimbal source. Exact per-variant metrics are exported
beside the contact sheets; `art/machinery-kit/kit.json` records each ID's declared budget.
The 249 owned block/item model JSON exports occupy 8,632,880 bytes before archive compression:

| Family | Model JSON files | Serialized model bytes |
|---|---:|---:|
| Power | 40 | 1,226,123 |
| Reactors | 39 | 1,674,857 |
| Shields | 12 | 340,468 |
| Sensors | 24 | 881,728 |
| Weapons, launchers, magazines | 68 | 2,124,608 |
| Engines and fixed thrusters | 39 | 1,650,160 |
| EWAR | 24 | 690,204 |
| Mount socket source | 3 | 44,732 |

These are serialized storage sizes, not measured Java heap. The pinned Minecraft 1.20.1 block
vertex format packs 32 bytes per vertex, or 128 bytes of vertex-array payload per baked quad.
The 51 representative registered kit models total 3,778 authored quads: 483,584 bytes of estimated
vertex payload for one representative state per ID. This excludes object/map/array headers,
additional state/facing caches, item transformations and chunk buffers; total retained model heap
was not profiled. The prior cuboid candidate's real block atlas, including mipmaps and other content,
was 5,586,944 estimated bytes versus the baseline's 2,793,472. Fresh sculpted qualification records
the same actual atlas dimensions and estimated mip storage in both candidate runs. All 51 actual
representative baked counts meet their caps, and all twelve alternating baseline/candidate scene
measurements meet the declared mean/p95 limits. Actual game-frame identity is verified through
vanilla's FrameTimer ring; these are wall-clock intervals rather than GPU timer queries.
The current named-GPU audit receipts and limits are in
[the performance record](../verification/issue-426-machinery-kit/performance.md).

The declared dense-view budget is mean ≤16.67 ms and p95 ≤25 ms at 1280×720, render distance 12,
on the named RTX 4070 Laptop GPU. Four actual settled baseline/candidate runs passed on October 11.

## Live qualification

[The machinery capture harness](../verification/issue-426-machinery-kit/README.md) builds the actual
Endeavour, checks registered items/world models, all directional facings, component axes/origins,
full-cell selection/collision, and photographed conditions produced by the server. Its temporary
evidence fittings and production command stimuli are documented there. A separate profile builds
the actual Cosco for component counts. These fixtures are evidence-world modifications.

[Block render audit](../verification/block-render-audit/README.md) measures the unchanged main
baseline against this kit with identical settings and `BLOCKAUDIT_DISPLAY=host`. The portable
`scripts/client_evidence.py` launcher stages the same Java harness on Windows or Linux, preserves
existing bootstrap/source/options/screenshots/world data, rejects unsafe paths, and retains failure
logs. Editor contact sheets help source review; completion depends on inspected real-client
photographs, actual atlas/quad/frame records, component counts and client/server checks.
