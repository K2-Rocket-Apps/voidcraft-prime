# External Helm camera collision implementation plan

**Goal:** Fix #518 on `develop`: other moving hulls obstruct the final external camera.

**Architecture:** Keep VS enumeration and render transforms in the client adapter. Sweep a near-plane
clearance volume against actual block visual shapes. Start outside the carrying ship's expanded bound,
clamp inward immediately and recover outward by elapsed time. Share the resolved pose between setup
and the post-mount culling hook. Keep ordinary rendering and physics unchanged.

**Tech stack:** Minecraft 1.20.1, VS 2.4.11 public API, JOML, Java 17, JUnit 5.

**Spec:** [Issue #518](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/518).

## Constraints and review focus

- Use render transforms for both moving ships, doubles for world/model coordinates.
- Bound voxel traversal; empty space inside a ship bound is not a solid obstacle.
- Protect the full current near plane, including wide screens and FOV changes.
- Do not retract into the carrying hull; if the exterior anchor itself is obstructed, fall back to
  the normal camera rather than place an external eye in solid geometry.
- Reset recovery across view, level and carrying-ship changes; resolve once per frame.

## Implementation

- [x] Add failing collision tests in `CameraCollisionGeometryTest`: moving/rotating two-ship fixtures,
  large coordinates, actual voxel shapes and holes, initial overlap, near-plane corners and query budget.
- [x] Implement `CameraCollisionGeometry` and `VsChaseCameraCollision` in the VS client adapter.
- [x] Add and run `ChaseCameraBoomTest` for immediate safety, frame-rate-independent release and reset.
- [x] Wire the shared collision-resolved pose into `HelmFlightView`, `CameraGravityMixin` and
  `GameRendererSeatChaseMixin`, preserving normal views and look-at framing.
- [x] Run focused tests, `gradlew.bat build`, client/dedicated runtime checks and independent review.
  Re-run any corrections. Document root cause, evidence and limitations in the issue's verification folder.
- [x] Commit, push and open a PR against `develop` ([#519](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/519)).
  Close #518 only after its required evidence is complete.
