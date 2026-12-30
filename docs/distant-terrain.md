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
| `chunks` | 0 (off) | 0–512 |
| `gpuMiB` | 32 | 8–128 |
| `uploadsPerFrame` | 2 | 1–6 |
| `pendingMeshes` | 16 | 4–32 |
| `drawsPerFrame` | 640 | 128–1536 |
| `samplingDutyPercent` | 35 | 10–75 |
| `targetFps` | 0 (off) | 0, 60, 120, 144 |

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

Settings above 192 chunks use 1,024 m outer coverage tiles. Their edges use the same height and material samples
as the normal 512 m tiles. Near fallback tiles only give way when all four ordinary coverage tiles are ready and
fit the draw budget. The configured distance is a maximum. Coverage can be shorter during cold loads or when the
draw or GPU memory budget cannot hold every needed tile. Hardware qualification for the largest settings is pending.

## Predictive streaming

[Phase 3](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/1000) samples the carrying ship's world position
and velocity every 125 ms. An unmounted view estimates displacement from its camera positions. The trajectory
accounts for acceleration and altitude and looks 0.65–3 seconds ahead according to observed coarse mesh service time.
The advance is capped at 1,024 m. Up to 12 aligned coverage roots can qualify along that route. Stationary views
and ordinary walking use the existing demand plan. Teleports, mount changes, long frame gaps, and level changes
reset motion history. Turns cancel work outside both the current view and the updated route.

The existing worker looks first for a compressed mesh, then uses the read-only Phase 2 source. It starts up to
three queued jobs ahead, plus the running job, with at most two speculative jobs outstanding. Nearby demand
coverage must be resident before prefetch can use a slot. While demand competes for the same worker, three demand
submissions precede the next speculative submission. Cached forecast meshes are promoted when the current plan
reaches them. The GPU cache evicts cold out-of-view meshes first and protects visible roots and refinements.
Only the current view's existing coverage, fog, and quadtree selection control drawing.

The existing duty setting now meters worker CPU across cache reads, saved terrain sampling, mesh assembly, and
writes in 50 ms windows. Speculative work uses half that allowance. Checkpoints separate native calls. GPU
uploads respect the configured count and stop starting additional uploads after a 2 ms frame allowance.
A single in-flight native CPU or GPU call can exceed its allowance. The integrated server still captures at most
two already-loaded edited surfaces per tick. The scan checks up to 64 dirty entries and stops starting
captures after 1 ms. Speculation pauses after a tick spends 40 ms of its 50 ms target, and resumes after 20
healthy ticks. No extra chunk tickets, simulation distance, or generator calls on the server thread are used.

## Adaptive frame budget

The optional frame target in **Voidcraft → Graphics → Distant Terrain** measures CPU time within the main world
pass before frame pacing. A three-slot OpenGL timestamp ring samples GPU time where supported. The renderer only
reads completed queries. When timestamps are unavailable, the menu reports unresolved GPU timing.

Sustained CPU pressure reduces sampling duty and pending work, with speculative requests paused at higher pressure.
GPU pressure reduces uploads and distant refinement draws. The draw policy reserves a coarse draw for each region
within the configured ceiling. Recovery waits for six consecutive healthy half-second windows and restores one step
at a time. This is an opt-in terrain adapter for the frame budget. Ship meshes and network streaming have separate
qualification requirements under the epic.

## Limitations

The terrain pass summarizes block columns rather than building complete distant block models. Overhangs,
caves, thin structures, and individual block shapes can be simplified or missed between samples. The singleplayer
Overworld reads this world's own save and generator; every other case reads the server's pages (below). Fabulous
and active Iris shader packs keep their existing paths. Cold teleports and travel beyond the prediction
and worker limits use the existing fog fallback as coarse tiles finish.

## Ship and multiplayer integration

Ship LOD needs a backend-neutral client handoff that reports whether a full-detail renderer owns the hull for
this view. The renderer must distinguish ship incarnations, secondary cameras, and disappearance from lost
tracking. Reuse immutable resident sections and stable ship-local origins for meshing, and observe authoritative
damage commits alongside ordinary structure edits. A distant hull that lacks resident sections needs a saved
visual projection. The native ship-engine rollout is tracked in #1048, with world and fleet rendering in its
Phase 6. Coordinate the renderer handoff with that phase through #999.

Far hulls (Issue #999) are drawn by their own pass; see [far hulls](far-hulls.md).

## Distant ground from the server

Issue #1002, [ADR-0182](decisions/0182-far-hulls-and-served-distant-ground.md). On a dedicated server, in a
dimension other than the singleplayer Overworld, and in a world whose generator the client cannot run (a flat world),
the client asks the server for 512-block pages at 16, 32 or 64 m spacing on `voidcraft:terrain_*` (version 1). A
sample is a height, a material and a biome; the client tints from its own biome registry and interpolates. The client
sends a hello with its visual distance; a server without the channels sends nothing and the line under the setting
says so.

The server reads, in order: loaded chunks (copied on the server thread, at most 48 a tick), saved chunks of the
current data version and status `full` (at most 192 reads in flight), a flat world's layers, and, only when the
operator allows it, the noise generator. Any other column is unknown and is drawn as water at sea level. It sends no
seed and takes no chunk ticket. It refuses space and the End (no ground to the horizon), a dimension with a ceiling (the Nether) and its
own switch off. A void column (nothing down to the bottom of the world) is unknown. Requests are accepted only within
the hello's radius plus 32 chunks of the player, and a page number beyond 2^20 either way (536,870,912 blocks, where
its edge would still fit an int) is a malformed request. A block change is sent once a second to the viewers whose
radius covers it, and the client rebuilds those tiles. Changes are checked whether or not anybody is connected, and a
page being built from a surface that changed is dropped and built again. When more than 4,096 chunks of one dimension
change in a second the list is let go and every page of that dimension is forgotten: the server's cached pages and
pages being built, and each player in it is sent the info again, which empties their pages.

Each player has a share of the service: 48 saved-chunk reads in flight (a quarter of the service's 192, so four
players are read side by side; at most half), 16 pages being built (the service holds 256) and 8 new page builds a
second, refilled evenly and never more than a second's worth saved. A page already cached costs nothing from it, and
a hello within a second of the last is held and the last one answered when the second is up.

`config/voidcraft-terrain-server.properties`:

| Key | Default | Meaning |
| --- | ---: | --- |
| `enabled` | `true` | serve distant ground at all |
| `maxRadiusChunks` | 256 | the widest radius a client is served (16 to 1,024) |
| `ungenerated` | `hidden` | `generator` runs the noise generator for columns never generated |
| `playerBytesPerTick` | 24576 | page bytes one player is sent in a tick |
| `totalBytesPerTick` | 98304 | page bytes all players are sent in a tick |
| `playerReadsInFlight` | 48 | saved-chunk reads one player may have in flight (8 to 96) |
| `playerPagesPerSecond` | 8 | new page builds one player may start a second (1 to 64) |

Known gaps: a chunk saved by an older Minecraft version reads as unknown until it is saved again; dirt, planks, logs
and mud are drawn untinted on a server (the page carries a material, not a block); a captured column's biome is the
biome source's, so a `/fillbiome` is not shown.

Luna, Mars and other planets are served when they are ordinary dimensions without a ceiling. `/voidcraftdev terrain`
prints the server's counters; `/voidcraftfar terrain` prints the client's source and counters. Unmeasured: the
server's read cost, the bytes a flight costs, and how it looks on a real GPU.

[LOD epic #997](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/997) ·
[Persistent terrain #1001](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/1001)

## Verification

[`verification/terrain-lod/`](../verification/terrain-lod/) runs the existing Endeavour flight fixture with a
seeded normal Overworld, a fixed observation interval, vanilla distance and LOD distance controls.

On Linux with Mesa software rendering, the 11-chunk cold ascent averaged 4.81 FPS on merged Phase 3 and
4.84 FPS on the adaptive build. P95 frame time increased from 318 to 369 ms and mean terrain radius fell
from 2,043 to 1,687 m. The copied-cache replay recorded 31 mesh hits, 6.41 FPS, 214 ms p95, and a mean radius
of 1,810 m. The same build with fixed budgets averaged 4.35 FPS, 378 ms p95, and a mean radius of 2,046 m.
The control with the terrain pass disabled averaged 9.14 FPS. Each result is one ascent.

The separate 8-chunk recording used a 512-chunk setting and showed terrain through Y 5,098 with a measured
flight radius of up to 3,605 m. These measurements use the integrated server and software rendering. Reference
GPU and Windows qualification remain open. [PR #1054](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/1054)
