# Halcyon fighter flight verification

The fighter slice belongs to #437 (seat input and assists) and #308 (camera), with the design in
[ADR-0140](decisions/0140-halcyon-fighter-flight.md). #283 still owns throttle/autopilot, and #439–#441
retain the prerequisites for automatic vector-thruster allocation and committed-pose visuals.

## Executed build

On 2026-10-24 (America/Chicago), `./gradlew build --no-daemon --console=plain` passed on production
commit `bd74dee1`, based on develop `59a17eda`, in 9 minutes 32 seconds. The JUnit reports contain
9,076 tests, zero failures/errors and four platform-specific skips. Build includes the format, source
architecture and bytecode architecture gates. Per-module counts are retained in
[`build-tests.json`](../verification/halcyon-fighter-flight/evidence/build-tests.json).

The Linux verification container has two CPUs, 8 GiB RAM and Temurin 17.0.21+9. Its PID 1 is `tail`,
which does not reap orphan processes: the first full run waited indefinitely in the upstream Lumen
process-runner test after its child had already died. A local Linux subreaper launcher corrected the
environment; all ten process-runner tests and then the full unchanged suite passed. No test was disabled
and no production process-runner code was changed for this workaround.

## Current comparison work (2026-10-26 America/Chicago)

The six-style comparison scenario is implemented in the working branch; see
[its controls and owner request](halcyon-flight-comparison.md). Focused scenario, steering, mouse,
preference, binding, framework and asset tests plus client compilation, format and source architecture
checks passed in 41 s. This is not yet a full-build or live qualification of the comparison.

Method #2 r13 at production `4ef10417` passed 143 of 148 checks. The new short-F10 capital-to-fighter
regression passed, as did flight, cameras and powered exit (14 client ticks). Ordinary chair re-entry
still failed after three normal use attempts, so the run stopped before the dead-plant exit checks.
Client `SUCCESS` is only prediction and does not prove admission. The run is partial, not a pass.
A temporary `UsePacketProbe` can observe server use-packet predicates without changing any decision:
`FIGHTER_FLIGHT_USE_PROBE=1 FIGHTER_FLIGHT_DIAG_EXIT=1 scripts/halcyon-fighter-flight-smoke.sh`.
The diagnostic mode is explicitly not the full qualification; both temporary sources/config are restored.

The shorter diagnostic reproduced re-entry failure on an upright, stationary Halcyon. The server's
use-packet predicates showed `pendingTeleport=null`, squared distance 2.21, interaction allowed,
no passenger, alive, and **sneaking=true**. The actual client opened `OrientationScreen`. This isolates
stale synthetic exit sneak state, not distance, physics, power or seat admission. The client now sends
the ordinary vanilla sneak action matching its actual vanilla key at the fighter dismount boundary.
The dedicated live regression will verify this correction; no admission predicate was removed.

## Low-FPS mouse regression

The first complete run passed 105 of 106 checks, including the physical axes, camera, exits and computer
handoff, but failed OS mouse steering. A diagnostic repeat confirmed that all 80 XTest motions were
accepted while Minecraft had mouse capture and `GLFW_CURSOR_DISABLED`; it reproduced the failure.
Minecraft's frame loop runs several catch-up client ticks before its final mouse update. Consuming
the pending delta on the first tick and sending zero on the next let server coalescing erase steering.

The follow-up retains one mouse sample across a frame's tick batch, without changing packet cadence,
server coalescing or physics. A new frame samples pending motion afresh; lifecycle resets clear the
sample immediately. The regression first failed with a neutral second sample and then passed with
the fix. Baseline r7 subsequently passed all 108 checks, including OS mouse steering and the remote
mounted pilot. Its retained evidence is in
[`baseline-r7`](../verification/halcyon-fighter-flight/evidence/baseline-r7); it predates the playtest revisions.

## Owner playtest revisions

The initial functional baseline still felt too slow to the owner. `09aeec19` normalizes mouse samples
by elapsed time and explicitly selects fighter handling in the existing server controller: a 90°/s
rate target, 4/s rate-error gain and 2 rad/s² angular acceleration bound. The 691-block refit supplies
real pitch/yaw/roll authority without changing global engine ratings or capital gains. F4 selects
exterior FPV with holograms, and F12 cycles the chair's FLIGHT camera feed. The later owner contract now explicitly selects no auto-leveling and Method #2 Direct Mouselook.

The focused command passed (43 s, zero source-architecture violations):

```sh
./gradlew :test --tests '*SeatInputTest' --tests '*FighterMouseTest' \
  --tests '*SoloScenarioIntegrationTest' --tests '*HalcyonHullTest' \
  --tests '*SeatCommandIntentTest' --tests '*SeatCamera*Test' \
  --tests '*SeatExteriorCameraTest' --tests '*ViewscreenRenderTargetsTest' \
  :voidcraft-model:test --tests '*FlightControllerTest' \
  :voidcraft-persistence:test --tests '*CrewCodec*Test' \
  compileClientJava checkFormat checkArchitectureSources --no-daemon --console=plain
```

Revised live run r8 passed 120 checks and failed 10. It physically traversed 635° of pitch and
retained FPV/HUD through inversion, but a quick retake tap was lost between client ticks and the
camera measurements mistakenly queried a bridge viewer key for the private local image. The tap
regression failed before the queued-press correction and passed afterward. The image now exposes
its own completed pose. One held-W sample was neutral during a long continuous burn at software
rendering speeds; the server deadman remains unchanged. Camera-angle tests now use separate
acceleration/braking windows. This failed run used `946600db` plus uncommitted handling/fit changes,
not clean `946600db`, and is not final acceptance. Repeat r9 starts from clean `09aeec19`.

## Reproducing the live run

With JDK 17, Xvfb, libX11 and libXtst available, run:

```sh
scripts/halcyon-fighter-flight-smoke.sh
```

Reserve the Gradle build directory for the entire run. It launches a dedicated server and two real
clients: Pilot flies the production Halcyon through its existing chair, while Witness observes the
moving hull and mounted pilot. XTest supplies physical key and mouse events; labelled `boundary-mouse`
beats additionally inject known deltas at Minecraft's normal player-turn boundary. The temporary
observer does not set ship force, velocity or pose. Its source and initializer hook are removed on exit.

The harness retains server inspections, client render observations, screenshots and a failing or passing
judgement under `build/reports/halcyon-fighter-flight/`. The judge requires actual body response as well
as admitted stick demand. The detailed coverage and environment variables are in
[`verification/halcyon-fighter-flight/README.md`](../verification/halcyon-fighter-flight/README.md).

## Review and regression checks

The [independent review record](../verification/halcyon-fighter-flight/REVIEW.md) links each material
finding to its correction and verification.

Independent review found and corrected two server input lifetime hazards: an already-held Take must
not discard a held input's expiry deadline, and a pending neutral followed by a refused navigation
command must not discard the stop. `SeatInputStateTest` exercises those sequences. Bridge readouts
round-trip all seven assist flags, including each of their 128 combinations.

Client review found that switching back to capital while neutral retained fighter assists. The
destination profile now emits its own neutral intent; the live mode checks inspect the authoritative
hover flag. Pure tests cover bounded mouse accumulation, sensitivity persistence, chase/orbit/zoom
geometry and rolled camera quaternion conventions. A later integration review found inherited camera
state on a direct seat transition; identity changes now reset it. Capital mode waits for all held axis
keys to be released after a profile switch, including opposing keys that cancel numerically, before
accepting a fresh press. Physical integration tests use the production
discovered components, allocator, mass and inertia, including rotation while braking.

The crew-record compatibility review added a schema 1 reader and a frozen legacy fixture instead
of only changing the format pin. The playtest revision writes schema 3 and preserves both frozen
v1 and v2 files with LEGACY handling. V1 preserves the original four flags and defaults additions
off; v2 preserves all seven. Current tests cover 256 assist/profile combinations. Crew identity
files retain their independent schema version. The fresh review of this revision did not run:
the separate agent tool returned a usage-limit error. Keep that review gate open.

Integration with develop's Lumen computer exposed another lifetime hazard: an accepted computer flight
order could be cancelled ten ticks later by the old fighter deadline. Computer maneuver/autopilot
orders now clear the prior queued input and submit the same safe neutral through the chair before
the new order. Throttle and unrelated tools preserve manual input. `SeatInputStateTest` covers both
queued and already-applied input; the live protocol probe submits a fighter packet followed by
computer HOLD, waits beyond the old deadline, and checks the server still reports HOLD. This typed
tool probe uses no external language model. The mode key is F10 because Lumen already owns G.

## Scope of the evidence

Software-rendered clients establish functional behavior, not reference GPU frame-time performance.
OS event injection does not establish how a particular physical mouse feels. Larger capital hulls,
Cosco render-distance photographs and broader Captain command-palette acceptance remain open in
#308/#437. Both issues stay open. The older full combat/torpedo solo-shuttle smoke was adapted to
select capital mode with a physical F10 event and its Java harness compiled; that entire legacy
scenario has not been rerun for this slice. The fighter run checks a fresh W's capital pitch behavior.

Public VSW descriptions and release notes were researched, and official gallery images inspected.
Actual gameplay video could not be accessed; no timestamp-specific behavior or matching VSW flight
feel is claimed. Sources and the exact evidence gaps are recorded in
[`valkyrien-flight-research.md`](valkyrien-flight-research.md).

## Repeat-run corrections

Run r9 at `09aeec19` passed 128/130 checks. All revised camera angles, FPV/HUD, full-loop, retake,
capital and computer-handoff checks passed. The Down-release evidence window closed before the
server printed its inspection: the full server log records neutral at that beat. The OS-mouse
release inspection still caught an input event batch under the slow software renderer. The harness
now waits for complete bounded server inspection output and four actual main render frames after
the last OS mouse event, and excludes secondary render callbacks from its observations. These
changes preserve the neutral assertions and the server deadman. A new run must pass them.

The power-budget regression independently failed at 1,152 W versus the 1,158 W simultaneous combat
fit. A fourth existing light reactor replaces one belly plating cell, giving 1,536 W without changing
the 691-block mass/inertia or global ratings. Final qualification must include this physical fit.

Run r11 at clean `f2ecbfc2` passed 141/145 checks before aborting on re-entry for the dead-plant test.
Direct mouse, all axes, diagonals, X toggles, coasting through an 89° facing change, camera feeds/full
loops, actual Conn weapons/targeting/shields/power and powered exit passed. Powered exit took 13
observed client ticks. Re-entry returned client `SUCCESS` without an actual server mount; the four
missing end/dead-plant assertions remain failures. The repeat retains each ordinary-use attempt
and requires a real mount. No seat or lease is injected and no failing exit assertion is relaxed.

Implementer inspection also found a queued-key GUI edge: a GUI could open, receive X and close
before the next client tick, leaking that press into flight. The event boundary now excludes GUI
presses, and coverage revision 4 exercises this exact sequence separately from physical XTest input.

## Follow-up after owner merge of #530

The owner merged #530 as `892a194b` on 2026-10-27. Follow-up work uses
`fix/halcyon-flight-followup` and a new PR, retaining #437/#308 ownership.
Comparison r2 completed the first three ships and reached Keyboard Helm, then the dedicated server
watchdog stopped it: the crash report records only 6 MiB free in its 1 GiB heap. The stack was in a
non-blocking flight-probe read; logs continued producing physical observations while the watchdog
fired. The six-ship harness now allocates 2 GiB to the server; watchdog protection stays enabled.
This partial run is not a qualification. Ordinary exit/re-entry succeeded across the first four chairs,
confirming the stale-sneak correction on actual server admission.

A reviewed follow-up defect affects retained/generated mouse styles and computer flight orders.
Automatic steering now yields to a local flight-replacing Lumen tool before sending it, including
voice calls without an open GUI, and yields when authoritative autopilot activation is observed.
Fresh physical flight input resumes manual control. Focused handoff, steering, assist, mouse and
server input-state tests plus client compilation, format and source architecture passed in 36 s.
