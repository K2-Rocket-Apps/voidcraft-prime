# ADR-0181: Physical planetary approach (interception, one frame, crossing only at the capture line)

- Status: Proposed (owner's 2026-12-23 request). Supersedes ADR-0170 D2's *orbital insertion*; every other part of
  ADR-0170 and ADR-0163 stands.
- Date: 2026-12-23.
- Builds on [ADR-0163](0163-planet-orbit-and-surface-transitions.md) (the staged, journalled transfer),
  [ADR-0170](0170-production-planet-handoff.md) (the production handoff),
  [ADR-0077](0077-helm-throttle-autopilot-and-navigation-target.md) (the Helm autopilot) and
  [ADR-0171](0171-warp-drive-state-machine-transit-and-hazards.md) (warp). Keeps the Ship API boundary (ADR-0002 D1):
  nothing here names a Valkyrien Skies type outside the adapter.

## Context

Until now `ENTER_ORBIT` was accepted from anywhere within the rendezvous range (290 km for Earth) and
`PlanetInsertion.insert` then moved the hull, in one native move, to 44 km above the point beneath her. The owner asked
for that teleport to go: the ship is to fly there with her own engines, the Helm is to show the approach, and the only
instantaneous relocation left is the dimension handoff at the capture boundary itself, done where and how she crossed.

The reason the teleport existed is the speed mismatch. Bodies are kinematic on a pure ephemeris in the space
dimension's own axes. With the default pack's 100,000:1 compression they move, per tick, at:

| Body | Orbit radius | Period | Speed of its centre | Capture radius in space |
|---|---|---|---|---|
| Earth | 1,495,979 m about the Sun | 240,000 ticks | about 783 m/s | about 46 km |
| Mars | 2,279,392 m | 450,000 ticks | about 636 m/s | about 37 km |
| Luna | 264,400 m about Earth | 36,000 ticks | 923 m/s relative to Earth, up to about 1,706 m/s | about 1.3 km |

The Helm autopilot cruises at 40 m/s, the crew-gravity envelope was measured to 250 m/s (#513), and a typical hull
accelerates at a few m/s². No hull can match any of those speeds, and raising thrust, raising cruise or adding a
special "orbital" speed would be exactly the shortcut the owner ruled out.

## Decision

### D1. One frame; she flies onto the body's track and its capture volume reaches her

Everything is solved in one frame: the space dimension's axes, in which the hull is dynamic (Valkyrien Skies) and the
body is kinematic (the ephemeris). The hull does not chase the body or match its velocity. She flies onto a point on
the body's *predicted* track, ahead of it, and the body's capture volume sweeps over her. Her required speed is then set
by how far she must go before the body arrives, not by the body's speed. That is a true interception in one consistent
frame, and the hull is moved only by her own thrust until the handoff.

### D2. The solver (`PlanetIntercept`, pure, in `voidcraft-domain`)

- **Capture volume.** Capture is her anchor crossing the capture height above the body's rotating cube, measured in
  body axes at the binding's surface scale, exactly as `PlanetApproach.advance` classifies it. The cube's inscribed
  sphere lies inside that volume whatever the spin, so planning uses it (conservative). The crossing itself is
  predicted on the rotating cube (`ticksToCapture`), and a unit test checks it against a tick-by-tick search.
- **Capability.** Her planning acceleration is `PLANNING_SHARE` (0.5) of what the Helm says her thrusters can
  actually give her along her bow at her mass now (`HelmSystem.interceptAcceleration`): the same allocator solution
  that flies her, so engine damage, heat, power starvation, the throttle and the power distribution all count, through
  the systems that already decide them. Cruise is `INTERCEPT_CRUISE_METRES_PER_SECOND` (100 m/s), inside the
  crew-gravity envelope.
- **Reachability.** From her present velocity (cancelled first, which is conservative) she covers `a t²/2` until
  cruise and `v t − v²/2a` after. The aim point at a tick lies on her ray from the body's centre, inside the capture
  cube's own surface along that ray at that tick's orientation (`surfaceRange`: the inscribed radius times the
  capture height over her Chebyshev norm, between 1 and √3 times the inscribed radius) by `AIM_SHARE` 15% of the
  inscribed radius or `AIM_DEPTH_METRES` 2 km, whichever is less, at her own height when the sphere reaches it there
  (else the band's height nearest the centre), so no climb or descent sits off her bow. The earliest tick at which it
  is within reach is found by Lipschitz stepping: the gap shrinks no faster than the body's speed bound
  (`SpaceSkyService.centreSpeedBound`, the sum of the circular orbit speeds along the parent chain) times `1 + √3`
  (the surface along her ray also moves as the centre crosses it), plus her cruise, plus the spinning surface's sweep
  (at most `3 H ω`, since `H/‖u‖∞` changes by `H |du| / ‖u‖∞²` and `‖u‖∞ ≥ 1/√3`), so the scan never steps over a
  window. The earliest reachable crossing has no slack at all, so of the crossings in the 30 s after it the one asking
  the smallest share of her reach is the one flown (`SLACK_WINDOW_TICKS`, 30 more evaluations at most). It is capped at `MAX_EVALUATIONS` (4,096) and in practice
  uses a few hundred over a whole `HORIZON_TICKS` (6,000 ticks, five minutes).
- **Why the cube, not its sphere (found live).** The first live runs aimed at 85% of the inscribed sphere. At Earth
  that is 29 km inside a line 191 km out, and a passing cube sweeps up to about √2 times that radius sideways, so a hull
  that would be taken standing still was refused as unable to fly 50 km. Aiming at the cube's own surface asks her to
  fly only the gap. `PlanetInterceptTest.aHullAtRestBesideTheTrackIsGivenAnInterception` and
  `beyondTheSweptBandSheIsAskedToFlyOnlyTheGap` keep both.
- **Verdicts.** `INTERCEPTING`, `CAPTURING` (she is already inside), `NO_THRUST` (planning acceleration below
  0.01 m/s²), `UNREACHABLE` (no window inside the horizon) and `NO_BODY`.

### D3. Admission is "can she fly it", not a range

`PlanetTransitionValidator` now admits `ENTER_ORBIT` from the solved plan instead of the rendezvous range: feasible
accepts; `NO_THRUST` refuses as the new `INCAPABLE`; `UNREACHABLE` as `OUT_OF_RANGE`; `NO_BODY` as `UNKNOWN_BODY`;
no plan as `UNAVAILABLE`. A hull that physically cannot complete the maneuver is refused by name and nothing moves.
`PlanetInsertion` is deleted.

### D4. The INTERCEPT autopilot mode

A new `AutopilotMode.INTERCEPT` flies the aim point the planet runtime last solved (`AutopilotTargetFixes.interceptOf`)
with her bow on the course, at the interception's cruise, through the same guidance, allocator and actuator frame
every other autopilot mode uses. No position is set and no velocity is written.

The leg is a *pass*, not a stop: the aim carries the tick of the crossing it was solved for (`InterceptAim.arriveByTick`)
and the guidance asks for the distance over the time left, a quarter early, within the cruise
(`AutopilotGuidance.passSpeed`), with no braking curve. That is what the solver plans (she must be inside the capture
line when it comes, at any speed), and being early costs nothing: as the time runs down with her at the aim the speed
asked falls to nothing and she waits on the track. It was found live at Luna. Flown as a GOTO, the leg braked to stop on
the aim on the Endeavour's reverse thrusters alone (about 0.1 m/s², against nearly 4 m/s² from her mains), which held
her to 25 m/s; Luna's 1.3 km line passed 600 m from her. Earth's 191 km line had hidden it. With no aim it holds
where it lost it and reports `TARGET_LOST`. A bare `nav.set_autopilot` INTERCEPT is refused as `WRONG_CONTEXT`: only
an accepted orbit entry engages it, under the pilot's own lease (`PlanetTransitionHandler`). Every existing release
applies: a manual stick input, All Stop, Emergency Stop, OFF and the lease ending each let go, and combat, damage,
radiation, thermal and power systems keep running throughout, because nothing about her is suspended.

### D5. The runtime (`PlanetRuntime`)

An accepted entry is an *approach*, at most 16 at once, numbered by the transition desk (`recordUnqueued`) but not
queued, because flying is not exclusive the way a native move is. In P8 each approach is re-solved every 10 ticks,
staggered by ship, so the aim follows the body as it moves; near the line the crossing is predicted every tick. The
transfer itself follows ADR-0163's stages unchanged, gated on the physics:

1. When the predicted crossing is at most `ARM_LEAD_TICKS` (100) off, a DESCEND transfer is begun.
2. PREPARE holds until the crossing is at most `FENCE_LEAD_TICKS` (12) off, so the lifecycle fence (systems detach,
   the hull coasts) lasts at most about 0.6 s.
3. READY passes only when she is physically inside the capture volume. If the crossing slips past
   `READY_WAIT_TICKS` (60), or is lost for `LOST_TICKS` (40), the transfer is cancelled before the move, cleanly, and the
   approach is re-armed and the interception re-engaged under whichever token holds her Helm now (the course keeper's
   handover changes it). If nobody holds the Helm then (the fence ended the lease), or the crew had let go of the
   interception themselves, the entry ends `MISSED` by name rather than leaving her drifting with nobody flying.
   While armed and not yet fenced she keeps flying the aim.
4. The move places her by `PlanetTransforms.captureAssisted` at her actual pose on the capture line: her position, her
   attitude to the local vertical, and her own velocity rotated into the chart. Crew, passengers, cargo and systems
   cross exactly as ADR-0163 and ADR-0170 D4 already guarantee, and are judged by the same census and digests.

An approach ends `INCAPABLE` after 200 ticks with no thrust, `MISSED` after 600 ticks with no solution or after the
horizon plus 600 ticks, and `SHIP_DESTROYED`, `SHIP_NOT_ACTIVE` or `WRONG_DIMENSION` when the ship is gone. Cancel ends
it, and lets go of the autopilot. A manual stick input keeps the approach (its status reads `MANUAL`) and the pilot can
fly it by hand or press ENTER ORBIT again to hand it back to the autopilot; pressing it for another body is `BUSY`.

A landing target (`/helm orbit enter <face> <u> <v>`) is still checked against the chart, but is not used: she arrives
where she crosses the capture line, and the accept is logged saying so. An accepted answer replayed from the desk after
its approach ended engages nothing.

### D6. Warp arrival uses the same approach

An in-system jump to a body bound to a surface world drops out on the body's predicted track ahead of it, at the larger
of the chart's arrival distance (0.9 of `arrival_radius_m`) and the capture cube's corner distance (`sqrt(3)` times
its inscribed radius) plus `max(2 km, 20 s of the body's travel)`, so she never drops out already inside the turning
cube. For Earth that is about 336 km; for Luna about 37 km instead of the chart's 7.2 km, because Luna's capture line
is only 1.3 km out and closes at up to 1.7 km/s, and 7.2 km would leave about 3.5 s to arm and fence. The orbit entry the arrival hook asks for (ADR-0170 A7) is then exactly the
pilot's: the INTERCEPT autopilot flies it and the capture line reaches her. The one native move of the jump itself is
warp's, unchanged.

### D7. What the crew see

The progress record gains phase `APPROACHING` and an `Approach` block (status `INTERCEPTING`, `HOLDING_FOR_BODY`,
`MANUAL`, `CAPTURE_IMMINENT` or `NO_SOLUTION`; distance to the capture line; closing rate; speed relative to the body;
ETA; the acceleration counted on), published every 10 ticks to her crew only (`voidcraft:planet_transition`, wire
version 2; version 1 still decodes). The Helm console draws it under its panel and in its flight view, the HUD panel
draws it as a third line, the Helm's autopilot mode reads `INTERCEPT`, and the server logs one `PLANET-INTERCEPT` line
per solve.

### D8. Lumen

Lumen's `ship_system_status` `planet` already read the latest transition; it now includes the approach block. No new
action tool is added: ENTER ORBIT, cancel and the stick are the same station commands the Helm already sends and Lumen
already sends through `ConsoleActionTool`, and the INTERCEPT mode is deliberately not orderable on its own.

## Independent review

One code-review agent (authorized by the owner's request) read the change and found six real defects, all fixed in the
same pull request and re-verified by execution:

1. A slipped crossing resumed the interception only under the token the order was given under, which the course
   keeper's handover and the fence both end; she was left with nobody flying. Now it resumes under the live Helm token,
   or ends `MISSED` (D5).
2. Arming took the aim away, so she braked for up to 100 ticks off the crossing she armed for. Now she flies it until
   fenced.
3. The solver's Lipschitz rate missed the cube surface's sweep from the body's own motion across her ray (up to
   `sqrt(3)` times the body's speed), so a step could pass a short grazing window. Now included.
4. Warp dropped out at the inscribed radius plus the lead, which a turning cube's corner overreaches; now beyond the
   corners (D6).
5. A landing target was silently ignored; now logged as not used (D5).
6. A capture begun by the developer watch left its approach to be "abandoned" on the surface; an arrival now closes
   every approach of hers.

Smaller points it raised and that were taken: an accepted answer replayed from the desk engaged an INTERCEPT with
nothing to fly. Points not taken: the bow-only thrust estimate ignores torque balance (the solver plans with half of
it, `PLANNING_SHARE`); the version-2 progress codec needs matching client and server jars, as every Voidcraft wire does.

## Owner decision recorded here

**The velocity at the handoff.** ADR-0163 D4's policy is kept: she arrives with her own velocity rotated into the chart
and none of the body's orbital or spin carry. Relative to Earth she crosses at roughly 700 to 900 m/s (the body coming
onto her) but arrives in the surface world moving at her own space velocity, at most the 100 m/s cruise. Carrying the
relative velocity across would put a hull into upper orbit at up to 1.7 km/s (Luna), far outside the 250 m/s crew
envelope, and would need atmospheric braking that does not exist. If the owner wants the relative velocity kept, it is
a change to `captureAssisted`'s policy only, and this record should be amended.

## Consequences

- No hull is moved by anything but her thrust until the capture line reaches her; then one fenced native move.
- A weak, damaged or unpowered ship is refused or loses her approach, by name, and a pilot sees why.
- The solve is pure and bounded (at most 4,096 frame evaluations, 16 approaches, one solve per approach every 10 ticks);
  `PlanetInterceptBenchmark` measures it.
- Rendezvous range no longer gates entry; a far hull may ask and is refused only if the five-minute horizon is not
  enough.

## Evidence

- `PlanetInterceptTest` (Earth, Luna and Mars from the default pack's numbers): an interception lands inside the
  capture volume, `NO_THRUST` and `UNREACHABLE` are named, `ticksToCapture` equals a brute-force search, a point-mass
  closed loop at at most 2 m/s² and the cruise crosses the line, and the evaluations stay bounded.
- `PlanetProductionTest`, `PlanetTransformsTest`, `HelmAutopilotTest` (INTERCEPT), `PlanetTransitionCodecTest`.
- `AutopilotGuidanceTest`: a pass is reached in time on weak reverse thrust where a stop is late, and keeps its
  thrust inside the main engines' cone. `HelmAutopilotTest`: a slipped crossing resumes under the live token.
  `WarpSystemJumpTest`: the warp drop-out lies beyond the cube's corners. `EndeavourAutopilotTest`: the capability
  counts her mains at rest. `DevStationCommandsTest`: a developer Helm seat offers its course to the keeper.
- Live, with two real clients (`verification/planet-intercept/`, 2026-12-23, Linux): Earth, Luna and Mars each 24/24.
  The Endeavour was set at rest outside each line and flew 1.8 to 5.4 km on her own engines (peak 28 to 35 m/s) while
  the body came 74 to 199 km to her, and was handed over once, inside the line, with her crew and their inventory. The
  refusals scored 10/10: no engines, the Sun's heat taking her generation, and her engines destroyed mid-approach.
