# Sculpted machinery hardware qualification

Four alternating actual-game-frame audits passed on the NVIDIA GeForce RTX 4070 Laptop GPU.
The baseline is current main `4538b895c82c5fea2eda91a802eeab0d9ed8f00c`; the candidate contains
the final sculpted assets with index SHA-256 `127fbe9a55d310c0b17b8af28df0bb1bb7ef40468aa8b48dcef7012ec3d58a4d`.
The original receipts, all PNGs, lossless logs and comparison are under
[`evidence/sculpted/hardware/`](evidence/sculpted/hardware/). The rejected cuboid history is
kept separately in [the historical record](performance-historical.md).

## Reproduction and machine

```text
python scripts/client_evidence.py --tree <tree> --harness <absolute-final-harness> --output <run-output> --display host --expect-renderer "NVIDIA GeForce RTX 4070 Laptop GPU"
```

Each immutable `host.json` records the exact tree, source/index hashes, Java command vector and UTC start.
Hardware: Ryzen 7 8845HS, RTX 4070 Laptop GPU, NVIDIA 617.14, Windows host, Java 17.0.20.1.
Settings: 1280×720, render/simulation distances 12, fancy graphics, ambient occlusion, mipmaps 4,
GUI scale 2, VSync off. Max-FPS option 260 means **unlimited** in pinned Minecraft 1.20.1.
Both older Minecraft sessions were saved and closed with owner permission. Only one evidence
client ran at a time; no other Gradle build/test ran during the measurement matrix. Windows
load average is unavailable; unrelated host background activity and power/thermal telemetry
were not measured. These limits rule out a controlled performance-improvement claim.

| Order | Tree | Capture | Started UTC |
|---:|---|---|---|
| 1 | candidate-1 | `capture-issue426-20261011T192609Z-55f4755c` | 2026-10-11T19:26:09.755151+00:00 |
| 2 | baseline-1 | `capture-issue426-20261011T193014Z-f5ffb344` | 2026-10-11T19:30:14.501282+00:00 |
| 3 | candidate-2 | `capture-issue426-20261011T193424Z-8da5be04` | 2026-10-11T19:34:24.454090+00:00 |
| 4 | baseline-2 | `capture-issue426-20261011T193852Z-d8a8f00b` | 2026-10-11T19:38:52.750285+00:00 |

## Frame budgets and actual loop qualification

After 40 settled chunk-builder ticks, each unchanged dense scene is sampled for 15 seconds.
Samples are main-world END-to-END wall intervals, outside secondary passes and on the actual
main draw framebuffer. Vanilla FrameTimer advances once per Minecraft frame loop; duplicate
callbacks are rejected and any skipped ring position fails the run. All twelve streams have
`acceptedMain = n + 1`, consecutive actual frame identities and matching elapsed-time/FPS
summaries. `vanillaFps` is a separate approximately one-second aggregate, so equality with the
15-second average is not required. These are **not GPU timestamp queries**.

Declared mean ≤16.67 ms and p95 ≤25 ms; every candidate and baseline scene passed.

| Run | Scene | Intervals | Mean ms | p50 ms | p95 ms | p99 ms | Max ms | Duplicate callbacks |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| candidate-1 | interior | 28479 | 0.53 | 0.45 | 0.86 | 1.58 | 8.56 | 0 |
| candidate-1 | exterior | 31408 | 0.48 | 0.41 | 0.82 | 1.49 | 7.95 | 0 |
| candidate-1 | worst | 30150 | 0.50 | 0.46 | 0.74 | 1.32 | 7.17 | 0 |
| baseline-1 | interior | 28054 | 0.53 | 0.44 | 1.02 | 1.81 | 8.97 | 0 |
| baseline-1 | exterior | 34792 | 0.43 | 0.39 | 0.57 | 1.22 | 7.67 | 0 |
| baseline-1 | worst | 34845 | 0.43 | 0.39 | 0.61 | 1.21 | 7.48 | 0 |
| candidate-2 | interior | 28187 | 0.53 | 0.47 | 0.82 | 1.42 | 7.47 | 0 |
| candidate-2 | exterior | 32772 | 0.46 | 0.41 | 0.69 | 1.27 | 6.64 | 0 |
| candidate-2 | worst | 29140 | 0.51 | 0.46 | 0.81 | 1.46 | 10.81 | 0 |
| baseline-2 | interior | 27539 | 0.54 | 0.46 | 0.98 | 1.92 | 8.58 | 0 |
| baseline-2 | exterior | 30467 | 0.49 | 0.41 | 0.91 | 1.56 | 8.25 | 0 |
| baseline-2 | worst | 33218 | 0.45 | 0.40 | 0.69 | 1.30 | 7.72 | 0 |

## Atlas and baked models

| Run | Atlas | Mips | Sprites | Voidcraft sprites | Estimated bytes with mips |
|---|---|---:|---:|---:|---:|
| candidate-1 | 1024×1024 | 4 | 1928 | 342 | 5,586,944 |
| baseline-1 | 1024×512 | 4 | 1732 | 146 | 2,793,472 |
| candidate-2 | 1024×1024 | 4 | 1928 | 342 | 5,586,944 |
| baseline-2 | 1024×512 | 4 | 1732 | 146 | 2,793,472 |

Atlas bytes estimate texture mip storage, not measured device allocation. Actual Minecraft
baked representative-state counts for all 51 registered kit IDs meet their declared caps in both
candidate runs. This is one state per ID, not a timed Cartesian product of all facings/conditions.

| Registered ID | Baseline quads | Sculpted quads | Cap | Texture |
|---|---:|---:|---:|---:|
| `beam_mount` | 6 | 80 | 80 | 64×64 |
| `beam_mount_capital` | 6 | 80 | 80 | 64×64 |
| `beam_mount_light` | 6 | 80 | 80 | 64×64 |
| `decoy_launcher` | 6 | 64 | 80 | 32×32 |
| `decoy_launcher_capital` | 6 | 64 | 80 | 32×32 |
| `decoy_launcher_light` | 6 | 64 | 80 | 32×32 |
| `jammer_array` | 6 | 64 | 80 | 32×32 |
| `jammer_array_capital` | 6 | 64 | 80 | 32×32 |
| `jammer_array_light` | 6 | 64 | 80 | 32×32 |
| `launcher_magazine` | 6 | 48 | 80 | 64×64 |
| `launcher_magazine_capital` | 6 | 48 | 80 | 64×64 |
| `launcher_magazine_light` | 6 | 48 | 80 | 64×64 |
| `launcher_mount` | 6 | 78 | 80 | 64×64 |
| `launcher_mount_capital` | 6 | 78 | 80 | 64×64 |
| `launcher_mount_light` | 6 | 78 | 80 | 64×64 |
| `lift_engine` | 12 | 96 | 112 | 64×64 |
| `lift_engine_capital` | 12 | 96 | 112 | 64×64 |
| `lift_engine_light` | 12 | 96 | 112 | 64×64 |
| `main_engine` | 12 | 96 | 112 | 64×64 |
| `main_engine_capital` | 12 | 96 | 112 | 64×64 |
| `main_engine_light` | 12 | 96 | 112 | 64×64 |
| `phaser_array` | 6 | 64 | 80 | 64×64 |
| `phaser_array_capital` | 6 | 64 | 80 | 64×64 |
| `phaser_array_light` | 6 | 64 | 80 | 64×64 |
| `pointdefense_mount` | 6 | 64 | 80 | 64×64 |
| `pointdefense_mount_capital` | 6 | 64 | 80 | 64×64 |
| `pointdefense_mount_light` | 6 | 64 | 80 | 64×64 |
| `power_breaker` | 6 | 64 | 80 | 32×32 |
| `power_conduit` | 18 | 80 | 80 | 32×32 |
| `power_consumer` | 6 | 56 | 80 | 32×32 |
| `power_generator` | 6 | 64 | 80 | 32×32 |
| `power_storage` | 6 | 64 | 80 | 32×32 |
| `power_storage_capital` | 6 | 64 | 80 | 32×32 |
| `power_storage_light` | 6 | 64 | 80 | 32×32 |
| `reactor_core` | 6 | 96 | 96 | 64×64 |
| `reactor_core_capital` | 6 | 96 | 96 | 64×64 |
| `reactor_core_light` | 6 | 96 | 96 | 64×64 |
| `search_array` | 6 | 80 | 80 | 32×32 |
| `search_array_capital` | 6 | 80 | 80 | 32×32 |
| `search_array_light` | 6 | 80 | 80 | 32×32 |
| `shield_emitter` | 6 | 64 | 64 | 32×32 |
| `shield_emitter_capital` | 6 | 64 | 64 | 32×32 |
| `shield_emitter_light` | 6 | 64 | 64 | 32×32 |
| `spinal_mount` | 6 | 80 | 80 | 64×64 |
| `spinal_mount_capital` | 6 | 80 | 80 | 64×64 |
| `survey_array` | 6 | 80 | 80 | 32×32 |
| `survey_array_capital` | 6 | 80 | 80 | 32×32 |
| `survey_array_light` | 6 | 80 | 80 | 32×32 |
| `thruster` | 12 | 80 | 112 | 64×64 |
| `thruster_capital` | 12 | 80 | 112 | 64×64 |
| `thruster_light` | 12 | 80 | 112 | 64×64 |

The 51 representative baked models contain 3,778 quads / 483,584 bytes of
vertex-array payload at the pinned 128-byte-per-quad format. This excludes object headers,
other state/facing caches, item transformations and chunk buffers; retained heap was not profiled.
Serialized model/texture storage and family caps are documented in
[`docs/machinery-kit.md`](../../docs/machinery-kit.md). No frame-time improvement is claimed.

## Actual ship component counts

| Ship / camera | Physical machinery | Client loaded | Frustum candidates |
|---|---:|---:|---:|
| Endeavour, powered fitted overview | 470 (288 before fitting) | 455 | 387 |
| Cosco, nearby overview | 41,250 | 13,579 | 1,749 |
| Cosco, close exterior | 41,250 | 13,411 | 5,565 |
| Cosco, distant extent | 41,250 | 0 | 0 |

The distant Cosco camera is beyond client load range and shows sky; it proves no whole-hull
visibility or 41,250-machine rendering cost. Frustum candidates include hidden cells. Actual
occlusion, GPU draw calls, GPU duration and moving-capital-ship performance were not measured.
Exact current ship receipts and photographs are preserved in `evidence/sculpted/endeavour/`
and `evidence/sculpted/cosco/`.
