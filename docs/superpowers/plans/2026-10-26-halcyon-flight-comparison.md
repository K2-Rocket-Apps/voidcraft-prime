# Halcyon Flight Comparison Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans inline. The owner authorized one code-review
> agent only; do not delegate implementation or create additional agents.

**Goal:** Six real, identical Halcyons in a new scenario, each demonstrating a different control style.

**Architecture:** Store the style on the existing Conn chair and replicate it with normal block state.
Translate local input and replicated orientation into the existing FlightStick. Reuse the production
scenario, Helm, allocator and physics without new forces, packets or save-codec fields.

**Tech Stack:** Java 17, Fabric/Minecraft 1.20.1, existing JOML client math and Valkyrien Skies adapter.

**Spec:** [Owner request/design](../../halcyon-flight-comparison.md).

## Global constraints

Six ships: Mouse Helm, Direct Mouselook, Drone Assist, Keyboard Helm, Aim-and-follow and Acro Drift.
The first four are supplied concepts; the last two are explicitly requested original alternatives.
Default Halcyon stays Method #2/no auto-level. Boost is documentation-only. No new GitHub issues.
Same 691 blocks/22 standard engines/four reactors; real seat authority and physical limits apply.
Never run Gradle while the live harness owns its output directories. Never commit temporary harness hooks.

## Review focus

- GUI/focus loss must clear retained joystick/aim demand before control resumes.
- Moving between chairs must select that chair's own style without retaining the last ship's target.
- Vertical/inverted drone and aim orientations must be finite and deterministic.
- Keyboard free cursor must not steal normal GUI, seat exit, weapon clicks or subsequent FPS capture.
- Existing worlds without a style property must retain Method #2 and compatible physical capabilities.

### Task 1: Chair setting and six-ship scenario

Files: model `helm/PilotControlStyle.java`; application `scenario/ScenarioStage.java`; adapter-fabric
`seat/CommandSeatBlock.java`, `scenario/FabricScenarioStage.java`; bootstrap
`scenario/HalcyonFlightScenario.java`, `ScenarioCatalog.java`; corresponding fake-stage/scenario tests.

Interfaces: stable style ids 1..6 (`DIRECT_MOUSELOOK` id 2 is default); bounded chair `flight_style`
property plus `flight_comparison=false` on normal chairs; `ScenarioStage.configurePilotChair(DimensionKey, BlockCell, PilotControlStyle)` stages only
that property after the existing blueprint is committed. Refuse a non-chair instead of guessing.

- [x] Test six equal discovered physical fits, distinct settings and cleanup through ScenarioManager.
- [x] Add style property/default and narrow scenario-stage configuration port with real/fake adapters.
- [x] Register `halcyon-flight`, use existing Halcyon builders/keepers, numbered names and spaced pads.
- [x] Add practical access/briefing and HUD style names without replacing system-page number keys.
- [x] Run focused scenario/framework/asset checks and commit the independent scenario slice.

### Task 2: Six bounded steering behaviors

Files: client `seat/ComparisonSteering.java` and tests; adapter-fabric-client
`seat/FighterFlightInput.java`, existing mouse mixin and seat HUD; client language resource.

Interfaces: `ComparisonSteering` consumes style, relative mouse deltas, current normalized ship
orientation, keyboard pitch/yaw/roll and sensitivity; returns bounded pitch/yaw/roll input and
optional virtual-stick/aim offsets for display. Its reset discards all targets and pending deltas.
Existing `FighterMouse` remains Method #2's sampler; all styles use existing FlightStick transport.

- [x] Test virtual-stick retention/recenter, direct next-frame neutral and keyboard mouse isolation.
- [x] Test drone roll recovery/manual override/inversion/vertical reference and no leveling elsewhere.
- [x] Test aim quaternion shortest error, target convergence and resets; Acro default damping off.
- [x] Implement style-specific input, rebindable arrows and reset control, visible offsets/mode hint.
- [x] Keep assist defaults local to a comparison seat so Acro does not overwrite the normal saved preference.
- [ ] Implement keyboard cursor ownership with reliable GUI/exit/mode restoration; test its boundaries.
- [ ] Run focused client/controller/authority/format/architecture checks and commit.

### Task 3: Actual Minecraft, review, final build and handoff

Files: existing flight harness plus a six-ship comparison runner/judge; retained evidence;
`docs/halcyon-flight-verification.md`, owner docs, ADR-0140, README and review record.

- [x] Finish current Method #2 run r13 at source `4ef10417` before editing production source.
  Partial: 143/148; re-entry still failed, so a shorter observation-only diagnostic follows.
- [ ] Run new scenario in a real client/server; visit all six chairs, assert independent styles and real
  response, capture their HUDs, check exit/re-entry and scenario cleanup. Do not claim subjective feel.
- [x] Have the same one authorized reviewer review the concrete added diff; fix and execute regressions.
- [ ] Run `./gradlew build --no-daemon --console=plain` under the local subreaper/JDK17 launcher.
- [ ] Retain exact source/evidence and jar hash; update #437/#308 and PR #530 scope, CI and mergeability.
- [ ] Report controls, how to spawn/test all six, what remains and the unchanged no-merge boundary.

Execution notes: `fd7ddc5c` adds the scenario and six input styles. `b277a527` isolates all comparison
assists (including #2), adds the real-client comparison runner, and corrects stale synthetic sneak after
fighter exit. Focused checks passed in 57 s. The same authorized reviewer found the preference leak;
its regression was observed failing before the correction. Live comparison and full qualification remain pending.
