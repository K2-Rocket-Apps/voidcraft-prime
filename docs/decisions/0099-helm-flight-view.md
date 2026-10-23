# ADR-0099: The Helm's flight view: a chase camera, a navigation plot, and the keyboard

- **Status:** **Accepted**
- **Decision date:** 2026-10-01
- **Owning issue:** #283 (the Helm), under #269; the owner's task list item #34
- **Related:**
  - ADR-0051: the Helm console's instruments.
  - ADR-0062: the Helm's heading convention, which the plot and the camera share.
  - ADR-0077: the throttle and autopilot whose readings the view shows.
  - ADR-0078: the main viewscreen's exterior views, which this does not replace.
  - ADR-0079: the gravity camera, which the chase camera takes over from while the view is up.
  - ADR-0094: the compact combat HUD, whose corner the view leaves alone.
- **Verification:**
  - `FlightViewGeometryTest`: the chase camera's pose and the plot's placement, in the Helm's conventions.
  - `HelmFlightHudTest`:
    - the layout on 1080p at GUI scales 2 to 4 and 720p at 3, beside each combat HUD setting;
    - no overlap with the HUD, the hotbar, or each other;
    - nothing cut short on 1080p.
  - `HelmConsolePanelTest`: the VIEW tab sits clear of every key.
  - `verification/helm-course/capture.sh`: the live run in a real client (see its README).

## Context

The owner asked to "see where you're going": a HUD flight mode with a configurable key, an external or chase
camera, and a navigation plot of position, heading, targets and course.

At the Helm console a pilot saw the panel and, behind it, whatever their own eyes faced on the bridge: usually the
console. The main viewscreen (ADR-0078) shows exterior views, but on a screen across the bridge, not where the
pilot is looking. The panel tells the pilot the heading, the route and the destination as numbers.

## Decision

### D1. The flight view is the Helm console with its panel put away

The flight view is a mode of `HelmConsoleScreen`, not a new screen.
- The console's menu stays open, so the seat, its lease and its course are exactly the panel's.
- Every key in the view presses the panel key of the same name, through the same menu-button id, and the server
  decides it as it decides a click.
- Nothing in the view moves the ship or the player. No new packet, command or server state exists for it.

**How it is reached.** The view is reached with its key, **V** by default (`key.voidcraft.helm.flight_view`, under
Controls → Voidcraft Helm), or the VIEW tab beside FLIGHT and NAV. The same key brings the panel back.
- Esc leaves the console as it always did.
- The view is remembered between consoles, as the page is.

### D2. A chase camera, following her heading only

While the view is up, the camera stands behind her centre and above it, and looks along her heading at a point
half her length ahead of her (`ChaseCamera`).
- **Distance.** A little more than her length behind her: 24 m for a shuttle, about 70 m for the Endeavour, and at most
  400 m, so the Cosco stays inside an ordinary render distance. Its height is 35% of that distance.
- **Pitch and roll.** It follows her heading and not her pitch or roll. A camera that rolled with her would roll the
  horizon, and the horizon is what a pilot reads her attitude against.
- **Where it comes from.** Her pose is the transform Valkyrien Skies already renders her with. Her centre and length
  come from her block extent (ship-local +Z is her bow, ADR-0015).
- **Implementation.** It goes in the same `Camera.setup` hook as the gravity camera, and takes precedence over it
  while the view is up. That hook records, each frame, whether the chase camera took over
  (`HelmFlightView.chasing`). While it has:
  - ADR-0079's view hook does not turn the finished view by her rotation;
  - the first-person hand and the crosshair are not drawn, since vanilla draws them by camera type.

  **How this was found.** The first live run showed her centred at heading 0 and out of frame at 82°. The camera's
  pose was right, but the pilot stands in her artificial gravity on her bridge, and the gravity view hook turned
  the view by her heading a second time.

**Collision correction (Issue [#518](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/518),
PR [#519](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/519)).** Both this
view and ADR-0129's seated chase view previously installed their ideal eye after vanilla/VS camera collision.
An eye inside a foreign hollow hull saw its interior through backface-culled plating. This is a positioning bug;
the correction changes no mesh, depth state, ship physics or culling policy.

- Start the boom outside the carrying hull's expanded model bound, so retraction cannot enter that hull.
  If the ideal eye was inside that bound, extend it just far enough to stand outside.
- Sweep a volume enclosing this frame's actual projection near plane against visual block shapes, including
  overhanging wall tops and moving-piston shapes. World blocks and loaded same-dimension ships participate.
  Ship queries use their render
  transforms in double precision; VS's tick-bound spatial query can exclude an interpolated moving hull.
- Clamp inward immediately; recover outward exponentially by elapsed time. State resets on view, ship and level
  changes, and on disconnect (which no longer runs camera setup). If the exterior anchor itself is obstructed,
  use the normal camera rather than an embedded eye.
- Resolve only the main camera during setup, then reuse that answer after the VS mounted-camera hook and before
  culling. Auxiliary hull viewscreens neither run the query nor overwrite its answer.
- Bound each frame to 262,144 neighbouring-cell considerations shared across world and ships; exhaustion refuses
  the external eye. Reject missed model bounds before block reads and read each candidate block only once per
  sweep. This is a bounded camera query, not a whole-hull scan.

`CameraCollisionGeometryTest`, `ChaseCameraCollisionTest` and `ChaseCameraBoomTest` cover relative approaches,
large coordinates, scale, openings, initial overlap, near-plane clearance, recovery and query bounds.
`scripts/helm-camera-smoke.py` drives both final camera hooks against two moving real ships; its negative control
disables only the collision call in generated classes. Evidence and fixture limitations live in
[`verification/issue-518-helm-camera`](../../verification/issue-518-helm-camera/README.md).

### D3. A strip of readings, and a heading-up plot

`HelmFlightHud` draws over the world:
- **The strip.** The panel's readings, in the panel's own words:
  - speed;
  - heading, pitch and roll;
  - altitude and vertical speed;
  - throttle and power split;
  - the autopilot and its route;
  - the Helm target;
  - the Helm's status.

  Two lines under them name the keys, in the player's own bindings.
- **The plot.** It is heading-up: ahead is up and starboard is right (`NavPlot`).
  - Her own mark is at its centre.
  - The destination the autopilot is flying to is marked on its bearing, with a dotted line to it. For APPROACH and
    FOLLOW, that is the station beside the target.
  - The plot's scale is the smallest ring that holds the destination: 100 m up to 25 km. A destination farther out
    than that is pinned to the ring and worded "Beyond".
  - With no course set, it says so. Without her position, it says that rather than guessing.

**Contacts.** The plot does not draw contacts. The combat HUD's contact plot, which the game draws under any screen,
stays at the top left and shows what this seat can see. A second plot of the same contacts would disagree with it
at the edges.

**Layout.** The overlay keeps clear of what the game owns:
- **The combat HUD's box** at the top left. `HudLayout.reservedBox` sizes it for each HUD setting and GUI scale.
- **The hotbar** at the bottom centre.
- **Each other.**

On 1080p at GUI scale 4, which is 480×270, the strip sits beside the compact HUD and nothing is cut short.
On narrower screens:
- The strip goes under the HUD, or, with no room there either, stays beside it, narrower and cut short.
- The plot stands above the hotbar and shrinks to fit.

### D4. The keyboard flies her

| Key | Default | Panel key it presses |
|---|---|---|
| Forward, back, left, right | the player's movement keys (W, S, A, D) | Forward, Back, Port, Starboard |
| Jump, sneak | Space, Shift | Up, Down |
| Yaw left and right | ← → | Yaw ← and Yaw → |
| Pitch up and down | ↑ ↓ | Pitch ↑ and Pitch ↓ |
| Roll left and right | Z, C | Roll ↺ and Roll ↻ |
| All stop | X | All Stop |
| Scroll wheel | | the throttle, ±5% a notch (the slider's step) |

- **Rebinding.** Every one of these keys is a vanilla `KeyMapping`, rebound under Controls.
- **Hold.** A key held down presses its panel key once. Its auto-repeat is ignored.
- **Presets.** As on the panel, a maneuver is a preset that holds until another key, All Stop or the autopilot
  changes it (ADR-0019 D5). Letting go of the key does not centre the stick.

## Consequences

- A pilot can fly her from outside and see where she is going, without leaving the seat or the course.
- **Server cost.** Nothing new is sent or kept on the server.
- **Client cost.** The camera reads render transforms and performs D2's bounded collision query once a frame.
  The overlay draws at most a few hundred one-pixel dots a frame.
- **What does not render.** The chase camera stands where the player is not, so terrain past the player's render
  distance is not drawn. For the Cosco, at 400 m, her bow can be beyond it on a short render distance.
- **Other players** still see the pilot standing at the console.
- **Mouse look** does not move the chase camera. A free-look orbit is a possible follow-up.

## Alternatives considered

- **A full-screen exterior view, like ADR-0078's viewscreen.** It renders the world a second time into a
  framebuffer. The chase camera renders it once, from where the game's own camera is.
- **Mouse-steered flight.** The Helm's commands are discrete presets (ADR-0019 D5). An analog stick is a separate
  decision, and keys that press the panel keys need none.
- **Contacts on the navigation plot.** That is the combat HUD's job, from the same seat's picture (D3).
