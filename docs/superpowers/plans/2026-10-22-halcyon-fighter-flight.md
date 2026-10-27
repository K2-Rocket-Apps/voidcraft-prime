# Halcyon Fighter Flight Implementation Plan

> Execute with superpowers:executing-plans; independent bounded tasks may use parallel agents.

**Goal:** Enjoyable held-input mouse flight from the existing Halcyon chair, through physical thrusters.
**Architecture:** Preserve the seat/station/Helm/allocator/VS chain and a separate legacy capital mode.
**Tech Stack:** Java 17, Fabric/Minecraft 1.20.1, pinned Valkyrien Skies, Gradle/JUnit.
**Spec:** ../../decisions/0140-halcyon-fighter-flight.md

## Global constraints

- No client physics authority, proprietary code/assets, new issue, gimbal bypass or dependency upgrade.
- #437 owns input/assist slice; #308 camera; #283 throttle; #439 -> #440 -> #441 vector roadmap.
- Keep original capital semantics and lifecycle/authority checks. No merge.

## Review focus

- Held input during UI/focus/lease loss must never resume stale demand.
- Duplicate Minecraft bindings must work seated without breaking walking/inventory after exit.
- Rolled and vertically pointed ships must retain coherent mouse/camera axes.
- Braking at zero throttle or with starvation/damage must reflect available real actuators.
- Transient network loss must expire stick state without bypassing station permissions.

## Task 1: Server input and independent physical assists

Files: contract/seat SeatCommand and SeatCodec; model/helm AssistFlags and FlightController;
domain/helm HelmSystem lifecycle; adapter-fabric/seat SeatService; corresponding tests.
Interface: FlightStick(Stick stick, boolean stabilization, boolean velocityDamping, boolean brake).

- [x] Write/run failing codec, assist combination and stale-input/lifecycle tests.
- [x] Add bounded flag command, preserve legacy decoder semantics and intent constructors.
- [x] Implement assist contributions and server expiry/coalescing through the existing station path.
- [x] Run focused suites and inspect results; document any runtime blocker.

## Task 2: Fighter input and camera

Files: client/seat FighterMouse and tests; adapter-fabric-client/seat fighter bindings/settings;
SeatInput, SeatChaseView, EntityTurnGravityMixin; client/helm ChaseCamera and tests; lang resources.
Consumes Task 1 FlightStick. Mouse deltas are consumed once per tick; no render-frame packets.

- [x] Write/run failing mouse accumulation/reset/sign/bounds and chase geometry tests.
- [x] Implement persisted preferences, rebindable keys, focus/lease clearing and heartbeat.
- [x] Intercept player turn for steering; Alt handles look, camera resets without steering jump.
- [x] Add mode/assist feedback and user documentation, run focused client suites.

## Task 3: Halcyon physical envelope

Files: bootstrap/scenario HalcyonHull; HalcyonHullTest and SoloScenarioIntegrationTest; docs/halcyon.md.

- [x] Measure baseline force/torque authority and add meaningful physical integration assertions.
- [x] Refit existing powered components only where needed for controllable axes and braking.
- [x] Verify power connectivity, full-axis signs, damage/starvation and capital invariance.

## Task 4: Runtime, evidence and review

Files: verification/halcyon-fighter-flight harness and evidence; existing issues #437/#308; docs.

- [ ] Run ./gradlew build, checkFormat, checkArchitectureSources, checkArchitectureBytecode.
- [ ] Run actual Halcyon through mouse, camera, translation, roll, braking/coast, exit and safety beats.
- [ ] Run dedicated/two-client checks; preserve logs and screenshots and label omissions.
- [ ] Obtain independent review, fix material findings, rerun relevant checks.
- [ ] Commit coherent changes, push feature branch and open PR targeting develop, no auto-merge.
