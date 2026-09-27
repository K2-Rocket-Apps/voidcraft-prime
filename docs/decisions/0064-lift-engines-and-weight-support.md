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
- **D2. The Endeavour carries twenty-four** in her keel, in four rows astride the branch conduits
  either side of her centre of mass (`EndeavourHull.LIFT_ENGINES`): 60 MN against about 24.5 MN,
  flush in the deck layer so they never touch the pad (ADR-0062 D5: feet on the pad resist turns).
  The rows carry 8 and 6 engines aft and 4 and 6 forward, mirrored port and starboard, so the bank's
  centre is `z = 3.08`, on her centre of mass as Valkyrien Skies weighs her (2,499,300 kg, centre
  near `z = 3.1`). The first layout, four even rows of six, centred at `z = 4.5`; flat out on a live
  server that was 86 MN·m of pitch, and she went over on her back and fell. The in-process test now
  weighs her by her own blocks at the measured 1,055 kg a block instead of the fake engine's plate.
- **D2a. A saturated demand holds attitude before force.** `ControlAllocator.allocateAttitudeFirst`
  (what `PropulsionSystem` now calls) answers a `SATURATED` demand by scaling its force back along
  its own direction, torque untouched, to the largest share whose torque error is no worse than
  holding attitude alone leaves (eight bisection steps). The plain least-squares residual weighs a
  newton-metre against the hull's summed thrust × arm, which on a 40 m hull makes an unwanted pitch
  cheap next to a missing newton, so it kept every engine at full and tipped her over. A layout that
  cannot push without turning at all (one off-centre nozzle) would be scaled to nothing, so when the
  attitude-holding force is under a quarter of what the plain trade delivers the plain trade is
  answered, and such ships fly as before. Demands that are met, or unmet without saturating, are
  answered exactly as before. The order is attitude, then weight support, then the maneuver: support
  is feed-forward with nothing downstream to correct it, so the maneuver is scaled back to nothing
  before any support is given up (independent review measured a hovering hull sinking at 0.2 g on
  FORWARD when the two were scaled together).
- **D2b. Support is asked only of lift.** A nozzle counts as able to carry weight only within 45° of
  the support direction; a main engine on a hull pitched 10° nose-up has a sin 10° component along
  world-up, and counting it made All Stop burn that engine on a hull with no lift at all.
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
- **D6. Hover holds her level.** Weight support carries a hull and holds nothing about how she sits;
  live run 8 lifted the Endeavour level and then watched her pitch to 37° in a four-second climb and
  88° by the next key, the pilot thrown off the Helm, with the allocator asking 20 kN·m against a
  0.15 rad/s pitch. `FlightController.stabilise` therefore adds, under hover, a PD toward level on
  pitch and roll (heading proportional gain on the tilt, angular damping gain on the rate) and rate
  damping on yaw, on every axis the pilot is not pressing — a pressed axis is left to the stick, and
  releasing it levels her. `allocateAttitudeFirst` also measures the attitude it can hold while carrying
  the support (a lift bank makes a pitch couple only by pushing unevenly), where measuring it with
  zero force had let the climb pass on half the pitch torque asked for. `EndeavourLevelFlightTest`
  weighs and turns her by her own blocks (the fake engine can now integrate rotation), kicks her with
  the live pitch rate during UP, and holds her under 6° and level again at All Stop.
- **D7. Hover holds altitude and turns by rate.** Live run 9 flew the envelope level and found two more
  things. With Up and Down released, hover now damps the world-vertical velocity (the linear damping
  gain), so All Stop holds altitude instead of coasting upward at the climb's speed; horizontal
  motion still coasts and Emergency Stop still damps everything. And a held rotation key under hover
  commands a turn rate, `HOVER_TURN_RADIANS_PER_SECOND` = 0.25 rad/s, through the angular damping gain,
  instead of an unbounded acceleration: a held Yaw Left had reached 0.74 rad/s and carried the pilot out
  of the Helm's reach, so the next key was refused `WRONG_CONTEXT`.
- **D8. Hover pitch and roll fly by angle.** Live run 10 found the rate command still wrong for pitch:
  a Pitch Up held for two seconds took the Endeavour to 59° nose-up, her pilot slid out of reach, and
  she went over. Under hover a held pitch or roll key now sets a target tilt,
  `HOVER_MAX_TILT_RADIANS` = 20°, and the same PD that levels her holds her there; releasing the key
  sets the target back to level. Yaw keeps D7's rate. `EndeavourLevelFlightTest` holds Pitch Up on her
  own blocks and inertia until she settles (900 ticks; the fake engine takes one 1/60 s step a tick, so
  fifteen simulated seconds) and asserts she settles at 20° ± 1.5° and never passes 25°, then that
  released she comes back level with under 4° of overshoot.
- **D9. Hover Up and Down fly a climb rate.** Live run 11 flew D8 cleanly (16.5° of pitch and 19° of
  roll at most, level after every release) and found the vertical still unbounded: Up asked for an
  acceleration and she climbed at 51 m/s, and Down released her weight so she fell at 50 m/s. At that
  speed the server no longer placed her pilot within the Helm's reach, the All Stop that followed was
  refused `WRONG_CONTEXT`, and she struck the ground. Under hover the Up/Down axis now commands a
  world-vertical speed, `HOVER_CLIMB_METRES_PER_SECOND` = 10 m/s, through the linear damping gain;
  released, it commands zero, which is D7's altitude hold. The fake engine gained an opt-in gravity so
  `EndeavourLevelFlightTest` can measure it on her own blocks: Up and Down settle at ±10 m/s and never
  exceed 11, and All Stop holds her level in the air.
- **D10. Hover's vertical rides with the support, and composes with the other assists.** An independent
  review of D6–D9 proved four defects, each with a failing test:
  - The climb and altitude-hold term was in the maneuver, so a Forward press while she climbed or sank
    faster than about 6.7 m/s pointed more than 15° off the bow and every main engine was
    `ALIGNMENT_EXCLUDED` (the very split D3 exists for). It is now carried with the weight support
    (`FlightController.carried`): world-vertical, one g plus the climb term, never pointing down —
    slowing a climb faster than gravity would is done by cutting the lift, not by asking lift engines
    to push down. A hull with nothing that pushes up is not asked for it, as before D7.
  - Emergency Stop dropped the support (`HelmIntent.emergencyStopped` armed damping only), so in the
    air she sank at 12.5 m/s, and a pilot who then left made her helm `IDLE`. The stop now keeps hover
    armed (`AssistFlags.HOLD`), and in the air it levels her while it damps every rate: from a held
    20° it had frozen the tilt.
  - Arming hover replaced heading hold's yaw with its own, and its altitude hold fought velocity
    match's vertical target. Heading hold now adds to hover's attitude as it adds to everything else,
    and velocity match owns the vertical when it has a target.
  - The tests measured against the constants they were meant to pin and miscounted the fake engine's
    time; they now assert 20° and 10 m/s by value over stated tick counts, and a 27° mutation of the
    tilt cap fails them. `EndeavourLevelFlightTest` gained Forward-after-a-climb and
    Emergency-Stop-in-the-air cases, both failing on the pre-D10 code.

## Consequences

- UP from rest lifts the Endeavour straight off her pad; the allocator balances the lift rows about
  her actual centre of mass, so the climb does not pitch or roll her.
- A player-built hull needs lift engines (or enough maneuvering thrusters pointing down) to hover;
  `/voidcraftdev inspect flight` line 9 shows mass, attitude and angular velocity to size them.
- Tests: `EndeavourAirlockAndLiftTest` (authority, balance, power, hover, pitch/roll/yaw signs,
  abandoned helm), `FlightControllerTest` (support in the world frame), `PropulsionSystemTest`
  (support dropped where nothing pushes up), `ThrusterDiscoveryRulesTest` (the lift engine),
  `HelmManeuversTest`, `DevHelmManeuverParityTest`.
