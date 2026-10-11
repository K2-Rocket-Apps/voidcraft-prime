# Issue #426 acceptance record

Starting main: `9fb8d153a2c11156cd3d958fcf2aae317eedb671`.
Resumed branch integrates main `4538b895c82c5fea2eda91a802eeab0d9ed8f00c`.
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
| Full build, architecture, format and relevant client/server checks | Pre-resume full build succeeded in 9m 48s; log in `evidence/verification/`. The revised harness compiled and reached 21 photographs before the owner requested immediate hands-on play. Post-capture full build and Linux regression remain pending. CI dispatch with `extended_runtime_checks=true` serializes the functional live regression suite and both capital tests; hardware-specific space benchmarks are separate qualifications. |
| Owner laptop review and approval | Native RTX 4070 Laptop GPU client reached `REVIEW_READY` on 2026-10-11 in `machinery-kit-review-20261011T043216Z-a29e364a`, with all 51 registered blocks verified aboard the real powered ship. Full screen enabled; normal Creative controls handed over and automation stopped. Owner feedback and explicit merge approval remain pending. |
| Native Windows save interruption | Two capture attempts exposed intermittent access denial replacing an existing shield snapshot. A bounded same-temp atomic retry was independently reviewed and executed: 278 persistence tests and a separate four-test Sol rerun, including 1,000 decoded native saves. See `evidence/verification/shield-atomic-retry/`. Persistent denial still surfaces; the old valid snapshot and dirty state are retained. |

## Executed commands so far

```text
python -m unittest discover -s verification/issue-426-machinery-kit -p test_*.py
32 tests: OK (independent Sol rerun after interactive/fullscreen launcher changes)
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
post-capture verification or Linux regression. The owner resumed implementation
and requested hands-on Minecraft feedback and explicit approval before merging.
The automated final capture was interrupted to give the owner control immediately;
it is not counted as a complete 154-shot run. PR #459 remains unmerged and the
issue remains open; the earlier pause is recorded in `HANDOFF.md`.
