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

## Amendment 1 (2026-11-21): full-power vertical flight, FINE HOVER, and braking with downward thrust

The owner asked that all three Endeavours (`endeavour`, `endeavour2`, `endeavour3`) climb and sink on their engines'
full thrust rather than D9's 10 m/s, keeping a precise hover for landing, and that the movement problems which
motivated the limit be fixed rather than the limit simply removed. D9's 10 m/s was set when a fast climb carried her
pilot out of the Helm's reach (`WRONG_CONTEXT`) and let her strike the ground. Issue #513 (ADR-0079 Amendment 1) and
PR #734/#735 have since moved crew reach, gravity holds and block use into the ship's own frame, which the live runs
recorded in `verification/moving-endeavour/` re-checked at full-power vertical speed.

- **A1. Two vertical modes, kept by the Helm.** `HoverVertical` is Helm state for the ship, like the throttle lever
  (a relieving pilot finds it where the last one left it): **FULL** and **FINE**. Every Helm starts FINE, so the
  Halcyon (whose owner contract this work does not touch), the Strake, the capital hulls and every player-built hull
  fly exactly as before; the three Endeavours' fit-out (`SandboxScenario.fullPowerVertical`, shared by the sandbox,
  `ship spawn endeavour|endeavour2|endeavour3` and every scenario that casts an Endeavour) has her setup pilot set
  FULL through the station pipeline. Like the throttle lever, the mode is not saved: after a server restart her Helm
  is FINE until a pilot presses Fine Hover.
  `voidcraft:helm.set_vertical_mode` (FLIGHT, an action; `CommandPayload.HelmVerticalPayload`, empty toggles) sets
  it under the Helm lease, from the FLIGHT page's **Fine Hover** key (id 123, beside Balance). The throttle readout
  says `FINE` while it is on (bit `0x80` of the Helm's assists word); `inspect flight`'s `1a nav:` line carries
  `vertical=FULL|FINE`; `/voidcraftdev helm <ship> vertical full|fine` sets it with the dev grant.
- **A2. FULL asks for everything, FINE is D9 and D10 unchanged.** A held Up or Down asks, on top of her weight, for
  up to `FlightController.FULL_CLIMB_ACCELERATION` (the controller's 50 m/s² ceiling) times the stick and throttle,
  toward `stick × throttle × FULL_CLIMB_METRES_PER_SECOND` (500 m/s, the Helm's admitted velocity envelope,
  `HelmIntent.MAX_VELOCITY_METRES_PER_SECOND`). The throttle therefore sets both how hard she climbs and her climb
  speed (10 % is a 50 m/s climb at 5 m/s²). Released, it is D9's altitude hold, bounded at the same 50 m/s². The whole
  FULL support is decided in `FlightController.fullSupport`. FINE is D9 and D10 exactly: 10 m/s times the throttle,
  unbounded, never pointing down; `FullPowerHoverTest.fineIsUnchanged` pins it over a grid of speeds, sticks and lift
  capacities. The autopilot plans its vertical on D9's rate (`AutopilotGuidance`), so it is always flown FINE.
- **A3. FULL brakes a climb with downward thrust, and never pushes a hull toward the ground.** D10 kept the support
  from pointing down. With full-power climbs that leaves a 200 m/s climb a 2 km coast, so in FULL, and only while she
  is rising and within 30° of upright, the support may point down by the excess; under gravity
  `PropulsionSystem.admittedForTheHold` then admits main engines whose cone admits a support pointing below the world's
  horizontal (in space it already admitted them for any hold). The Endeavours' four dorsal mains brake her with
  gravity. A full-power Down from rest or while sinking is a free fall: a landed hull is never pushed into the ground,
  and a hull far off upright never asks her lift engines to push down. A hull with nothing that pushes down is asked
  for no downward support at all. FINE never points the support down, so no FINE hull is affected.
- **A3a. Attitude is held through a full-power climb (found live).** The first live full-throttle climb with crew
  aboard reached 111.6 m/s in 15 s, but pitched the Endeavour to 22.3 degrees: every lift engine sat at 100 % (55 of
  60 MN achieved), one-way engines all at full can make no couple, and the stabiliser's 150 MN·m went unmet against
  the torque the solve does not see (D6). Her ship-fixed lift then pushed her across the world at 59 m/s, which
  hover lets coast. Two FULL-only rules now hold her. *Headroom:* the support never asks for more than
  `LIFT_HEADROOM_SHARE` (85 %) of the lift her last propulsion solve measured (`HelmSystem.liftCapacity`, from
  `AutopilotGuidance.achievableAcceleration`), unless that is less than her weight. *Tilt envelope:* while a held key
  accelerates her the way she is already moving, the climb term gives way linearly between 3 and 8 degrees of tilt to
  carrying her weight alone (`fullPowerAuthority`); braking (a key opposing her motion, or the released hold) never
  gives way. A first version applied the headroom inside the propulsion solve to every hull; the independent review
  showed that cut a marginal hull's sink arrest and the Tempest's space brake, so it moved into FULL. Another gave way
  to FINE's law, which at speed brakes, cuts every lift engine and leaves no couple; live she oscillated to 13.5
  degrees. The cost is a little climb: about 10 m/s² net on the Endeavour instead of 14.
- **A3b. The envelope looks a second ahead (found live).** The Endeavour 2's capital lift (a 347 m/s climb in 15 s)
  tipped her faster than an envelope on her tilt alone could answer, and she overshot to 13.3 degrees.
  `FlightController.predictedTilt` judges her tilt `FULL_TILT_LOOKAHEAD_SECONDS` (1 s) ahead at the rate she is
  tipping (−ω·n̂, with n̂ the axis she is tilted about); a hull already righting herself is judged where she is.
- **A3c. A client's crosshair finds a fast ship's deck (found live).** At 110 m/s vertical up to five of ten Survival
  placements never reached the server: the client had sent a use in the air, because its crosshair pick missed the
  deck 1.6 m below the player's eye. Valkyrien Skies 2.4.11's `clipIncludeShips` casts the pick into each ship through
  her render transform, but first keeps only the ships whose world box, from her newest network transform, meets the
  ray; on a client that box leads the drawn ship by her speed times the interpolation delay. A long hull flying forward
  still overlaps it; a 10 m-tall hull climbing does not. `RaycastRenderBoundsMixin` (`voidcraft-adapter-vs-client`)
  makes both filters judge a client ship by her drawn box (`VsPickBounds`; `ClientShip.getRenderAABB`); a server pick
  is unchanged. It names its target and the two call sites by string, recorded in `module-rules.txt` beside the
  ADR-0145, ADR-0146 and ADR-0148 exceptions and pinned by `VsPickBoundsContractTest`. It helps every player looking at
  a moving ship, not only her crew.
- **A4. The tests.** `FullPowerHoverTest` (the law, FINE unchanged, the headroom and a marginal hull, the throttle,
  braking both ways, Down at rest and an inverted hull never pushed down, space, the tilt envelope, its look-ahead and
  braking while tilted, and a point-mass flight with and without downward thrust), `VsPickBoundsTest` and
  `VsPickBoundsContractTest` (A3c), `EndeavourFullPowerVerticalTest` (all three Endeavours under
  gravity and in space through the Helm's keys: a full-power climb far past 10 m/s, braked to a held altitude, a
  full-power sink arrested, FINE at 10 m/s both ways; the Strake keeps FINE), `HoldAdmissionTest` (downward support under gravity admits the
  downward main), `HelmNavigationStationTest` (the command under the lease only, and two toggles in a tick).
  `scripts/moving-endeavour-smoke.py --vertical --ship <endeavour|endeavour2|endeavour3>` is the live run with a real
  client: a 15 s full-throttle climb with the crew aboard and walking, braked to rest, then each speed held
  vertically and reversed up and down while the walker crosses her deck, places blocks in Survival and opens and
  works every console. Its results are recorded in `verification/moving-endeavour/README.md`.
- **What this does not do.** Nothing limits a full-power Down near the ground beyond its being a free fall: FINE is
  the landing mode, and a ground-proximity limiter needs terrain knowledge the Helm does not have. Turning while
  climbing still needs two keys at once, which the console's one-key presets do not offer. The mode is not persisted.

## Consequences

- UP from rest lifts the Endeavour straight off her pad; the allocator balances the lift rows about
  her actual centre of mass, so the climb does not pitch or roll her.
- A player-built hull needs lift engines (or enough maneuvering thrusters pointing down) to hover;
  `/voidcraftdev inspect flight` line 9 shows mass, attitude and angular velocity to size them.
- Tests: `EndeavourAirlockAndLiftTest` (authority, balance, power, hover, pitch/roll/yaw signs,
  abandoned helm), `FlightControllerTest` (support in the world frame), `PropulsionSystemTest`
  (support dropped where nothing pushes up), `ThrusterDiscoveryRulesTest` (the lift engine),
  `HelmManeuversTest`, `DevHelmManeuverParityTest`.
