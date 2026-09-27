# ADR-0065: Isolating the viewscreen's nested world render from the player's own

- **Status:** **Proposed** — fixes live defects in the exterior pass of
  [ADR-0046](0046-main-viewscreen-exterior-camera-pass.md) and implements the `SECONDARY` pass kind of
  [ADR-0060](0060-client-presentation-pipeline.md) D4 for the one secondary pass that exists.
- **Decision date:** 2026-09-27
- **Owner:** the player-usability pass on the Endeavour's bridge (main-view corruption report)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0046](0046-main-viewscreen-exterior-camera-pass.md),
  [ADR-0060](0060-client-presentation-pipeline.md)
- **Verification:** `SecondaryPassVisibilityTest` (the visibility save-and-restore rule),
  `ViewscreenOverlayProjectionTest` and `ViewZoomTest` (the pass's projection), and every existing
  viewscreen test on `./gradlew build`. **The visual result is not proved by any automated gate**: it
  needs the live client check listed under *Honest gaps*.

## Context

A player near the Endeavour saw a large dark slab hanging in the sky, a patch of sky replaced by
pixelated terrain and water seen from an odd angle, both flickering, and a first-person hand whose
lighting flickered dark. The Endeavour's bridge carries a main viewscreen, and every one of those
symptoms was its nested exterior pass leaking into the player's own frame. `ViewscreenWorldRenderer`
re-enters `LevelRenderer.renderLevel` from `WorldRenderEvents.END` into a 512×288 target, and read
against the 1.20.1 bytecode (`javap -c` on the mapped client jar), `renderLevel` does four things that
nobody undid:

1. **It rebinds the main framebuffer.** `if (shouldShowEntityOutlines()) { entityTarget.clear();
   minecraft.getMainRenderTarget().bindWrite(false); }` runs before entities in every world that has the
   outline shader, and the item-entity copy, the translucent/weather layers and the render-state shards
   ask `getMainRenderTarget()` again. Everything drawn after the first rebind — entities, block
   entities, translucent terrain (water, Valkyrien Skies' translucent ship sections), particles, clouds
   (the slab), weather, and every Voidcraft `AFTER_TRANSLUCENT` effect — was painted from the hull
   camera into the player's image with the window's viewport. That is also why the viewscreen's own
   picture had no beams, torpedoes, impacts or shield hits in it.
2. **It leaves view-space lighting behind.** `Lighting.setupLevel` writes the two shader light
   directions in the camera's view space, and the hand, drawn after `END`, used the hull camera's.
   Distant panels refresh every third frame, hence the flicker. Fog colour and the clear colour leak
   the same way.
3. **Two cameras drive one visibility graph.** `setupRender` compares the camera with `prevCamX/Y/Z`
   and starts an asynchronous full visibility rebuild from whichever camera moved; drains the compiled
   section queue relative to its own camera; re-sorts translucent geometry when its camera is more than a
   block from the last sort (`x/y/zTransparentOld`); and re-applies the frustum only on a rotation
   change, so the in-frustum list — and Valkyrien Skies' ship sections appended to it — can be the
   other camera's. Sections popped in and out.
4. **Fabric's world-render context is shared.** The nested call re-prepares it, so an `END` listener
   that ran after the viewscreen's read the hull camera.

## Decision D1 — Client mixins, in the module that owns the client

`voidcraft-adapter-fabric-client` gains the repository's first client mixin config,
`voidcraft.client.mixins.json` (package `dev.voidcraft.adapter.fabric.client.mixin`, `environment:
client`), kept beside the mixins in that module's own resources so the architecture gate attributes it
correctly. The module already may name Minecraft, Fabric and Mojang types; no Valkyrien Skies type is
named, and no `permit` line changes. The mixins are:

| Mixin | Target | What it does, only while a secondary pass runs |
|---|---|---|
| `MinecraftMainTargetMixin` | `Minecraft.getMainRenderTarget` | answers with the viewscreen's target |
| `LevelRendererSecondaryPassMixin` | `LevelRenderer.shouldShowEntityOutlines`, `renderClouds` | outlines off; clouds not drawn |
| `LevelRendererAccessor` | `LevelRenderer` fields | read/write access for D3 |
| `RenderSystemAccessor` | `RenderSystem.shaderLightDirections` | read access for D2 |
| `GameRendererFovMixin` | `GameRenderer.getFov` | records the world's real FOV and applies the Tactical view's zoom (ADR-0066 D6); main pass only |

Redirecting `getMainRenderTarget` at the method every caller asks — rather than each call site inside
`renderLevel` — also catches the render-state shards and any other mod's code that rebinds "the main
target" during the pass, which is what that code means by it.

## Decision D2 — Shared render state is captured before and restored after

Restored after every pass, including one that throws: the shader light directions, the shader fog
colour, start, end and shape, the clear colour, the level renderer's cull frustum, the chunk compiler's
camera position (which orders compiles and sorts newly built translucent geometry), and the entity and
block-entity dispatchers' cameras (prepared again with the main camera, crosshair entity and hit
result). The pre-existing restore of matrices, framebuffer, viewport, blend, depth, cull and shader
stays; the framebuffer and viewport are now restored after the tactical overlay has been drawn into the
image (`ViewscreenWorldRenderer.finish`).

## Decision D3 — The secondary pass reads the main view's visibility; it never writes it

`SecondaryPassVisibility` (engine-free, unit-tested) brackets the nested `renderLevel`:

- **Before:** `prevCamX/Y/Z` are set to the hull camera's own 8-block cell — `Math.floor(camera / 8.0)`,
  which is what 1.20.1's `setupRender` compares, not the floored block position an earlier revision
  primed (that asked for a full rebuild from the hull camera on every pass) — so it requests no
  rebuild; a pending rebuild the main view asked for, and any deferred-rebuild deadline
  (`nextFullUpdateMillis`, which `setupRender` turns into a rebuild once it expires), are set aside; `x/y/zTransparentOld` are set to the
  hull camera's position, so it re-sorts nothing; the compiled-section queue is drained aside; and the
  rotation is made unequal to anything (`NaN`), so the pass applies its own frustum to the **main
  view's** graph.
- **After:** all of those are put back, the set-aside rebuild request and deadline are honoured (a
  deadline the pass itself set is dropped), the queue refilled,
  and the rotation again made unequal to anything, so the main view's next `setupRender` re-applies its
  own frustum. Re-applying the frustum clears the in-frustum list, which is what makes Valkyrien Skies
  drop the ship sections it added for the hull camera and add them again for the player's
  (`MixinLevelRendererVanilla` clears on that list's `clear()` and re-adds at `setupRender`'s return) —
  without Voidcraft naming a Valkyrien Skies type or calling its internals.

The price is one frustum application (a linear pass over the visible section list with an AABB test
each) per main frame in which a panel refreshed, the same work vanilla does whenever the player turns
their head by two degrees.

## Decision D4 — Fabulous graphics: the pass does not run

Under "Fabulous", translucent terrain, item entities, particles, weather and clouds go into five
window-sized targets composited into the real framebuffer by a post chain that names that framebuffer
directly. The main-target redirect cannot keep that composite off the player's image, and resizing or
swapping the chain per pass is exactly the kind of renderer replacement ADR-0060 rejects. So under
Fabulous no exterior pass runs: the panel shows its status field and the full-screen view says
*Exterior view unavailable under Fabulous graphics*. ADR-0060 D9 left Fabulous undecided pending #250;
this is the decision for the viewscreen until #250 finds a safe composite.

## Decision D5 — Effects render into the viewscreen, from the hull camera

Every Voidcraft world effect already takes its camera from the Fabric context, which the nested call
prepares for the hull camera, so with D1 they now draw into the viewscreen's image: a crew sees the
enemy's beams, its own torpedoes, impacts, shield hits and point-defense streaks on the main screen.
`RenderPass` is the `MAIN`/`SECONDARY` pass kind and target size of ADR-0060 D4; the one renderer that
sized anything by the window (the beam's screen-space width floor) now asks
`RenderPass.viewportHeightPixels()` instead. The viewscreen's `END` listener runs in a phase ordered
after every default-phase listener, so nothing reads Fabric's context after the nested call has
re-prepared it.

## Rejected options

| Option | Why not |
|---|---|
| Redirect each `getMainRenderTarget` call inside `renderLevel` | Misses the render-state shards and other mods' code, which rebind through the same method |
| Skip `setupRender` in the pass and filter the main list by hand | Valkyrien Skies adds ship sections at `setupRender`'s return; skipping it would show ships only when the player's own frustum contained them, so a target behind the player would vanish from the screen |
| Snapshot and restore Valkyrien Skies' ship-section lists | Needs its implementation packages, which ADR-0001 and the module rules forbid |
| Render the viewscreen outside `END` | Still a nested `renderLevel`; the same state leaks, with the hand then drawn over a half-restored frame |
| Keep clouds in the pass and cache their state | Their mesh is rebuilt on the camera's cloud cell; two cameras rebuilt it twice a frame. A screen without clouds is the cheaper honest answer |

## Honest gaps

- **Not seen yet.** No capture has been taken since this change. The coordinator's live check should
  look, near the Endeavour at Fancy graphics with a panel in view and the ship both still and turning,
  for: no dark slab or foreign terrain/water in the sky, no flicker of the hand's lighting, no sections
  popping around the player, and beams, torpedoes, impacts, shield ripples and entities appearing *in*
  the viewscreen's picture. Repeat at Fast, and at Fabulous (expect the "unavailable" text).
- **Sodium** replaces `LevelRenderer`'s chunk path; D3's fields are vanilla's. Under Sodium the pass is
  unverified (ADR-0060 D9's matrix, #250).
- **Other mods' `END` listeners registered in a later phase** would still read the hull camera's
  context; none is known.
- The `RenderSystemAccessor` has no intermediary mapping to generate (Mojang's `com.mojang.blaze3d`
  names are not obfuscated), which the annotation processor reports as a warning.
