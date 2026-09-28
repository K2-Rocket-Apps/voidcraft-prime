# ADR-0078: One-click external views, the main viewer's own console, and lock-on overlay v2

- **Status:** **Proposed** — a new station command domain and role, a new placeable console, a six-way
  hull camera, and a second version of the conformal lock-on marks.
- **Decision date:** 2026-09-28
- **Owner:** Issues #284 (one-click external views) and #286 (viewscreen pass: lock-on overlay v2,
  viewscreen console, clean framing)
- **Prerequisites:** [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md) (the station pipeline),
  [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md),
  [ADR-0046](0046-main-viewscreen-exterior-camera-pass.md),
  [ADR-0052](0052-conformal-tactical-overlay-and-iff-bucket-meaning.md),
  [ADR-0061](0061-whole-ship-systems-display-and-the-captains-feed.md),
  [ADR-0062](0062-ship-handedness-port-is-plus-x.md),
  [ADR-0065](0065-viewscreen-secondary-pass-isolation.md),
  [ADR-0066](0066-bridge-tactical-picture-on-the-main-viewscreen.md)
- **Supersedes:** ADR-0046 D1's *persisted camera link* rule (a screen no longer holds a link to one
  camera; it shows its ship's viewer selection) and its horizontal-only camera facing.
- **Verification:** listed per decision and under *Verification*; live verification is listed under
  *Honest gaps*.

## Context

The Endeavour had one camera, on the bow, and each screen was linked to whichever camera the server
picked first. A crew could not look aft, could not follow a target, and could not tell a screen to show
anything: the only control was the full-screen view's local zoom. The bow camera's picture had the ship's
own nose and arrays across its bottom third. The lock-on marks were flat squares on the glass whose size
said nothing about the ship inside them, and "how far" and "how locked" were read from text.

## Decision D1 — Six sectors, derived on the server from how a camera was placed

A hull camera looks into one of six **sectors** in the ship's own frame (ADR-0062: `+Z` the bow, `+X`
port, `+Y` up): `FWD`, `AFT`, `PORT`, `STBD`, `UP`, `DOWN` (`ViewerSector`, ordinals pinned as a wire and
persistence contract). `voidcraft:hull_camera` now has a six-way `FACING`, taken from the face it is
placed against, so a camera stuck on a hull looks out from it. Discovery authors the component's forward
axis from that facing (`HullCameraDiscoveryRules`), and the server files each camera under the sector its
axis points into (`ViewscreenCameraResolver.sectorOf`). A client never names a camera or a sector for a
ship; it is told each sector's state.

A sector's state is its best camera's: `LIVE` > `DEGRADED` > `UNPOWERED` > `NO_SIGNAL` (a camera that is
destroyed, missing or inoperative) > `ABSENT` (no camera looks that way). Ties go to the lowest component
key, so every screen resolves the same camera. Looking straight up the picture has the stern at its top;
looking down, the bow — either way starboard stays on the right, as in the forward view
(`ViewerSector.imageUp`, `ViewerSectorTest`).

## Decision D2 — Seven views: six hull views, and a chase view

The viewer shows one of seven **views** (`ViewerView`): the six sectors, or **CHASE**.

- **Chase** is client presentation from committed state: a camera behind and above the ship, placed in her
  own frame from her block extent (0.9 × her largest dimension + 4 m from her centre, 18° up, looking 12°
  down) and carried into the world by the same frame-interpolated render transform every other ship pose
  uses (`ViewscreenPose.chase`, through `VsClientShipTransforms`, the one client VS boundary). It is not a
  camera on the hull, so it needs a picture source to exist: the chase view is available only while at
  least one hull camera aboard works, and its state is the best sector's.
- **Tracking** turns the view toward the **designated contact's believed position in the ship's own bridge
  tactical picture** (ADR-0066) — the position the overlay brackets, carried forward over the report's age
  exactly as the overlay carries it — and toward nothing else. A hull camera turns on a ±45° gimbal
  (`ViewscreenPose.aimedAt`); past that it stops at the limit and the header says the target is beyond this
  camera. The chase camera swings round the ship to put the target in the middle of the picture with the
  ship below it (`chaseToward`). With nothing designated, the header says so and the view does not move.
  The client never learns more than the picture already disclosed.
- **Default:** a ship nobody has chosen a view for shows `FWD` when she has a forward camera, otherwise
  the lowest-keyed working camera's sector, so a hand-built ship's first camera still shows.

## Decision D3 — One server-held selection per ship, changed only through the station pipeline

The ship's **main viewer** is one server-held `ViewerSelection` (view or default, tracking, zoom 1/2/4/8)
per ship, in `ViewerSelectionBook`. Every screen on the ship shows it. A console changes it by sending a
vanilla menu button click (`ServerboundContainerButtonClickPacket`, a signed byte), which the console's
block entity turns into a `voidcraft:viewscreen.request_view` command (`ACTION`, so two zoom presses in one
tick are two steps) submitted through `StationGateway` under the seat's own session. The pipeline decides:

- a new `CommandDomain.VIEWSCREEN`, granted to every built-in bridge role (Helm, Tactical, Engineering,
  Science, Captain, Damage Control) and to the new **`voidcraft:viewscreen` role**, which holds nothing else;
- the seat must be open (`NOT_AUTHENTICATED` otherwise), its role must hold the domain (`NO_PERMISSION`),
  it must hold its station's lease (`NO_CONTROL_LEASE`), and the payload must be a
  `ViewerRequestPayload` with no target (`MALFORMED`);
- `ViewerRequestHandler` applies it to the book with `ViewerOrigin.SERVER`. The book itself refuses any
  `ViewerOrigin.CLIENT` change and restore, so no path that is not the pipeline can reach it.

The button ids are `ViewerButtons.BASE` (110) + the request's ordinal: FWD 110, AFT 111, PORT 112,
STBD 113, UP 114, DOWN 115, CHASE 116, TRACK ON 117, TRACK OFF 118, ZOOM IN 119, ZOOM OUT 120, RESET 121
(`ViewerButtonsTest` pins them, their byte range, and that no console's own ids reach them). Every
console reads them before its role's own ids, so any bridge console can host the controls.

*Why one per ship, not per screen:* the issue's viewer is "the main viewer", and a crew arguing over
which screen shows what is a feature nobody asked for. Per-screen channels are a follow-up that only
needs the book keyed by screen group.

**Persistence.** The book is memory. Each screen saves what it showed (view, whether it was chosen,
tracking, zoom, camera cell and facing, signal) in its NBT; after a restart the first screen to tick
restores its saved selection, and a later screen's older save, or any save once an officer has chosen in
this run, does not override it (`ViewerSelectionBookTest`). A retired ship's selection is forgotten, so the
book is bounded by the ships alive.

## Decision D4 — What a client is told: states, never keys

A screen's menu words carry its signal, its camera's ship-local cell and facing (for the render pose, as
before), and the three **viewer words** (`ViewerStatus`: view, chosen, tracking, zoom exponent, signal,
and each sector's state, three bits each, every word under `0x8000` so the signed-short transport cannot
corrupt it). Every bridge console's status carries the same three words at `VIEWER_IDX`. **No component
key and no ship key are sent or saved**: ADR-0046's persisted camera key is dropped on read
(`ViewscreenPersistedStateTest`), and two ships fitted alike send identical words
(`ViewscreenCameraResolverTest.theViewerWordsNameNoComponent`). The client identifies a picture by a
view key it derives from its own ship and view.

## Decision D5 — Lock-on overlay v2, one drawer for three surfaces

The conformal overlay (ADR-0052) draws the same decisions on the HUD, on the main viewscreen and in the
full-screen view (`TacticalOverlayPanel`), so v2 lands on all three at once:

- **Hull-anchored brackets.** The one new field the overlay reads is `SIZE_BAND`, which ADR-0031 already
  discloses from `BASIC` scans. Its bucket stands for a hull size on a scale now named in the shared
  contract (`DisclosureMatrix.SIZE_SCALE_METRES`, 512 m, which `TruthReduction` buckets with). The overlay
  projects a world-aligned cube of that size around the believed position (`OverlayMark.hullBox`); the
  bracket's half-size is the distance to the box's farthest projected corner plus the believed error
  radius, so the corners sit on the hull's bounds, shrink and grow with range and zoom whatever way the
  view is turned or rolled (`TacticalOverlayLockOnTest`), and a looser fix is still a bigger box
  (`ContactPlotPipelineTest`). The designated
  target's box is drawn in perspective. A band says how big, never where, so nothing new is disclosed:
  `TacticalOverlayDisclosureTest` now lists `SIZE_BAND` among the fields the overlay reads.
- **Depth cues.** A mark's depth cue falls with the log of range from 150 m to 4 km; near brackets are
  thicker and brighter, far ones lighter (opacity floor 0.6; 0.85 for the designated target, which never
  fades far). A **range ladder** (50 m to 10 km, log, 100/300/1k/3k/10k) down the left edge ticks every
  believed range.
- **Lock ring.** An acquiring ring starts 12 px outside its settled radius and closes as the acquisition
  fills; at `LOCKED` it snaps with a flash (`LockIndicatorLayout.closingRadius`, `snapFlash`).
- **Lead pip** joined to the bracket's edge by a line; the designated target's is ringed.
- **Target card:** the designated target's tag becomes a card — token, IFF, range, closing rate and the
  lock line (`NO LOCK`, `LOCKING 40%`, `LOCKED`, `LOCK DEGRADED`, `LOCK LOST`) — pinned beside it with a
  leader, or at its edge chevron when it is off screen.
- **Accessibility:** colour-safe palettes carry through; reduced motion holds the ring at its settled
  radius (it only fills); reduced flashing drops the snap; every state keeps its text.
- **Through the hull, no words.** A mark the viewer's own hull hides (ADR-0066 D5) keeps its faint
  bracket and lock ring and carries no tag, no card — the designated target's included — and no range-ladder
  tick; a ladder with nothing to tick is not drawn (`OverlayMark.worded`). The first live capture of a lock
  from Tactical's View showed why: from a bridge, those words lay over the main viewscreen's picture, which
  carries the same contact's tag and ladder on target, and the two tags and the two ladders were drawn over
  each other. The view's own read-out still names the target, and now also carries the firing feedback,
  which the hidden panel's row had floated mid-view. Pinned by `TacticalOverlayLineOfSightTest` and
  `TacticalOverlayPanelTest.throughTheHullNoWords`.
- **The View's foot is its own.** The same capture showed the View's keys, left at their hidden panel's
  rows, lying across the read-out's first line as it grew up from the bottom — and one more line (the
  firing feedback) would have put them over two. In the View the keys it keeps (Next target, Release,
  ZOOM, the View key, Fire, All, Launch and their cycle keys) share one row at their panel columns at the
  very foot of the screen, and the read-out stands on that row, growing upward
  (`TacticalConsolePanel.viewFoot`); the ship's alert strip stands on the read-out. No read-out line is
  ever under a key, and the row never moves as lines come and go: Next target and ZOOM each add lines, and
  a key that jumped from under the pointer would lose the next press. The row lies over the vanilla
  hotbar, which a player seated at an open console cannot use. The overlay's own words — its listing, range
  ladder and tags — stay above the strip and the read-out as last drawn (`TacticalOverlayPanel.render`'s
  reserved foot); a tag whose mark is down in the foot is placed above it. Pinned by
  `TacticalConsolePanelTest.theViewsKeysStayClearOfItsReadout` and
  `TacticalOverlayPanelTest.noWordInTheReservedFoot`; the capture harness records the real rows
  (`AUDIT view`).

## Decision D6 — Clean framing is where the camera goes

The bow camera's picture showed the ship's own nose because the camera sat behind the nose. The fix is
**placement**, with a check that says where a camera frames clean: `HullCameraFraming` casts a 16 × 9
ray grid across the camera's 70° × 102° field from its eye and counts the rays that meet the ship's own
cells within 64 m. It is pure — the caller answers "is this cell occupied" — so a test runs it over a
blueprint. The Endeavour's cameras are placed where it reports nothing of her in the picture
(`EndeavourCameraFramingTest`, which also proves the old bow placement fails it).

Rejected: pushing the near plane out (it cuts the nose off but also a docking target, and it is wrong for
every other camera); hiding the ship's own blocks from the secondary pass (it would need Valkyrien Skies'
shipyard render internals on the client, outside the one client boundary, and a crew *wants* to see their
nacelle in a PORT view of a hull built that way).

## Decision D7 — The Endeavour carries six cameras and a viewer console

One camera per face: bow on the beam turret's back at the tip of the nose `(0, 4, 26)`, stern
`(0, 3, -16)`, port and starboard on the saucer's rims `(±12, 5, 13)`, dorsal on the spine `(0, 7, 2)`,
ventral in the keel `(1, 1, 3)` — each fed by a conduit on one face, each framed clean, and none inside a
weapon's arc, the point-defense cone or a thruster's exhaust (`EndeavourCameraFramingTest`). Her other
fittings are unchanged. A `voidcraft:viewscreen_console` stands on the bridge at `(2, 2, 12)`, and
`scenario sandbox` binds it with the other consoles; `SandboxScenarioIntegrationTest` asserts all six are
powered, every sector reads `LIVE`, and a press at the console turns her screens aft.

## Decision D8 — The viewer's controls: a console, a Captain's page, and one reusable panel

`ViewerControlPanel` is the controls as one component: big one-click keys laid out as a compass rose
around a ship outline (UP, FWD, CHASE / PORT, ship, STBD / DOWN, AFT), then TRACK TARGET, RESET, ZOOM −
and ZOOM +; the live selection lit (with a bar, not colour alone); a disabled key saying why on hover and
under its label (`no camera`, `camera lost`, `no power`); a live preview of the main viewer where there is
room; and a heading that says what is on screen. Shortcuts: `1`–`6` the hull views, `C` chase, `T`
track, `+`/`-` (and `=`/`_`, keypad) zoom, `R` reset. Its layout is engine-free (`ViewerPanelLayout`) and
audited at every GUI size on both hosts (`ViewerPanelLayoutTest`).

- **`voidcraft:viewscreen_console`** is a bridge station block of the `voidcraft:viewscreen` role, shared
  (several officers may sit at viewer consoles), with the panel as its screen and a `FULL VIEW` (`F`) that
  puts the main viewer's picture across the window with the same shortcuts. Assets:
  `blockstates/viewscreen_console.json`, block and item models, three textures drawn by
  `scripts/render-viewscreen-console-texture.py`, English strings, and the bridge creative tab.
- **The Captain's console** gains a **Viewer** page, a tab after the Master Systems Display's modes.
- **The unseated full-screen view** (right-click a screen) seats nobody, so it changes nothing: its − and
  + zoom only that client's image, and it says where the view is changed.
- **Helm and Tactical are not modified here.** Both already carry the viewer words and the server accepts
  the viewer ids from them; adopting the panel is a few lines each (see `ViewerControlPanel`'s javadoc).

The screen's header is two lines: what the picture is (`AFT CAM 4× · TRACK`) with whether Tactical is
manned, and the Tactical seat's target read-out under it. Both lines end short of the Tactical badge's
column (`ViewscreenStrip`): each is measured with the font and takes the fullest of its forms that fits —
the read-out drops closing rate, then bearing, then range, never the target, relation or lock
(`TargetStatus.compactForms`); a tracking warning has a short form — and only a line whose shortest form
does not fit is cut with an ellipsis. The first live capture showed the full read-out, on a panel seen at
an angle, lying across the badge. `ViewscreenStripTest` pins it for every view, zoom, track, crew state
and read-out with a font-width function; the capture harness records the real widths (`AUDIT strip`).

## Consequences

- A new command kind means every `StationCommandBus` that declares `StationCommandKinds.registered()` needs
  a handler for it; the test harnesses register the real one.
- Granting `VIEWSCREEN` to every bridge role widens every seat's grants by one domain: a role's station
  interest set, its ship-alert entitlement and the grants list each contact in its Science report carries
  (one byte per contact) now name it. Nothing is disclosed by it — no disclosure row, alert kind or topic
  keys on `VIEWSCREEN` — and a seat keeps it across a role change, so a move between bridge stations is
  still only its own domains' delta (`StationReplicationTest`, `ShipAlertEntitlementsTest`).
- Camera blocks placed before this change keep their horizontal facing, which the six-way property reads
  unchanged.
- The render-target pool is keyed by view, not camera; it is still two targets (ADR-0046 D3).
- The viewscreen now follows a tracked contact on the client; a picture never moves toward anything the
  bridge picture did not already show.

## Verification

`./gradlew build` runs: `ViewerSectorTest`, `ViewerSelectionTest`, `ViewerStatusTest` (model);
`ViewscreenCameraResolverTest`, `ViewerSelectionBookTest`, `HullCameraFramingTest`,
`ViewerRequestStationPathTest` (leaseholder applies; the Captain may; no lease, unseated, a role without
the domain and a malformed request are refused; a client origin is refused by the book) in the domain;
`ViewerButtonsTest`, `ViewscreenPersistedStateTest`, `ViewscreenStatusWordsTest` (adapter);
`ViewscreenOverlayProjectionTest` (all six views, chase and a tracked view project as the world pass
draws, across attitudes and zooms; tracking and chase framing), `TacticalOverlayLockOnTest`,
`TacticalOverlayDisclosureTest`, `ViewerPanelLayoutTest`, `ViewerControlTest`, `ViewerKeysTest`,
`SystemsDisplayLayoutTest` (client); `EndeavourCameraFramingTest`, `SandboxScenarioIntegrationTest`,
`ViewscreenBlockRegistrationTest` and `ClientAssetCompletenessTest` (bootstrap). ADR-0065's tests are
unchanged and stay green.

## Honest gaps

- **No live run.** No development client or server was launched for this change (the machine's memory
  was shared with other builds); the capture harness in
  [`verification/issue-286-viewscreen/`](../../verification/issue-286-viewscreen/README.md) was written but
  not run, so there are no screenshots, no frame-time numbers for the lock-on v2 overlay or the tracked
  and chase views, and no live proof of the button path beyond the in-process pipeline tests.
- Per-screen channels (each screen group its own view) are not implemented; the viewer is per ship.
- The tracking gimbal is presentation of the same camera, not a modelled mount with its own health.
- Helm and Tactical console adoption of the panel is left to their own lanes.
