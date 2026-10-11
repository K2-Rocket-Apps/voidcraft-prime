# Issue #426 acceptance record

The owner rejected the cuboid candidate on 2026-10-11. All 53 editable machinery sources and
895 exports now contain the original sculpted replacement. A fresh powered Endeavour run has
passed all 154 required photographs and the actual placed-nozzle burn, with the samples spaced
for unobstructed close views. Fresh Cosco component counts also passed. Primary-frame laptop
qualification also passed all four alternating runs and twelve scene budgets. Fresh Linux CI and
explicit approval remain pending. Additional photographs are being added to cover the literal
orientation-by-condition matrix for every registered class variant.
The sculpted revision's full build passed in 14m 1s on October 11; its JUnit reports contain
8,190 tests with zero failures, errors or skips across the root and subprojects.
Historical cuboid evidence does not qualify this redesign. See the
[sculpted revision spec](../../docs/superpowers/specs/2026-10-11-issue-426-sculpted-machinery.md).

Linux CI run `38113195068` passed on commit `0d9e1c8fa285a7cd950d47ca15e3fb08de0864d4`,
including build/unit gates, dedicated/client smoke and live shield-boundary TNT. Extended live
checks and capital scenarios were skipped in that run. New mesh changes require fresh verification.

The 2026-10-11 sculpted engine/phaser preview completed 78 photographs on the RTX 4070 Laptop
GPU, including six facings, three explicit appearances, held items and a clear world scene
after resource reload. These are appearance fixtures, not powered ship acceptance. A live
neighboring-wall defect was reproduced and fixed: all 51 machinery blocks' 627 states now
preserve full selection/collision and light blocking 15 while no longer hiding an entire
neighbor face behind their smaller render shells. The final sculpted gallery completed 156
real-client images, including every registered item, front and quarter view and a clear scene
after resource reload (`20261011T150301Z-68515584`). These are explicit appearance fixtures;
they do not establish powered state. The final
powered run `20261011T152936Z-6b9c2e42` then passed the complete 154-shot matrix. Its immutable
asset-index hash matches the final render resources; a byte comparison confirms LF normalization
of the editable sources changed no rendering resource. The two older clients were saved and
closed with the owner's permission. The new fullscreen owner review and approval remain pending.

Starting main: `9fb8d153a2c11156cd3d958fcf2aae317eedb671`.
Resumed branch integrates main `4538b895c82c5fea2eda91a802eeab0d9ed8f00c`.
Prerequisite #424 is closed. This record covers the approved machinery issue;
animated activity remains #431, gimbal mechanics remain #440, and owner visual
direction sign-off remains #428.

## Acceptance evidence

| Issue criterion | Evidence and scope |
|---|---|
| Orientations, items and active/offline/damaged variants on a powered Endeavour | The preserved 154-shot matrix passed: 51 registered item/world pairs, 29 directional IDs in six facings, and 21 base families in three committed conditions, plus the real placed-nozzle burn. Independent review validated every named PNG/receipt byte count. Nineteen active families use the connected sample rail at three-cell pitch; the jammer and decoy use their genuinely commanded EWAR rack through the normal Tactical pipeline. This separates orientations from base-family conditions; it does not establish every class/facing/condition combination. The broader supplemental capture is pending. See `evidence/sculpted/endeavour/`. |
| Nozzle, boresight, selection/collision and effect origins match actual components | Geometry tests, live server-discovered axes/cell centres, full-cell shapes and production plume geometry. Fresh Helm +Z stimulus selected the received production plume of placed main engine component#89; 34 completed main framebuffer passes revalidated it before the burn photograph. The estop was sent after capture; this receipt does not acknowledge its server application. Source-only mount socket and unactuated gimbal have no fake registered component. |
| Block identity and power topology survive the model swap | Existing 51 IDs retained. Condition-only server projection uses the existing suppressed mutation boundary; exact backing provenance and current revision are checked. Executed placement/idle readiness regressions retain the current published allocation and do not create demand or topology. |
| Family budgets and culling | `docs/machinery-kit.md`, `art/machinery-kit/kit.json`, exported per-variant metrics and `checkAssetPipeline` / `checkMachineryKit`. All 895 owned exports verified; all 51 registered representative baked counts meet their budgets. Boundary cullface and hidden-union-face regressions executed. |
| Named-GPU baseline/candidate audit | Four alternating frame-identified audits passed against current main `4538b895`: all twelve dense-scene mean/p95 budgets and all 51 representative baked-quad caps passed. The final audit filters to the main world/pass/framebuffer, deduplicates by vanilla FrameTimer ring position and requires consecutive real frame boundaries. All duplicate counters were zero and elapsed-time/FPS summaries matched. Minecraft's option 260 means unlimited. See `performance.md` and `evidence/sculpted/hardware/`. No GPU-duration or performance-improvement claim. |
| Endeavour and Cosco visible-component counts | Final Endeavour: 288 base / 470 fitted physical components; 455 client-loaded machinery cells and 387 frustum candidates at the overview. Fresh sculpted Cosco: 41,250 physical cells; overview 13,579 loaded / 1,749 frustum candidates, close 13,411 / 5,565. Its distant camera is outside client load range and shows sky, with zero loaded cells. Occlusion/GPU draws remain unmeasured. See `evidence/sculpted/cosco/`. |
| Independent review and executed fixes | Separate GPT-6.1 Sol review in `review.md`, including exporter, geometry, serializer, capture restoration and production raw-anchor defects. Fresh plume/framebuffer execution passed; complete sculpted source/loader review and 53 exporter / 48 machinery tests passed. LF fix independently verified. The FrameTimer audit's instance-method compile fix was followed by four successful native runs. Final independent receipt integrity checks passed; broader condition/orientation coverage is being added. |
| Full build, architecture, format and relevant client/server checks | Sculpted full build succeeded in 14m 1s: 8,190 Java tests and the format, source/bytecode architecture, pin, lifecycle, force and asset gates. Native Windows server boot/save/shutdown also passed with an isolated Loom exclusion-bookkeeping workaround; no client class loaded and the approved dependency state was unchanged. Standard Linux server/client smoke and the extended live/capital CI suite still require a fresh run on the reviewed pushed revision. |
| Owner laptop review and approval | The older kit reached `REVIEW_READY` in `machinery-kit-review-20261011T043216Z-a29e364a`. It was saved and closed with permission and does not qualify owner approval of the sculpted revision. A new fullscreen review with normal Creative controls, owner feedback and explicit merge approval remains pending. |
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

The older interrupted capture above does not establish a complete matrix. The final sculpted
revision subsequently completed all 154 shots and the fresh Cosco qualification.
The corrected frame audit also passed four alternating runs; fresh Linux regression remains pending.
The owner requested hands-on Minecraft feedback and explicit approval
before merging. PR #459 remains unmerged and the issue remains open; the earlier pause is
recorded in `HANDOFF.md`.

Current sculpted verification commands:

```text
.\gradlew.bat build --no-daemon --console=plain
BUILD SUCCESSFUL in 14m 1s; sculpted-final-full-build.log
python verification/issue-426-machinery-kit/windows_server_qualification.py
PASS: native Windows dedicated server boot/save/shutdown; no Voidcraft client class loaded;
pins unchanged. The reproducible helper is windows_server_qualification.py beside this record.
```

The normal Windows invocation of `scripts/dedicated-server-smoke.sh` failed before Minecraft
started: Loom 1.10.5 resolves the OS-filtered client configurations separately when deriving
server exclusions, while the approved Linux lock requires both epoll classifiers there.
The separate compatibility probe supplies the same already-pinned and checksum-verified
4.1.82.Final Linux classifiers to those two isolated configurations. No dependency version,
lockfile or verification metadata is rewritten. This result does not relabel the Linux smoke
script as passing on Windows.

The final powered, Cosco, gallery and Windows server receipts are preserved under
`evidence/sculpted/`, including original byte/hash manifests and compressed, lossless logs.
The final build log and exact JUnit aggregate are in `evidence/sculpted/full-build/`.
The Endeavour's at-run harness is preserved separately: its executable sample rail already
used three-cell pitch and ended at z=78, while its old explanatory log incorrectly said z=38.
Only that log text changed afterward. Its exact staged SHA-256 is reproduced in the preserved
source and remains identical to its original `host.json`; the runtime receipt is unmodified.
