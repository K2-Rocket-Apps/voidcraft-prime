# ADR-0140: Fighter flight through the existing seat and Helm

- Status: Proposed for this PR, 2026-10-22.
- Issues: #437 (input and assists), #308 (camera), #283 (existing throttle).
- Supersedes ADR-0130 Amendment 1's keyboard-only layout for the selectable fighter profile only.

## Decision

Keep one flight pipeline: seat request -> station session/lease validation -> Helm intent ->
FlightController -> propulsion allocator -> committed real actuator force -> Ship API/VS.
The existing capital profile and console presets retain their behavior. Conn seats default to fighter;
Captain chairs default to capital. A rebindable F10 mode key switches the client profile while seated;
G remains the existing Lumen computer key.

Fighter keys are held translation (W/S forward/back, A/D port/starboard, Space/Ctrl up/down), Q/E roll,
mouse yaw/pitch, held X brake, V chase/first-person, and held Alt free-look. Flight mappings are separate
Minecraft KeyMappings. Mouse deltas accumulate between client ticks, are bounded and quantized to the
existing signed-axis range, and are consumed once per client frame's tick batch. Catch-up ticks in that
frame retain the sampled demand, so server coalescing cannot replace it with an artificial zero at low
FPS. The next frame with no movement requests neutral. Lifecycle resets clear both pending and sampled demand.
Sensitivity is persisted client-side and adjustable with rebindable keys. Angular stabilization and
linear velocity damping are independent choices, default on. Damping means physical counterthrust;
it cannot guarantee a stop with damaged, unpowered or insufficient actuators. No instant velocity reset.

Add one bounded SeatCommand.FlightStick carrying the existing Stick plus stabilization, velocityDamping
and brake flags (one flag byte). Legacy Stick retains hover leveling. New AssistFlags fields express
independent angular damping, linear damping and weight support without hover's attitude leveling;
existing constructors preserve all legacy semantics. The bridge readout now carries all seven flags;
its existing unversioned, consume-exactly wire convention requires matching client/server builds for
Helm readouts. Crew snapshots write schema 2 because a station order can contain a Helm intent. The schema 1
reader preserves the original four assist flags and defaults the three new flags to false, consuming exactly
the legacy bytes before emergency stop and the remaining task fields. Frozen schema 1 bytes cover every
legacy assist combination and preserve actor/task identities and metadata; schema 2 covers all seven flags.
Crew identity high-water marks retain their independent schema 1; unknown future versions still fail closed.
The seat command adds
a previously unused kind with the existing version and bounds: older readers refuse that kind;
legacy command bytes remain unchanged. Status words retain assist bits 0–3 and add bits 4–6 for
angular damping, linear damping and weight support. Fighter support carries weight in gravity but
does not level the ship or replace vertical thrust with hover's climb servo. Braking damps linear and
angular velocity through the same allocator at any throttle. No new gains/force law or gimbal solver.

Send at most one flight input per client tick, and a heartbeat every four ticks while held. The server
coalesces input and clears stale fighter demand after ten ticks without a heartbeat. Lifecycle commands
remain outside the rate limiter. Clear pending input on release, stand, lease loss and session change.
UI/focus loss centers the client; retaking control cannot replay pre-release input. A computer flight
order follows the same cancellation path before submission, so the old fighter deadline cannot cancel
an accepted Lumen maneuver or autopilot; throttle and unrelated computer tools keep manual input. A server validates
the sender's actual chair; packets never identify a ship or nominate a force/pose.

First-person uses the existing seated VS camera and faces the chair when steering. Alt temporarily
turns only the camera; releasing it recenters and clears accumulated steering. Fighter chase follows
the rendered ship's full forward vector, supports free-look orbit and bounded zoom, and uses the
existing camera override. Camera state is client-only and cannot move the rider. Capital chase retains
its horizon-stable heading view. Mouse hooks intercept the normal player-turn boundary, not GLFW
coordinates, so Minecraft sensitivity/raw input processing remains intact.

The fighter camera also uses #518's bounded world/ship collision boundary and retracting boom. It resolves
once for the main render frame and reuses that pose after VS mounts the camera. If the hull cannot fit in
the chosen zoom/render-distance envelope, or another hull covers the exterior anchor, the camera falls
back to the chair. Fighter mode temporarily owns first-person/V chase selection and restores the previous
vanilla perspective on exit.

## Physical fit and dependencies

Inspect HalcyonHull and real allocation before changing the fit. Existing light maneuver thrusters
give only 0.2 MN reverse/side force on about 686 tonnes; independent handling improvements need real
actuator authority. Prefer a bounded existing-component refit with power/connectivity and torque tests;
never change global component ratings to conceal the weak layout. Record achieved versus requested
acceleration, damage and starvation behavior; do not claim the old unmeasured handling targets passed.

The measured refit retains all 686 cells and their conduit routes: six standard lift-family engines
(two forward, four lateral) and sixteen light lift-family engines on the other directions. Their fixed
axes contribute to simultaneous strafe/forward/turn demands without the main-engine alignment cone
excluding forward drive. Every force and moment still comes from placed components. New spawns use the
fit; already placed ships retain their blocks. Numeric results and limitations are in `docs/halcyon.md`.

#439 retains bounded gimbal allocation research/ADR and numeric fixtures. #440 remains gated by #439,
#426 and #430; #441 follows #440/#431/#157 for committed-pose visuals and integration. Later automatic
gimbals consume the same acceleration request and actuator frame. Fixed-thruster flight does not
complete any gimbal prerequisite. #283 retains throttle/autopilot ownership. No duplicate issues.

## Alternatives

Reusing only full-deflection menu buttons cannot provide analog mouse control. A parallel flight
controller or direct velocity manipulation violates the architecture. Extending the existing bounded
seat command with explicit assist choices keeps authority and physical limitations visible.

## Verification

Unit tests cover mouse signs, frame-independent accumulation, bounded sensitivity, neutral/reset,
orbit/zoom geometry, all assist combinations and strict packet decoding. Seat authority/lifecycle tests
cover stale input and release. Physical integration tests cover all six force/torque directions,
braking, power starvation and damage. Run build/format/architecture gates, a real Halcyon client,
dedicated server and two-client safety checks, then independent review. Record missing runtime or
footage evidence explicitly rather than checking those acceptance boxes.
