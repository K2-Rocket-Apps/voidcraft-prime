# Issue #426 independent review

Reviewed on 2026-10-09 by GPT-6.1 Sol in a separate agent context, before any push,
against starting main `9fb8d153a2c11156cd3d958fcf2aae317eedb671` and the issue design.
This was same-family independent review, not cross-model review. The reviewer made
no production edits. This record does not replace the live acceptance evidence.

## Findings fixed and verified

- Export validation accepted null legacy facings and faceless cubes, and treated
  invisible geometry as an occluder. Controlled temporary-source reproductions
  exposed these defects. Subsequent occlusion review also exposed an open-slab
  false rejection and a closed three-cube union false acceptance. Re-execution
  verified that the open outward-only slab is accepted and the enclosed internal
  face is rejected; the exporter suite passes 40 tests.
- The main-engine middle rib crossed the canonical center firing/exhaust path.
  The source ribs were moved outside the centerline. The geometry suite passes
  five tests, including recessed center paths and phaser lens alignment.
- Capture parsing rejected real `SHOT name bytes=... path=...` markers. The
  condition serializer used enum `toString()` instead of the property's serialized
  value. Actual-marker reproduction and a pinned-Java enum execution confirmed
  both defects; parser regression passes, and the helper now uses `Property.getName`.
- Launcher preflight failure removed a pre-existing harness before it had been
  staged. Re-execution of a missing-bootstrap temporary fixture verifies that
  the original harness survives.
- Failure receipt writes could abort the launcher's restoration, leaving the
  injected bootstrap and audit options installed and original screenshots in
  backup. A real temporary child emitted `SHOT` then `FAILED`; only the receipt
  write was forced to raise `OSError`. The fixed version preserves the original
  harness failure and restores the bootstrap, harness, options, screenshots and
  world. The reviewer independently repeated this reproduction and ran all
  25 launcher tests successfully.

The queued same-type backing replacement guard was reviewed separately: exact
ship/cell/upstream-block provenance and current component revision are checked
before projection. The implementing agent's executed reactor-core to generator
regression and `build/machinery-backing-green.log` were inspected. No additional
defect was found in that narrow guard review; the reviewer did not rerun Gradle.

## Idle readiness review

The live-discovered fully charged idle-weapon defect was fixed by a presentation
fallback using the current allocation system's cached index and immutable network
supply summary. It authors no transient demand and never overrides an explicit
attached allocation. Unknown, dirty, ownership-invalid, unsolvable, mismatched or
non-current allocation inputs fail closed. P10 validates the current record and
backing first; attachment and supply lookups are bounded per projected record.
No additional confirmed bug was found. The reviewer inspected the actual green
logs `build/machinery-idle-green.log` (1m 4s) and `build/machinery-idle-final.log`
(18s); no Gradle or client was launched during another live capture.

## Hardware receipt review

The reviewer executed receipt checks for these alternating successful runs only:

- Candidate `20261009T131338Z-f536ba03`
- Baseline `20261009T131813Z-3ed7a3ed`
- Candidate `20261009T132136Z-6dbf22df`
- Baseline `20261009T132458Z-2c3d087c`

All twelve `FRAMES` receipts match their original client logs, all four logs end
in `BLOCKAUDIT DONE`, and all scenes report settled chunk builders. The old
`082528Z` exploratory run is excluded. Settings match: RTX 4070 Laptop GPU,
1280×720, render distance 12, fancy graphics and vsync disabled. Candidate mean
intervals are 0.46–0.55 ms and p95 intervals 0.62–0.92 ms, within the declared
16.67 ms mean / 25 ms p95 budget.

`FRAMES` measures consecutive `WorldRenderEvents.END` wall-clock intervals,
not GPU duration. The pinned Minecraft limiter treats 260 as unlimited, so the
reported cadence is plausible. These settled static scenes contain no active
viewscreen secondary world pass. The measurement supports the static fixture
cadence budget, not active/moving capital-ship performance, GPU timing or
independently counted presented frames. Each scene is sampled for 15 seconds,
twice per tree; competing Windows load is unknown. This is not evidence of a
performance improvement: candidate worst-scene mean is about 0.49 ms versus
baseline 0.45 ms, and measured atlas allocation doubles from 2,793,472 to
5,586,944 bytes including mipmaps.

Those four historical host receipts record paths/settings/time but no source
hashes. The updated launcher now records staged-harness SHA-256, asset-index
SHA-256 and Git HEAD where available; this does not retroactively establish the
historical receipts' source identity or identify every uncommitted Java change.

Latest `VIEW_COUNT` and its documentation distinguish physical registry cells,
client-loaded machinery and camera-frustum candidates. Hidden cells may be
included; occlusion and GPU draw counts are explicitly unmeasured. The capture
wrapper requires all three current Cosco view names and explicitly selects
`coscoCountOnly=false` for Endeavour.

## Independently executed final Python checks

```text
python -m unittest discover -s verification/issue-426-machinery-kit -p test_client_evidence.py
25 tests: OK
python -m unittest discover -s verification/issue-426-machinery-kit -p test_machinery_kit.py
5 tests: OK
python -m unittest discover -s verification/issue-424-asset-pipeline -p test_asset_pipeline.py
40 tests: OK
python scripts/asset_pipeline.py verify
PASS: verify 895 files, 5320495 bytes
```

No confirmed review finding remains open in the reviewed scope. Final live
photographs, ship counts, full-build results and Linux/server acceptance remain
the implementing controller's evidence responsibilities and are not claimed by
this review record.

## Final Cosco receipt check

Independently executed the production launcher's marker validation and the
capture wrapper's three required Cosco names against run
`20261009T140254Z-2633fe8c`. All three PNGs are 1280×720, match their logged byte
counts and are byte-identical to the copies in `evidence/cosco`; copied host and
shot receipts also match. The current asset-index SHA-256 matches the recorded
provenance. The run reports 41,250 physical component cells; the nearby view has
13,579 client-loaded machinery cells and 1,749 frustum candidates, and the close
view has 13,411 / 5,565. These are candidate counts, not occlusion-tested draws.

All three images were inspected. The distant `10-cosco-whole-ship` image is
sky-only: its receipt explicitly reports zero loaded machinery / zero frustum
candidates and `qualification=outside-client-load-range`. The nearby and close
images show portions of the actual hull. This run supports inventory and those
two camera candidate counts; it does not supply a visible whole-hull photograph.
The latest capture README states that limitation honestly.

## Stable plume origin and burn review

Review found a production blocker in the first stable-origin implementation:
`ThrusterPlumeAnchors.origin` called the relative sample-position quantizer on
the raw shipyard anchor. Independently executed JShell 17 against the compiled
model with `(-28700000.21,128.21,12300000.21)`; it threw the relative ±8,191.75 m
range exception. The implementation now uses separately bounded raw-anchor
snapping. Independently executed the compiled model/replication/client classes
again with JShell: raw snapping, unchanged origin after a mass-anchor edit,
engine-identity replacement, exact raw/relative reconstruction, retained client
origin and replacement reset all pass.

The final protocol uses version 1 and a 20-byte header: version, ship id,
quarter-grid X/Z int32 and Y int16 origin, and sample count. X/Z are bounded to
±30,000,000 m and Y to ±8,191.75 m; payload construction rejects off-grid
origins. Header-length/version/coordinate checks precede sample reads; malformed
origins, unknown versions and trailing bytes are drained. Each sample remains
11 bytes and the caps/cadence/exhaust sign remain unchanged. The implementation's
first 34-byte version exceeded the existing conservative bandwidth gate; the
compact final version measures 179 framed bytes for a full publication and
4.1953125 KiB/s for six ships at 4 Hz, below the unchanged 4.2 KiB/s gate.

The reviewer read the final producer/codec/client/render/audio/lifecycle changes
and tests. Stable origins are keyed by full handle and engine identity, kept
across mass edits and removed on retirement/staleness. Client fading state keeps
its publication origin; origin replacement clears old fades and stops only that
ship's audio. Rendering/audio translate a safely owned current raw matrix once
by the retained origin; interest reconstructs raw points before the Ship API
world conversion. No further confirmed production blocker was found.

Inspected `build/plume-anchor-final.log`: BUILD SUCCESSFUL in 56s with format and
both architecture checks clean. Independently parsed the generated test XML:
71 root tests plus 29 replication tests, zero failures/errors. Those Gradle tests
were executed by the implementer; the reviewer did not rerun Gradle while live
capture was active.

Burn harness review also found that immediate screenshot capture from
END_CLIENT_TICK could precede rendering the newly decoded plume. The fixed
source observes an exact unfaded production sample, waits for a completed main
world END pass on the actual main GL framebuffer after the shipped plume draw
stage, then revalidates before grabbing the image. Secondary passes are excluded.
Source review found no further issue; final live receipt/image execution remains
required. The wrapper was independently executed to assert 154 distinct required
Endeavour shot names including the burn. Physical north-exhaust/+Z-thrust discovery,
real Helm input, decoded retained origin and renderer's 0.55 m nozzle offset are
checked. Emergency-stop commands are sent on success/failure; a command send
alone is not an acknowledgment that the server applied the stop.

The optional serial CI job was independently parsed and checked for its manual
dispatch flag, shield-TNT dependency, existing concurrency group, event-default
checkout and retained reports. The final seeded-defect step additionally sets
`VOIDCRAFT_LIVE_GATE_EXPERIMENTS=1` for the two live torpedo defect experiments;
it remains inside the same serial job and introduces no fork execution path.

The subsequent actual Endeavour run `20261009T183542Z-29635022` failed at the
lift-engine north nozzle helper: its relative sample used the unsnapped current
mass anchor, introducing quarter-grid quantization drift. The failure log was
independently inspected. The helper now uses production `snapAnchor`, `relative`
and `anchoredTransform`; the actual burn path continues to use the real decoded
packet's retained anchor. Independently executed the fractional-center regression
math with compiled production classes and JOML in JShell 17: the old helper has
0.142723509 m drift, while all six force axes under rotation/translation produce
the exact 0.55 m roots within 1e-7 m. The newly added JUnit regression still
was executed successfully by the full build (9m 48s); its 18-test suite has zero
failures/errors. Final capture receipt/image qualification remains pending.

The owner paused implementation on 2026-10-10 and requested preservation in an
unmerged draft PR. The latest burn harness selection edits are unfinished and
have not received final independent review or live execution. `HANDOFF.md`
records the exact remaining work. Earlier production review and executed fixes
do not qualify this unfinished harness or the missing final framebuffer image.


On 2026-10-11 the owner resumed Issue #426. The later owner instruction requires
hands-on Minecraft laptop review and explicit approval before merge; the earlier
pause above remains a historical record. The main intersection review found only
AGENTS.md, gradle/format.gradle and VoidcraftBootstrap.java overlapping since the
starting main. Integrated bootstrap preserves P5 allocation tracking, P10
projection, and lifecycle wiring. The duplicate machinery ADR-0113 was reported
and is now numbered ADR-0115; main's published space-dimension ADR remains 0113.

Independently reviewed the narrow fake-host display fixture correction and ran:
`python -m unittest discover -s verification/issue-426-machinery-kit -p test_client_evidence.py`
(native Windows: 25 tests, 14.686 s, OK). Also loaded that same test module with
importlib and ran its full unittest suite after wrapping only
`client_evidence._check_display(display, platform_name, environ)` to call the
original function with platform_name='Linux'. The real child-process launch and
cleanup backends remained native Windows. This Linux display-validation
simulation ran 25 tests, 15.799 s, OK. Positive fake-host fixtures explicitly
supply DISPLAY=:voidcraft-test; the negative Linux test still supplies environ={}
and verifies rejection before child launch. Production headless validation is
unchanged. This simulation is not execution of Linux process cleanup or a real
Minecraft capture.

The current burn harness source selects from the actual decoded cap-12 plume
store, validates PHYSICAL exact centre/type/facing/backing, and matches the record
to a positive-Z allocation in a solution newer than the pre-Helm server tick with
positive linear Z demand. It retains completed main-world/framebuffer and
secondary-pass guards and next-tick unfaded sample revalidation. No new confirmed
source bug was found. This proves a post-baseline authoritative solution plus an
unfaded received set, not packet-to-solution tick identity. Complete 154-shot
execution, ordered receipts and the original burn image remain pending review;
no capture or acceptance success is claimed by this source/test review.


Independently reviewed the opt-in interactive launcher and review.py on
2026-10-11. Ran `python -m unittest discover -s verification/issue-426-machinery-kit -p test_client_evidence.py`:
27 tests, 11.863 s, OK. The real fake-child tests cover existing-world refusal,
retention of owner world edits and new screenshots, and restoration of original
bootstrap, staged source, options and pre-existing screenshots.

Also executed a separate controlled temporary-tree child reproduction using
that suite's make_child('interactive-review') and run_capture(interactive=True,
timeout=1.0). After its actual REVIEW_READY marker, appended a DONE marker and
waited 1.3 s; the runner and child remained live beyond the startup deadline.
Then wrote owner-input.dat and signalled the fake user's close. The runner exited
normally, preserved the owner world edit and owner-review.png evidence, and
passed the suite's complete managed-state restoration assertion. This verifies
that READY removes the deadline and later DONE does not close an interactive
review. No Minecraft client or Gradle was started by this review.

The safe generated world name is initially nonexistent and the interactive
world never enters the launcher's deletion/backup list. Production defaults
retain automated-capture behavior. REVIEW_READY and clean process exit establish
setup and closure respectively; neither is evidence of the owner's visual
approval. No new confirmed launcher defect was found. Actual laptop review and
explicit owner approval before merge remain required.


Independently reviewed and executed the narrow FileShieldStore atomic-retry fix.
The change retries exactly once, only for AccessDeniedException, using the same
already-written temporary file and ATOMIC_MOVE + REPLACE_EXISTING. It introduces
no target deletion, sleep, non-atomic fallback, or general IOException retry.
Persistent denial keeps the prior valid target and propagates failure before
ShieldPersister can acknowledge the dirty snapshot.

Executed `.\gradlew.bat :voidcraft-persistence:test --tests dev.voidcraft.persistence.shield.FileShieldStoreAtomicRetryTest --console=plain`
(log: build/shield-atomic-independent-review.log): BUILD SUCCESSFUL in 49 s.
Independently parsed its new XML: 4 tests, zero failures/errors, including 1000
actual native decoded saves on Java 17.0.20.1. Tests also prove same-temp reuse,
persistent target/dirty preservation, and no retry for ordinary I/O errors or
unsupported atomic moves. Before that focused run, independently summed the
implementer's completed full persistence XML: 278 tests, zero failures/errors,
and inspected the recorded behavioral RED with two genuine failures.

The exploratory build/issue-426-atomic-replace-probe.log prints a PASS marker
following a JShell AccessDenied exception. That marker is not evidence of 500
completed replacements because later JShell snippets continue after an exception.
The compiled JUnit loop above is the executed replacement proof. No additional
confirmed production bug was found; this targeted result does not replace the
remaining complete native capture and owner review/approval requirements.


Independently verified the interactive-only fullscreen option on 2026-10-11.
Ran the complete launcher unittest module with its actual fake-child scripts
additionally asserting exact staged options bytes: DEFAULT_OPTIONS unchanged for
every automated mode, DEFAULT_OPTIONS + 'fullscreen:true\n' for interactive
review. All 27 tests passed in 5.149 s, including prior-options restoration and
retained owner world/screenshot checks. No Gradle or Minecraft was launched or
interrupted. The harness remains inert after REVIEW_READY; fullscreen setup,
client exit and this test result do not constitute owner approval before merge.
The interrupted partial capture does not establish the required 154-shot matrix.


On 2026-10-11 independently checked the future-launch window-size guard:
createWorld calls GLFW.glfwSetWindowSize(1280,720) only when !REVIEW_WORLD.
Automated capture keeps its fixed size; interactive review keeps fullscreen
configuration without that resize. Phase.DONE still returns before any camera
or tick-script action. This guard received source review only, not native-client
execution. Ran `python -m unittest discover -s verification/issue-426-machinery-kit -p test_*.py`:
32 tests, 7.617 s, OK. No Minecraft, Gradle, camera or world control was used.

Read the actual ongoing interactive receipt under
build/reports/issue-426-machinery-kit/review/capture-issue426-20261011T043216Z-eb329372.
It records world machinery-kit-review-20261011T043216Z-a29e364a, NVIDIA GeForce
RTX 4070 Laptop GPU/PCIe/SSE2, Java 17.0.20.1 and REVIEW_READY ship=1,
engineShip=4, registered=51. The staged Java bytes independently match receipt
SHA256 9296f2e933ce5ac17b770f9f71f8c45d179880de303e05fe1962f31dffb934ec.
That running staged source lacks the newly reviewed resize guard, so its readiness
cannot qualify native execution of the future guard. The asset index receipt
SHA256 is 02f2af8bb594ca51eb175543ee288a43f74ce9ed93a5232249fd19f8ea8127f0.
Readiness is setup evidence, not visual approval. The full 154-shot capture,
post-restoration full build, remaining CI results and explicit owner approval
before merge remain outstanding.


For the Linux CI portability failure, this reviewer implemented a narrow test-only
fix at the parent's request; that fix requires a different separate-context
review before push. Production process helpers were unchanged. Reproduced both
reported STARTUPINFO errors with an adapter subprocess proxy denying Windows-only
attributes, then supplied explicit Windows API doubles in the two Windows-branch
tests. The argument-vector test still launches a real host child and verifies
shell=False plus the simulated startup flags, without sending fake Windows
startup objects to the host process backend.

Executed `python -m unittest discover -s verification/issue-426-machinery-kit -p test_client_evidence.py`:
27 tests, 4.549 s, OK. Re-executed both formerly failing tests with the adapter
subprocess proxy denying all Windows-only startup/creation/priority/control
attributes: 2 tests, 0.044 s, OK, including the real child process. The same proxy
before the fix produced exactly two STARTUPINFO errors. `git diff --check` on the
changed test file passed. This targeted absence simulation is not a native Linux
suite result; CI rerun remains required. No Gradle or Minecraft interaction occurred.

Independent separate-context review of the Linux CI test portability fix (2026-10-11):
reviewed the explicit Windows API doubles, host-backend real-process launch, assertion
coverage and context-manager restoration. No new blockers found; no issue invented
for the review bar. Production `scripts/client_evidence.py` is unchanged.
Executed `python -m unittest discover -s verification/issue-426-machinery-kit -p test_client_evidence.py`:
27 tests, 4.527 s, OK. An independently constructed subprocess proxy with all
Windows startup/creation/priority/control attributes absent passed the two affected
tests in 0.055 s. A real host child (PID 36244) exited zero; all injected Windows
attributes and the Popen double were removed afterward. A Linux host with no DISPLAY
still raises the live-display error. Logs: `build/issue-426-linux-portability-independent-suite.log`
and `build/issue-426-linux-portability-independent-absence.log`. This is a missing-API
simulation on Windows, not a native Linux result; the Linux CI rerun remains required.
No Gradle, Minecraft, commit or push occurred.
