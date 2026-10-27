# Issue #518: external Helm camera obstruction

Issue: [#518](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/518). Target branch: `develop`.
PR: [#519](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/519).
Camera contract: [ADR-0099](../../docs/decisions/0099-helm-flight-view.md), collision correction.

## Cause and correction

`CameraGravityMixin` and the post-mount `GameRendererSeatChaseMixin` installed an unchecked ideal
chase position after vanilla/VS collision had already finished. That eye could cross another hull
and end in its interior, including AIR inside a hollow ship. Ordinary interior faces/backface
culling then exposed the inside. Disabling only the new collision call reproduces that behavior
with the same hulls and renderer. No mesh, depth state, physics or culling-policy change is needed.

The main camera now sweeps its current near-plane clearance volume from an exterior anchor to its
ideal eye. It checks world blocks and actual visual shapes on loaded same-dimension ships at their
**render** transforms, in double precision. A ship's bound only rejects misses; it is not solid.
The anchor stands outside the carrying hull's expanded bound so retraction cannot enter that hull.
If another solid covers the anchor, the ordinary camera is used instead of an embedded external eye.

Retraction is immediate. Outward recovery uses elapsed time, relative to this frame's anchor;
it never exceeds this frame's collision answer. State resets across views, ships, levels and
disconnect. The final post-mount hook reuses the setup answer. Auxiliary viewscreens do not solve
again or alter the cache.

## Reproducible checks

Run the native camera scripts without concurrent Gradle work. Every run needs a fresh output folder:

```powershell
.\gradlew.bat build --continue --console=plain
python scripts/helm-camera-smoke.py --prepare --out build/reports/helm-camera-final-2
python scripts/helm-camera-smoke.py --negative --out build/reports/helm-camera-negative-final
Copy-Item build/camera-launch.json build/large-hull-launch.json
python scripts/large-hull-dedicated-smoke.py --out build/reports/helm-camera-dedicated
```

The dedicated script reuses the exact exported classpath while removing client classes and client-only
Minecraft. The copied launch JSON is generated build output, not a source or dependency change.
The normal Linux equivalents remain `./gradlew build`, `scripts/dedicated-server-smoke.sh` and
`scripts/client-smoke.sh`. The new camera script also works with a Linux `DISPLAY`.

The geometry tests cover two independently moving/rotating ship frames, relative aft/bow/side/oblique
approaches, actual chase framing, large world and shipyard coordinates, scale, holes and partial shapes,
thin geometry beside the centre ray, initial overlap, zero-length probes, wide-screen near-plane corners,
wall/piston overhangs including their composition, bounded work and repeated-read avoidance.
`ChaseCameraBoomTest` checks immediate safety, monotonic release, reset and equal recovery at 30/144 Hz.

## Live fixture and limits

`CameraWitness.java.txt` is installed only in generated outputs, and removed/restored on exit.
It creates a real production Endeavour and drone, replaces the drone's blocks with a hollow iron hull
on the integrated server thread, and moves both via VS's supported operator teleport command.
The target approaches through the ideal eye independently of its own yaw. The four yaw pairs are
0/0, 90/0, 180/43 and 270/110 degrees, repeated for the Helm and mounted-seat paths.

The witness checks the actual final rendered camera against the target's current model bound,
its equality with the cached resolved pose after the VS mount, and cache isolation after a real
auxiliary `Camera.setup`. It captures eight untouched Minecraft framebuffers and performs a real
disconnect to check cache cleanup. The negative run compiles a temporary class with only the
collision call replaced by `1.0`; it requires the eye to enter the hollow hull in all eight cases.

These are camera fixtures: the Helm menu is locally constructed and the server mounts the fixture
seat directly. They exercise the production rendering hooks, not station permission/lease acquisition
or flight forces. Motion is operator-driven real ship transformation, not an autopilot/physics test.
The live hull pair is Endeavour plus the hollow target, not a newly built million-block Cosco.
There is one real client with an integrated server on separate logical threads, not two remote players.

Runtime: Windows x86-64, JDK 17.0.20.1, NVIDIA GeForce RTX 4070 Laptop GPU/OpenGL, Minecraft 1.20.1
and the committed VS/Loader/API pins. Vanilla rendering, no Sodium/Iris/shader-pack qualification.
The window is hidden, at 854 x 480, render distance 16 and a 30 FPS cap. No frame-rate improvement is claimed.

## Bounded cost and authority

There is one solve per main frame, no new packet/server state, no world write and no physics call.
The sweep clips each ship segment to its expanded model bound, visits DDA neighbours and reads each
candidate shape once. The shared frame budget is 262,144 neighbour considerations; exhaustion refuses
the external eye. The vanilla overhang allowance includes a piston carrying a wall's existing overhang.
No whole-hull scan, new dependency, pin update, persisted state or migration is introduced.

## Independent review

Two separate same-family agent contexts reviewed geometry and integration/lifecycle, respectively.
They found real defects: auxiliary-camera cache pollution, global ship enumeration without a dimension
filter, overhanging wall/piston shapes, insufficient relative-angle tests, and world retention on disconnect.
The fixes have regression coverage and are re-run by execution. This is independent same-family review;
no cross-model review is claimed.
The moving-piston and wall/piston tests failed before their respective allowance corrections:
[`piston-red.txt`](piston-red.txt), [`wall-piston-red.txt`](wall-piston-red.txt).

## Build and test results (Windows, 2026-10-23)

`./gradlew.bat build --continue --console=plain` executed 8,629 tests across the root and nine module
tasks: zero failures, errors or skips. The root task accounts for 3,033 of those tests. See
[`build-tests.txt`](build-tests.txt) for the per-task XML totals. This is not a successful full build:
`checkCommandChairs` compares generated Windows text output byte for byte with four unchanged
`asset.json` files, and `checkFormat` rejects unchanged CRLF verification text/XML files in this Windows
checkout. Earlier attempts also exposed line-ending
comparisons in `checkAssetPipeline` and `checkBridgeScreens`. No unrelated generated asset or baseline
evidence was rewritten. Linux CI remains the clean-checkout full-build check.
Regenerating the chair manifests in a temporary directory confirms that all four equal the committed
files after LF normalization: [`chair-baseline.txt`](chair-baseline.txt).

The broad local run and live evidence describe camera commit `f8b7446e`, based on develop `e06fcfe1`.
Develop then advanced by four unrelated settings/tractor commits to `51bd6ee7`, merged without conflicts.
The camera source is unchanged by that integration. Focused gates are re-run on the integrated branch;
all 30 tests, architecture, packaging, pins and evidence checks passed again
([`integrated.txt`](integrated.txt)). Linux PR CI checks the combined tree.

The final targeted command passed all 30 tests, after the client-thread disconnect correction:

```powershell
.\gradlew.bat :test --tests '*CameraCollisionGeometryTest' --tests '*ChaseCameraCollisionTest' --tests '*ChaseCameraBoomTest' --tests '*FlightViewGeometryTest' --tests '*HelmFlightHudTest' --tests '*ViewscreenWorldCameraTest' checkArchitectureSources checkArchitectureBytecode verifyClientOnlyPackaging verifySelectedPins checkLifecycleEvidence checkForceEvidence --console=plain
```

The repository's `FormatCheck` CLI is also run against all changed Java/documentation directories and
this evidence directory, with zero findings; its report records the exact checked paths.
The literal invocation is in [`format-command.txt`](format-command.txt), with its result in
[`format.txt`](format.txt).
`git diff --check` is clean. No new dependency resolution or verification metadata was written.

## Native results

Committed text logs use LF with trailing whitespace removed. Framebuffers are unmodified.

The final positive run (`python scripts/helm-camera-smoke.py --out build/reports/helm-camera-final-2`)
passed all eight approach phases, auxiliary-camera isolation, the post-mount pose check, real disconnect
cleanup and clean client exit. It captured eight actual framebuffers. The launch was exported with
`--prepare` before this rerun; add that flag when starting from a fresh build.
See [`live-report.txt`](live-report.txt) and [`live-witness.txt`](live-witness.txt).

The client-free dedicated run passed both boots, production Strake construction, saving and clean
shutdown: [`dedicated-report.txt`](dedicated-report.txt). No client class was required on the server.

The final negative control passed all eight phases with `inside=true`, plus disconnect and clean exit:
[`negative-report.txt`](negative-report.txt), [`negative-witness.txt`](negative-witness.txt).
Only the collision call is disabled. It uses the same hulls, rendering and camera hooks as the positive
run, and captures the camera inside the target's hollow iron room:

![Collision-disabled control sees the target hull interior](negative-helm.png)

Untouched positive framebuffers, Helm and mounted-seat view respectively:

![Helm camera retracted in front of the approaching hull](positive-helm.png)
![Mounted-seat camera retracted in front of the approaching hull](positive-seat.png)
