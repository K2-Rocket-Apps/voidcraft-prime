# Beam discharge presentation

What a client draws when a beam mount fires, where every number comes from, and what has and has not
been checked by eye. Issue #149 took the effect from one flat untextured quad to a layered discharge;
this page is the reference for the result, and the record of which parts of it a real client has
actually been watched drawing.

![A turret and a spinal fired in the same frame](../verification/issue-149-beam-vfx/05-both-side-by-side.png)

*Both kinds in one frame, drawn by the real `WeaponBeamRenderer` in a real development client: the
spinal above, the turret below.*

## What is drawn

Four quads at full detail, one at range, and none past the interest radius:

| Layer | What it is | Colour | Clock |
|---|---|---|---|
| `GLOW` | the wide, dim, coloured outer ribbon | the kind's own colour | the beam's |
| `CORE` | the narrow near-white ribbon inside it | near-white | the beam's |
| `DISTANT` | the single ribbon the far-field fallback draws instead of both | the kind's own colour | the beam's |
| `MUZZLE_FLASH` | a camera-facing billboard at the mount | the kind's own colour | the flashes' own, shorter |
| `IMPACT_FLASH` | the same at the terminus, **only on a committed hit** | the kind's own colour | the flashes' own, shorter |

Plus a bounded burst of vanilla `ELECTRIC_SPARK` particles at the terminus, again only on a hit.

Every one of those answers comes from `WeaponTracerGeometry.Layer`, which reads
`WeaponTracerStyle` — the per-kind table of half widths, lifetimes, colours, alpha scales, LOD
threshold and spark count. The renderer holds no colour table of its own; it fills buffers.

**Two draw calls, not one, since Issue #187.** The three ribbon layers (`GLOW`, `CORE`, `DISTANT`)
stay a flat `POSITION_COLOR` pass — a ribbon has no billboard corners for a texture to soften. The
two flashes move to a second, `POSITION_TEX_COLOR` pass sampling `WeaponFlashAtlas`'s soft radial
falloff, so a muzzle or impact flash reads as a soft bloom up close rather than a texture-mapped
square's visible corners. Both passes stay additive-blended, and the second pass is skipped
entirely on a frame where nothing drawn has a flash quad (every live tracer at `CORE_ONLY` or
`CULLED`).

## How long, how wide, and from where (ADR-0067)

The owner's report from the Endeavour's bridge was that a shot could not be seen at all. Three
reasons, each fixed from the same committed geometry:

- **Lifetime and fade.** A turret burns 14 ticks (0.7 s) and a spinal 20 (1.0 s), both held at full
  brightness for the first 40% of their life and then faded (`Tracer.beamBrightness`). Half a second
  that faded from its first frame read as a one-frame flicker. The turret's 20-tick cycle is still
  longer than its beam, so one mount never has two beams up.
- **Pixel floors, in the target being drawn.** The core, glow and flashes now hold 0.75, 2 and 4 px
  half widths at range (`WeaponTracerStyle.MIN_*_PIXELS`), like the far-field ribbon always did. The
  floor reads the height of the viewport the pass is drawing into (`GlStateManager.Viewport`), not the
  window: inside the main viewscreen's 512×288 pass the window height made every floor about four
  times too thin, and a turret's glow at 90 m was a texel and a half. A floor only ever widens what
  would otherwise vanish; in a full window at the same range nothing changes
  (`WeaponTracerGeometryTest`).
- **A ship this client is not rendering.** `voidcraft:weapon_fire` now also carries the shot's two
  points in world space (106 bytes). A client with the firing ship loaded draws from its render
  transform, as before; one without it — an enemy beyond the range the client is sent ships at — draws
  the same committed points through the identity, and plays the discharge and impact there. The shot
  used to vanish, sound and sparks included.

The terminus is still the server's: a shot that stopped at a shield bubble ends at the bubble, one
that struck a block ends at that block's face, and one that met nothing reaches its maximum range. A
tracer that visibly runs *through* a ship is therefore evidence the server resolved no contact with
it — which the firing seat's console now says in words (MISS, with the direction the mount faces)
rather than leaving to be inferred from a picture.

## Where the geometry comes from

`WeaponTracerGeometry` is the whole coordinate-space boundary of the effect, and the only place
ship-local space becomes world space. A **point** goes through `transformPosition`, a **direction**
through `transformDirection`, and every returned coordinate is measured relative to a caller-supplied
viewpoint in `double` before a renderer casts to `float` — which is what keeps a tracer welded to a
hull a few hundred thousand blocks from the origin instead of jittering as the camera moves.

**Everything faces the viewer.** A flash is a billboard square to the line of sight to its centre. A
ribbon cannot pivot about the beam it is drawn on, so it is widened along the one direction
perpendicular to both the beam and that line of sight. Neither needs a camera type: the caller
already passes the viewpoint every coordinate is measured from, so a viewpoint-relative point *is*
the line of sight to it.

That last part was not the first design. Ribbons were originally widened against world-up, which put
every quad in a horizontal plane; a viewer level with a horizontal beam then saw it edge-on, where
18cm of turret glow projects to well under a pixel, and the discharge thinned to a stipple of
disconnected slivers. [ADR-0043](decisions/0043-point-defense-engagement-presentation.md) had already
predicted exactly this for point-defense streaks at the same width — "not a small defect at that
width but an invisible one" — and Issue #149's screenshots found it in the beam. Both paths now face
the viewer.

## The level-of-detail ladder

`WeaponBeamDetail` decides, from both ends' range, in pure arithmetic no client is needed to test:

- **`FULL`** — glow, core, and both flashes.
- **`CORE_ONLY`** — past the style's own threshold (48m for a turret, 96m for a spinal), one ribbon.
  Despite the name it is *not* the bare core: it is the pre-layering ribbon, at the mean of the core
  and glow half widths and in the firing kind's colour. A 6cm core at 48m is about one pixel, and a
  beam that degrades into invisibility is not a level of detail. Keeping the kind's colour is what
  stops a distant turret and a distant spinal being the same white line.
  Width alone stopped being enough once the ribbon itself got thin enough at range: at 120m a
  turret's pre-layering width is *also* about one pixel, honestly coloured but not legible. Since
  Issue #187, a renderer with a camera in hand widens this ribbon further to hold a minimum
  apparent width in screen pixels — `WeaponTracerGeometry.ScreenSpaceFloor`, read from the frame's
  own projection matrix — rather than letting it thin out as range grows. The floor's own fill-budget
  proof and measured pixel widths are in
  [`verification/issue-187-beam-vfx-followups/`](../verification/issue-187-beam-vfx-followups/README.md).
- **`CULLED`** — past `WeaponFireBroadcast.INTEREST_RADIUS_METRES` (192m), nothing. That is the
  radius inside which a server tells a client about a shot at all, so drawing one beyond it would be
  inventing a discharge nobody was told about. A coordinate that is finite but not drawable is
  refused here too, rather than reaching a vertex buffer as an infinity.

## What bounds the work

Per-frame cost is a function of the live-tracer cap, never of fire rate or ship block count. The cost
that binds an additive translucent pass is **fill**, not vertex count, so the cap is derived from
fill: a layered discharge is exactly twice the width of the single ribbon it replaced, so the
pre-#149 cap of 24 halves to 12 and the old fill worst case is held exactly.
`WeaponTracerStyleTest` pins that derivation, which means widening a style without moving the cap
fails a test rather than quietly spending a budget nobody re-measured.

## Authority

The client renders committed outcomes and decides nothing. `hit` arrives on the wire already resolved
by the server; nothing on the client path re-derives whether a shot connected. All three impact cues
— the impact sound, the impact flash, and the spark burst — follow that one flag, so a confirmed miss
reaches out into space and fades with a muzzle flash at the mount and nothing at its far end.

## Verification

Run `./gradlew build` under Java 17, which is what CI pins.

What a **real client** was watched drawing, in
[`verification/issue-149-beam-vfx/`](../verification/issue-149-beam-vfx/README.md): 16 captures on an
RTX 4070 covering both kinds, hit and miss, a sunlit hull, the three LOD bands with their measured
ranges logged beside them, a hull flying under `/voidcraftdev helm`, and a live dimension change that
took the store from one live tracer to none.

Read that README's "What was not proved" section before relying on any of it. The short version: one
GPU, synthetic fire events until [#107](https://github.com/CrazyMan28/voidcraft-prime/issues/107)
lands a live-fire developer command, and — before
[#187](https://github.com/CrazyMan28/voidcraft-prime/issues/187) — hard-edged flash billboards up
close and a far-field ribbon that was sub-pixel at 120m by arithmetic rather than by colour.

[#187](https://github.com/CrazyMan28/voidcraft-prime/issues/187) is the presentational follow-up
that came out of those captures: the screen-space floor and the textured flashes above, and a
confirmed (not changed) decision on turret core/glow width, all landed and tested. What it could
not do in its own environment is repeat #149's real-client screenshots — see
[`verification/issue-187-beam-vfx-followups/`](../verification/issue-187-beam-vfx-followups/README.md)
for the measured evidence this used instead, and for exactly what a real-client capture at the
same poses would still add.

The harness itself is deliberately **not** part of the mod: it lives in that directory as a
`.java.txt` with a capture script, is copied into the source tree to run, and must be reverted
afterwards. It is evidence tooling, not a `/voidcraftdev` command.
