# Artificial-gravity F5, issue #742

The old F5 limitation is documented in ADR-0079; this is an extension, not a regression repair.

## Root cause

`CrewGravityClient.camera` rejected detached views. Vanilla consequently interpolated a world-upright camera
from the simulated entity's base, which lies one world eye-height below the ship-relative eye, not at the actual
deck feet. A yaw/pitch-only player renderer also discarded the ship's roll and used that same wrong base.
Removing the detached guard alone would put the camera inside the avatar and still leave its model wrong.

## Implementation

The normal first-person pose is extracted without side effects as `heldCamera` (the same boundary PR #735 adds
for targeting). Perspective selection never changes that interaction pose. Rear F5 puts a four-block boom behind
the held look; front F5 first adds 180 degrees to local yaw and negates local pitch. Both compose the ship's render
quaternion afterward. The existing `GameRendererGravityMixin` then multiplies the local view by inverse ship
rotation and republishes the inverse view for the sky and particles, for either F5 direction as for first person.

The boom sweeps the real near-plane clearance volume against visual shapes through `VsChaseCameraCollision`,
including the carrying hull, other loaded ships and static world. Collision retracts immediately; no exterior
anchor is used because an F5 player may be inside the carrying hull. A clear segment restores the ordinary
four-block distance. This is camera-only geometry, not player collision. (The class is `ChaseCameraCollision` in
`voidcraft-adapter-fabric-client` now; the captures here are of the older one.)

`LevelRendererGravityAvatarMixin` scopes just the local player's main-world draw. Inside vanilla's pushed living
model stack the base is corrected to interpolated render-transform feet and the ship quaternion is applied before
vanilla body yaw. Renderer-only angle expressions supply local yaw and pitch, including armor/held-item layers.
The dispatcher crouch offset is rotated to deck up. No entity position or rotation field is changed. World shadows,
fire and debug hitboxes remain vanilla. Inventory previews and remote players never enter this scope.

The latest server membership word gates presentation, so release does not wait for another travel tick. Existing
`holds`, simulation, physics, server movement and membership evaluation are unchanged. Helm/seated chase resolves
first and retains its later mounted-camera repair hook. Secondary render passes cannot enter the avatar scope.

## Reproduction

Run no other Gradle operation in the checkout while either client runner is active:

```powershell
.\gradlew.bat :test --tests '*ShipSpace*Test' --tests '*HeldPlayerModelPointTest' --tests '*GravityCameraCollisionTest' --tests '*ChaseCamera*Test' --tests '*FighterChaseCameraTest' --tests '*SeatCamera*Test' --tests '*PhaserHoldTest' --tests '*ObfuscationInventoryTest'
.\gradlew.bat checkArchitectureSources checkArchitectureBytecode checkFormat
python scripts/gravity-f5-smoke.py --prepare --out build/reports/gravity-f5/final
python scripts/gravity-f5-smoke.py --physical-only --out build/reports/gravity-f5/physical
Copy-Item build/gravity-launch.json build/camera-launch.json
python scripts/helm-camera-smoke.py --out build/reports/gravity-f5/chase
.\gradlew.bat build --continue --console=plain --max-workers=2
```

The F5 runner builds and launches actual Minecraft 1.20.1 with the pinned dependencies, an isolated integrated
world and a hidden native OpenGL window on Windows (Linux requires DISPLAY). It temporarily compiles its entrypoint
and an observer mixin into generated output and restores the metadata/classes on exit; neither ships with the mod.
The temporary Windows init script adds the already locked and checksum-verified Linux epoll artifact, without
changing dependency locks or disabling verification.

The production Endeavour and her real powered generators establish gravity. A temporary open deck makes the
avatar visible. Server operator teleports stage level, 90-degree roll, inversion, pitch and combined attitudes.
One group translates the static hull to exercise moving render transforms. The final group releases the ship
to real physics with 20 m/s commanded velocity and requires measured motion; it is restaged for each perspective.
This is not a high-speed flight-envelope qualification. All three perspectives are photographed at every group.
Removing and replacing her real generators tests loss/reactivation; real red walls check shortened booms.
The observer reads the actual player-model matrix before animation: its up and feet must agree with the ship
render frame in camera space. Screenshots are raw client framebuffer captures, not generated illustrations.

## Executed evidence

The initial focused run executed 24 tests with zero failures; the final pre-rebase selection (including phaser
and model-point tests) executed 38 with zero failures. Source and bytecode architecture checks passed.
The initial format gate exposed checkout CRLF endings; local text was normalized before rerunning. The first
test command used unqualified `test`, which applied its filter to subprojects with no matching tests; use `:test`.
The new geometry tests failed compilation before the view helpers existed.

`python scripts/gravity-f5-smoke.py --prepare --out build/reports/gravity-f5/rebased-2` completed **36/36 actual
Minecraft stages** on 2026-11-26, with an NVIDIA GeForce RTX 4070 Laptop GPU. Production code was `04412ac12`;
the observer/runner had the documented fixes later committed in `b13a205ec`. Every stage captured a raw framebuffer.
The main camera, actual published inverse view and actual local-avatar model feet/up passed their assertions.
The crouched armored phaser stage additionally matched the actually posed muzzle with the independent beam-origin
calculation outside the render scope. Loss/reactivation used the ship's real generators. A separate direct packet
handler check verified release before another movement tick, and an auxiliary Camera.setup preserved the main pose.

The [raw witness](evidence/static-witness.txt), [runner report](evidence/static-report.txt) and unedited PNGs live
under `evidence/`. This table maps the stage numbers to the fixture; each group is rear F5, front F5, first person:

| Stages | Fixture |
|---|---|
| 0–2 | Level; normal mouse turn in first person |
| 3–5 | 90-degree roll |
| 6–8 | 180-degree inversion |
| 9–11 | 48-degree pitch |
| 12–14 | 35-degree pitch and 70-degree roll |
| 15–17 | Same combined attitude, kinematic moving transform |
| 18–20 | Generators removed, world-relative fallback |
| 21–23 | Generators restored, 90-degree roll |
| 24–26 | Carrying-hull walls shorten both F5 booms |
| 27–29 | 90-degree pitch |
| 30–32 | 180-degree pitch |
| 33–35 | Combined attitude, ordinary crouch input, armor and held rifle |
| 36–38 | Real physics motion, initially 25-degree pitch and 45-degree roll |

![Inverted ship, rear F5](evidence/f5-6.png)
![Inverted ship, front F5](evidence/f5-7.png)
![Combined attitude, crouch and equipment](evidence/f5-34.png)

`python scripts/gravity-f5-smoke.py --physical-only --out build/reports/gravity-f5/physical-2` then passed
**3/3 real-physics stages**, giving **39 successful perspective/fixture cases** across the two completed runs.
The server released the hull from its static fixture and commanded 20 m/s; measured client kinematics at the
captures were **30.681 m/s rear**, **46.055 m/s front** and **31.720 m/s first person**, including her subsequent
physical acceleration. This checks a moving ship, not an entire high-speed flight envelope. The avatar's actual
draw matrices continued to match her interpolated deck frame. [Physical witness](evidence/physical-witness.txt),
[report](evidence/physical-report.txt), and `f5-36.png` through `f5-38.png` retain the evidence.

All 39 raw PNGs are committed; [screenshots.sha256](evidence/screenshots.sha256) hashes their unedited bytes.
Earlier failed launcher/observer attempts are not counted. An expanded rerun stopped when its observer sampled
an absent hold during generator reactivation; the driver now waits up to 200 ticks for reacquisition before
starting that stage. The completed 36-stage run above includes actual generator loss and reactivation.

### Gradle and CI results

The final targeted selection above passed **48 tests, zero failures/errors/skips**. Its same invocation also
passed `assemble checkArchitectureSources checkArchitectureBytecode verifySelectedPins checkLifecycleEvidence
checkForceEvidence checkFormat --console=plain --max-workers=2` (exit 0). This compiled and packaged the mod;
both architecture gates reported zero violations, and all eight pinned coordinates resolved exactly.
[JUnit-derived summary](evidence/focused-tests.txt), [Gradle output](evidence/gradle-gates.txt).

The full `.\gradlew.bat build --continue --console=plain --max-workers=2` was run and **did not pass**:
the root suite executed 4,553 tests, with 12 failures and 10 skips. Two failures were the new mixins missing from
the obfuscation inventory. `writeObfuscationInventory` added their exact keep rules, and the coverage test now
requires both; all six inventory tests subsequently passed in the 48-test selection. The separate reviewer
confirmed this retained the existing obfuscation posture.

The other ten failures were in unchanged Windows platform cases: `CollisionConfigHolderTest` (symlink creation
privilege), `ArchivesTest` (Unix archive modes), `CredentialStoresTest`, `MacKeychainStoreTest` and
`SecretToolStoreTest` (OS-specific executable paths/backend selection). No camera unit test failed. These cases were
not weakened or skipped to make this branch green. [Full-build extract](evidence/full-build-summary.txt).

Windows asset checks also exposed native newline differences in existing chair and transporter-console
generators; their sources/assets match with canonical LF ([chair proof](evidence/chair-platform.txt),
[console proof](evidence/console-platform.txt)). No geometry or generator was changed. After restoring unchanged
Blockbench sources' LF bytes and adding Git for Windows `usr/bin` to this process's PATH, `checkComputerBlocks`,
`checkTransporterBlocks` and `checkTransporterEffects` passed. Native `checkCommandChairs` and
`checkTransporterConsole` remain platform failures. No successful full-build claim is made.

The initial Linux CI root suite also ran 4,553 tests: its only two test failures were the now-corrected inventory
failures. Its report upload separately failed because GitHub Actions artifact storage was full
([job](https://github.com/K2-Rocket-Apps/voidcraft-prime/actions/runs/45774759768/job/139755700694)). A new-head CI
run is required after this correction, and the storage quota is an external blocker. PR #806 stays draft;
issue #742 remains open. No merge was performed.

`Copy-Item build/gravity-launch.json build/large-hull-launch.json` followed by
`python scripts/large-hull-dedicated-smoke.py --out build/reports/gravity-f5/dedicated-final` passed both
client-free dedicated-server boots: each started, built a production Strake, saved and stopped cleanly. The server
classpath excluded client classes/resources, validating that the new presentation code stays client-only.

The existing `python scripts/helm-camera-smoke.py --out build/reports/gravity-f5/chase-focused-2` passed **8/8**
actual-client camera cases: four Helm chase angles and the same four through the seated mounted-camera hook,
with obstruction by another moving hull, post-mount cache restoration, auxiliary-camera isolation and disconnect
cleanup. [Witness](evidence/chase-witness.txt), [report](evidence/chase-report.txt),
[Helm framebuffer](evidence/helm-chase.png), [seated framebuffer](evidence/seated-chase.png).

Its first run passed all Helm cases but could not activate seated V because the hidden Windows window lacked
logical focus; the fixture now calls `setWindowActive(true)` so the ordinary seat input handler consumes V.
An intervening retry crashed on a Windows `AccessDeniedException` replacing an unrelated reactor save file.
The successful retry used a fresh disposable world; no persistence or chase production code was changed.

## Integration and limitations

Initial base: `develop` at `11c92ade3`. PR #735 was initially inspected at `a1f6fb8`. On resuming on 2026-11-26,
it had merged as `e29081045`; this branch was rebased onto current `develop` at `2bef40a08`. The overlapping
`heldCamera` extraction and client mixin registrations were integrated explicitly. The final diff retains the
merged targeting, server pose validation, deck support and later warp-release safeguards unchanged.

Other clients still render the held player world-upright; mobs and other entities are unchanged. The local torso
follows held yaw directly rather than the world-coordinate body's lag. Water/lava retain ADR-0079's existing
limitations. Vanilla world-space shadows, flame and debug hitbox presentation are not ship-relative. Sodium/Iris,
shader packs and high-speed dedicated-server F5 acceptance require separate named evidence if not run here.
