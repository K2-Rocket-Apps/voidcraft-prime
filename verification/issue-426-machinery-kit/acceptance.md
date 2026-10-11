# Issue #426 acceptance record

Starting main: `9fb8d153a2c11156cd3d958fcf2aae317eedb671`.
Prerequisite #424 is closed. This record covers the approved machinery issue;
animated activity remains #431, gimbal mechanics remain #440, and owner visual
direction sign-off remains #428.

## Acceptance evidence

| Issue criterion | Evidence and scope |
|---|---|
| Orientations, items and active/offline/damaged families on a powered Endeavour | Final 154-shot run pending. The required matrix independently enumerates all 51 registered item/world pairs, all 29 directional IDs in six facings, and 21 base families in three conditions. It also requires the real placed-nozzle burn. Every authored condition/facing combination has static asset coverage; the photos cover the issue's family matrix rather than every Cartesian combination. |
| Nozzle, boresight, selection/collision and effect origins match actual components | Geometry tests and live server-discovered axes/cell centres, full-cell shapes and production plume geometry. Final live Helm-driven decoded plume and rendered framebuffer pending. The source-only mount socket and unactuated gimbal have no fake registered component. |
| Block identity and power topology survive the model swap | Existing 51 IDs retained. Condition-only server projection uses the existing suppressed mutation boundary; exact backing provenance and current revision are checked. Executed placement/idle readiness regressions retain the current published allocation and do not create demand or topology. |
| Family budgets and culling | `docs/machinery-kit.md`, `art/machinery-kit/kit.json`, exported per-variant metrics and `checkAssetPipeline` / `checkMachineryKit`. All 895 owned exports verified; all 51 registered representative baked counts meet their budgets. Boundary cullface and hidden-union-face regressions executed. |
| Named-GPU baseline/candidate audit | Four alternating successful RTX 4070 Laptop GPU runs, their receipts and composed images in `evidence/hardware/`; exact results and measurement limits in `performance.md`. All dense-view callback intervals meet the declared budgets. No GPU-duration or performance-improvement claim. |
| Endeavour and Cosco visible-component counts | Final Endeavour receipt pending. Successful Cosco receipt in `evidence/cosco/`: 41,250 physical cells; close view 13,411 loaded machinery cells and 5,565 frustum candidates. Hidden cells may be counted; occlusion/GPU draws are unmeasured. |
| Independent review and executed fixes | Separate GPT-6.1 Sol review in `review.md`, including exporter, geometry, serializer, capture restoration and production raw-anchor defects. Final plume and framebuffer-race execution pending. |
| Full build, architecture, format and relevant client/server checks | Full build succeeded in 9m 48s; log in `evidence/verification/`. Latest unfinished burn harness edits still require compilation/execution and a post-capture build. Linux extended regression pending. The existing CI dispatch with `extended_runtime_checks=true` covers the complete `AGENTS.md` live/capital baseline serially. |

## Executed commands so far

```text
python -m unittest discover -s verification/issue-426-machinery-kit -p test_*.py
30 tests: OK
python -m unittest discover -s verification/issue-424-asset-pipeline -p test_asset_pipeline.py
40 tests: OK
python scripts/asset_pipeline.py verify
PASS: verify 895 files, 5320495 bytes

.\gradlew.bat :voidcraft-adapter-fake:test --tests dev.voidcraft.adapter.fake.PowerAllocationIntegrationTest --tests dev.voidcraft.adapter.fake.PowerBlockPlacementIntegrationTest checkFormat checkArchitectureSources checkArchitectureBytecode --console=plain
BUILD SUCCESSFUL; build/machinery-idle-final.log

python verification/issue-426-machinery-kit/capture.py --profile cosco --expect-renderer "NVIDIA GeForce RTX 4070 Laptop GPU"
MACHINERYKIT DONE; capture-issue426-20261009T140254Z-2633fe8c
```

These completed checks do not stand in for the pending live Endeavour run,
post-capture verification or Linux baseline. The owner paused implementation
and requested an unmerged draft PR; see `HANDOFF.md`. The issue remains open.
