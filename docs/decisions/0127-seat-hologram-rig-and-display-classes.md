# ADR-0127: The seat's hologram rig, and chair-anchored versus camera-conformal displays

- **Status:** **Proposed**, 2026-10-14, for the owner to accept with the command-experience pull request.
- **Decision date:** 2026-10-14
- **Owner's direction:** the approved command-experience master plan (Revision 2): D2, D3, D11 (T1 as the interim),
  D14 and D16, and the corrections R3 and R4.
- **Owning issue:** a new "command chair hologram rig" issue. This record does not complete #435 (the world-space
  ship hologram on a projector), #433 (wall displays) or #432 (ADR-0125).
- **Implements part of:** [ADR-0060](0060-client-presentation-pipeline.md) D3. That decision makes every new pass a
  row in its pass table. This record adds the row for the seat rig.
- **Amends:** [ADR-0084](0084-msd-hologram-on-the-gpu.md), which gains a world-space reader of its kept hull mesh
  (`SeatShipHologram`) beside the GUI one.
- **Narrows:** ADR-0060 D9's optional "enhanced path". This rig takes no post-process bloom and no custom world-pass
  shader. See D4.

## Context

The owner's verdict on the Captain's hologram was "not in the world". It was drawn inside a GUI screen. The plan's
reference is a canopy HUD:

- the own ship and her weapons on the left glass;
- the target and a contact list on the right glass;
- a conformal reticle, lock ring and flight-path marker in the middle;
- a 3D radar globe on the dash;
- mode tabs and status bars across the top.

The first revision of the plan called all of these "world-anchored to the seat". That was wrong, because there are
two kinds of display with different frames, renderers and audiences (R3).

## Decision

### D1. Two display classes

| | **Class A: chair-anchored** | **Class B: camera-conformal** |
|---|---|---|
| What | The glass sheets (own ship, target, status strip, two focus displays), the radar globe, the own-ship miniature, the emitter lenses, the boot effects | Brackets, strobes, edge chevrons, lock rings, lead pip, range tags, the boresight cross, the flight-path marker, the last fire result |
| Frame | Fixed in seat-local space. Turning the head leaves them where they are | Recomputed each frame from the camera's pose. A mark sits on the direction to its contact |
| Drawn by | `SeatHoloRenderer`: world pass, `AFTER_TRANSLUCENT`, depth-tested against the world | `SeatCanopyHud`: the HUD pass, over the view, reusing the Tactical console's `TacticalOverlayView` unchanged |
| Seen by | The occupant (and, per D6, nobody else yet) | Only the viewer's own client, from that viewer's own report |

### D2. Seat-local space and one conversion

Seat-local space is metres from the middle of the chair's floor cell:

- `+x` is the pilot's right;
- `+y` is up;
- `+z` is the way the chair faces.

`RigPanel` and `HoloRigLayout` (`voidcraft-client`, pure) place every Class A projection there. Each sheet is a patch
of a cylinder about the seated eye (1.29 m above the floor). The layout was drawn for a 70° field of view at 16:9.
`HoloRigTest` checks four things:

- no two projections overlap as seen from the eye;
- the status strip and both glasses are in view looking ahead;
- every projection is inside the seat's head-look clamp;
- every point of a sheet is its distance from the eye.

`SeatFrame` is the **one named conversion** from seat-local space to ship block space, a quarter-turn and a shift.
From there the client's ship render transform takes points to the world, and the camera's position is subtracted.
All of it is done in double before the cast to float, per ADR-0060 D8.

### D3. The boot and the shutdown are presentation of server-confirmed state

`HoloRigLifecycle` is a pure state machine on the client clock. Each frame it is told only one thing: whether the rig
should be lit. That is true while the local player rides a Voidcraft seat, the server has sent the seat's status
(ADR-0126 D3), and the camera is in first person.

**Boot** (milliseconds from the moment it begins):

| ms | What happens |
|---|---|
| 0–150 | Lenses ramp up |
| 0–400 | Floor ripple out to 1.2 m |
| 150–400 | Scan sweep |
| from 400 | Sheets stage in 60 ms apart: brackets, then frame, then glass, then content at 30% with three dropouts, then content in full |
| 600–1300 | Hull miniature rises and the globe's rings draw |

**Shutdown** takes 400 ms: the content collapses to a line, the frames retract and the lenses dim.

**Reduced motion** makes each of these one 150 ms fade, with no ripple, sweep or dropout.

Each sheet's title says whether its feed is **LIVE** or **NO FEED**, from what actually arrived.

### D4. Materials: additive light, vanilla shaders

Everything is drawn with vanilla's position-colour and position-texture-colour shaders, blended additively, tested
against the world's depth and writing no depth. Light only adds, so nothing needs sorting, and a bulkhead between the
eye and a sheet hides it.

This is the one path every renderer takes, Iris with a shader pack included. ADR-0060 D9 asks for that fallback, and
here the fallback is the only path:

- **No custom core shader in the world pass.** The MSD's hull shaders work in GUI pixels.
- **No post-process bloom.** It costs a full-screen pass a frame, and it is unverified under Iris.

Glow is drawn as layered additive geometry instead. Coloured light cast on the cockpit is not possible with the
vanilla light engine and is not faked.

### D5. What each projection shows

Every value is a field of a report the seat's own session was sent. A report that has not arrived is painted as
**NO FEED**, never as zero, and each focus display's title reads LIVE only while the feed its mode shows has arrived.
The fold that produces these values is `SeatHudModel`, which is pure and tested.

- **Own ship (left glass).**
  - From `ship_systems`: six shield faces, power served against demand and capacity, cores running and the hottest,
    and hull losses and breaches.
  - From `tactical_readiness`: banks, with heat and holds.
  - From the seat's Helm words: engines, shields and weapons pips.
  - Outboard of the glass and below it, the own-ship miniature (`HoloRigLayout.HULL_*`, placed so that in any attitude
    it covers no sheet). It is ADR-0084's kept hull mesh (`ShipHologram`, one upload per hull, shared with the MSD),
    drawn by `SeatShipHologram` in the ship's own axes, so it points and rolls as she does.
- **Target (right glass).**
  - `TargetStatus`, the one target read-out every Tactical surface shows (ADR-0066 D4).
  - The T1 class glyph (plan §5.3): an original stylised silhouette sized only by the disclosed size band, labelled as
    a classification, and coloured by the disclosed relation (unknown when none was disclosed). The glass itself is
    amber, the palette's colour for a selected target, never hostile red on a guess.
  - A contact stack of up to five rows from `OverlayContacts`. A decoy reported as a contact is listed exactly as a
    contact with the same fields (ADR-0041).
  - T2, the real 3D target hull from a disclosed `HULL_SILHOUETTE`, is milestone M-E. It is not in this record.
- **Status strip.** Mode tabs, shield, power and cooling bars, NO POWER when the plant reports nothing, and the
  ship's alert ticker (`ShipAlertDrawing`).
- **Focus displays.** One pair per focus mode: flight, combat, power, sensors and systems. The values come from the
  same feeds.
- **Radar globe.** `RadarGlobe` (pure) places a contact with a believed position at that position, in seat-local
  axes, scaled to the smallest of 1, 2, 5 or 10 km that holds it, with a stalk to the equator. A bearing-only
  contact is a strobe on the equator, as far out as its range band. Nothing claims an elevation it was not told.
  Relations colour blips only when disclosed.

### D6. Who sees the rig

**Today, only the occupant.** The renderer draws the local player's own seat only. Plan §6.5's shared crew view,
where bystanders see the SHARED projections from their *own* entitled feeds and PRIVATE projections as shapes only,
is not implemented. It needs Phase 2b's entitled crew-status projection. `RigPanel.shared()` already classifies each
projection, so that work only has to add a reader. Until it lands, nothing about another player's rig reaches anyone.
*(Amendment 2 builds the part that needs no new feed: an occupied chair is a 6 m display of the bridge picture, and
a bystander's client paints its shared sheets from that.)*

### D7. Budgets

| Item | Budget |
|---|---|
| Sheets | Painted into five pooled `TextureTarget`s (about 7.6 MB of colour and depth) |
| Repaints | Only when what they paint changed (a value hash of the inputs: records, not arrays, and the Helm words by the serial of the status that carried them) or the boot moved, at most 20 a second per sheet, at most 2 sheets a frame, the stalest first so no sheet starves however slow the frames |
| Geometry | 8 segments per sheet, rebuilt per frame |
| Globe | At most 64 blips |
| Hull miniature | The MSD's kept buffers, with its own scan and upload budgets (ADR-0084) |
| Nobody seated and no rig shutting down | One early return a frame |

A measured frame-time budget against the plan's §10 (≤ 1.5 ms p95 seated) is still owed. It is recorded with the live
capture's numbers in `docs/command-experience.md`.

### D8. The way out is always written

While the rig is dark (not booted, shutting down, or the server's status not yet arrived) the canopy layer writes,
at the foot of the view, which key stands the pilot up and which releases control (ADR-0125 D6). It writes them too
while the ship reports no power, lit or not. A stand-up or release hold shows its progress there.

The standing combat HUD (`ScienceHud`) and the ship alert HUD (`ShipAlertHud`) yield to the rig while it is lit: the
seat's picture and the ship's alerts are on its glasses, and drawn again over the view they would cover the canopy.
The canopy draws the console overlay in its compact form, without the console's text column (whose caption speaks of
dragging to look). Above the hint line it names the fire group the trigger fires and whether mouse flight is on, and
with mouse flight on it draws the virtual stick's ring and where the stick is held, since the stick does not
re-centre by itself.

## Consequences

- One new pass in ADR-0060's table: **seat rig**, world, `AFTER_TRANSLUCENT`, additive, depth test on, depth write
  off, local player only, zero cost unseated.
- The Tactical console's overlay is now drawn in two places: its own View, and the seated canopy. It is the same
  class with the same inputs.
- **Tests:**
  - `HoloRigTest`: layout, the seat frame, the boot and shutdown, the globe including decoy indistinguishability,
    and the panels' fold.
- **Live evidence:** `verification/command-seat/capture.sh` photographs the boot, the lit rig in four directions,
  designation and fire, a blackout, and the stand-up, from a real client.

## Alternatives considered

- **Drawing every projection in screen space.** The panels would follow the head, which is the opposite of a
  physical cockpit. Nobody else could ever see them.
- **Porting the MSD's custom hull shaders to the world pass.** Their uniforms are in GUI pixels, and a custom world
  shader is exactly what a shader pack breaks.
- **Meshing the target from the client's own copy of its blocks.** That would expose decoys, interiors and identity
  (ADR-0031, ADR-0041). It is rejected in the plan; M-E's disclosed silhouette is the route.

## Amendment 1 (2026-10-14): in first person the readouts are a screen HUD; the Halcyon's canopy is glass

**Why.** The owner judged the first live run against their reference (Star Citizen's canopy HUD). Two problems:

- The flat sheets anchored in the cockpit were blurry. Each is a quad a metre away, so its text is resampled
  across a handful of pixels at any normal GUI scale.
- The pilot looked at walls. The Halcyon's "canopy" was the opaque `viewport_panel`, so open space never filled
  the view.

The reference shows the opposite: the world through clear glass, with crisp readouts laid over it. This amendment
moves the line between the two display classes for the occupant's own first-person view. It does not change what
any display shows or where its data comes from.

**A1. In first person, the occupant's readouts are a screen HUD.**

- `SeatScreenHud` draws them on a `HudRenderCallback`, in screen space, with `HudInk`:
  - every line is one real pixel with a soft additive halo, whatever the GUI scale;
  - text is drawn at a whole multiple of the font's pixels (`HudInk.textScale`), so no glyph is resampled.
- The layout follows the reference:
  - **top band:** focus tabs, a status line and the first alert;
  - **left column:** own ship. The MSD's ADR-0084 hull hologram is drawn through `SeatShipSchematic` into a GUI
    viewport, with six face gauges, plant and storage bars, and per-mount readiness and heat;
  - **right column:** the target. A turning class hologram (`TargetHologram`, T1, sized by the disclosed size band
    and coloured by the disclosed relation), the shared `TargetStatus` read-out, the lock bar and the held
    contacts;
  - **centre:** speed and throttle tapes, a lock reticle (closing arcs while acquiring, amber while degraded, a red
    ring with one pulse on lock) and the banks' readiness arcs;
  - **bottom:** the focus mode's power pips.
- **What A1 keeps from D3 and D5:**
  - Every value is a field of the seat's own reports; a missing report reads NO FEED.
  - The boot and shutdown are the same `HoloRigLifecycle` frames: panels trace their frames, fill, then flicker
    in; standing up squashes them to a line.
  - Reactions come only from state changes the client was sent:
    - a face's charge falling by more than 15‰ flashes that face;
    - a new salvo sequence shows its hits on the reticle;
    - a lock reaching LOCKED pulses once;
    - generation and capacity both reaching zero gives the NO POWER flicker and shake.
  - Reduced motion removes the flicker, shake and scan line. Reduced flashing caps the flashes.
- **Vanilla HUD hidden while seated in first person:** `GuiSeatMixin` hides the hotbar, experience bar, selected
  item name and crosshair. The seat's own boresight replaces the crosshair. Nothing else is suppressed: chat, the
  action bar, F3 and screens are untouched.

**A2. What stays in the world.**

- These remain physical projections in the cockpit, visible to the occupant in every view:
  - the emitter lenses;
  - the deck ring;
  - the boot beams fanning from the dash to the globe;
  - the dash's radar globe, which now turns two meridians and sweeps its equator.
- The flat sheets and the hull miniature still draw in the world, **but only when the camera is not first person**:
  third person now, and the crew view of Phase 2b later. D1's Class A is unchanged for anyone looking at the chair
  from outside.

**A3. The Halcyon's canopy is glass.**

- New blocks, in `adapter-fabric/hull`:
  - `voidcraft:canopy_glass`: clear, tinted, skylight-transparent, culling against itself;
  - `voidcraft:canopy_slope`: a 45° glass wedge;
  - `voidcraft:hull_slope` and `voidcraft:hull_slope_inverted`: plating wedges.
- Each wedge is a `voidcraft_mesh_v1` mesh written by `scripts/render-hull-shapes.py` and pinned by
  `HullShapeMeshTest`. They are sealing (`ProductionSealCatalog`) and armoured (`ProductionMaterialCatalog`) like
  the plating and glass they replace.
- The Halcyon is redrawn with them:
  - a windshield, side glass and roof glass around the Conn seat;
  - raked glass at the shoulders and the nose;
  - bevelled roof, belly and nacelle edges;
  - swept wings with sloped tips.

  - the Conn seat raised a cell on a plinth, with a step in front, over a dash that slopes up to the coaming, so the
    seated eye stands about 1.3 m over the dash and the windshield shows space;
  - a faired chin lip, coaming lights, flank running lights and engine glows.

  The live run also found a fitting defect: a light search array resolves no more than BASIC
  (`SensorArrayTuning.inClass`), and her survey array looked down, so she could never classify or lock what she
  pointed at. Both arrays now sit in blisters on the chin, looking forward. `SoloScenarioIntegrationTest` asserts
  that the Conn classifies and locks the drone, and still carries her weight on every manoeuvre. She is 686 blocks
  (`HalcyonHullTest`).

**A4. The targeting marks in the seat are CockpitTargeting's.**

- They come from the same `TacticalOverlay.compute` frame the Tactical console uses, so disclosure is identical.
- They are drawn with the HUD's pen from any camera:
  - **Bracket by fix.** An exact fix is bracketed at its own size. A loose one (`fuzzy()`) gets a tight, broken
    bracket on its believed position, and a faint broken ring as wide as the fix is loose.
  - **Stale tracks** are drawn broken.
  - **Lock states each have their own mark:** LOCKED, DEGRADED, ACQUIRING and BROKEN.
  - **Tags** carry token, relation word and range. No tag is drawn for a mark seen through the hull (ADR-0078 D5).
  - **Colours** are the viewer's palette, colour-safe included.
  - **Jamming** and the count of hidden marks are written under the reticle.

**What this reverses.** Under "Alternatives considered", the first bullet rejected screen-space projections
because they follow the head and nobody else could see them. Both remain true, and both are now accepted for the
occupant's own first-person view only:

- the world projections still stand in the cockpit for the head to move against;
- other people's view of the chair is still drawn in the world (A2).

**Evidence.** `verification/command-cockpit/capture.sh` is a real development client in `voidcraft:space`. It runs
`scenario solo` and photographs, at a normal GUI scale:

- the Halcyon outside;
- the boot;
- open space through the canopy;
- designation and lock on the drone;
- a salvo and the drone's return fire;
- third person;
- a blackout and the shutdown.

It films the run as `cockpit.mp4`.

## Amendment 2 (2026-10-14): the crew's view of an occupied chair, version 1

**Why.** D6 left the shared crew view (plan §6.5, D14) to Phase 2b. This amendment builds the part of it that needs
no new feed. The own-ship part still waits on the crew-status projection.

**C1. An occupied chair is a display of its ship's bridge picture.**

- While a chair is occupied, the server treats it as one more display of the ship's ADR-0066 tactical picture.
- It is read from `TacticalPictures.CHAIR_READ_RADIUS_METRES`, 6 m, instead of a wall screen's 48.
- `TacticalPictures.chairReaders` names who reads through it: an online player aboard that ship, within 6 m of one
  of its occupied chairs, who is not sitting in a chair themselves.
  - A seated player is never a reader through a chair. Their own seat's feeds already carry everything the picture
    would.
  - Anyone not aboard reads nothing through a chair.
- **A chair narrows an entitlement and never opens one.** Only a ship whose picture is already on a live screen
  (`ViewscreenDisplayIndex.live`) has chair readers, and they are sent that same picture. On a hull with no screen,
  such as the Halcyon, nobody reads anything through her chair.
  - The independent review found this. As first written, the Conn seat's own Science report (a Conn observer is
    the picture source of a ship with no Tactical seat) went to anyone aboard within 6 m of the cockpit, a
    disclosure nothing on that hull made before.
  - `TacticalPicturesTest.chairReaders` now pins it.
- `TacticalPictureReplicationHook` reads the occupied chairs (`SeatService.occupiedStations`) and the seated players
  once a refresh, not once a reader.
- A reader who walks away is sent the existing clear.

**C2. A bystander's client paints the chair from its own copy.**

- `CrewRigRenderer` draws the nearest other occupied chair within 6 m, and only while the viewer is not seated.
  - The 6 m is measured from the player's feet to the chair cell's centre, as the server measures it.
    Both read one constant, `TacticalPictureProjection.CHAIR_READ_RADIUS_METRES`.
  - Another chair takes over only when it is 0.5 m nearer.
  - The shared sheets are repainted only for another ship's chair.
- It draws at most one chair, into its own texture set.
  - Each shared sheet repaints when its own content changes; the own-ship glass, which reads NO FEED, never does.
  - The stalest sheet is painted first within the per-frame budget.
  - The noise on the focus displays repaints at the textures' animation cap, unless motion is reduced.
- **Shared sheets** are painted from the viewer's own `TacticalPictureClientState`:
  - the target glass and contact stack;
  - the status strip's alerts, which are the viewer's own `ship_alerts` (ADR-0056);
  - the radar globe.
- **Private sheets** (`RigPanel.LEFT_MFD`, `RIGHT_MFD`; `RigPanelSharingTest`) are painted by
  `SeatPanelPainter.paintShapeOnly`, which takes no input but the panel and a noise seed. A bystander sees frames and
  moving noise, never a value.
- **The own-ship glass** (shields, damage, power) reads NO FEED. Its data belongs to the crew-status projection,
  which does not exist yet, and it never borrows the occupant's feeds.
- A chair whose ship the client has no transform for is not drawn.

**C3. What this does not do yet:**

- **The crew-status projection.** Plan Phase 2b's `CrewStatusProjection` (shield faces, coarse damage, power summary,
  crew-filtered) is not built. Until it is, a bystander sees the occupant's chair without own-ship values.
- **Crew-only chairs (D14's option).** A chair is read on the same terms as a wall screen. A boarder 6 m from an
  occupied chair reads the picture, as they would at a viewscreen.
- **Live evidence, partly.** `scripts/crew-view-smoke.sh` runs it with two real clients
  (`verification/crew-view/`, 13 of 13).
  - On the Halcyon, which has no screen, the server names no reader and the bystander's rig draws no picture.
  - On the Endeavour, the server names the bystander a reader through the chair (not the seated pilot) and the
    bystander's rig draws its own manned picture.
  - It does not show the chair adding a reader the viewscreen would not, nor readable sheets from in front: they face
    the seat.
- **Frame time.** The second rig's frame cost is unmeasured.
- **Known inaccuracies of version 1:**
  - The status strip lights the COMBAT tab whatever the occupant's focus is: a bystander is not told it.
  - A chair whose station was rebound while its occupant sat stops being a display until they sit again.

**Tests:**

- `TacticalPicturesTest.chairReaders`: the occupant, a player out of reach, an offline player and another ship's
  crew read nothing.
- `RigPanelSharingTest`: exactly the two focus displays are private.

**Review.** An independent review with a disclosure-first brief found:

- the blocker above;
- three should-fix findings, all fixed: sheet starvation at low frame rates, chair flicker between two chairs, and
  the client and server measuring the radius differently;
- six nits, of which the shutdown fold, the boot beams and the docs are fixed and the rest are listed above.
