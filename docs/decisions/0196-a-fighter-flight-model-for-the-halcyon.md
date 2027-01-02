# ADR-0196: A fighter flight model for the Halcyon only

- Status: Proposed.
- Date: 2027-01-02.
- Amends, for this one scenario only, the [Direct Mouselook contract](../halcyon-control-contract.md): boost is built
  here, and nowhere else. The normal Halcyon, `scenario solo`, `halcyon-flight` and `halcyon-flight-2` are unchanged.
- Builds on [ADR-0129](0129-command-seats-seat-entity-and-seated-lifecycle.md) (seats) and
  [ADR-0179](0179-kinetic-shield-barrier.md)'s one-time `ActuatorFrame.impulse`.

## Context

The owner, 2 January 2027: "right now for my fighter mode, like it's not really any skill to like fly it or like fight
it." Twelve control styles had been built and all of them felt the same.

They are the same. `PilotControlStyle` decides only how the client turns mouse and keys into one
`SeatCommand.FlightStick`. From there every style goes through one path: `SeatService` makes a `HelmIntent` with
`Handling.FIGHTER`, `HelmSystem` gives it to `FlightController.fighterAngular` (at most 90 degrees a second, at most
2 rad/s^2), and the shared allocator spreads it over the hull's real thrusters. For her 691 tonnes those give about
7.2 m/s^2 ahead, astern and sideways. So whatever the hand does, the ship takes ten seconds to reach a speed and half a
second to start a turn. There is no boost, no reason to choose one speed over another, and the guns need a lock rather
than an aim.

The camera is a second cause, separate from the first. It is fixed to the hull as the server last told the client she
was: 20 updates a second, smoothed. The view answers the mouse only after the command went to the server, turned the hull
and came back. Its field of view never changes, and in empty space nothing goes by, so speed cannot be seen.

## Decisions

### D1. A separate law, for one enrolled ship

`model.fighter.FighterCraft` is a flight law of its own: speed, turn, grip, boost energy, drift and flip, from
`FighterStyle`'s numbers. `FighterWing` enrols exactly one ship, the one `scenario halcyon-fighter` built, and answers
`PropulsionSystem`'s impulse question for that ship only. For every other ship it answers "nothing", always. No number of
the shared thrust model, `FlightController`, the allocator, a thruster or a mass was changed.

### D2. The real hull follows the craft by impulse

The hull stays a real ship with real blocks that other players see and that can collide. Each tick `HullTracker`
compares what she was measured to do with what she was told, and gives her the impulse that closes the difference. A
velocity more than 30 m/s from everything she was told is a collision, and the craft takes it up instead of fighting it.
Her own thrusters get a centred stick with every assist off, so they do not push.

### D3. The pilot's client flies the same law

The mouse turns the aim, and the camera is the aim: nothing is between them. The client runs the same `FighterCraft`
every drawn frame and draws the hull at that attitude (`VsFighterPose`, Valkyrien Skies' own render hook, as the warp
drive uses it). The server still decides speed, boost, hits and damage; the client is only drawn toward what it says.

### D4. Hits are judged where the pilot saw them

Everything is drawn at one moment of the server's time, and each shot carries that moment. The server tests the shot
against where the drones were then, at most 14 ticks back. Direction, rate of fire, heat and range are checked on the
server; a client can not claim a hit.

### D5. Skill

- Shots take time to arrive, so the target has to be led. The mark to aim at is shown, but only for a straight course.
- She turns best at one speed (the green tick). Faster is harder to hit and turns wide.
- Boost is one store for speed, flips and escape. Run dry, it locks until it is 30% full again. Kills and rings refill it.
- Guns overheat when held down.
- Drones dodge when they are hit, break away when somebody is behind them, and lead their own shots.

`FighterArenaTest.skillDecides` keeps this true: over the same fights, a pilot who leads, holds the best speed and dodges
must destroy at least twice as many veteran drones, in every style, as one who sprays at the target. The first version
failed it. Dodging could not work against the drones' fast shots, and spraying hit too easily, so the drones' shots
were slowed to 240 m/s and the reach of a hit was made smaller.

### D6. Drones are not ships

They are craft flying the same law, simulated by the arena and drawn by the client. Valkyrien Skies stops sending a ship
at 128 m and smooths the rest, which would make them vanish or lie about where they are in a 1,240 m arena. AGENTS.md
asks that AI uses the same capabilities as people: here both sides fly `FighterCraft`, with numbers scaled by skill.

### D7. The arena keeps its own damage

Shield and hull points belong to the arena. The Halcyon's blocks, shields and power are not touched by it, and being shot
down puts her points back after a moment of safety.

## What is left out

- One pilot at a time. Another player sees the Halcyon fly, not the drones or shots.
- Her own weapons, power and damage do not take part. Lumen gets no tool: everything here is hand flying, a few times a
  second, and nothing a spoken order could do better.
- Nothing is saved.

## To make this real across the game

1. A "handling" on a hull class instead of one enrolled ship, limited to hulls small enough to be fighters.
2. Boost, speed and turn paid for from the ship's real engines and power, so damage matters.
3. Fighter guns as real weapons under `PersonalWeaponSystem`'s kind of judging, with real damage to blocks.
4. Predicted drawing for more than one pilot, and other ships told to clients at the same moment of time.
5. Drones as ships on the new ship engine (Phase 8, [ADR-0183](0183-voidcraft-owns-its-ship-engine.md)), which can carry
   them further than 128 m.
