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
four-block distance. This is camera-only geometry, not player collision.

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
.\gradlew.bat :test --tests '*ShipSpace*Test' --tests '*GravityCameraCollisionTest' --tests '*ChaseCamera*Test' --tests '*FighterChaseCameraTest' --tests '*SeatCamera*Test'
.\gradlew.bat checkArchitectureSources checkArchitectureBytecode checkFormat
python scripts/gravity-f5-smoke.py --prepare --out build/reports/gravity-f5/final
python scripts/helm-camera-smoke.py --prepare --out build/reports/gravity-f5/chase
.\gradlew.bat build --continue --console=plain --max-workers=2
```

The F5 runner builds and launches actual Minecraft 1.20.1 with the pinned dependencies, an isolated integrated
world and a hidden native OpenGL window on Windows (Linux requires DISPLAY). It temporarily compiles its entrypoint
and an observer mixin into generated output and restores the metadata/classes on exit; neither ships with the mod.
The temporary Windows init script adds the already locked and checksum-verified Linux epoll artifact, without
changing dependency locks or disabling verification.

The production Endeavour and her real powered generators establish gravity. A temporary open deck makes the
avatar visible. Server operator teleports stage level, 90-degree roll, inversion, pitch and combined attitudes.
One group translates the static hull to exercise moving render transforms; this is a kinematic fixture, not a
claim of high-speed physical-flight verification. All three perspective modes are photographed at every group.
Removing and replacing her real generators tests loss/reactivation; real red walls check shortened booms.
The observer reads the actual player-model matrix before animation: its up and feet must agree with the ship
render frame in camera space. Screenshots are raw client framebuffer captures, not generated illustrations.

## Evidence status

The initial focused run executed 24 tests with zero failures. Source and bytecode architecture checks passed.
The initial format gate exposed checkout CRLF endings; local text was normalized before rerunning. The first
test command used unqualified `test`, which applied its filter to subprojects with no matching tests; use `:test`.
The new geometry tests failed compilation before the view helpers existed. Final build and live results are
recorded here after execution; no live or full-build completion is claimed yet.

## Integration and limitations

Initial base: `develop` at `11c92ade3`. PR #735 was initially inspected at `a1f6fb8`. On resuming on 2026-11-26,
it had merged as `e29081045`; this branch was rebased onto current `develop` at `2bef40a08`. The overlapping
`heldCamera` extraction and client mixin registrations were integrated explicitly. The final diff retains the
merged targeting, server pose validation, deck support and later warp-release safeguards unchanged.

Other clients still render the held player world-upright; mobs and other entities are unchanged. The local torso
follows held yaw directly rather than the world-coordinate body's lag. Water/lava retain ADR-0079's existing
limitations. Vanilla world-space shadows, flame and debug hitbox presentation are not ship-relative. Sodium/Iris,
shader packs and high-speed dedicated-server F5 acceptance require separate named evidence if not run here.
