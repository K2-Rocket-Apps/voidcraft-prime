# ADR-0168: Planet categories, level of detail, culling, day and night, and diagnostics

- Status: Accepted for Issue #40.
- Date: 2026-11-16.
- Owning issue: [#40](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/40).
- Builds on: [ADR-0126](0126-space-visuals-presentation-and-cube-celestials.md) (cube celestials, `BodyLook`,
  `BodyPresentation`), [ADR-0163](0163-planet-orbit-and-surface-transitions.md) (planet identity, body and orbit
  frames), [ADR-0060](0060-client-presentation-pipeline.md) (the sky is a registered renderer, D5's fallback, D6's
  reduced nested pass) and [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md) D6
  (the server's level of detail) and D8 (what a sky may disclose).
- Supersedes nothing. Changes one wire detail of ADR-0126 D2 (the sky is version 6, at no cost in bytes).

## Context

ADR-0126 gave every star, planet and moon a cube, a surface map, an atmosphere, clouds, a ring, a turn and a lit side,
and ADR-0163 gave each planet a stable identity and a body frame. What Issue #40 still asked for was the part that makes
that a *system* rather than a picture:

- every initial category, and the traits that compose on it, as validated data, with the moon and the unusual cases;
- a day and a night that are data, not a constant;
- work that scales with what can be seen: a level of detail, culling, a bound on how many bodies cost anything;
- the same authoritative state in the main view and in a window or viewscreen;
- a way to ask the renderer why a body looks the way it does.

None of this changes who decides what. The server owns identity, time, orientation and orbit; the client interpolates
and draws. Nothing below is read back by navigation, collision, or a transition.

## Decision

### D1. Categories are data over one renderer; the pack is the worked example

The nine categories of `SurfaceCategory` (Terran, Desert, Frozen, Volcanic, Oceanic, Barren, Irradiated, Gas Giant, and
the star's Stellar) were already one enum, one painter and one shader. No category has code of its own, and none may:
a new one is a new ordinal (append only), a new painter case, and nothing else.

A category composes with every trait, because the traits are fields of one `BodyLook`: visual radius, rotation (period,
phase, tilt), atmosphere (colour, density, thickness), cloud cover, ring (edges, colour) and, new here, the night side
(D2). Moons are bodies of kind `moon` with an orbit round a planet, judged by `VisualClearance` against the planet and
against their siblings.

[`verification/issue-40-planets/showcase-pack.json`](../../verification/issue-40-planets/showcase-pack.json) is the worked
example and a test fixture: one star and seven planets and a moon (nine bodies) in a second system, carrying every
category, a ring on two kinds of body, a moon orbiting a planet that orbits the star, and the unusual cases the issue
names:

| Case | How the pack expresses it, with no new key |
|---|---|
| Retrograde spinner | `tilt_mrad` past a quarter turn (Dune, 2900) |
| A body on its side | `tilt_mrad` near a quarter turn (Rime, 1590) |
| A body that does not turn | `period_ticks: 0` (Glare) |
| A tidally locked moon | `rotation.period_ticks` equal to `orbit.period_ticks`, `tilt_mrad` 3132 so it turns the way it orbits, and a `phase_ticks` that puts the +X face toward the planet (Luna) |
| A bright night side, a dark one | `day_night.night_light_permille` 200 and 0 (Aqua, Ember) |
| A ringed, clouded body with air | Rime has a ring and air, Jove a ring and air, Aqua clouds and air |

A tidal lock is deliberately *not* a keyword. It is a consequence of two numbers the data already carries (for an orbit
in the registry plane: a spin axis is always tilted in the Y-Z plane, so an orbit with both an inclination and an
ascending node cannot be locked by any tilt), and
`PlanetShowcasePackTest.tidalLock` pins it: the angle between Luna's +X face and the direction to Gaia is the same, to
0.05 rad, every 137 ticks for four orbits, and is within 0.05 rad of zero.

### D2. Day and night are the body's data and its atmosphere

A body's light and shade were a lit side from `sunward` and the spin, plus two constants in the shader. They are now:

- **the night side's light** is `look.day_night.night_light_permille`, 0 to 375 in thousandths of daylight, default 75
  (the value the shader always used, so a body that says nothing looks as it did). The wire carries it in steps of 25;
- **the terminator's width** is derived from the atmosphere (`DayNightLook`): no air is a hard line, a thick atmosphere
  a broad twilight. It costs no field, and an unstated look gets the right one for what the body is made of.

The day side's sweep is the body's own spin over the synced game time, as in ADR-0126 D2, so day and night move with
the authoritative turn and never with a client clock.

**This changes how some bodies look.** The night side keeps what it always did by default, but the terminator used to
be one width for every body, `smoothstep(-0.10, 0.55)`. It is now `(-0.04, 0.20)` with no air and widens to about
`(-0.12, 0.60)` with a full atmosphere, so an airless body (a moon, Mercury) has a harder line than before. Full day is
1.075 whatever the night keeps, so a brighter night side never brightens the day.

**Wire version 6.** The night side rides in the surface byte's high four bits (the category has used four). The sky is
the same size, to the byte: a presentation is still 21 bytes, and the worst case stays at ADR-0126's 9,827 bytes a sky
against ADR-0003's 9,830 (`PlanetShowcasePackTest.wireBudget` measures the showcase's, with the per-sky cap of seven
presentations doing its work on a nine-body system). A version 5 client refuses a version 6 sky and says so once;
without the version bump it would read the night side as an unknown surface and refuse the whole sky with a worse
message.

**Extension hooks, not features.** City lights and storms are Issue #40's non-goals; what exists for them is the seam:
a trait is one optional object in `look` (parsed strictly, an unknown key refuses the file), one field of `BodyLook` and
`BodyPresentation`, and bits in the wire's spare room. `day_night` is the first such trait and was added exactly that
way. The face map's alpha channel is already an emission layer (lava, a photosphere), and a resource pack may replace a
body's whole map. No city light, storm or weather is drawn.

### D3. A level of detail on the client, by pixels across

The server's level of detail (`LodPolicy`) decides what a client is told. The client's own, new here, decides how well
each told body is drawn, from one number: how many pixels across its disc is this frame (`BodyDetail`):

| Tier | Pixels across | What is drawn | What it avoids |
|---|---|---|---|
| `DISC` | under 10 | the body's plain lit disc | no map is painted for it (one it already holds goes with the rest at the cap of 48, on a reload or on disconnect) |
| `SIMPLE` | 10 to 96 | the cube, surface, air, ring | the cloud deck's noise, the grain, the ring's bands |
| `FULL` | from 96 | everything | nothing |

Pixels, not distance, for the reason `LodPolicy` uses angular size: it needs no retuning for a new body or a new
window. A boundary has 25% hysteresis, so a body sitting on one does not flicker. A star is always `FULL`: its glare is
what makes a far one read as bright, and it costs little.

A tier is capped, never raised: by the fast graphics setting (`SIMPLE`), by the viewscreen's nested pass (`SIMPLE`, as
ADR-0060 D6 requires of every nested pass), and by `-Dvoidcraft.space.bodyDetail=full|simple|disc`. A tier change is
not a pop in the thing that matters: a body keeps its identity, place, size, turn and lighting at every tier, and the
size it is drawn at is the server's radius at every distance (ADR-0126 D1).

### D4. Culling that is never wrong about what a player could see

`BodyCulling` spares the draw of a body when:

- **off screen**: the whole of its drawing (cube corners, air, ring, a star's glare) lies outside the cone about the
  camera's look direction that holds its frustum (`ViewCone`). The cone is wider than the frustum, so a culled body is
  never one that could be seen. It is built from the picture's four corners unprojected through the whole projection
  matrix, plus a degree (`ViewCone.containing`), because vanilla multiplies the hurt tilt, the view bob and the nausea
  spin and stretch into that matrix, and an off-axis huge-screenshot tile is one too: a cone read from the matrix's two
  scales alone culled a body at the edge of a stretched view (`PlanetVisualsTest.unprojectedStretched`, added in review);
- **occluded**: a nearer body's opaque disc covers the whole of its drawing. A body's solid is its inscribed disc, the
  size the server reports, which a cube's silhouette is never smaller than. A star has no solid, so a star never hides
  anything; a nearer planet can hide a farther star's whole drawing, glare included.

"Nearer" is the server's depth rank, an order and not a distance, so culling discloses nothing (ADR-0126 D2).

What a drawing can reach is not one number, and the first version got it wrong twice; both are fixed and tested
(`PlanetVisualsTest.insideIsNeverCulled`, `cullReachHoldsTheDrawing`):
- **A body the camera is inside, or could be, is never culled.** A drawing wider than about a radian, or a cube whose
  corner (and air) could hold the camera, is drawn on a box round the camera and fills pixels in every direction, so
  its reach for culling is the whole sky. Looking away from the centre of a planet you are inside does not cull it.
- **The square that draws a body holds the cube that turns in it.** The square's size was a fixed multiple of the radius,
  which stops holding the corner of a turning cube once a body is wider than about 18 degrees; it now holds the sphere
  that circumscribes the cube and its air, and culling uses the square's corner, not the cone's reach.

### D5. One decision, one record, one state for every view

`CelestialPlan` is a pure function from the frame's presented bodies and settings to a decision for each: where it is
drawn, pixels across, tier, reach and whether it is culled. The renderer emits exactly that and `SkyDiagnostics`
records exactly that, so the picture and the diagnostics are one decision and cannot disagree.

The main view and the viewscreen's nested pass go through the same sky, the same glide (`SkySmoother`) and the same
spin by game time, so a window shows the body where, and turned as, the main view does (`PlanetVisualsTest.samePlaceInEveryView`).
Only the detail differs, by the pass's own cap. Two clients agree on a turn from the game time alone, whatever time
their sky arrived or their frame rate (`twoClients`), and a client that reconnects holds no glide and shows the server's
place at once (`reconnect`).

### D6. Diagnostics

| Question | Where it is answered |
|---|---|
| What did this client's last frame do with each body, and why? | `/voidcraftsky`, a client command: per body its surface, depth rank, pixels across, tier, outcome (cube, star, which kind of disc and why, culled and why), the angle it was turned to, the game time and the sky's revision, for the main view and for the viewscreen's pass, the textures held, and why the last sky the server sent was refused |
| What does the server hold, and was each look admitted? | `/voidcraftdev space bodies`: every body's frame centre, drawn radius, spin and tilt and where it is turned at this tick, night side, and from the asking position its apparent size and level of detail, then every refused look with its reason |
| Why was a content file or a look refused? | `space content reload` and the boot log, as before, for everything; `space bodies` repeats only the looks `VisualClearance` refused. An element dropped while the file is parsed (a night light of 376, say) is in the reload reply and the log, not there |

### D7. Maps are bit-identical on every platform

Two players on different platforms must paint the same map from the same key. `Math.sin`, `cos` and `acos` may differ in
their last bit between platforms, so the face painter uses `StrictMath` for them (square roots and floors are already
exact). The result on the machine this was measured on is unchanged, byte for byte, and `PlanetVisualsTest.Golden` pins
one SHA-256 per category so a change to what a category looks like is a deliberate, reviewed change.

### D8. Resource reload, missing assets and settings

Unchanged from ADR-0126 D4 and checked rather than rebuilt: a reload frees every map and repaints; a missing or
wrong-size pack map is ignored and named once; a failed painting leaves the body its disc and `/voidcraftsky` says
`DISC_MAP_FAILED`; a shader that does not load leaves discs and says `DISC_NO_SHADER`; a shader pack turns the custom
programs off and says `DISC_SETTING`. The accessibility settings (colour-safe palette, reduced motion, reduced flashing)
act as before: reduced motion stops the cloud deck's drift, reduced flashing caps a star's glare.

### D9. Review polish of the picture (2026-11-21)

The owner looked at the live frames and asked for every visual weakness a review named to be fixed. Each is a change of
presentation only, inside the cube look of ADR-0126, and none touches the wire, the plan or the server:

| What looked wrong | What changed |
|---|---|
| A star's face blew out to a flat white square and its corona was a square too | `space_star.fsh`: only the very heart whitens and the face darkens toward its edges, so the granulation and the cube show; the corona falls off by angle from the centre, so it is round however the cube turns. The glare was already round |
| A close planet's ground was blurred under crisp cloud cells | `CelestialPass.sharpTexels` draws whole texels from about where full detail begins (a face's 128 texels across 96 pixels) instead of from 192 pixels |
| The atmosphere was a faint line | `space_body.fsh`: the limb beyond the ground is a stronger, wider glow, and the haze over the ground thickens sooner toward the limb |
| A moon face-on read as a flat card | `space_body.fsh`: each face is lit mostly by its own normal (35% of the sphere's, not 55%), and the cube's edges are shaded within 7% of a face, as a block's are |
| Craters were stamped grey discs with bright rings | `CelestialTextures`: a crater is its ground a step or two darker on the floor and a step brighter on a broken rim, with ejecta flecks round the larger ones, and the deepest-in crater decides where two overlap. The barren golden digest changes deliberately |
| A small body seen from its night side was a black hole in the sky | `SpaceSkyRenderer.shade`: the plain disc's limb is lifted by up to 30% of daylight |
| The cloud deck was paint on the ground | `space_body.fsh`: at full detail the deck casts a shadow, the cloud a little toward the star darkening the ground under it |

A suspected fault was checked and is not one: a star drawn over a planet beside it is the server's depth order (the
planet is the farther), and the star adds light rather than covering.

These were judged on frames from a software renderer in a Linux container (`verification/issue-40-planets/live/
linux-llvmpipe-polish/`), not on a GPU; the owner's eye on a real GPU decides whether they are better.

## What this does not do

- No spherical voxel terrain, no surface transfer (#41), no city lights, storms or weather, no civilisation.
- No client visual state is authoritative: culling and level of detail never reach navigation, orbit, collision or a
  transition.
- No change to ADR-0163's frames or transfer.
- A shader pack still turns the custom programs off; no shader-pack compatibility is claimed.
- The viewscreen's nested pass measures pixels with the render target's height; if its picture is a corner of a larger
  target it overstates a body's size and so its tier. Not checked.

## Evidence

Unit and contract: `BodyLookTest` (every value range-checked and named, the nine categories and their order pinned),
`SkyProjectionCodecTest` (version 6, the night side round trip, version 5 refused), `SpaceContentFilesTest.dayNight`,
`PlanetShowcasePackTest` (the showcase parsed by the real parser and judged beside the default pack by the real
clearance, the wire budget, the tidal lock), `PlanetVisualsTest` (level of detail and its cap, culling, day and night, the
plan, two clients, large game times, accessibility, the inspection record, a golden digest per category, and 1,296
category-and-trait combinations through validation, the presentation, the wire and the plan, plus a cost bound).

Live, on a real GPU, with results and their limits in
[`verification/issue-40-planets/README.md`](../../verification/issue-40-planets/README.md):

| Command | What it decided |
|---|---|
| `python scripts/planet-visuals-live.py` | the full scenario on an RTX 4070 in vanilla, with Sodium, and with Sodium and Iris (shaders off): every category named by `/voidcraftsky`, the level-of-detail ladder, off-screen and occlusion culling, the server's `space bodies`, a real resource reload with a wrong-size map, no unexpected warning |
| `... --scenario cap-disc`, `... --scenario cubes-off` | the two settings, and the frame time of the same view three ways |
| `python scripts/planet-two-clients-live.py` | two real clients over LAN and a restart of one: each turns a planet by the game time alone, to under 0.001 rad |

Measured: the showcase's nine-body sky is 543 bytes (271.5 B/s of the 4,915.2 B/s sky share); nine maps held are
3.38 MiB; the celestial pass is a median of 0.11 to 0.15 ms on the render thread. **The cost of drawing the planets as
cubes was not resolved**: the frame is about 2 ms with cubes, with plain discs and with none, and run-to-run noise on
that machine (10 to 50%) is larger than the difference. An earlier batch that appeared to show 0.6 ms was noise, as the next
batch showed; the record says so. The level of detail is claimed to do what it says, not to save a measured amount.

What went wrong first, and was fixed because the live run or a reviewer said so: the showcase's outermost planet was
refused by `VisualClearance` against the default pack's belt (the unit test had judged the pack alone); a check written to
be vacuous had to be rewritten; a planet the camera is inside was culled when the camera looked away, which D4 says cannot
happen; small far bodies were drawn over nearer cubes; and four tests could not fail. All are in the record, with the fixes.

## Consequences

- A content author expresses a planet as data and gets the same renderer, level of detail, culling and diagnostics.
- A bright night side or a hard terminator is a number in the pack and the atmosphere, not a shader edit.
- Version 5 and 6 clients and servers do not talk sky to each other; the message says why.
