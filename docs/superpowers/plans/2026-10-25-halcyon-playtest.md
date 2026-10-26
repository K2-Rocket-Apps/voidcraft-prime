# Halcyon Playtest Revision Implementation Plan

> Execute inline with superpowers:executing-plans; one bounded camera worker and one final independent review.

**Goal:** Responsive solo flight with an exterior FPV view and a selectable chair camera hologram.
**Architecture:** Existing seat/Helm/allocator/VS physics, existing virtual camera and shared secondary renderer.
**Tech Stack:** Java 17, Minecraft 1.20.1, Fabric, pinned Valkyrien Skies, Gradle/JUnit.
**Spec:** ../specs/2026-10-25-halcyon-playtest-design.md

## Global constraints

- #437 owns input and chair controls; #308 owns camera qualification; #283 and #439–#441 keep their scope.
- No player relocation, fake forces, extra camera entity, parallel render pool or new issues.
- Preserve capital defaults and old saves. No automatic merge.

## Review focus

- Fast mouse swipes, low/high frame rates and pending motion on focus loss.
- Optical pitch through vertical and full inversion, with no world-up snap.
- FPV collision fallback and seat exit restoring the prior camera.
- Secondary rendering cannot overwrite HUD state, recurse, exceed the shared pool or reveal new contacts.
- Physical torque limits, damage and power loss still determine the achievable response.

## Task 1: Exterior FPV and chair camera hologram

Files: SeatChaseView, HelmFlightView, FighterFlightInput/SeatInput, SeatHoloRenderer/SeatScreenHud,
viewscreen renderer/scheduler and pure camera geometry; related tests and language keys.

- [x] Add failing geometry/state tests for full pitch loop, roll, clearance and mode fallback.
- [x] Implement a separate rebindable exterior-FPV toggle, keeping V chase and all lifecycle resets.
- [x] Retain the chair holograms in resolved exterior FPV without enabling duplicate gravity transforms.
- [x] Add a selectable local exterior feed to FLIGHT using the existing shared rendering budget/pool.
- [x] Verify secondary-pass isolation and clear unsupported/unavailable states; no invented LIVE state.
- [x] Run focused tests, client compilation and format checks; record results and commit.

## Task 2: Mouse and physical response

Files: FighterMouse/FighterFlightInput, FlightController and intent/profile boundary as necessary,
Halcyon fit tests and optional configuration correction, persistence codec if stored shapes change.

- [ ] Incorporate the owner's next mouse/inverted-flight feedback into the spec before dependent behavior changes.
- [x] Reproduce slow-turn behavior and mouse timing mismatch with meaningful failing tests.
- [x] Implement the chosen bounded response through the existing server controller and real allocator.
- [x] Verify frame-rate independence, release behavior, loop/inversion, capital invariance and migration.
- [x] Measure the physical Halcyon response; adjust only its fit if available torque is insufficient.

## Task 3: Live qualification, review and PR

- [x] Extend real-client input/camera checks for FPV/hologram switching, full loops and revised stopping.
- [ ] Run the actual two-client Halcyon and retain logs/screenshots with precise source provenance.
- [ ] Run the full build, independent review and necessary corrections; update #437/#308 without closing gaps.
- [ ] Rewrite PR #530 around final behavior, push and report remaining scope. Do not merge.

## Execution record, 2026-10-26

Camera implementation is committed as `946600db`; handling, migration, physical refit and revised
verification are committed as `09aeec19`. The focused regression command in
`docs/halcyon-flight-verification.md` passed. Neutral auto-level is deliberately pending the owner's
answer; elapsed mouse timing and the confirmed slow-turn cap were independent fixes.

The first revised live run (r8) passed full physical inversion and FPV/HUD rendering but had ten
failing assertions. The local image's pose was queried using the bridge viewer namespace, so feed
images rendered while the measurement returned no pose. A quick release/retake tap was also lost
between ticks; a failing test preceded the queued-press fix. Feed tests now brake between angles
instead of continuously accelerating through all five. The repeat r9 uses a clean `09aeec19` source.

The requested final separate-context review did not execute: the agent tool returned a usage limit.
Earlier reviews qualify the baseline only. Do not check the final review or mark #530 ready on their
strength. #437/#308 remain open; no new issue and no merge.
