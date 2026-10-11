# Issue #426 paused handoff

**Resumed 2026-10-11:** the owner asked to complete the work. The subsequent
owner instruction requires a hands-on Minecraft review on the laptop, feedback,
and explicit approval **before merging**. The pause instructions below describe
the historical handoff; current work continues toward that review gate.

The owner paused implementation on 2026-10-10 to conserve weekly usage and
requested that all work be pushed to a PR targeting **main**, without merging.
Keep the PR draft and issue #426 open. Do not enable auto-merge or start more
work in this chat without the owner's instruction.

Issue: https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/426

Branch: `codex/issue-426-machinery-kit`.
Starting main: `9fb8d153a2c11156cd3d958fcf2aae317eedb671`.
Prerequisite #424 is closed; gimbal mechanics are #440, animation is #431,
and owner visual direction sign-off is #428.

## Implemented and reviewed

- Original editable machinery sources, textures and reproducible exports for
  51 existing registered block IDs; socket/gimbal sources are unactuated.
  Active/offline/damaged presentation preserves block identity, full-cell
  collision and authoritative simulation state.
- Bounded server condition projection, exact backing provenance and current
  power readiness, including legitimate idle weapons and stocked magazines.
- Exporter checks for hidden faces, boundary culling, geometry, resolution and
  quad budgets; portable real-client evidence capture with restoration on
  success, failure, timeout and report-write failure.
- Real placed thrusters used raw shipyard coordinates outside the plume wire
  range. Stable publication origins now reconstruct those coordinates through
  the Ship API. The versioned existing plume payload has a 20-byte header,
  retains the twelve-sample cap and remains within the 4.2 KiB/s budget.
  Client and server must use matching builds after this wire-format change.
- Separate **GPT-6.1 Sol** review found real exporter, serializer, restoration,
  geometry and raw-anchor defects. Fixes were executed and independently
  checked. See `review.md`; do not relabel this as cross-model review.

## Executed evidence

- `python -m unittest discover -s verification/issue-426-machinery-kit -p test_*.py`:
  30 tests passed.
- `python -m unittest discover -s verification/issue-424-asset-pipeline -p test_asset_pipeline.py`:
  40 tests passed.
- `python scripts/asset_pipeline.py verify`: 895 exports, 5,320,495 bytes verified.
- `.\gradlew.bat build --console=plain`: **BUILD SUCCESSFUL in 9m 48s**, including
  format, source/bytecode architecture, pin, lifecycle, force and asset gates.
  The fractional mass-centre nozzle regression executed successfully in the
  18-test `ThrusterPlumeGeometryTest` suite. The log and XML are preserved in
  `evidence/verification/`. This build preceded the latest unfinished burn
  harness edits; it does not prove that temporary harness compiles or runs.
- Four successful alternating baseline/candidate GPU audits on an NVIDIA
  GeForce RTX 4070 Laptop GPU; receipts and comparison images are committed
  under `evidence/hardware/`. Read `performance.md` for exact figures and limits:
  callback timing is not GPU duration and no performance improvement is claimed.
- Cosco live capture completed: 41,250 physical machinery cells; close view
  13,411 loaded cells and 5,565 frustum candidates. Three original images and
  receipts are in `evidence/cosco/`. The distant image is outside client load
  range and is not evidence of a rendered whole Cosco.
- Endeavour attempt `20261009T184514Z-997fa3ae` produced all 153 item/world,
  facing and condition matrix images, then **FAILED** at the mandatory live
  burn. Original images and failed-run receipts are preserved under
  `evidence/endeavour-partial/`. There is no successful 154-shot/DONE run.

## Remaining work, in order

1. Read `VISION.md`, its linked architecture/technology documents, `AGENTS.md`,
   the issue, `acceptance.md`, `README.md`, `review.md` and `performance.md`.
   Reuse this branch; inspect changes to main before integrating.
2. Finish and independently review the latest temporary
   `MachineryKitCapture.java.txt` burn selection. Its latest edits have not been
   compiled or run. The old run demanded a particular weak rack thruster, but
   the production projector legitimately publishes only the twelve brightest
   actuators. The new harness selects a real decoded +Z actuator and verifies
   its physical component and backing block on the authoritative server.
   It currently excludes centres already burning before Helm forward; that
   may reject a valid nozzle doing trim thrust. Prove freshness/current forward
   allocation or changed magnitude without requiring a brand-new centre.
   Do not fabricate a packet, increase the cap or disable other actuators.
3. Keep the framebuffer fix: observe an unfaded actual production sample,
   wait for a later completed **main** world render on the main GL framebuffer
   after production plume drawing, revalidate, then capture. Exclude secondary
   passes. Photograph the real physical nozzle with its 0.55 m emission offset.
   Sending emergency stop is not proof the server applied it.
4. Run the entire capture, not just a cropped burn:

   ```text
   python verification/issue-426-machinery-kit/capture.py --profile endeavour --expect-renderer "NVIDIA GeForce RTX 4070 Laptop GPU"
   ```

   Require all 154 distinct shots and `MACHINERYKIT DONE`. Independently inspect
   burn markers, the original image, all receipt paths/bytes and staged source
   hash; publish a successful complete run under `evidence/endeavour/`.
   Update Endeavour physical/loaded/frustum counts from that receipt.
5. Rerun `.\gradlew.bat build --console=plain` after the capture restores its
   temporary sources. Ensure the final mod JAR contains no injected capture
   classes. Do not delete `build/` blindly: it contains uncommitted diagnostic
   runs, security tools, the baseline checkout and reproduction logs.
6. Run normal PR CI and the full Linux baseline. The branch adds an optional
   serial dispatch to the existing workflow/concurrency group:

   ```text
   gh workflow run ci.yml --repo K2-Rocket-Apps/voidcraft-prime --ref codex/issue-426-machinery-kit -f extended_runtime_checks=true
   ```

   Confirm the dispatch actually uses this branch. Existing jobs cover build,
   dedicated server/client and shield-boundary TNT. The optional job adds
   `./gradlew capitalScenarioTest --no-daemon --console=plain`,
   `bash ./scripts/world-block-weapons-smoke.sh`,
   `bash ./scripts/space-content-smoke.sh`,
   `bash ./scripts/torpedo-cascade-smoke.sh`, and
   `VOIDCRAFT_LIVE_GATE_EXPERIMENTS=1 bash ./scripts/gate-failure-experiments.sh`.
   Preserve reports and require actual success. Do not run untrusted fork code
   or change `voidcraft-prime-shared-runner` to bypass its shared capacity.
7. Reconcile every issue criterion and acceptance/review record with executed
   evidence. Scoped security results and unpatched upstream residuals are in
   `security-review.md`; no full-history or full-runtime-graph clean claim was
   made. Do not rewrite dependency locks, verification metadata or pins outside
   their approved update flow. Obtain independent Sol review of later fixes
   and execute their regressions before further pushes.
8. The present owner instruction is **do not merge**. Leave the draft PR and
   issue open until another agent has completed the work and the owner has
   authorized integration. Only then merge to main, verify the main/release
   results and close #426 when every criterion is truly complete.

The latest full build had finished and no Java/Python capture process or live
subagent remained at pause. No further capture, CI dispatch or implementation
was started during the handoff.
