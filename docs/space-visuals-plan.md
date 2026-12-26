# Space visuals: research, comparison and plan

This is the owner-requested study of how [Genesis](https://github.com/jamesgreen26/genesis) renders space, a
comparison with Voidcraft Prime's own space rendering, and the plan to make Voidcraft's space look as good or better
in Voidcraft's own way.

The decisions it led to are recorded in
[ADR-0126](decisions/0126-space-visuals-presentation-and-cube-celestials.md). Phases 1 to 5 are implemented. The
later phases are planned below and mapped to their issues.

**Licensing.**
- Genesis is Apache-2.0; Voidcraft is all rights reserved.
- The owner ruled that Genesis's *ideas* may be used. No Genesis code, shader, texture or asset was copied, and none
  is in this repository.
- Genesis was cloned into a scratch directory outside the repository, read, and left there.

## 1. How Genesis renders space, and why it looks good

Genesis (Forge 1.20.1, Valkyrien Skies 2.4.10, Lodestone, Pehkui) was read in full where it touches rendering. What
follows is what its code does, not what its screenshots suggest.

**1. Celestials are real objects, drawn per body.**
- A datapack registry holds every celestial: type, size, gravity, colour, a static or orbiting transform provider
  (parent, orbit radius and time, day length), and properties.
- Atmosphere properties are density, thickness, colour and precipitation; star properties are two colours.
- One dispatcher at the `AFTER_SKY` stage sorts the bodies far to near and runs each type's renderer, flushing
  between bodies so per-body uniforms cannot leak.

**2. Planets are cubes.**
- **Faces.** Each planet is a textured cube with a 3 x 2 face atlas (the overworld's is a 768 x 512 hand-made PNG)
  and an optional emissive map.
- **Lighting.** It is lit by N·L against the nearest star with a soft curve and a 0.1 ambient.
- **Shading normal.** The normal is the position on the cube treated as a sphere, so a cube face carries a smooth
  gradient across its terminator rather than flat face lighting.
- **Depth.** Planets write `gl_FragDepth = 1`, so the world always draws over them.

**3. Atmospheres are analytic, not ray-marched.** A larger cube shell is drawn per planet. Its fragment shader finds
the view ray's closest approach to the cube's centre in Chebyshev (L∞) distance by testing the six diagonal planes.
It maps that distance to a glow and blends day, sunset and night colours by the sun's angle. The result is a crisp,
luminous, square limb: the signature look.

**4. The sun is a cube of light.**
- The same closest-approach distance drives a temperature ramp from the star's colours to white.
- A distance-scaled glow fan fades in from afar.

**5. Eclipse shadows are real geometry.** For each planet:
- every other body's oriented box is projected from the star onto the facing cube faces;
- the projections are clipped with Sutherland–Hodgman;
- the polygon goes to the shader as up to eight vertices, with a soft edge falloff.

**6. Ships get directional sunlight from a post pass.** A Lodestone post-processor reconstructs view positions and
normals from depth. It brightens or darkens each pixel by a gamma curve against the direction to the star, fading out
from 512 to 1024 m, and a planet-mask target exempts the bodies. This is most of the cinematic feel: hulls get a hard
terminator.

**7. One sky for two vantage points.**
- **In space**, bodies are drawn at their positions.
- **On a planet's dimension**, the observer is placed on the planet's surface (the "vantage point"), the whole sky is
  rotated by the planet's rotation, and the planet underfoot is drawn as a cube below the world.
- The sky colour, the star brightness and the fake time of day all come from the real star direction.
- Above y 300 to 400 the clouds, rain and biome particles fade out. The atmosphere density fades between y 320 and
  the atmosphere-entry height.
- At an altitude threshold a ship is teleported between the planet dimension and space, preserving its orientation.
- The last frame is captured and shown during the dimension load instead of the dirt "Loading terrain" screen.

**8. Other contributors to the feel.**
- **1/16 scale.** Space is drawn at 1/16 scale: entities are shrunk with Pehkui, and particles move at 1/16. Space
  feels vast at a low cost.
- **Infinite far plane.** It patches `getDepthFar` to an infinite far plane.
- **Starfield.** A three-tint starfield of 4,800 quads.
- **Sound.** An OpenAL low-pass filter on every sound in space.
- **Wormholes.** A wormhole dimension with its own ambience, and a black hole with an accretion shader.

Its two README screenshots show the result:
- a large blue-limbed cube planet with an orange sunset rim against black, with a glowing cube sun;
- a ship with bloom on its engines (the bloom comes from its companion mod or a shader setup, not from Genesis).

## 2. What Voidcraft had

The survey below is file-verified at the commit this work started from, `bfc6de3`.

**Sky renderer.** `SpaceSkyRenderer` draws in immediate mode with vanilla's `position_color` program on a sky shell
100 blocks out. It has no texture, no custom shader and no post-processing. What it draws:
- 2,400 stars, plus dust discs for regions;
- a star as a disc with a 2.4x corona;
- every planet, moon, station and wreck as a Lambert-lit 24-segment disc.

**Projection.**
- **Server side.** `SpaceInterestManager` sends each observer directions, apparent sizes, levels of detail and
  appearances only. ADR-0025 D8 forbids sending positions or ranges, and a test pins it.
- **Client side.** `SkyScene` turns that into draws.

**Scale.** Sol is compressed 100,000:1:
- Earth's world radius is about 64 m, an impostor point from anywhere a player stands;
- the Sun is about 7 km.

**Dimension.** `effects: minecraft:the_end`:
- a blue-grey clear colour;
- a green-tinted forced-bright lightmap;
- no directional light.

**Absent:**
- planet detail, atmospheres, clouds, rings and rotation;
- a terminator on hulls;
- any backdrop;
- any motion cue;
- any transition.

**Strengths kept and built on.**
- The authority and disclosure model.
- The content framework (data packs, LOD, interest).
- The block-built realized content.
- The accessibility settings.
- The ADR-0060 compatibility policy.
- Combat, shield and beam presentation.

## 3. Technique by technique

| Concern | Genesis | Voidcraft before | Voidcraft now (ADR-0126) |
|---|---|---|---|
| Where bodies come from | client registry with positions | server projection: direction and size only | the same, plus a presentation with no position (D2) |
| Planet look | textured cube, hand-made atlas | lit disc | oriented cube with a procedural pixel-art atlas per category, overridable by a resource pack (D4) |
| Visual scale | 1/16 world scale | true 100,000:1 radius, sub-pixel | separate visual radius at every distance, validated against other bodies and content (D1) |
| Atmosphere | analytic L∞ glow, three colours | none | analytic closest-approach glow, data colour, sunset band, forward scatter, inside-the-air sky (D4) |
| Clouds | none on the planet | none | blocky cloud deck turning on its own (D4) |
| Rings | none | none | banded ring with the planet's shadow (D4) |
| Star | volumetric cube with a glow fan | disc with a corona | cube of light with a corona and a never-sub-pixel glare (D4) |
| Backdrop | stars only | stars only | galactic band, bulge, dust lane, nebulae; stars denser on the band (D3) |
| Hull lighting | post pass from depth normals | none (flat bright) | post pass from depth normals, interior-safe near fade, glow preserved (D6) |
| Eclipses | projected shadow polygons on planets | none | sunlight dimmed by the disc overlap measured from the sky itself (D6) |
| Motion cue | none | none | motes fixed in space, streaked by the camera's velocity (D7) |
| Smooth motion | client-side orbits | 2 s sky steps | glide between skies (D4) |
| Fallback | none | n/a | disc path on any shader failure, a property toggle, or a shader pack (D4, ADR-0060 D5) |
| Planet to space | altitude teleport, frame held | none | the last frame is held across a change of dimension into or out of space (D8); the planet transfer itself is #39 and #41 |

### Where Voidcraft goes further than Genesis

- **Authority.** Every visual is driven by the server's projection, never by client-side positions. This is the same
  disclosure model the sensors and navigation rely on.
- **Data-driven variety.** Nine surface categories painted from a seed. A server operator's pack gets distinct worlds
  with no art.
- **Rings and clouds.** Genesis has neither.
- **Galaxy backdrop and band-biased stars.** Space reads as a place.
- **Accessibility.** Colour-safe, motion-reduced and flash-reduced each apply to the backdrop, the glare, the clouds
  and the motes.
- **Eclipses on hulls from the sky itself.** A ship in a planet's shadow goes dark with no new data on the wire.
- **Motion parallax.** It gives the Helm a sense of speed.
- **Load-time clearance.** Validation refuses a visual radius that would put a station inside a planet.

## 4. The plan

### Phases 1 to 5 (implemented in this change)

| Phase | What | Key files |
|---|---|---|
| 1 | Presentation data and authority: `BodyLook`, `BodyPresentation`, `SurfaceCategory`; sky wire v5; pack keys; `LookTable`; `VisualClearance`; visual radius, spin, sunward and depth rank in `SpaceInterestManager`; default pack radii and looks | `voidcraft-model/.../celestial/`, `SkyProjectionCodec`, `SpaceInterestManager`, `VisualClearance`, `SpaceContentFiles`, `default-pack.json` |
| 2 | Black space and the backdrop: `SpaceDimensionEffects`, `GalaxyBackdrop`, band-biased `Starfield` | `voidcraft-client/.../space/`, `adapter-fabric-client/.../space/` |
| 3 | Cube celestials: `space_body` and `space_star` shaders, `CelestialTextures`, `CelestialPass`, `SkySmoother`, disc fallback | `assets/voidcraft/shaders/core/space_*`, `CelestialPass`, `SpaceTextures` |
| 4 | Sunlight and eclipses: `space_sunlight`, `SpaceSunlightPass`, `SunVisibility` | as named |
| 5 | Motes and the transition frame: `SpaceMotes`, `SpaceMotesRenderer`, `TransitionFrame` | as named |

### Later phases (planned, not built)

| Phase | What | Where it belongs | Notes |
|---|---|---|---|
| 6 | Bloom and glare on the enhanced path: the star's glare, engines, beams and shields | #260 after #249 | ADR-0060 D9's reduced-resolution target; off under shader packs and `flashReduced` |
| 7 | Combat lit by the star: shield sheen, beam and hull-impact light tinted by the star's colour, debris lit by the sunlight pass | #255, #257 | reads `SunVisibility`, never decides anything |
| 8 | Planet to orbit to surface: altitude-driven sky blend in the planet's dimension (stars fading in, clouds and rain fading out), the planet drawn underfoot, and the transfer itself | #39 (architecture), #41 (handoff) | the cube renderer and `BodyPresentation` are the visual half #40 asked for. The transfer is built ([ADR-0163](decisions/0163-planet-orbit-and-surface-transitions.md), [ADR-0170](decisions/0170-production-planet-handoff.md)); the sky blend is not |
| 9 | Vacuum sound: muffle by the listener's compartment pressure (ADR-0034) rather than by dimension | a new issue | needs a client-visible pressure signal; Genesis filters every sound in space, which would be wrong inside a pressurised bridge |
| 10 | A nebula kind: a coloured volume as content, drawn by the backdrop's method at its own position | a new issue (VISION D-008 extension) | ADR-0109's kinds are append-only |
| 11 | Distant ships as lit glyphs beyond 192 m | #261 | disclosure-governed |
| 12 | Real-GPU frame budget for the sky: renderer matrix with the new shaders, Sodium and Iris | #250, `scripts/space-renderer-matrix.sh` | not runnable in this container |

Part of phase 8 is built: over Earth, rain and snow fade out between y 300 and y 400 (ADR-0176 Amendment 1).

## 5. Visual scale: targets and values

The targets are approved by the owner, enforced by `scripts/space-visual-scale.py`, and judged in the screenshots:
- **Home skies (the Cradle, the arena):** at least two major bodies 10–14° across at every phase, with the others
  4–8°.
- **The belt:** planets 1–9° across.
- **Orbit:** 60° or more across at 2 R, and filling the view below 1.1 R.

Genesis's own home sky shows its moon about 2° across and its sun about 5.5°.

Output of `python3 scripts/space-visual-scale.py`:

```
body                                cradle             arena              belt
voidcraft:sol               5.31-  5.31 deg   14.03- 14.03 deg    0.22-  0.22 deg
voidcraft:sol/mercury       4.71-  8.00 deg    5.40-  6.57 deg    0.82-  1.14 deg
voidcraft:sol/venus         7.62- 10.06 deg    8.24-  9.14 deg    2.01-  3.73 deg
voidcraft:sol/earth        10.07- 12.30 deg   10.67- 11.50 deg    3.26-  7.88 deg
voidcraft:sol/mars          4.24-  4.84 deg    4.41-  4.64 deg    1.75-  7.80 deg

PASS voidcraft:sol/earth from cradle: 10.07-12.30 deg, wanted 10.0-16.0
PASS voidcraft:sol/venus from cradle: 7.62-10.06 deg, wanted 7.0-16.0
PASS voidcraft:sol from cradle: 5.31-5.31 deg, wanted 4.0-8.0
PASS voidcraft:sol/earth from arena: 10.67-11.50 deg, wanted 10.0-16.0
PASS voidcraft:sol from arena: 14.03-14.03 deg, wanted 10.0-20.0
PASS voidcraft:sol/earth from belt: 3.26-7.88 deg, wanted 1.0-10.0


PASS voidcraft:sol/mercury and voidcraft:sol/venus sweep 304.7 km apart
PASS voidcraft:sol/mercury and voidcraft:sol/earth sweep 603.7 km apart
PASS voidcraft:sol/mercury and voidcraft:sol/mars sweep 1487.8 km apart
PASS voidcraft:sol/venus and voidcraft:sol/earth sweep 6.4 km apart
PASS voidcraft:sol/venus and voidcraft:sol/mars sweep 890.5 km apart
PASS voidcraft:sol/earth and voidcraft:sol/mars sweep 361.7 km apart
PASS voidcraft:sol/mercury sweeps 511.5 km clear of its star
PASS voidcraft:sol/venus sweeps 920.1 km clear of its star
PASS voidcraft:sol/earth sweeps 1219.1 km clear of its star
PASS voidcraft:sol/mars sweeps 2103.2 km clear of its star
```

A cube's silhouette is up to √3 its inscribed size when seen corner-on. The table uses the inscribed radius, which is
what the server reports. The clearance does not: a body turns, so its corners sweep a sphere √3 times its inscribed
radius, air included, and that is the extent `BodyLook.outerExtentMetres` and the script both check.

**Why the sizes came down.** The first values (Earth 160 km, Venus 100 km, both with 6–8% air, and a new moon of
Earth, New Luna, 240 km out) were checked by inscribed radii. A capture at 1.3 R then stood inside one of Earth's
corners, which is how the extent was found to be √3 too small. Counted by corners, Venus and Earth reached 478 km
into the 414 km between their orbits, and no orbit for a moon of Earth cleared both Earth's corners (346 km out) and
Venus's sweep, so:
- Earth is 145 km with 4% air, and Venus 82 km with 3%. Their sweeps are 6 km apart, and the Venus target from the
  Cradle is 7° rather than 8°.
- New Luna is gone. It was added by this change, and the pack has no room for it while Venus reads from the Cradle.
- The home-sky target "two major bodies 10–14°" is now Earth at 10.1–12.3° and Venus at 7.6–10.1°.

## 6. Visual acceptance

The owner ruled that the overhaul is judged by in-game pictures, not by compiling shaders and passing tests. The
capture record, with every picture and its pass or fail against these goals, is in
[`verification/space-visuals/README.md`](../verification/space-visuals/README.md):
- bodies read as massive;
- hulls have a hard terminator;
- an atmosphere limb is visible;
- nothing steps or pops on an approach;
- sizes stay consistent.

## 7. Honest gaps

- **No surface inside the drawn body.** Flying into a planet's cube lands nowhere; the client says so once. A crossing
  to a planet's surface world is asked for at the Helm instead (`/helm orbit enter`,
  [ADR-0170](decisions/0170-production-planet-handoff.md), #39 and #41).
- **Close orbit is a chase at today's orbital clock.** Earth's orbit is 240,000 ticks, about 0.78 km/s in world terms (10x slower since ADR-0126 Amendment 1).
  #39 owns body and orbit frames, and whether planets should move that fast.
- **The interior near fade is an approximation.** The sunlight pass cannot tell an interior from an exterior, so it
  fades in only beyond 7 to 14 m from the camera. A large hangar seen from inside may be shaded.
- **Clearance is conservative.** Two bodies whose annuli touch are refused even when they would never meet in
  phase.
- **Software-rendered evidence only.** No real-GPU frame time was measured in this container. Issue #40 later ran the
  same shaders on a real GPU (an RTX 4070, in vanilla, Sodium and Sodium with Iris) and sampled the home view's frame
  time with the cube planets, with plain discs and with no cubes (a difference too small to resolve above that machine's
  noise): see
  [`verification/issue-40-planets/README.md`](../verification/issue-40-planets/README.md) and
  [ADR-0168](decisions/0168-planet-category-visuals-lod-and-diagnostics.md). That is one machine, not the Linux matrix.
- **Shader packs.** With an active pack the cube bodies and the sunlight pass fall back, and no shader-pack
  compatibility is claimed.

## 8. Review record

An independent review ran in a separate agent context with its own brief: the wire, authority and disclosure, the
pack's validation, and the client's resource lifetimes. It found real defects. Each one below was fixed and
re-verified by running the named tests or the in-game capture again:

| Finding | Fix | Re-verified by |
|---|---|---|
| The tilt byte truncated, so a tilt of -π decoded far from where it was sent | rounds over the whole turn, `/256` on decode | `SkyProjectionCodecTest` |
| `SkyProjector`'s burst allowance left out the presentations, so a full sky could exceed it | `BURST_BYTES` includes `MAX_PRESENTATIONS_BYTES` | `SpaceSkyServiceTest` |
| `VisualClearance` judged looks in the map's order, so which of two clashing bodies was refused could change | judges in the registry's order | `VisualClearanceTest.deterministicOrder` |
| A moon's moon was checked only against its direct parent | every ancestor, and other systems' bodies | `VisualClearanceTest.grandparent` |
| Two ring edges closer than the wire's step quantised to one value, and the presentation refused itself | the outer edge stays at least one step beyond the inner | `SpacePresentationTest.closeRingEdges` |
| A failed backdrop painting was retried every frame and logged nothing useful | painted once, failure logged once, the sky drawn without it | the in-game capture |
| An eclipse was computed against a star with no presentation, from no depth rank | no eclipse without the star's rank | `SpaceVisualsTest.noRankNoEclipse` |
| The ADR's disclosure text claimed `sunward` adds no range; it gives the ratio of two body ranges | the text states the ratio plainly | the ADR, D2 |

The new test for the presentation cap (`SpacePresentationTest.presentationCapKeepsTheStar`) then found one more: with
more than seven presented bodies the star lost its presentation, because bodies over the cap still counted against
it. The cap now reserves the stars' places. The same family of model did the review; no cross-model review was asked
for (AGENTS.md).

### A second review

A second independent review, in its own agent context, took everything after the first in-game captures: the spin
by game time, the corner clearance, the textures painted off the render thread, the capture harness and the docs. It
found more defects, each fixed and re-run:

| Finding | Fix | Re-verified by |
|---|---|---|
| A moon's moon was refused against its grandparent planet whatever its size, and two moons of one planet against each other: every non-root ancestor was judged by its sweep round the star | every pair is judged by both bodies' sweeps about the nearest body they share | `VisualClearanceTest.nestedAndSiblingMoons`, which fails on the old code |
| Clouds snapped the face's own axis as well, so a cloud bank's edge speckled where a float sat either side of ±1 | only the two axes in the face are snapped | the next capture |
| A body with no admitted look is still a turning cube, but its extent left out the corners | √3 for it too | `VisualClearanceTest` |
| `CelestialPass.spinAt` had no test | moved to `BodySpin` in `voidcraft-client`, tested at every period the wire carries, at a negative game time and a partial tick | `SpaceVisualsTest.Spin` |
| The capture's cleanup stopped every development client on the machine | it stops only clients, and their daemons, that this run started | the next capture |
| Stale docs: the turn "from the tick", 64-texel faces, no word of the disc while a map paints; the rotation period's limit undocumented; a precision comment overstated | corrected; `docs/space-content.md` names the 4 to 16,777,215-tick limit | reading |
| The scale script checked less than it said | it checks each planet against its star and each place with its keep-clear radius | the script's output above |

Two of its minor findings were left as they are, deliberately:
- **Ring rounding.** A ring's outer edge can round up past the clearance extent by at most one wire step (1/50 of the
  radius).
- **Eviction pop.** Reaching 48 body maps drops them all at once, and every body is a disc for a few frames while
  they repaint. A sky holds a few dozen bodies at most.
