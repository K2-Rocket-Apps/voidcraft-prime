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
