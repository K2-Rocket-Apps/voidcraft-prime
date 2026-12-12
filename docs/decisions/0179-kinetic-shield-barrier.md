# ADR-0179 — The kinetic shield barrier

Status: accepted for Issue #672 (C5). Builds on ADR-0011 (one actuator frame per ship), ADR-0072 D1 (external
wrenches composed into that frame), ADR-0161 D1 and D2 (the owner's answers to D-04 and D-13), ADR-0167 (frames
held across a stalled server) and ADR-0169 (contact episodes).

## Context

Shields stopped weapons and blasts at the bubble, but a ship flew straight through another ship's bubble. ADR-0161 D1
settled what should happen: an energized face resists a body that touches the bubble, drains, and lets the hull
through only when it overloads or collapses, at every speed. D2 settled frequency: a ship body meets the bubble
through ADR-0022's match curve as a weapon does. The issue's own section 3.10 excluded frequency matching; D2 is the
later answer and wins.

The open question was the force path. The adapter applies one net wrench per ship per physics step from the frame
P10 published, and ADR-0167 holds a frame for up to fifteen steps when the server stalls. A per-tick impulse put in
that wrench would be applied again on every held step.

## Decision

1. **Law: an inelastic impulse at first contact, sized by the face's charge.** At P8, after the damage commit,
   `KineticShieldBarrier` finds where the nearest point of each intruder's occupied box meets the defender's true
   bubble (`ShieldBubbleShape`, the shape weapons meet; never a hull box plus a margin), over a 0.1 s lookahead.
   It works out the closing speed along the shell's normal, the pair's reduced mass and the closing kinetic energy
   `E = ½ μ v²`. It converts `E` to EU through `MechanicalToGameEnergy` (the `SHIELD` layer of the calibration) and
   plans that drain on the contact face through `ShieldPowerSystem.planImpact`, then commits it. A whole absorption
   stops the closing motion (remaining speed 0). An overflow or a bypass collapses the face by the existing rule, and
   the hull keeps `sqrt(v² − 2·absorbed/μ)`. Equal and opposite impulses `μ(v − v')` go along the normal through both
   centres of mass. There is no restitution, so the shield never returns energy (issue section 6.3).
2. **Force path: a one-time impulse in the actuator frame.** `ActuatorFrame` carries a sixth component, `impulse`.
   `PropulsionSystem.publish` fills it from an `ExternalWrenchSource` stamped for this tick, and the adapter applies it
   only on the first physics step that reads that frame version, as `impulse / Δt`
   (`VsActuatorFrameExpiry.firstStep`). A stalled server cannot repeat it. No new Valkyrien Skies call is added.
3. **No energy is made.** One resisted contact per ship per tick, so two bubbles cannot cancel the same speed twice.
   A hull that crept through the shell between ticks under steady thrust is eased out no faster than it was closing,
   so its speed only falls.
4. **Exemptions.** Issue #664's controlled contacts within tolerance pass (`ContactAuthorizations.classify` is not
   `IMPACT`): bay launch, bay recovery, tractor DOCK, and a freshly created or teleported ship's recovery window. A
   hull whose centre of mass is inside the bubble, and which the bubble was not already holding, is inside-origin and
   passes.
5. **Crush gating.** With `kineticShields` on for the dimension, a raised shield no longer keeps a crash off a hull
   by being up. Ship against ship, it keeps the crush off only while the barrier is holding that very hull
   (`KineticShieldBarrier.holds`, 40 ticks of memory). Against terrain it never does, because a bubble does not hold
   a ship off the ground (issue section 4). Polarization still gates until #674. With the gate off, nothing changes.

## Stage 1 measurements (in process)

`KineticShieldBarrierTest.theStageOneTable`: defender 10⁶ kg, intruder 10⁵ kg or 10⁸ kg (a capital mass), standard
bubble, calibration 1 EU per 1,000 J, 40 ticks after first contact. Depth is how far the intruder's nearest point got
inside the shell. Energy is the pair's kinetic energy after over before, in the world frame.

| speed m/s | intruder kg | face capacity EU | result | depth m | energy after/before | reversals | drained EU |
|---|---|---|---|---|---|---|---|
| 5 | 1e5 | 1e9 | held | 0.000 | 0.091 | 0 | 1,136 |
| 5 | 1e5 | 1,000 | overloaded | 3.41 | 0.200 | 0 | 1,000 |
| 5 | 1e8 | 1e9 | held | 0.000 | 0.990 | 0 | 12,376 |
| 5 | 1e8 | 1,000 | overloaded | 9.54 | 0.999 | 0 | 1,000 |
| 30 | 1e5 | 1e9 | held | 0.000 | 0.091 | 0 | 40,909 |
| 30 | 1e5 | 1,000 | overloaded | passed | 0.978 | 0 | 1,000 |
| 30 | 1e8 | 1e9 | held | 0.000 | 0.990 | 0 | 445,544 |
| 30 | 1e8 | 1,000 | overloaded | passed | 1.000 | 0 | 1,000 |
| 100 | 1e5 | 1e9 | held | 0.000 | 0.091 | 0 | 454,545 |
| 100 | 1e5 | 1,000 | overloaded | passed | 0.998 | 0 | 1,000 |
| 100 | 1e8 | 1e9 | held | 0.000 | 0.990 | 0 | 4,950,495 |
| 100 | 1e8 | 1,000 | overloaded | passed | 1.000 | 0 | 1,000 |

The held rows end at the momentum-conserving common velocity, so pair energy falls to exactly μ/m_B of its start in
the defender's frame (0.091 for 10⁵ kg, 0.990 for 10⁸ kg). No row reverses or gains energy. Under 0.5 m/s² of steady
thrust for 2,000 ticks the hull rests on the shell. It slides round it frictionlessly and never gets past 0.9 of the
radius, with no reversal (`lowThrustAgainstABubbleForTwoThousandTicks`).

## Limits

- The intruder is her occupied box's nearest point, not her hull surface: a concave hull can be held a little early.
- Only the bubble face is resisted. Shield against shield is #673; polarization under impact is #674.
- No live run in Minecraft was made for this record (the owner asked for live testing to be skipped). The issue's
  live acceptance (`verification/collision-kinetic-shield/`) and the two-client stop-position check remain open on
  #672's follow-up and the F-series.
- The barrier reads the latest kinematics at P8; a hull faster than a bubble's radius per lookahead (about 240 m/s
  for the standard bubble) can be met inside the shell and is then treated as overloading through it if its centre
  is inside. Above 100 m/s this is unmeasured.
