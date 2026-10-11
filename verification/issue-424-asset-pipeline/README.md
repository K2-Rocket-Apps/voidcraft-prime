# Issue #424: deterministic Blockbench asset pipeline

The original #424 sample and captures below are historical evidence. #426 replaces its beam model
with the [functional machinery kit](../../docs/machinery-kit.md). Reproduce the original sprite/quad
capture from baseline commit `9fb8d153a2c11156cd3d958fcf2aae317eedb671`; its two-sprite assertions
deliberately do not describe the new model. Use #426's harness for the current kit.

The source of record for the sample is [`art/blockbench/beam_mount/beam_mount.bbmodel`](../../art/blockbench/beam_mount/beam_mount.bbmodel), its two local PNGs, and `asset.json`. The sample uses the already registered `voidcraft:beam_mount` block. No block identity, collision, mass, authority, or gameplay rule changed. Its front and side textures are copied byte for byte from the current Issue #139 visual-language assets into the source folder so future edits start from committed Voidcraft art.

## Edit and export

Open the `.bbmodel` in Blockbench 5.x as a Java Block project. Keep the two PNGs beside it. `asset.json` supplies the namespace, output name, texture order, and canonical six facing rotations. A new kit asset is another directory under `art/blockbench/` with the same source contract; the CLI discovers it without a code edit and refuses output path collisions. After an edit:

```bash
python3 scripts/asset_pipeline.py export
python3 scripts/asset_pipeline.py verify
./gradlew checkAssetPipeline
```

The exporter uses Python's standard library. It creates the namespaced block model, item model, blockstate, textures, and a self-contained SVG texture contact sheet under `modules/voidcraft-client/src/main/resources/assets/voidcraft/`. An index records generated paths and content hashes. Removing a source leaves a failing drift check until `export` removes its unchanged generated files; an edited orphan is preserved and reported for manual review. Repeating export produces identical bytes and leaves unchanged files' timestamps intact. `verify` only reads sources and committed outputs; `./gradlew build` runs it through `check` along with 17 unit tests, including seeded defects.

The supported editor subset is intentionally strict: Java Block `.bbmodel` 5.0, unrotated cubes within a 16-unit block, explicit face materials and UVs, and local 16×16 RGB/RGBA PNGs. Blockbench's common editor-save defaults are accepted; embedded bitmap data must match the external PNG byte for byte. Unsupported model, element, face, and texture settings fail export instead of silently dropping geometry or paint. Material references, PNG structure/CRC and decoded pixel-stream length, element bounds, UVs, all six directional blockstates, and source/export drift are checked. `ClientAssetCompletenessTest` remains the global registered-asset gate.

The contact sheet is a source-texture comparison surface. It is **not** evidence that Minecraft renders the model. The live client run below resolves every baked facing and photographs the block in game.

## Extended kit contract (#426)

Legacy manifests retain the strict 16×16, fully faced, six-facing contract, including rejecting
`facings: null`. A kit opts into strict geometry with `resolution` (16/32/64/128) and `quad_budget`
(1–512). Both declarations are required together. Higher resolution UVs are converted to Minecraft
model units; omission of a face or `texture: null` is supported, while entirely faceless elements
are rejected. Boundary faces require matching `cullface`, and proven self-hidden faces are rejected.
The proof checks closed emitted geometry with a bounded work limit; open detail is not a solid.

`variants` maps model suffixes to local model/texture sets. `blockstates` maps the complete selector
lattice to those suffixes (`default` selects the base model), and canonical rotations are derived
from `facing`. Supported properties are facing, condition, heat, load and open. Scalar kit assets
omit `facings`; directional kits supply all six canonical values. `item_variant` selects the item
model, and `source_only: true` exports models/textures without a registered blockstate or item.
Per-model metrics accompany the texture contact sheets. The current exporter suite contains 40
tests; `checkMachineryKit` additionally checks the production kit and portable capture lifecycle.

## Reproduce the real-client capture

With `JAVA_HOME` and `PATH` pointing to JDK 17, Xvfb, and the repository's pinned Fabric dependencies:

```bash
verification/issue-424-asset-pipeline/capture.sh
```

`capture.sh` temporarily installs `BeamMountPreview.java.txt` into the client source set, creates a superflat creative world, places the real `beam_mount` block in all six facings, verifies each baked model's six quad directions and front/side atlas sprites, asks Minecraft for screenshots, then removes the temporary source edit. It writes the screenshots, markers, and full client log to `build/reports/asset-pipeline/`. The committed screenshots are the checked-in evidence from that run. No editor rendering or synthetic model is substituted for the real Fabric 1.20.1 client.

The 2026-10-08 run passed: [six facings](evidence/beam-mount-six-facings.png),
[close view](evidence/beam-mount-close.png), and [client markers](evidence/shots.txt).
The capture used JDK 17, Fabric 1.20.1, Xvfb 1280×720, and the development client.

## Archived Issue #424 verification

All commands below passed on JDK 17 after rebasing onto Issue #139's visual-language change:

```bash
python3 scripts/asset_pipeline.py verify
./gradlew build --no-daemon --console=plain
./gradlew :test --tests dev.voidcraft.bootstrap.assets.ClientAssetCompletenessTest
scripts/dedicated-server-smoke.sh
scripts/client-smoke.sh
verification/issue-424-asset-pipeline/capture.sh
```

The full build includes `checkFormat`, both architecture checks, dependency pin checks, 17 pipeline unit tests, drift verification, and the repository's Java tests. The dedicated server started and saved cleanly; the client built its texture atlas and reported no missing `voidcraft:` texture. The issue-specific capture checked six baked facing models and both expected texture sprites before saving the screenshots.

## Measurement

On Linux x86-64, AMD Ryzen 7 8845HS (16 logical CPUs), Python 3.14.7, the one-asset sample produced **7 files / 4,244 bytes**, including the ownership index. In 100 runs to separate temporary directories, a clean export took median **0.430 ms**, p95 **0.624 ms**; a second unchanged export into each directory took median **0.299 ms**, p95 **0.389 ms**. The timing used `time.perf_counter_ns`, includes source reads, PNG validation, and output writes/checks, and excludes Gradle and Minecraft startup. The exporter runs off game; it adds no client or server tick work.

This measures one sample, not a production-scale kit. A later mass-production issue should repeat the timing with its actual asset set.
