# Halcyon comparison 2 implementation plan

> **For agentic workers:** Use superpowers:executing-plans inline. The owner permits one review agent,
> already used; no further implementation agents.

**Goal:** Preserve the first six-ship scenario and add six distinct mouse-control experiments.
**Architecture:** Per-chair choices feed existing FlightStick, server Helm, allocator and real thrusters.
**Tech Stack:** Java 17, Minecraft Fabric, JOML, JUnit and the existing Python/XTest live harness.
**Spec:** [Comparison 2 design](../../halcyon-flight-comparison-2.md).

## Constraints and review focus

No boost, copied assets/code, direct physics mutation, renumbered old styles or changed normal default.
Check saved chair IDs, same fit, GUI cancellation, held-clutch transitions, and generated steering versus
fresh physical input during autopilot handoff. Retain previous incomplete results as incomplete.

## Tasks

- [x] Extend `PilotControlStyle` with IDs 7–12; parameterize `HalcyonFlightScenario` with set 1/2.
  Register both in `ScenarioCatalog`; board 1..6 resolves through that active scenario's style list.
  Extend `HalcyonFlightScenarioTest` to run both sets, exactly six equal ships each, original IDs unchanged,
  independent chair settings and return-before-delete cleanup. Expand `CommandSeatBlock.FLIGHT_STYLE` to 12.
- [x] Add `ExperimentalSteering` in `voidcraft-client` with pure mouse event/sample/reset/preview contracts.
  Test Spring decay, Yoke axis remapping, Banked turn/neutral/manual override, Strafe clutch separation,
  one-step-per-gesture quantization, Course preview versus release, invalid samples and lifecycle reset.
  Keep output as bounded rotation plus strafe axes; target quaternions never write ship pose.
- [x] Integrate in `FighterFlightInput`, including one configurable clutch, correct physical takeover keys,
  orientation lookup for attitude modes and HUD instructions/preview. Reuse all common camera/system controls.
- [ ] Run focused scenario/client math/assist/input/assets tests, client compile, format and architecture.
  Commit implementation, update #437/#308 and PR #541. Resolve current develop changes after the live run.
- [ ] Extend the real comparison harness to run set 2 with behavior-specific assertions, not reused yaw
  assumptions. Test the existing set and Lumen handoff too, then full build and retain concise evidence.
  Review results/screenshots, update docs/PR and leave unmerged.
