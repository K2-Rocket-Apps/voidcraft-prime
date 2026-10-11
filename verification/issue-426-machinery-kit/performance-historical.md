# Issue #426 hardware performance record

**Superseded measurement:** independent review on October 11 found that the historical harness counted
every `WorldRenderEvents.END` callback without excluding possible secondary passes. The frame tables
below describe that older callback stream and do **not** establish the player-frame budget. The
sculpted revision filters to the player's world, primary render pass and actual main framebuffer,
records accepted/rejected passes and elapsed interval time, and requires fresh alternating
baseline/candidate qualification. Historical atlas and per-model records still describe the older
cuboid candidate; they do not qualify the sculpted replacement. High cadence alone establishes no
error: Minecraft 1.20.1 treats max-FPS option 260 as unlimited. The final audit also identifies
actual game frames through vanilla's once-per-loop FrameTimer ring, rejects duplicate callbacks
and refuses skipped frame boundaries.

This record covers four successful, alternating runs of the existing `BlockRenderAudit` harness. The exploratory `20261009T082528Z-0b8e1d30` run is excluded because its launcher hung. Receipts and the composed comparison images are preserved under [`evidence/hardware/`](evidence/hardware/); the original captures remain under `build/reports/issue-426-hardware/`.

## Runs and reproduction

| Order | Tree | Capture ID | Started UTC | Revision |
|---:|---|---|---|---|
| 1 | Candidate | [`20261009T131338Z-f536ba03`](evidence/hardware/candidate-1/shots.txt) | 2026-10-09 13:13:38 | working candidate tree |
| 2 | Baseline | [`20261009T131813Z-3ed7a3ed`](evidence/hardware/baseline-1/shots.txt) | 2026-10-09 13:18:13 | `9fb8d153a2c11156cd3d958fcf2aae317eedb671` |
| 3 | Candidate | [`20261009T132136Z-6dbf22df`](evidence/hardware/candidate-2/shots.txt) | 2026-10-09 13:21:36 | working candidate tree |
| 4 | Baseline | [`20261009T132458Z-2c3d087c`](evidence/hardware/baseline-2/shots.txt) | 2026-10-09 13:24:58 | `9fb8d153a2c11156cd3d958fcf2aae317eedb671` |

The baseline harness ran from `build/issue426-baseline/verification/block-render-audit/BlockRenderAudit.java.txt`; the candidate used `verification/block-render-audit/BlockRenderAudit.java.txt`. The Python launcher request used `scripts/client_evidence.py`, host display, and required renderer substring `NVIDIA GeForce RTX 4070 Laptop GPU`. The original launcher argument vector is preserved in each run's `host.json`; the Java command recorded there is:

```text
<java.exe> -classpath <tree>/gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain runClient --no-daemon --console=plain
```

The launcher request was equivalent to:

```text
python scripts/client_evidence.py --tree <tree> --harness <tree>/verification/block-render-audit/BlockRenderAudit.java.txt --output build/reports/issue-426-hardware/<candidate-or-baseline> --display host --expect-renderer "NVIDIA GeForce RTX 4070 Laptop GPU"
```

The four preserved `host.json` files are the authoritative per-run records of tree, harness path, Java version, display mode, expected renderer, Java command vector, world name, and start time. Each `shots.txt` contains the full harness markers and per-block baked counts; each `frames.txt` contains the three frame summaries.

The original receipts predate launch-time source hashes. A separately dated
[retrospective hash record](evidence/hardware/source-hashes.json) identifies the baseline and candidate
audit harness and asset index. Harness text is identical after line-ending normalization. Later
launcher runs record source hashes at launch; the historical receipts remain unchanged.

## Machine and atlas

All four runs report the same named renderer and settings: NVIDIA GeForce RTX 4070 Laptop GPU (`PCIe/SSE2`), NVIDIA Corporation, OpenGL `3.2.0 NVIDIA 617.14`, AMD Ryzen 7 8845HS (16 logical CPUs), 1280×720 window, render distance 12, simulation distance 12, GUI scale 2, fancy graphics (`graphicsMode=1`), ambient occlusion on, mipmaps 4, max FPS 260, VSync off, Java `17.0.20.1` (Temurin build `17.0.20+10`), Windows host display. The baseline and candidate host lines are in their respective receipts; all options were set by the shared capture launcher.

| Build | Block atlas | Mip levels | Sprites | Voidcraft sprites | Reported atlas bytes with mips |
|---|---:|---:|---:|---:|---:|
| Baseline, both runs | 1024×512 | 4 | 1,732 | 146 | 2,793,472 |
| Candidate, both runs | 1024×1024 | 4 | 1,928 | 342 | 5,586,944 |

These are the harness's reported block-atlas dimensions and estimated mip-chain bytes, not GPU memory measurements.

## Baked quad budget check

The two candidate receipts each list the same 95 registered block IDs and their baked representative-state counts. I compared the 51 non-`source_only` IDs in `art/machinery-kit/kit.json` with their candidate `BLOCKAUDIT resolved … quads=` records and each ID's `quad_budget`. All 51 IDs are present in both candidate receipts and all representative-state counts are within budget. The largest is `lift_engine_capital`, 100/112 quads; the tightest margins are `survey_array`, `survey_array_capital`, and `survey_array_light`, each 79/80. The table gives every registered kit ID as `observed/budget`; complete underlying log records are in the two candidate `shots.txt` receipts.

| Registered ID | Quads / budget | Registered ID | Quads / budget |
|---|---:|---|---:|
| `beam_mount` | 47 / 80 | `beam_mount_capital` | 47 / 80 |
| `beam_mount_light` | 47 / 80 | `decoy_launcher` | 43 / 80 |
| `decoy_launcher_capital` | 50 / 80 | `decoy_launcher_light` | 51 / 80 |
| `jammer_array` | 60 / 80 | `jammer_array_capital` | 75 / 80 |
| `jammer_array_light` | 72 / 80 | `launcher_magazine` | 62 / 80 |
| `launcher_magazine_capital` | 69 / 80 | `launcher_magazine_light` | 62 / 80 |
| `launcher_mount` | 52 / 80 | `launcher_mount_capital` | 62 / 80 |
| `launcher_mount_light` | 52 / 80 | `lift_engine` | 96 / 112 |
| `lift_engine_capital` | 100 / 112 | `lift_engine_light` | 96 / 112 |
| `main_engine` | 78 / 112 | `main_engine_capital` | 85 / 112 |
| `main_engine_light` | 87 / 112 | `phaser_array` | 65 / 80 |
| `phaser_array_capital` | 72 / 80 | `phaser_array_light` | 73 / 80 |
| `pointdefense_mount` | 46 / 80 | `pointdefense_mount_capital` | 57 / 80 |
| `pointdefense_mount_light` | 46 / 80 | `power_breaker` | 43 / 80 |
| `power_conduit` | 58 / 80 | `power_consumer` | 50 / 80 |
| `power_generator` | 57 / 80 | `power_storage` | 66 / 80 |
| `power_storage_capital` | 74 / 80 | `power_storage_light` | 73 / 80 |
| `reactor_core` | 85 / 96 | `reactor_core_capital` | 90 / 96 |
| `reactor_core_light` | 93 / 96 | `search_array` | 50 / 80 |
| `search_array_capital` | 57 / 80 | `search_array_light` | 57 / 80 |
| `shield_emitter` | 56 / 64 | `shield_emitter_capital` | 62 / 64 |
| `shield_emitter_light` | 56 / 64 | `spinal_mount` | 40 / 80 |
| `spinal_mount_capital` | 47 / 80 | `survey_array` | 72 / 80 |
| `survey_array_capital` | 79 / 80 | `survey_array_light` | 79 / 80 |
| `thruster` | 54 / 112 | `thruster_capital` | 61 / 112 |
| `thruster_light` | 62 / 112 | | |

This is one audit state per registered ID (the harness places facing blocks north); it is not a claim that every possible condition/facing combination was individually timed. The table compares the actual baked count emitted by Minecraft with the authored ID budget. It does not sum quads across blocks in a scene.

## Frame samples and limits

`BlockRenderAudit` waits for the chunk builder to settle for 40 ticks, then samples for 15 seconds per scene. At `WorldRenderEvents.END`, it records milliseconds between successive callbacks using `System.nanoTime`; the summary reports sample count, arithmetic mean, p50, p95, p99, maximum, and count over 50 ms. These are callback-interval measurements from this harness, not GPU timestamp queries.

The Issue #426 manifest limits are dense-scene mean ≤16.67 ms and p95 ≤25.00 ms. All twelve run/scene summaries are numerically below both limits; each scene reported `settled=true` and zero samples over 50 ms.

| Run | Scene | Samples | Mean ms | p95 ms | Mean limit | p95 limit |
|---|---|---:|---:|---:|---|---|
| Candidate 1 | Interior | 27,031 | 0.55 | 0.92 | pass | pass |
| Baseline 1 | Interior | 28,319 | 0.53 | 0.73 | pass | pass |
| Candidate 2 | Interior | 29,451 | 0.51 | 0.71 | pass | pass |
| Baseline 2 | Interior | 29,165 | 0.51 | 0.72 | pass | pass |
| Candidate 1 | Exterior | 30,952 | 0.48 | 0.73 | pass | pass |
| Baseline 1 | Exterior | 32,494 | 0.46 | 0.61 | pass | pass |
| Candidate 2 | Exterior | 32,698 | 0.46 | 0.62 | pass | pass |
| Baseline 2 | Exterior | 33,230 | 0.45 | 0.57 | pass | pass |
| Candidate 1 | Worst | 29,816 | 0.50 | 0.79 | pass | pass |
| Baseline 1 | Worst | 32,775 | 0.46 | 0.64 | pass | pass |
| Candidate 2 | Worst | 31,253 | 0.48 | 0.68 | pass | pass |
| Baseline 2 | Worst | 33,876 | 0.44 | 0.58 | pass | pass |

The raw two-run candidate means are not lower than the two-run baseline means: interior 0.530 vs 0.520 ms, exterior 0.470 vs 0.455 ms, and worst 0.490 vs 0.450 ms. A separate Sol review independently executed the receipts and confirmed the settled static callback-cadence summaries are within the declared budgets. This confirms only settled static callback cadence; it supplies no GPU timestamp evidence and no moving-capital-ship performance proof.

The harness measures frame callback intervals and baked quad counts. It does not measure GPU overdraw, actual draw-call visibility, occlusion, or GPU execution time. No GPU-performance improvement is claimed. The atlas bytes above are estimated texture mip storage, not measured device allocation. The harness reads load average from `/proc/loadavg`; on these Windows runs every scene reports `load='unknown'`.

## Visual comparisons

These are the existing composed outputs, copied from the four-run comparison directory; no raw per-block screenshots are duplicated here.

- [Combined contact sheet](evidence/hardware/comparison/contact-sheet.jpg) and [baseline contact sheet](evidence/hardware/comparison/contact-sheet-baseline.jpg)
- Scene comparisons: [interior](evidence/hardware/comparison/scene-interior.jpg), [exterior](evidence/hardware/comparison/scene-exterior.jpg), [worst](evidence/hardware/comparison/scene-worst.jpg)
- Candidate section shots: [close](evidence/hardware/comparison/section-close.jpg), [medium](evidence/hardware/comparison/section-medium.jpg), [far](evidence/hardware/comparison/section-far.jpg), [night](evidence/hardware/comparison/section-night.jpg)
- [Gallery overview](evidence/hardware/comparison/gallery-overview.jpg)

## Ship component counts

The successful Cosco run `20261009T140254Z-2633fe8c` built the real ship through
the production sandbox. Its [receipt](evidence/cosco/shots.txt) records 41,250
authoritative physical components. The exact camera counts are:

| View | Physical component cells | Client-loaded machinery | Frustum candidates |
|---|---:|---:|---:|
| Nearby underside | 41,250 | 13,579 | 1,749 |
| Close upper starboard exterior | 41,250 | 13,411 | 5,565 |
| Distant full-extent camera | 41,250 | 0 | 0 |

Frustum candidates include hidden cells; occlusion and GPU draw counts were
not measured. The distant camera is outside the 12-chunk client load range and
shows sky, so it supplies a measured loading-limit record, not a whole-hull
photograph. The near and close views supply the positive camera-count evidence.
The preserved PNGs and host/source-hash receipt are under
[`evidence/cosco/`](evidence/cosco/). An independent Sol reviewer executed the
required three-shot validation, PNG dimensions and byte counts and verified that
the copied evidence matches the original run.

The fresh sculpted Endeavour run `20261011T142530Z-6ee4170d` completed all 154 required images,
including the real placed-nozzle burn, on the named RTX 4070 Laptop GPU. It recorded 288 physical
components before fitting and 430 afterward, with 415 client-loaded machinery cells and 414 frustum
candidates at the powered overview. Frustum candidates are not an occlusion or GPU draw measurement.
The raw capture and immutable at-run asset index are preserved in the isolated preview's
`build/reports/issue-426-machinery-kit/endeavour/` until final evidence is assembled.
