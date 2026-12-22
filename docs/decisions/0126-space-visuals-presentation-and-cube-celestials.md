# ADR-0126: Space visuals: visual radii, body presentation, cube celestials, sunlight and motes

- **Status:** **Accepted** by the repository owner for implementation on 2026-10-14. The owner directed both the
  plan and its implementation in the same session, ruling on the three decisions marked **(ruled)**. The rest is
  this record's own proposal.
- **Decision date:** 2026-10-14
- **Owner:** the repository owner's space-visuals request. The work lands on
  [Issue #40](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/40)'s ground (planet visuals) without
  closing it, and leaves [#39](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/39) and
  [#41](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/41) open: see "What this does not do".
- **Prerequisites:** [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md) (D6, D8),
  [ADR-0060](0060-client-presentation-pipeline.md) (D3, D5, D9, D10),
  [ADR-0109](0109-space-content-framework.md) (D5, D14),
  [ADR-0124](0124-fixed-match-arena-reset-and-crash-sweep.md)
- **Research and plan:** [`docs/space-visuals-plan.md`](../space-visuals-plan.md). That document holds the study of
  Genesis (an Apache-2.0 Valkyrien Skies space mod) that motivated this record, the comparison with Voidcraft, the
  phased plan, the visual acceptance record and the screenshots. **No Genesis code, shader, texture or asset is in
  this repository**: the owner ruled that its *ideas* may be used **(ruled)**, and everything here was written for
  Voidcraft.

## Context

Before this record, the space sky was drawn by `SpaceSkyRenderer` in immediate mode with vanilla's
`position_color` program:
- 2,400 stars and some dust;
- a star as a disc with a corona;
- every planet as a 24-segment Lambert-lit disc.

The sky had no texture, no custom shader and no post-processing. The dimension borrowed the End's effects, which
gave it a blue-grey clear colour, a green-tinted forced-bright lightmap and no directional light. A hull in space had
no lit side.

Sol is compressed 100,000:1. Earth's true world radius is about 64 m, so from the Cradle (1.35 to 1.65 Mm away) it
was a sub-pixel impostor point, and a capital ship is larger than it.

The owner asked for space that looks as good as Genesis or better (planets, atmospheres, stars, lighting and
transitions) while keeping Voidcraft's systems and identity.

## Decision D1: a separate visual radius, the same at every distance (ruled)

**What a body may name.** A body in content data may name a `visual_radius_m`, in the same registry metres as its
`radius_m`. It may also name a `rotation` (`period_ticks`, `phase_ticks`, `tilt_mrad`) and a `look`:
- `category`;
- `atmosphere` (`rgb`, `density_permille`, `thickness_permille`);
- `clouds_permille`;
- `ring` (`inner_permille`, `outer_permille`, `rgb`).

These are held server-side as a `BodyLook` per body in a `LookTable`, beside ADR-0109's `AppearanceTable`. The
registry's persisted bodies gain no field.

**How the server uses it.** `SpaceInterestManager` uses the drawn radius for apparent size and level of detail at
every distance. One radius at every distance is what keeps an approach consistent (owner requirement): the body grows
by perspective alone and never swaps size at a level-of-detail boundary.

**Clearance at load.** A visual radius is thousands of times the true one, so a look is admitted only if
`VisualClearance` finds its drawn extent (atmosphere and ring included) clear of the following at every orbital
phase:
- every other body;
- its parent (a moon must orbit outside its planet);
- every content region;
- every curated object;
- the configured match arena.

The test sweeps conservative annuli, so it needs no time. A look that fails is dropped and named
(`VISUAL_OVERLAP`), and its body is drawn at its true radius. A station can therefore never stand inside a planet,
and one planet can never be drawn through another.

**Default values.** These were set with `scripts/space-visual-scale.py`, which sweeps every orbit and fails when an
approved target is missed:

| Body | Visual radius | Seen from the Cradle | Seen from the arena | Seen from the belt |
|---|---|---|---|---|
| Earth (4% air) | 145 km | 10.1–12.3° across | 10.7–11.5° | 3.3–7.9° |
| Venus (3% air) | 82 km | 7.6–10.1° | | |
| Mars | 90 km | 4.2–4.8° | | |
| Mercury | 30 km | 4.7–8.0° | | |
| Sun (true radius) | 6.96 km | 5.3° | 14° | |

**The extent is the corners' sweep.** A body is drawn as a cube whose inscribed radius is the visual radius, and it
turns, so everything above is checked against a sphere √3 times that radius, air included (a ring reaches its own
outer edge). The first version of this decision checked inscribed radii, with Earth at 160 km, Venus at 100 km and a
new moon, New Luna, 240 km from Earth. The in-game capture then put a camera at 1.3 R inside one of Earth's
corners. Counted by corners, those sizes overlapped, and no orbit for the moon cleared both Earth and Venus. So the
sizes came down and the moon was removed (`docs/space-visuals-plan.md`, "Why the sizes came down").

## Decision D2: a body presentation on the wire, and what it discloses

`CelestialProjection` gains `Optional<BodyPresentation> presentation`. It is present for stars, planets and moons,
and `SkyProjectionCodec` moves to version 5: a presence bit in each body's appearance byte, and 21 quantised bytes per
presentation. A sky presents at most `BodyPresentation.MAX_PER_SKY` (7) bodies, stars first and then the largest; the
rest are drawn as plain discs. A presentation carries:
- the surface category;
- the spin axis, the spin angle at game tick zero, and the spin rate;
- `sunward`, the unit direction from the body to its star;
- `depthRank`, the order of the presented bodies by distance, 0 the farthest;
- the atmosphere's colour, density and thickness, the cloud cover, and the ring's edges and colour, as bytes.

**What this discloses.** ADR-0025 D8's rule (no position and no range) holds:
- The spin is a body's own and is the same for every observer.
- `sunward`, with the observer's directions to the star and to the body, closes a triangle whose angles give the
  *ratio* of the observer's distances to the two (by the law of sines), with no radius needed. That is a relative
  range between celestial bodies, which is disclosed here deliberately: the absolute scale still comes only from the
  apparent size ADR-0025 already accepted, and none of this applies to ships, stations or content, which carry no
  presentation. (Stated plainly after the independent review.)
- `depthRank` is an ordering, coarser than the apparent sizes that already rank most bodies.

`SkyProjectionCodecTest.presentationIsNotPositional` pins that the record names no position, distance, range,
coordinate or point, and that its only doubles are the spin.

**Spin authority.** The spin is computed on the server from content data alone, as its angle at game tick zero and
its rate, so every observer sees the same turn. The client turns each body by its own game time, which the server
keeps synced, plus the frame's partial tick. An earlier version sent the angle at the sky's tick and advanced it by
the time since the sky arrived; the in-game capture caught that going wrong. A sky built at one tick reached a
software-rendered client 150 ticks later, Earth showed 22° behind its true turn, and a camera held over a face's
centre stood inside the cube.

## Decision D3: black space, and a galaxy behind the stars

**Dimension effects.** The dimension's `effects` becomes `voidcraft:space` (`SpaceDimensionEffects`):
- black fog and clear colour;
- no sunrise fan;
- no clouds;
- the lightmap still forced bright, so hulls stay readable.

**Galaxy backdrop.** `GalaxyBackdrop` paints, once and on a background thread, a 2048 x 1024 equirectangular picture.
It holds:
- a tilted galactic band with a bulge and a dust lane;
- three faint nebulae.

The sky draws it additively under the stars with vanilla's `position_tex` program, so it needs no fallback. The star
field is denser along the band. `colorSafe` paints the nebulae in a neutral grey.

## Decision D4: stars, planets and moons drawn as cubes (ruled)

The owner asked for the cube look **(ruled)**. Each presented body is one draw of a custom core shader:
- `voidcraft:space_body`: an oriented cube with:
  - a pixel-art face atlas;
  - clouds;
  - an atmosphere limb measured as the ray's closest Chebyshev approach to the cube;
  - a ring with the planet's shadow across it;
  - an overcast fill when the camera is inside the cube.
- `voidcraft:space_star`: a cube of light with a corona and a glare that never shrinks below a few pixels.

Each fragment casts its own ray in the body's frame, where the cube is one unit away with half-extent
`tan(apparent radius)`. The picture is therefore exact at any apparent size, and no vertex stands at a world
coordinate (ADR-0060 D8). A body wider than about a radian is drawn on a box around the camera, so a planet seen from
low orbit is whole.

**Face maps.** `CelestialTextures` paints each body's 3 x 2 atlas of 128-texel faces from a seed hashed from its key,
per category (terran, oceanic, desert, frozen, volcanic, barren, irradiated, gas giant, stellar). Alpha is emitted
light (lava, a photosphere). A map is a hundred thousand texels, so `SpaceTextures` paints it on a background thread
and uploads it on the render thread; until it is ready the body is drawn as its plain disc, and a map that fails to
paint leaves it a disc for good, named once. A resource pack may replace a map at
`voidcraft:textures/space/body/<ns>/<path>.png`.

**Draw order and motion.**
- The scene draws presented bodies farthest first by `depthRank`, before every glyph. A program that fails to load,
`-Dvoidcraft.space.cubeBodies=off`, or an active shader pack draws each body as the plain disc it was (ADR-0060 D5).

## Decision D5: bodies glide between skies

`SkySmoother` glides each drawn body from where it is drawn to where each new sky puts it, over two seconds (about
the server's refresh interval), with a smoothstep so one glide hands over to the next without a kink. A body moving
at orbital speed, drawn at the size Voidcraft now draws planets, would otherwise step every couple of seconds. The
client does not ask the server for velocity, which would disclose motion; a jump of more than about 17 degrees, or
an apparent size that changes by half, is not glided. Nothing reads these values back: they decide where a picture
is drawn, never where anything is.

## Decision D6: sunlight on blocks, with eclipses

`SpaceSunlightPass` runs at `WorldRenderEvents.LAST` in the space dimension:
1. It copies the frame's colour and depth.
2. It rebuilds each pixel's view-space normal from depth.
3. It lights the pixel from the star: a warm key light on faces toward the star, a cool shade on faces away.

**Light that already glows** (a lamp, a console, a beam) keeps its light.

**Distance limits.** The pass fades in between 7 and 14 m from the camera, so the room you stand in keeps its own
light, and fades out by 640 m.

**Eclipses need no new data.** `SunVisibility` measures how much of the star's disc a nearer presented body covers,
from the sky's own directions, apparent radii and depth ranks. A ship in a planet's shadow goes dark.

**Where it does not run.** It is skipped in a viewscreen's nested render, under a shader pack, and with
`-Dvoidcraft.space.sunlight=off`.

## Decision D7: motes for motion

`SpaceMotes` places a stateless field of faint dust fixed in world space. It uses at most 250 motes, from hashed
14 m cells around the camera. `SpaceMotesRenderer` draws them additively and depth-tested, streaked along the
camera's own smoothed velocity:
- they fade out within 6 m of the camera;
- none is drawn inside the box a ship's blocks fill, or under a roof of the world's own blocks. The 6 m fade alone
  left dust hanging in every larger room, where it looked like snow (2026-12-22). A streak counts as inside when any
  part of it is. A ship hidden from this player (ADR-0148) is not counted, so she does not show as a hole in the dust;
- at rest they show at 0.3 of the strength they have at 20 m/s and above, rising smoothly between;
- `motionReduced` turns streaks into dots;
- `-Dvoidcraft.space.motes=off` turns them off.

The stars are effectively at infinity, so without motes a ship crossing space at speed shows nothing moving.

## Decision D8: the last frame across a change of dimension

When the server moves the client into or out of `voidcraft:space` (today `/voidcraftdev space go`, match staging and a
return with `/execute in ... run tp`; later #41's handoff), the client keeps the last frame it drew and shows it,
dimmed, under vanilla's "Loading terrain" words while the next world loads, instead of the dirt background. It is a
presentation of a load the server already decided on: it delays nothing, hides nothing, is never shown for another
dimension change, and a frame older than 20 s is not shown.

## What this does not do (owner requirement: no faked transitions)

- **No surface and no landing.** Flying into a planet's drawn body lands nowhere:
  - Inside its atmosphere shell the sky becomes the atmosphere.
  - Inside the cube itself the view is an overcast fill, and the client says once that there is no surface yet
    (`voidcraft.space.no_surface`, naming #39 and #41).
  - The server knows nothing of it, and nothing collides with a visual radius.
- **Close orbit is a chase.** At today's orbital clock Earth's orbit is 24,000 ticks, about 7.8 km/s in world terms,
  so holding station near a planet means matching that speed. Body and orbit frames are #39's.
- **No overworld transition.** The overworld's sky is untouched, and there is no altitude-driven handoff. Both belong
  to #39 and #41.
- **No bloom.** Bloom is ADR-0060 D9's enhanced path (#260), after the #249 foundation.
- **No shader-pack claim.** Under an active pack the custom programs and the sunlight pass are off.
- **Not judged on a real GPU.** Every screenshot in the plan document is software-rendered (llvmpipe under Xvfb).
  Frame-time claims are limited to bounded work, and `scripts/space-renderer-matrix.sh` on a real GPU is still to be
  run.

## Amendment 1 (2026-11-23): planets turn and orbit ten times slower

The owner found the planets spinning far too fast. The default pack's clocks were compressed for motion you can see:
Earth turned once every 2 minutes (its equator about 7.6 km/s at its drawn size) and went round the Sun every 20
minutes (about 7.8 km/s through `voidcraft:space`, the chase ADR-0170 A4 names). Now:

- **Spin:** Earth, Mars and Tessaly turn once a Minecraft day (24,000 / 24,600 / 24,000 ticks); Mercury 72,000 and
  Venus 120,000 (still backwards by its tilt); Luna turns with its orbit (36,000, so it keeps one face to Earth); the
  stars 120,000.
- **Orbits:** every period ten times longer, Kepler ratios kept: Earth's year is 240,000 ticks (ten Minecraft days),
  about 0.78 km/s, so a hull dropped out beside it stays in its 290 km rendezvous range for minutes, not seconds.
- Every phase is scaled by the same factor, so at tick 0 each body is where it was before: the charts' golden routes
  and every fixture that reads positions at tick 0 are unchanged.

## Consequences

- **Wire size.** A plain body costs what it did; each presented body adds 21 bytes, so Sol's five (the Sun and its
  four planets) add 105 bytes per sky. The worst case (64 bodies at the longest keys, 7 presented) is
  16 + 64 × 151 + 7 × 21 = 9,827 bytes, and at the sky's refresh that is 4,913.5 B/s against ADR-0003's sky share of
  4,915.2 B/s (`SkyProjectionCodecTest`, `SpaceSkyServiceTest`). The cap of 7 is what makes that fit: it is a budget
  limit, not a taste.
- **Version handshake.** A version 4 client is refused a version 5 sky, says so once, and draws its own stars.
- **Pack schema.** The pack's schema stays 1. The new keys are optional and strictly validated: an unknown key under
  `look`, `rotation`, `atmosphere` or `ring` refuses the file, and a bad value drops the element by name.

## Review record

The independent review that ran on this change, and what was fixed after it, is recorded in the plan document.
