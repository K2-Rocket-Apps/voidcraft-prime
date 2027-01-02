# ADR-0197. A prototype swivel engine and its own flight law

Status: prototype, in one developer scenario. Requested by the owner on 2027-01-02. Extends ADR-0011, ADR-0014 and
ADR-0046.

## Why

Every ship flies heavy, and the owner asked why and what would fix it. Three things cause it:

1. Engines are bolted on, and almost all of an Endeavour's thrust points astern. Ahead she gains 4 m/s²; to stop, or to
   turn her course where her bow points, she has only her small thrusters. From 20 m/s she takes 130 s to stop.
2. The Helm turns a stick into an acceleration, not a velocity. Nothing takes a sideways slide off after a turn.
3. One set of gains turns every hull, whatever she weighs.

A fixed engine cannot be tuned out of the first. An engine that turns can.

## Decision

- **D1. A new block, `voidcraft:swivel_engine`.** Its nozzle turns to where the push is needed, up to square with its
  mount, never back into it. It is 5 MN and 16 W: **twice a main engine's thrust for twice its draw**. No existing
  engine changes.
- **D2. Aim, then share out.** `SwivelAim` finds where the nozzles should point (least squares over the swivel engines'
  possible pushes), the nozzles turn there at a limited rate, and the unchanged `ControlAllocator` sets every throttle
  from where they **really** point. A nozzle still turning pushes only where it points. The force on the hull is still
  the sum of real engines at real places.
- **D3. Settings of their own.** Strong engines all turned one way need more sweeps to balance than the allocator's
  16. A ship with swivel engines gets 64 and a heavier torque weight (`SwivelNozzles.settings`). Every other ship's
  allocation is as it was.
- **D4. A flight law of their own, for ships a scenario names.** `SwivelFlight` flies a velocity: ahead where the bow
  points, with the slide taken off first, and a turn rate that halves for a hull twice as long. `HelmSystem.flyOnSwivels`
  turns it on for one ship. It flies her in space only, while a swivel engine works, and not under the autopilot or a
  held heading. Otherwise the Helm's own law flies her.
- **D5. One scenario.** `/voidcraftdev scenario swivel` builds a prototype Endeavour with ten swivel engines beside an
  ordinary one and seats the player in the first; `scenario swivel swap` changes ships. Nothing else uses the block or
  the law. No shipped hull changes.
- **D6. The nozzle the player sees is the server's.** The plume sample already carries each engine's thrust axis. The
  client turns the drawn nozzle toward it smoothly (`SwivelNozzleMotion`) and the flame leaves the drawn bell. No new
  packet.

## What was measured

`SwivelScenarioTest` on the real hull blocks with the same stick:

| | Prototype | Ordinary |
|---|---|---|
| Speed after 5 s ahead | 60 m/s | 20 m/s |
| Time to stop from it | 9 s | 130 s |
| Turn rate, full stick | 29 deg/s | 11 deg/s |
| Share of her speed still sideways 6 s after a quarter turn | 32% | 88% |

In a real client on 2027-01-02 (`verification/swivel-engine/run.py`, the `compare` film) the prototype reached 58 m/s in
5 s and lost a 50 m/s slide within about 4 s of her turn ending. The ordinary one reached 10 m/s and still drifted at
3 m/s ten seconds into her All Stop. Engines lost cost her: with five of ten destroyed she gains 5 m/s in three seconds
ahead instead of 37, and with none she gains nothing, because the prototype has no other engine that pushes ahead.

The aim and the allocation together take about 0.2 ms a tick for this one ship on the development container.

Part of the first row is raw thrust (D1), not swivelling.

## Limits

- The balance is a prototype's. Cost, recipe, heat, class variants and what the engine weighs are undecided; the block
  has no recipe.
- A player who places the block by hand on any ship gets an engine that turns. The Helm flies that ship by its own law
  unless D4 is on.
- Where nozzles point is not saved. After a restart they start at rest and turn from there.
- In an atmosphere the Helm's own law flies her; the nozzles still turn.
- Lumen gets no tool: the engine adds nothing to a console.

## To take it to every ship

That is a separate decision. It would need the owner's balance, a pass over each hull's engine places, the recorded
flight baseline replaced ship by ship, and the law in an atmosphere and under the autopilot.
