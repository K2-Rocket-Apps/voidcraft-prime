# ADR-0064: Lift engines, weight support, and a Helm that can leave the ground

- Status: accepted
- Date: 2026-09-27
- Context issue: the player-usability pass (live testing of the released build)

## Context

A player at the Endeavour's Helm pressed UP on the pad and nothing happened; she could fly forward
but never lift. Traced through the chain (`HelmManeuvers` → `FlightController` → `PropulsionSystem`
→ `ControlAllocator` → P10 → Valkyrien Skies), the cause was hardware, not math: every actuator on
her pushed along ship X or Z, so a pure +Y demand met columns that were all zero in Y and the
allocator correctly returned zero throttle, `INFEASIBLE`. Two further defects sat behind it:

1. **Nothing carried her weight.** `FlightController` asks for acceleration from the stick; Valkyrien
   Skies integrates the hull under Minecraft gravity. With a centred stick a flying ship would ask for
   nothing and fall; the only way to stay up would be to hold UP.
2. **Main engines and gravity cannot share a demand.** A main engine is admitted only when the
   demanded force lies within 15° of its axis (ADR-0014). Forward stick plus one gravity of support
   points 27° off the bow, so a hovering ship would lose every main engine the moment it pressed
   Forward.

## Decision

- **D1. A lift engine block.** `voidcraft:lift_engine` / `thruster/lift_engine`: a main engine's
  2.5 MN, no alignment cone, facing = exhaust (ADR-0046). Its family is `MAIN_ENGINE` for plume and
  presentation. It is a separate type rather than a main engine turned over, because a cone is exactly
  wrong for an engine whose job is holding the hull up under every maneuver.
- **D2. The Endeavour carries twenty-four** in her keel, in four rows of six astride the branch
  conduits either side of her centre of mass (`EndeavourHull.LIFT_ENGINES`): 60 MN against about
  31 MN, flush in the deck layer so they never touch the pad (ADR-0062 D5: feet on the pad resist
  turns).
- **D3. Weight support is an assist, carried apart from the maneuver.** `AssistFlags.hover` asks for
  one gravity straight up in the world (converted onto ship axes each tick) as
  `AccelerationRequest.supportMetresPerSecondSquared`. It is force the actuators must find — it is in
  the demanded wrench — but it is not a direction the pilot asked to go, so alignment admission judges
  `maneuverForce` only. The propulsion solve drops support on a hull with no feasible actuator that
  pushes along it, so ships without lift hardware fly exactly as before (no new residual, no changed
  outcome).
- **D4. Every console key arms hover**; All Stop keeps it (holds altitude) and Emergency Stop damps
  to rest in the air. A helm whose holder leaves keeps a flying ship in `HelmIntent.HOLD` (centred,
  damped, supported) instead of dropping it; a ship that never flew stays `IDLE`.
- **D5. Pitch and roll keys** (`BUTTON_HELM_ATTITUDE_BASE` 80..83) join yaw, right-handed like it:
  pitch up is −X, roll to port is −Z. In hover, differential lift gives both.

## Consequences

- UP from rest lifts the Endeavour straight off her pad; the allocator balances the lift rows about
  her actual centre of mass, so the climb does not pitch or roll her.
- A player-built hull needs lift engines (or enough maneuvering thrusters pointing down) to hover;
  `/voidcraftdev inspect flight` line 9 shows mass, attitude and angular velocity to size them.
- Tests: `EndeavourAirlockAndLiftTest` (authority, balance, power, hover, pitch/roll/yaw signs,
  abandoned helm), `FlightControllerTest` (support in the world frame), `PropulsionSystemTest`
  (support dropped where nothing pushes up), `ThrusterDiscoveryRulesTest` (the lift engine),
  `HelmManeuversTest`, `DevHelmManeuverParityTest`.
