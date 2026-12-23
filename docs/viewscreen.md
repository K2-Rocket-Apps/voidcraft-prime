# Main viewscreen

Issue #215 adds a physical `voidcraft:hull_camera` and `voidcraft:viewscreen`. Place a powered
camera on a ship's hull — it looks out from the face you place it against, in any of six directions —
then place adjacent screens with the same face. A contiguous solid rectangle from 1×1 through **48×27**
(16:9, a whole bridge wall; [ADR-0083](decisions/0083-massive-main-viewscreens-and-a-bounded-hull-camera-pass.md))
becomes one panel; any hole, mixed face, 49th column, or 28th row is intentionally refused rather than
partly rendered, and the panel shows its static field. Right-click a panel for the full-screen view and its
instrument overlay; for a refused wall it says which rule it broke — *Panel refused: 49 screens wide; the
most is 48*, *… 28 screens tall …*, *… a gap in it …*, *… a screen facing another way touches it*.

**Big screens.** The Endeavour's main viewscreen is her whole front wall, nine tiles by four, set into it
with her nose behind it. The USS Cosco's main bridge carries sixteen by eight — the largest rectangle of
her front wall under the dome's curve — and her battle bridge twelve by four, deck to deckhead between the
doorways that keep its deck walkable fore and aft (it is one deck under her secondary hull's skin, so four
is as tall as it can be).

Every screen on a ship shows that ship's **main viewer**
([ADR-0078](decisions/0078-one-click-external-views-and-lock-on-overlay-v2.md)): one of six hull views or
the chase view, chosen from a viewscreen console or the Captain's Viewer page. A screen does not hold a
camera link of its own any more, and a client never names a camera, a component or a ship.

| State | Meaning | Display |
|---|---|---|
| `LIVE` | healthy selected camera with served power | current exterior target |
| `DEGRADED` | served camera below 50% health | amber scanlines and exterior target |
| `UNPOWERED` | selected camera has no served allocation | steady static with `UNPOWERED` text |
| `NO SIGNAL` | no camera looks that way, the camera is destroyed, missing or inoperative, or the panel is invalid | steady static with `NO SIGNAL` text |

The camera load is 4 W. Power topology convergence is asynchronous, so a new camera can report
`UNPOWERED` for a tick after a conduit edit before the allocator publishes its next result. A ship that has just been
moved, as a warp moves her, keeps the picture she had until her power is worked out again, 20 ticks at the most.

## One-click external views

A camera looks into one of six **sectors** of the ship's own frame (`+Z` the bow, `+X` port, `+Y` up;
[ADR-0062](decisions/0062-ship-handedness-port-is-plus-x.md)), decided on the server from the face it was
placed on: **FWD**, **AFT**, **PORT**, **STBD**, **UP**, **DOWN**. The seventh view, **CHASE**, is taken
from behind and above the ship, far enough back to show the whole hull; it needs one working camera
aboard. Looking up, the stern is at the top of the picture; looking down, the bow — starboard stays on
the right either way.

| Control | Key | What it does |
|---|---|---|
| FWD AFT PORT STBD UP DOWN | `1`–`6` | every screen aboard shows that sector's best camera |
| CHASE | `C` | the chase view |
| TRACK TARGET | `T` | turn the view toward the Tactical seat's designated contact: a hull camera turns up to 45° off its axis, and says so when the target is beyond that; the chase camera swings round the ship to put it in the middle of the picture |
| ZOOM − / ZOOM + | `-` / `+` | 1×, 2×, 4×, 8×, for every screen aboard |
| RESET | `R` | the ship's default view (FWD when she has a forward camera), 1×, no tracking |

A key for a view with no working camera is greyed out, and says why under its label and on hover:
*no camera*, *camera lost* (destroyed, missing or inoperative), or *no power*. The selected view is lit,
with a bar along its foot so it does not depend on colour.

**Where the controls are.**

- **`voidcraft:viewscreen_console`** — the main viewer's own station, in the bridge creative tab. Right-click
  it to sit at it; several officers may sit at viewer consoles at once. It shows the keys around a ship
  outline, a live preview of what the screens show, and **FULL VIEW** (`F`, `Esc` to come back), which
  puts the picture across the window with the same keys.
- **The Captain's console** — the **Viewer** tab after the display's seven modes (`8` or `V`).
- **Every other bridge console** accepts the same button ids, so the Helm and Tactical screens can host
  the same panel (`ViewerControlPanel`) when their own lanes add it.

**Who may change it.** The press goes to the server like any console command: the seat must be open, its
role must hold the `VIEWSCREEN` command domain (every bridge role does), and the seat must hold its
station's lease. A refusal is said on the action bar. The full-screen view you get by right-clicking a
screen seats nobody, so it cannot change what the ship's screens show: its − and + zoom only your own
image, and it says where to change the view.

**After a restart** the screens show what they showed before: each saves the view it was showing, and
the first to load puts it back.

## Placing cameras for a clean picture

A camera sees across a 70° by 102° field from just outside its face. Anything of the ship inside that
field is in the picture — put a camera behind a nose, under a saucer's rim or beside a nacelle and the
view shows plating. Put each camera where its field is clear of the hull: at the tip of the nose, on the
widest point of a rim, on the spine clear of whatever stands on it. `HullCameraFraming` casts the
camera's rays over the ship's cells and reports how much of the picture is hull; the Endeavour's six
cameras are placed where it reports none (`EndeavourCameraFramingTest`), and none stands in a weapon's
arc, the point-defense cone or a thruster's exhaust. The renderer does not hide your own ship: a crew
should see its nacelle in a PORT view of a hull built that way.

## Render budget

The renderer is local presentation over the already-loaded client level. It never changes server
visibility or tracking.

| Limit | Value |
|---|---:|
| pooled exterior targets | 2; allocated on demand, reused, grown for coverage, released on cap lowering or level exit |
| target resolution | independent 16:9 picture pixels: Low PC 512×288, Low 768×432, Medium 1280×720, High 1920×1080, Ultra 2560×1440, Cinematic 3840×2160 maximum |
| resolution by view | smallest preset rung covering framebuffer demand, clamped to the selected/hardware/allocation cap; no intrinsic tile-density ceiling |
| framebuffers | retained capacity avoids distance/resize churn; two 4K RGBA8 + assumed 32-bit depth targets: **132,710,400 bytes**, excluding driver overhead; see memory caveat below |
| exterior passes per frame | at most 1; the two pictures alternate |
| near picture rate (≤16 m) | at most 20 a second |
| distant picture rate (>16–48 m) | at most 8 a second, and only on every third frame |
| adaptive rate | slowed just far enough that every leased picture's passes take at most **10%** of the time, from their mean cost: a 5 ms pass keeps 20 a second, 8 ms gives 12.5, 20 ms gives 5; never below 2 a second ([ADR-0092](decisions/0092-hull-camera-pass-budgets-its-share-of-the-time.md)) |
| a warp's change of sky | when she fires, jumps, comes out or stands down, every leased picture is due at once, one a frame: a waiting picture would go on showing a sky that is gone ([ADR-0171](decisions/0171-warp-drive-state-machine-transit-and-hazards.md) Amendment 8) |
| maximum player distance | 48 m from the panel's **nearest point** — so from anywhere on a bridge the size of its wall |
| panel bound | 48×27 tiles |
| panel detection | one flood per panel per change of shape (a screen placed, broken, rotated or changing view), never per frame |
| panel drawing | one quad per panel per frame, drawn by whichever of its tiles is drawn first; every other tile returns at once |

**Where a pass's time goes.** Run with `-Dvoidcraft.bridgeDiagnostics=true` and every ten seconds one pass is
sampled: a `viewscreen pass breakdown` line on `voidcraft/viewscreen` names the stages that took its time
(`terrain`, `entities`, `compilechunks`, `visibility`, `overlay` …) in milliseconds of render-thread CPU time.
The pass is also the `voidcraft_viewscreen` section of the F3 pie chart ([ADR-0092](decisions/0092-hull-camera-pass-budgets-its-share-of-the-time.md)).

**Adaptive native pictures (issue #626).** Physical demand is the larger of horizontal coverage and
vertical coverage converted to 16:9, using `ViewscreenImage.coverage`'s angular projection and the actual
framebuffer dimensions. Multiply that demand by the selected coverage percentage. Choose the smallest of
512, 768, 1280, 1920, 2560, 3840 pixels across that covers the result, then clamp to the selected maximum
(Custom can end between rungs). Thus demand 1000 → 1280, 1800 → 1920, 2400 → 2560, 3500 → 3840.
Unknown/non-finite demand chooses 512. A 9×4 Endeavour, 16×8 Cosco, 12×4 battle panel and 48×27 wall
all reach the selected cap when coverage justifies it; none is held to 64 pixels per tile. These are
algorithm examples verified in tests, **not measured GPU examples**.

GUI rectangles use `max(guiWidth, guiHeight × 16/9) × guiScale × coveragePercent/100`. A full view or
Captain/console preview promotes its existing eligible, authorized panel within the same two-slot pool.
Demand expires after the next world frame, so closing/resizing a GUI cannot hold high picture resolution
forever. The physical wall uses the maximum of its own and its consuming GUI's demand. A GUI never
creates a feed for an unavailable panel or asks for world data. The right-click viewer now uses the
available window rather than a fixed 288×162 GUI rectangle.

**Aspect is preserved deliberately.** Every picture and overlay is 16:9, then stretched together over the
panel. A 2:1 Cosco main panel widens both by an eighth, Endeavour 9×4 by about a quarter, and battle bridge
3:1 by two thirds. The world and brackets share the exact aspect, FOV and UVs; no separate bracket
stretch is introduced. Build near 16:9 for an undistorted picture. This change does not declare #298's
partial battle-bridge picture or hitch fixed.

**Logical overlays stay readable.** Layouts remain 256×144 up to nine tiles tall, 320×180 up to eighteen,
and 384×216 above. Picture pixels are independent: 1920×1080 over SMALL is 7.5×; 2560×1440 over LARGE is
6⅔×. The existing orthographic font/overlay geometry is rasterized directly into the picture viewport,
with nearest texture sampling and no intermediate low-resolution image. Header size stays 1/16 to 1/24
of panel height. Projection tests cover all six caps, three layouts, zooms and attitudes.

**GPU residency and fallback.** Texture/framebuffer dimension limits are sampled once on the render
thread. If a maximum cannot fit, select the highest lower preset cap. Allocation checks framebuffer
completeness through Minecraft's `RenderTarget`; a failed allocation frees partial GL objects and descends
through the lower preset sizes. Failures are remembered per slot until a maximum change or explicit
resource reload; total failure leaves a status field and cannot starve the other slot. Replacement-pass
failure preserves an untouched completed image; failure while painting the existing target invalidates it.
The Graphics page distinguishes GPU cap, actual completed picture sizes and allocation/render fallback.
Fabulous is checked **before allocating**, and the diagnostic off switch remains authoritative.

Targets grow only when demand exceeds capacity; smaller pictures use the lower-left viewport and a
half-texel-short UV at partial edges. Lowering the maximum frees oversized capacity before scheduling,
including idle slots and disabled passes. A valid grow replacement is rendered before the old target is
destroyed: the conservative transient upper bound is three maximum targets, **199,065,600 bytes** at
4K with 4-byte colour plus 4-byte depth. Steady-state bound is two. Minecraft requests RGBA8 colour and
an unsized depth-component texture with float input; the driver's actual depth format/bit count must be
measured, so the byte figures are estimates before driver overhead, not measured VRAM. Level unload,
disconnect and shutdown destroy targets. Resource reload permits a fresh failure retry. Window/F11/GUI
scale changes update demand without a new target until more capacity is required.

Secondary effects now read `viewHeight`, not retained target height. The nested pass restores scissor,
polygon offset, colour mask, clear colour/depth, read/draw framebuffer, viewport and existing camera,
frustum, shader and lighting state. No new simulation, networking, authorization or server camera path.

**Verification and limits.** See [issue #626 evidence](../verification/issue-626-adaptive-viewscreens/README.md)
and [ADR-0083 amendment](decisions/0083-massive-main-viewscreens-and-a-bounded-hull-camera-pass.md#issue-626-amendment-adaptive-native-pictures).
Native GPU timings, effects shots, Cosco battle-bridge captures, the lifecycle/compatibility matrix and
owner experience acceptance remain required before #626 closes. Shader-pack universal compatibility is
not claimed. The ADR-0092 cadence/share/floor are unchanged; expensive passes can exceed the share at
the 2 Hz floor, and 4K is nine times 720p's pixel count, not a claim about its FPS cost.

**The pass runs at a rate, not every frame**
([ADR-0083](decisions/0083-massive-main-viewscreens-and-a-bounded-hull-camera-pass.md) D1). Issue #215
re-rendered a near picture on every frame, so its cost grew with the frame rate: 300 world renders a second
at 300 frames a second, both pictures sometimes in the same frame, and every one of them making the
player's own next frame re-apply its frustum — which has Valkyrien Skies rebuild its ship-section list —
because the nested pass leaves its own there. A live profile of the USS Cosco's main bridge put 14% of the
render thread in that pass before its GL work. Now a new picture (a new lease: a view change, or walking
into range) renders at once, a refresh waits for its interval, and only one pass runs in any frame. The
panel is still drawn every frame at the ship's current pose; the picture on it, with its overlay, changes
at the pass rate. The player's frustum is re-applied only after a frame that ran a pass.

Every pass is timed. On `voidcraft/viewscreen`, at `DEBUG` (`INFO` with
`-Dvoidcraft.bridgeDiagnostics=true`), a change of rate and, every ten seconds while passes run, a summary
line say the near and distant rates and the last window's p50 and p95. **`-Dvoidcraft.viewscreen.pass=off`**
turns the pass off altogether — every panel shows its status field — so a frame-time problem can be put on
the viewscreen or cleared of it by comparing a run with and without it. `./gradlew runClient
-Dvoidcraft.viewscreen.pass=off` forwards it to the game JVM by name, as it does
`-Dvoidcraft.bridgeDiagnostics=true` (`gradle/runtime-checks.gradle`); a launcher or any other run
configuration needs it in the game's own JVM arguments.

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

**Shader packs.** With an Iris shader pack in use the pass does not run either: Iris builds the player's own frame
inside `renderLevel`, and a nested call ended that frame early and left the whole screen black. The full-screen view
says *Exterior view unavailable with a shader pack*.

**At warp, under either,** the screens do show a picture: the sky and the bore, without ships or blocks
(`ExteriorPicture`, ADR-0171 Amendment 8). That needs no level pass.

## The tactical picture on the screen

The main viewscreen shows the ship's **Tactical seat's own picture**
([ADR-0066](decisions/0066-bridge-tactical-picture-on-the-main-viewscreen.md)), drawn *into* the image
with the image's own pose and field of view, so the reticle sits on the ship in the picture on the panel,
in the full-screen view, and at every zoom:

- **Marks:** the conformal overlay's brackets, strobes, edge chevrons (off-screen and behind the camera),
  lock rings, lead pips and tags ([tactical-overlay.md](tactical-overlay.md)), in a compact layout. The **selected**
  contact wears the holographic Tactical console's reticle instead of the overlay's bracket, hull box, selection ticks
  and lock ring (Issue #505, ADR-0135 Amendment 3 B8): it flies to a new target, its brackets slam shut, its rings close
  as the lock fills, it flashes when made, turns amber and shakes when degraded, shows a broken ring when broken and
  shatters when lost. It fades as the overlay's mark would for an old or failing fix, and a loose fix keeps a broken
  ring as wide as the fix is loose. Its pip and tag are the overlay's.
- **Status strip** across the top, under the line naming the view (see *The header*): `> #7 HOSTILE · locked 80% · 1.2 km  bearing 45°  closing 20 m/s`, or
  `NO TARGET`, or `TACTICAL UNMANNED` when no one is seated at Tactical.
- **Full-screen view:** the full read-out under the picture — target, lock state and acquisition or
  quality, geometry, the reason a lock is not holding, and other locks held.
- **Seen from Tactical's View:** the seat's own HUD gives a contact behind the hull only a faint bracket
  and lock ring — no tag, card or range-ladder tick — because the screen's picture carries that contact's
  words on target, and the two sets were drawn over each other in the first live capture
  ([tactical-overlay.md](tactical-overlay.md#from-inside-your-own-hull)).
- **Who sees it:** a player aboard the ship within 48 m of a screen showing a picture. The server tests
  the player against a spread of the screen's tiles — every tile it holds a representative within seven blocks
  of, however large the wall (ADR-0083) — so at the edge of that 48 m a player may see the picture a few
  metres before its tactical marks arrive. The server sends
  it; the panel requests nothing. Walk away, or let the screen lose power, and the picture is cleared.
- **Same identity as Tactical:** it is the Tactical seat's report under the same contact numbers, so the
  screen can never show a different designated or locked contact from the console.

## Zoom

The ship's zoom (1×, 2×, 4×, 8×) is part of the main viewer and changes every screen aboard. A zoom
narrows the hull camera's field of view (optically: the half-angle's tangent divided by the zoom), and
the overlay is projected with the same field of view, so marks stay on target. The unseated full-screen
view also has **−** and **+** buttons, the `-`/`+` keys and the scroll wheel: they zoom only your own
client's image of the screen, starting from the ship's zoom, and are dropped when you close the view.

## The header

The picture's top strip says what it is on its first line — the camera or `CHASE VIEW`, the zoom when
above 1×, and `· TRACK` (or why tracking cannot follow) — and whether Tactical is manned; the Tactical
seat's target read-out is on the second line.

Both lines end short of the `TAC MANNED` badge's column. Each is measured with the font and takes the
fullest of its forms that fits the room left of the badge: the read-out drops its closing rate, then its
bearing, then its range, and keeps the target, its relation and its lock; a tracking warning shortens to
`· TRACK: out of arc` or `· TRACK: no target`. Only a line whose shortest form still does not fit is cut
with `…`. On a panel seen at an angle, a read-out that ran the width of the picture lay across the badge
(`ViewscreenStrip`, `ViewscreenStripTest`).

## Client evidence harness

The client harness intentionally lives beside captures rather than in the shipped mod. It is the
place to collect the required rest, translation/rotation, `NO SIGNAL`, `UNPOWERED`, `DEGRADED`,
and 0/1/2-target timing evidence. See
[`verification/issue-215-main-viewscreen/README.md`](../verification/issue-215-main-viewscreen/README.md)
for its setup, host record, measurements, and limits. It must be copied into the client source tree
only for the run and reverted afterwards.

ADR-0078's one-click views, the viewscreen console, the Captain's Viewer page and the lock-on v2 marks
have their own harness, [`verification/issue-286-viewscreen/`](../verification/issue-286-viewscreen/README.md),
which also records the viewer keys' label widths in the client's font and frame-time percentiles per
view. It passed live on 2026-09-28 for ADR-0078. ADR-0083 added to it — the 9×4 screen photographed whole,
a `passes` line of the hull-camera pass's min, p50 and p95 after every `frames` line, the AFT view sampled
with the pass off and with GPU-synced timing, and `AUDIT panel` lines — and that version has not been run
yet.
