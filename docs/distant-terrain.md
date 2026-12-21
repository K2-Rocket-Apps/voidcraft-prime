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

The integrated server thread publishes the noise generator, random state and immutable height bounds. A single
bounded worker uses the generator's base-height and noise-biome queries to produce CPU meshes. Jobs can be
cancelled or discarded when the selection changes. The sampling duty cap leaves CPU time for the integrated
server, and a bounded 16,384-column cache reuses samples across neighboring tiles and refinement tiers.
The duty cap meters noise sampling. An individual column query can cross its time slice, and mesh assembly is
bounded separately by tile size and the number of pending jobs.
There are no chunk generation futures, chunk tickets or
server payloads associated with the pass. The client render thread uploads and closes VBOs, and world exit
clears all mesh work and GPU allocations. Camera-relative offsets are computed in double precision before
conversion to the vertex pipeline.

A quadtree selects world-aligned cells. Its 512 m bootstrap tiles use 41 generator columns over inland terrain
and open water, before cache reuse. Mixed land and water use a finer grid to retain shoreline shapes. Finer tiles
refine nearer terrain with 2–32 m interior spacing. Neighboring tile edges use the same
height profile, including where fine and coarse edges meet a bootstrap tile. The horizon fades within the nearest
unfinished or skipped region, which keeps cold tile edges outside the visible terrain. At the vanilla edge, a
depth-tested overlap fills background pixels behind opaque vanilla and ship geometry.

The terrain shader samples the installed Minecraft block atlas for grass, leaves, water, sand, stone, snow, and
terracotta. Interpolated biome weights and the sampled sea level keep material and shore transitions independent of tile edges. Distant azimuth and day/night
brightness follow the main camera and its sky. Ship block rendering, physics and collision systems use their
existing paths.

## Limitations

Base noise columns approximate the Overworld surface. Distant player builds, block edits, trees, caves, vegetation
and individual structures are missing. Forest material summarizes tree cover using the native leaf textures. The native boundary can show differences in color or silhouette where
vanilla's actual blocks differ from base heights. The pass is disabled on remote servers, in other dimensions,
on unsupported generators, under Fabulous and while an Iris shader pack is active. Ship LOD, predictive streaming,
persistent caching, multiplayer data and adaptive frame budgets are tracked in the LOD epic.

[LOD epic #997](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/997)

## Verification

[`verification/terrain-lod/`](../verification/terrain-lod/) runs the existing Endeavour flight fixture with a
seeded normal Overworld, a fixed observation interval, vanilla distance and LOD distance controls.
