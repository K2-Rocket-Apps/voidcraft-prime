# Distant terrain in Voidcraft Prime

[Terrain milestone #998](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/998) adds an opt-in visual
distance for the main view in a singleplayer terrain world. Set **Voidcraft → Graphics → Distant Terrain → Visual
Distance** to 128 chunks for the flight fixture. Minecraft's Render Distance still controls resident vanilla detail, and
its Simulation Distance still controls simulation. Leave Render Distance at 8–11 chunks and Simulation Distance at 5
to reproduce the benchmark. The setting is off in existing profiles until enabled.

The client configuration file is `config/voidcraft-graphics.json`. The optional `terrainLod` object keeps independent
local resource budgets.

| Field | Default | Range |
| --- | ---: | ---: |
| `chunks` | 0 (off) | 0–192 |
| `gpuMiB` | 32 | 8–128 |
| `uploadsPerFrame` | 2 | 1–6 |
| `pendingMeshes` | 16 | 4–32 |
| `drawsPerFrame` | 640 | 128–1536 |
| `samplingDutyPercent` | 35 | 10–75 |

The GPU budget accounts for vertex and index payload bytes. Driver allocation overhead, Minecraft's own buffers,
textures and framebuffer targets require separate VRAM telemetry. A budget that cannot fit fine tiles retains
coarse terrain, where resident. Tile fades occur spatially in fog, with no animation or screen-space effect.

## Rendering path audit

Minecraft's `GameRenderer` prepares the world projection and `LevelRenderer` selects resident chunks and draws
the opaque, cutout and translucent terrain layers. Valkyrien Skies supplies ship transforms and wraps the mounted
camera's culling setup, so the final culling hook runs at `LevelRenderer.prepareCullFrustum`. Voidcraft's viewscreens
also render the client world into their own targets under `RenderPass.secondary()`. The first terrain pass runs
only in the main view, after opaque and cutout blocks and before entities and translucent terrain. It uses the same
world projection and depth buffer as the native renderer. It extends air fog without overriding fluids, boss fog,
darkness or blindness. The hand and secondary views keep their own projection.

The integrated server thread publishes the noise generator, random state, height bounds, and the world path.
A single bounded worker samples terrain and builds meshes. It prefers immutable summaries of recent surface
changes, then reads saved Anvil terrain, then samples Minecraft's generator for unavailable columns. Saved
reads use the world's existing region files in read-only mode and Minecraft's compression and NBT decoder.
They accept the current chunk format and bound compressed records and decoded NBT. External oversized region
records and unreadable or older chunk data use the generator until a supported save is available.

The worker retains no live level or chunk and requests no Minecraft chunk tickets. An integrated-world edit
queues a chunk once, and the server publishes at most two queued snapshots per tick. The renderer rebuilds
affected terrain on the existing worker and publishes staged neighboring GPU replacements together. When both
generations exceed the GPU allowance, it retires the stale group together and lets the coverage fog hide the
missing patches as they rebuild. The gameplay and simulation systems continue to own every real block.

## Persistent cache

The world owns compressed visual meshes under `<world>/voidcraft/terrain-lod/overworld`. World seed, dimension,
Minecraft data version, generator settings, biome source, local world data packs, resource-pack colormaps,
and affected region-file revisions fence reuse. A file contains a versioned tile key and bounded geometry.
An atomic same-directory rename publishes finished records. On startup the first write clears abandoned
temporary records, and pruning keeps the cache within 64 MiB and 8,192 records. Missing, corrupt, mismatched,
or unreadable files are cache misses. The renderer can continue when the cache directory is not writable.

Live snapshots stay out of persistent meshes. A later restart rebuilds such tiles from the saved world.
The worker periodically checks the region revisions behind resident meshes, so a delayed native save can
refresh the view even when the camera stays still. A save touching a region can conservatively require
nearby tiles to rebuild.
Native samples use saved heightmaps and top-block palettes, so vegetation, built surfaces, snow, and water
match what was actually saved at the sampled positions. Unvisited areas still approximate vanilla generation.

## Geometry and altitude

The quadtree preserves its world-aligned height and material profiles on shared edges. It fills a region
with a 512 m fallback of 41 samples first. Richer coastal roots and quadrants replace it when their next meshes
are ready. Flat detailed cells
use two triangles. Terrain coverage expands in altitude bands up to the configured visual distance, and
high flights preserve a wider view with coarser distant detail. The native overlap still draws behind opaque
vanilla and ship depth. The terrain shader uses the installed Minecraft block atlas and biome tints.

## Limitations

The terrain pass summarizes block columns rather than building complete distant block models. Overhangs,
caves, thin structures, and individual block shapes can be simplified or missed between samples. The main
singleplayer Overworld view is supported. Remote servers, other dimensions, unsupported generators,
Fabulous, and active Iris shader packs keep their existing paths. Ship LOD, predictive streaming,
multiplayer support, and adaptive performance are tracked in the epic.

[LOD epic #997](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/997) ·
[Persistent terrain #1001](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/1001)

## Verification

[`verification/terrain-lod/`](../verification/terrain-lod/) runs the existing Endeavour flight fixture with a
seeded normal Overworld, a fixed observation interval, vanilla distance and LOD distance controls.
