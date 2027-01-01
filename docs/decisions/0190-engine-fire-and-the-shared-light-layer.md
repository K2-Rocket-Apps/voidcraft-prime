# ADR-0190: Engine fire worked out for each pixel, and one layer of light for engines and shields

- Status: Proposed (owner's 2026-12-28 request to redo the thrusters: "animations, sounds, look, feel, reactions, all").
- Date: 2026-12-28.
- Replaces the attached jet's look of [ADR-0119](0119-layered-nozzle-jets-and-deposited-exhaust-wakes.md), which stays as
  the fallback. What a burn discloses, when it is sent and to whom is unchanged
  ([ADR-0042](0042-thruster-exhaust-presentation.md), [ADR-0114](0114-explicit-thruster-plume-publication-origin.md)).
- Its sounds are [ADR-0189](0189-engine-sounds-by-sort.md). The Plasma shield that shares the light layer is
  [ADR-0063](0063-shield-balance-impact-localization-and-combat-presentation.md)'s 2026-12-28 amendments.

## Context

A jet was a few flat quads whose size followed the thrust the server last sent. It switched on, stepped and switched off,
looked the same for every engine, and lit nothing.

## Decision

D1. **A jet is a volume.** Each is a box the shader walks the eye's way through, adding up the gas it meets
(`EngineFireRenderer`, `engine_fire.fsh`), so it can be looked into from any side and from within.

D2. **Four sorts of engine** (`EngineLook`): an attitude thruster spits needles, a maneuvering engine blasts short and
wide, a main engine throws a long lance with shock diamonds, a lift engine a heavy column that breaks on the ground. The
block decides which, and its class how big.

D3. **A fire has a life** (`EngineFires`). It lights from the nozzle out, eases to its thrust, surges when that jumps,
and heats its throat. It coughs when the engine is damaged. A fire begins only for an engine the server says is burning,
and ends with it: the frame after an engine is cut there is no flame, no hot throat, no light on the hull and no wake of
it. Until 2026-12-29 the flame tore off for 1.1 s and the throat cooled for some four seconds more; the owner saw light on
engines that were off, and asked for none.

D4. **It touches the world.** The view behind the gas wavers, the hull and ground are lit from the picture's own depth by
the 16 strongest jets, and a jet breaks on the world block it blows against. At most 128 jets are drawn in a view.

**Amended 2027-01-01 (owner: the lift engines' green glow lay on the cabin floor).** D4's light was thrown by distance
alone and went through the hull. Each lit engine now has a picture, in its ship's own blocks, of how far it sees in every
direction before the first block that stops light (`HullShade`: 64 by 64 directions, 32 pictures, made on the client
within 3 ms a frame and kept fresh at 0.5 ms). Glass, bars and holes let light in; slopes, slabs and grates stop it where
they stand. A new engine gives no light until its picture is whole. Only the engine's own ship is asked: another ship
alongside, or a building, does not stop it yet, though a face turned away from an engine is no longer lit by it at all.

D4a. **Each sort lives its own way** (`EngineLook.Act`, owner 2027-01-01). A small thruster gives sharp puffs of cold gas
with hardly any light. A maneuvering engine snaps on with a flash and a ring and hammers. A main engine builds up from a
needle into a beam with long pulses. A lift engine is a heavy column with rings rolling down it, and raises dust in the
ground's own colour, up to 1.8 lengths of its flame below it. The light round each beats with its flame. None of it
changes thrust, and D3's end holds for all: cut, they are dark in the next frame. Reduced flash stills every beat and
leaves out the flash.

D4b. **Each sort leaves its own streak**, in the colours of its flame (owner 2027-01-01). What a streak is comes from
the engine's block (`ThrusterTrailHistory.Kind`), as its flame does. It came from the actuator class before, and a lift
engine and a maneuvering engine are not told apart there: lift engines left violet streaks, maneuvering engines blue
ones. A main engine leaves a tight braid with beads running out along it, for 5.5 s; a maneuvering engine torn gouts of
fire with embers, 1.7 s; a lift engine swaying threads of light with flat discs of pressure across them, 3.2 s; an
attitude thruster small puffs with ice in them, 0.9 s. A streak begins inside the flame that leaves it and has no joint
that can be seen: light and width are worked out at each place across it, not for each piece. Its pattern is laid by the
metres flown and stands still in the world. At most 24 engines leave one, the biggest first. D3's end holds: cut, the
streak is gone in the next frame.

D5. **One layer of light** (`LightLayer`), which can hold more than white. Shields and engines draw into it and it is
blurred and laid over the world once a view, after both. Laid one after the other, a ship's exhaust would cover the near
side of the shield it burns behind, since neither leaves a depth.

D6. **It is drawn last**, in a phase of `WorldRenderEvents.LAST` after the space sunlight pass, which would otherwise
shade the light by the hull behind it.

D7. **By day it covers.** Added light cannot be seen before a bright sky, which has no room above it. There the light also
stands in the way of what is behind it, as a flame does, and its colour is seen. How far is the sky's own darkening, and
the brightness of what is behind; in space and at night it is light alone.

## Consequences

- Every core shader here declares the blend it is drawn with, and `LightLayer.done()` puts vanilla's blend state back.
  Left out, the next vanilla shader set its own blend again and the vignette was painted solid black over the whole
  screen: that was the black screen seen in combat on 2026-12-28.
- When a shader does not load, the depth cannot be copied, or a draw fails, ADR-0119's plain jets and the Legacy shield are
  drawn instead, and nothing half drawn is left for the next view.
- Reduced motion holds the flow still; reduced flash leaves out the flicker.
- Not tried: shader packs, which keep their own pipeline.
