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

- [ ] Add failing geometry/state tests for full pitch loop, roll, clearance and mode fallback.
- [ ] Implement a separate rebindable exterior-FPV toggle, keeping V chase and all lifecycle resets.
- [ ] Retain the chair holograms in resolved exterior FPV without enabling duplicate gravity transforms.
- [ ] Add a selectable local exterior feed to FLIGHT using the existing shared rendering budget/pool.
- [ ] Verify secondary-pass isolation and clear unsupported/unavailable states; no invented LIVE state.
- [ ] Run focused tests, client compilation and format checks; record results and commit.

## Task 2: Mouse and physical response

Files: FighterMouse/FighterFlightInput, FlightController and intent/profile boundary as necessary,
Halcyon fit tests and optional configuration correction, persistence codec if stored shapes change.

- [ ] Incorporate the owner's next mouse/inverted-flight feedback into the spec before dependent behavior changes.
- [ ] Reproduce slow-turn behavior and mouse timing mismatch with meaningful failing tests.
- [ ] Implement the chosen bounded response through the existing server controller and real allocator.
- [ ] Verify frame-rate independence, release behavior, loop/inversion, capital invariance and migration.
- [ ] Measure the physical Halcyon response; adjust only its fit if available torque is insufficient.

## Task 3: Live qualification, review and PR

- [ ] Extend real-client input/camera checks for FPV/hologram switching, full loops and revised stopping.
- [ ] Run the actual two-client Halcyon and retain logs/screenshots with precise source provenance.
- [ ] Run the full build, independent review and necessary corrections; update #437/#308 without closing gaps.
- [ ] Rewrite PR #530 around final behavior, push and report remaining scope. Do not merge.
