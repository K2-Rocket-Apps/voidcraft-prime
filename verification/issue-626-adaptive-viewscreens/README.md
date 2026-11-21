# Issue #626 adaptive viewscreen verification

Implementation: issue #626 under #624, dependent on closed #625. Related #298 stays open. No networking,
simulation or authorization change. This directory is evidence tooling; it is not shipped in the mod.

## Automated checks

```bash
./gradlew :test --tests '*Viewscreen*Test' --tests '*GraphicsSettingsTest' --tests '*RenderPassTest'
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
./gradlew build
scripts/client-smoke.sh
scripts/dedicated-server-smoke.sh
```

Pure tests pin six exact caps for Endeavour 9×4, Cosco 16×8, battle 12×4, 32×18 and 48×27; distant demand,
Custom sizes, fractional overlay scales, projection at all caps/zooms/attitudes, profile limits and GUI
coverage. Allocation tests inject only the GPU creation boundary: the real pool/policy must descend
3840 → 2560 → 1920 → 1280 on failure, stop repeating refused allocations, permit explicit retry, preserve
valid replacement readiness, invalidate in-place failure, and not starve another lease. Unsupported
rendering must allocate zero targets over 50 frames. `RenderPassTest` distinguishes 2160-high retained
capacity from a 720-high picture viewport.

## Native-client capture

First run `./gradlew runClient` once, then close it (generates launch metadata). With Java 17 and a display:

```bash
python3 verification/issue-626-adaptive-viewscreens/capture.py
```

With software rendering (functional evidence only):

```bash
ADAPTIVE_SAMPLES=12 xvfb-run -a -s '-screen 0 3840x2160x24' \
  python3 verification/issue-626-adaptive-viewscreens/capture.py
```

The script compiles a temporary `ViewerTour` variant and `AdaptiveViewWitness` into an isolated copy of
compiled client classes/resources, preserving production sources. It builds the existing Endeavour
sandbox, opens the real viewer console's FULL VIEW, resizes to 3840×2160, waits for actual target and
picture sizes to equal each selected tier (not window size), captures each picture, records on/off frame
p50/p95/p99, then makes 50 Cinematic/Low-PC changes waiting for each real allocation. It checks allocation
and successful/failed nested-render GL sentinels for non-main framebuffer, viewport, clear colour/depth,
depth write and scissor, and logs actual colour/depth texture formats and bit counts. Reports and
screenshots go to `build/reports/issue-626-adaptive-viewscreens/`. `ADAPTIVE_TIMEOUT` defaults to3600s;
`ADAPTIVE_SAMPLES` defaults to120. Unsupported hardware must report a failure/timeout, never a fake pass.

## Acceptance still requiring real hardware

No real GPU device is exposed in this cloud workspace. Software results are not GPU qualification.
Before closure, retain hardware/driver/OS plus actual texture/depth formats and measured memory; run the
same before/after/pass-off measurement against #298's baseline for Endeavour and Cosco main/battle and
48×27 walls. Inspect full wall front/back, physical 3D panels, Captain/console previews, zoom/tracking,
header/target/aim alignment, moving ship, shield impact and torpedo. Repeat F11, resize, GUI scales,
resource reload, level change and disconnect/reconnect with the 50-toggle test. Compare vanilla, Sodium,
Iris without shaders and one named pack; Fabulous must stay off without allocation churn. Inspect
accessibility/reduced flash. Recheck the executable nested-pass success/failure GL sentinels and depth-format measurements on that GPU.
The owner must accept the real GPU experience. These are open acceptance rows, not passed assertions.
