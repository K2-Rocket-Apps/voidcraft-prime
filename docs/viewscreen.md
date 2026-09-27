# Main viewscreen

Issue #215 adds a physical `voidcraft:hull_camera` and `voidcraft:viewscreen`. Place a powered
camera on a ship hull, face it toward the exterior direction to show, then place adjacent screens
with the same face. A contiguous solid rectangle from 1×1 through 8×5 becomes one panel; any hole,
mixed face, ninth column, or sixth row is intentionally refused rather than partly rendered.
Right-click a panel for the full-screen view and its instrument overlay.

The server selects and persists the same-ship camera link. A panel does not accept a component key
from another ship and a client does not choose the link, discover a ship, load a chunk, or request
entities. The panel's state is therefore a useful diagnostic:

| State | Meaning | Display |
|---|---|---|
| `LIVE` | healthy selected camera with served power | current exterior target |
| `DEGRADED` | served camera below 50% health | amber scanlines and exterior target |
| `UNPOWERED` | selected camera has no served allocation | steady static with `UNPOWERED` text |
| `NO SIGNAL` | no same-ship camera, destroyed/missing/inoperative link, or invalid panel | steady static with `NO SIGNAL` text |

The camera load is 4 W. Power topology convergence is asynchronous, so a new camera can report
`UNPOWERED` for a tick after a conduit edit before the allocator publishes its next result.

## Render budget

The renderer is local presentation over the already-loaded client level. It never changes server
visibility or tracking.

| Limit | Value |
|---|---:|
| pooled exterior targets | 2 |
| target resolution | 512×288 |
| full refresh distance | ≤16 m |
| distant refresh interval | every third frame, >16–48 m |
| maximum player distance | 48 m |
| panel bound | 8×5 tiles |

`motionReduced` in `config/voidcraft-accessibility.json` replaces degraded motion with deterministic
static/noise and text. All failure states retain their text label in the full-screen overlay.

## What the exterior pass must do

Four things a secondary world render has to get right, each of which was wrong until the
Endeavour's bow camera exposed it (a south-facing camera on a real hull, where the Issue #215
evidence used a camera the defects happened to suit):

| Invariant | What broke without it |
|---|---|
| The camera's view rotation goes on the pose stack handed to `LevelRenderer.renderLevel`, and the pass prepares its own cull frustum from it | `renderLevel` uses that stack as terrain's model-view matrix and vanilla's `GameRenderer` has already rotated it. An identity stack drew every exterior looking due north, so a camera on a south-facing bow filmed the ship's own bridge |
| The far plane is the player's own (`GameRenderer.getDepthFar`) | a 128 m plane clipped the ground inside the fog set up for the full render distance, leaving a hard band of clear colour at the horizon |
| The finished picture is made opaque (alpha alone cleared to one after the pass), and the panel draws it depth-tested with vanilla's decal polygon offset | the level pass clears to the fog colour with zero alpha, and vanilla's textured shaders discard zero-alpha texels whatever the blend state, so the screen block's own texture showed through wherever nothing was drawn; and render layers leave depth testing off, so the panel showed through the bow to anyone outside |
| Each tile's bottom edge takes its slot's lower V | the target's origin is bottom-left; the reverse turned every tile's slice upside down in place |

The same investigation found why the camera faced backwards in the first place: horizontal-only
blocks placed by a block plan kept their default facing
([ADR-0046](decisions/0046-placed-thruster-orientation-and-discovery-refusal.md) D7's correction).
The full-screen instrument line now reads the pose the picture was taken from — world position
and compass heading — rather than the camera's shipyard cell, which is millions of blocks from
anywhere a player has been.

## Keeping the exterior pass off the player's own image

The exterior pass is a nested `LevelRenderer.renderLevel`, and until
[ADR-0065](decisions/0065-viewscreen-secondary-pass-isolation.md) it leaked into the player's frame: a
dark slab of clouds in the sky, terrain and water from the hull camera's angle painted over the sky,
sections popping, and a first-person hand whose lighting flickered. What the pass now does:

| Shared state | What leaked | What the pass does now |
|---|---|---|
| "The main render target" | every rebind inside `renderLevel` put Minecraft's framebuffer back, so entities, translucent terrain, particles, clouds and every effect were drawn over the player's image | `Minecraft.getMainRenderTarget()` answers with the viewscreen's target while the pass runs (client mixin) |
| Entity outlines, clouds, the crosshair block outline | the outline target and the cloud mesh are window-sized and camera-cached; the block outline is the player's own crosshair target | not drawn in the pass |
| Shader lights, fog, clear colour, underwater biome-fog easing | left in the hull camera's view space; the hand was lit from it; `FogRenderer.setupColor` reset or restarted the player's underwater fog easing | captured before, restored after (`FogRendererAccessor` for the easing) |
| Visibility graph (`prevCam*` — vanilla's 8-block camera cell — pending and deferred rebuilds, compiled queue, translucency sort, frustum) | two cameras fought over one graph | the pass reads the player's graph through its own frustum and writes nothing; the player's next frame re-applies its own frustum (`SecondaryPassVisibility`) |
| Cull frustum, compile camera, entity/block-entity dispatcher cameras | left pointing at the hull camera | restored |

**What the picture now shows.** Effects are drawn into the viewscreen from the hull camera: enemy
beams, your own torpedoes and their trails, impacts, shield ripples, point-defense streaks and ships.

**Fabulous graphics.** The pass does not run: Fabulous composites translucency into the real framebuffer
through a post chain the redirect cannot reach. The panel shows its status field, and the full-screen
view says *Exterior view unavailable under Fabulous graphics*. Use Fancy or Fast.

## The tactical picture on the screen

The main viewscreen shows the ship's **Tactical seat's own picture**
([ADR-0066](decisions/0066-bridge-tactical-picture-on-the-main-viewscreen.md)), drawn *into* the image
with the image's own pose and field of view, so the reticle sits on the ship in the picture on the panel,
in the full-screen view, and at every zoom:

- **Marks:** the conformal overlay's brackets, strobes, edge chevrons (off-screen and behind the camera),
  lock rings, lead pips and tags ([tactical-overlay.md](tactical-overlay.md)), in a compact layout.
- **Status strip** across the top: `> #7 HOSTILE · locked 80% · 1.2 km  bearing 45°  closing 20 m/s`, or
  `NO TARGET`, or `TACTICAL UNMANNED` when no one is seated at Tactical.
- **Full-screen view:** the full read-out under the picture — target, lock state and acquisition or
  quality, geometry, the reason a lock is not holding, and other locks held.
- **Who sees it:** a player aboard the ship within 48 m of a screen showing a picture. The server sends
  it; the panel requests nothing. Walk away, or let the screen lose power, and the picture is cleared.
- **Same identity as Tactical:** it is the Tactical seat's report under the same contact numbers, so the
  screen can never show a different designated or locked contact from the console.

## Zoom

The full-screen view has **−** and **+** buttons, and the scroll wheel, for 1×, 2×, 4× and 8×. A zoom
narrows the hull camera's field of view (optically: the half-angle's tangent divided by the zoom), and
the overlay is projected with the same field of view, so marks stay on target. The zoom is local: it
changes only your own client's images of that camera, and returns to 1× when you close the view.

## Client evidence harness

The client harness intentionally lives beside captures rather than in the shipped mod. It is the
place to collect the required rest, translation/rotation, `NO SIGNAL`, `UNPOWERED`, `DEGRADED`,
and 0/1/2-target timing evidence. See
[`verification/issue-215-main-viewscreen/README.md`](../verification/issue-215-main-viewscreen/README.md)
for its setup, host record, measurements, and limits. It must be copied into the client source tree
only for the run and reverted afterwards.
