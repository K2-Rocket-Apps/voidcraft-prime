# ADR-0116: Static mesh baking at the client resource boundary

Status: Proposed for [Issue #426](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/426)
in [PR #459](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/459).

The owner rejected the machinery kit's cuboid silhouettes. Hollow nozzle bells and sculpted
weapon housings need authored polygon surfaces. This changes presentation without changing the
physical blocks, ship-local actuator axes, ownership, server authority or dependency pins.

## Decision

An explicit `voidcraft_mesh_v1` manifest format opts editable Blockbench mesh sources into a
static client mesh exporter. Existing cuboid exports remain byte-for-byte unchanged. Sources
must form one closed, consistently wound, connected solid on the 1/1024 model-unit grid.
Convex planar triangles and quads are validated before any export is written. Geometric edge
welding preserves UV seams; exact bounded intersection checks reject self-intersections,
overlaps and buried disconnected shells. A triangle costs one baked quad. Families retain
their declared quad budgets, with a global ceiling of 112 faces and 448 source vertices.

The Fabric client adapter registers the already-pinned Fabric model-loading API. Its
preparation stage reads only indexed owned model resources, with byte and entry limits, on
the supplied preparation executor. Immutable geometry and resource identifiers cross into
baking. Each bake resolves fresh atlas sprites and publishes normal immutable `BakedQuad`
lists through vanilla's `SimpleBakedModel`. No block-entity renderer, per-frame mesh build,
new dependency, packet, world scan or direct Valkyrien Skies access is introduced. Item models
carry their own mesh payload because vanilla rejects a non-BlockModel parent for item models.

Cull buckets contain only faces proved to lie on a block boundary with its outward normal.
Other faces stay unculled. Model-state rotation transforms both geometry and cull directions.
The three common machinery block branches (`MachineryBlock`, `MachineryClassBlock`, and
`PowerBreakerBlock`) report an empty **visual occlusion** shape: a nozzle or beveled housing
does not cover the full face of the neighboring block. No `noOcclusion` property is added.
Selection, collision, interaction and support shapes retain their existing behavior, and
`getLightBlock` explicitly preserves the opaque full-cell light attenuation. This matters
because vanilla otherwise derives light blocking from visual occlusion and would reduce
these blocks from 15 to 1. Ambient occlusion follows the visible shell; enclosed cells do
not become physically permeable. The Ship API still samples every non-air cell as solid,
and VS mass resolution and world weapon targeting use the unchanged physical shapes.
UV locking is refused until an authored, tested contract exists; this kit's blockstates do
not request it. Malformed owned models report their identifier and use the missing model.

Minecraft places its shared resource interfaces under `net.minecraft.server.packs.resources`.
ADR-0002's broad server-package exclusion otherwise rejects client asset preparation. Two
exact type permits apply only to `voidcraft-adapter-fabric-client`: `ResourceManager` and
`Resource`. Server worlds, `MinecraftServer`, mutable `ReloadableResourceManager`, and the
pure client module remain excluded. This is a shared resource API exception, not a server
authority exception. Both source and compiled bytecode gates enforce the same rules.

## Verification and remaining qualification

`testMeshGeometry` joins `checkAssetPipeline` and therefore every build. Export regression
tests cover explicit opt-in, determinism, invalid UV/material data and rejection before
writing. `StaticMeshDataTest` checks immutable ownership, strict runtime bounds, exact small
faces, texture references and boundary normals. `ClientResourceBoundaryTest` checks that
only the two shared resource types are admitted and server authority types remain excluded.

Actual resource reload, item rendering, all block facings, original prototype silhouettes,
and the complete named-GPU ship qualification remain required before this record is marked
implemented. On 2026-10-11 the original engine/phaser prototypes produced 78 real-client
images, including every facing and operational appearance, held items and a clear scene
after resource reload on the RTX 4070 Laptop GPU. These were explicit appearance fixtures,
not evidence of powered subsystem transitions. A separate live adjacency probe first
reproduced a square hole in the wall around a nozzle. After the visual occlusion fix, the
wall rendered, and all 51 registered machinery blocks' 627 states retained full selection
and collision, light attenuation 15, and empty visual occlusion. The complete kit and
powered ship performance/functional qualification are still pending.
The bridge screen prototype belongs to approved Issue #427 and does not complete that issue.
