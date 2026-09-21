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
lands a live-fire developer command, hard-edged flash billboards up close, and a far-field ribbon
that is sub-pixel at 120m by arithmetic rather than by colour.
[#187](https://github.com/CrazyMan28/voidcraft-prime/issues/187) carries the presentational
follow-ups that came out of those captures.

The harness itself is deliberately **not** part of the mod: it lives in that directory as a
`.java.txt` with a capture script, is copied into the source tree to run, and must be reverted
afterwards. It is evidence tooling, not a `/voidcraftdev` command.
