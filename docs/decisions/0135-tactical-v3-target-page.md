# ADR-0135: Tactical targeting interface v3, slice 1: the Target page

- **Status:** **Proposed**, 2026-10-14, for the owner to accept with its pull request. The owner signs off from
  real-client stills of the page.
- **Decision date:** 2026-10-14
- **Owner's direction:** the approved command-experience master plan (Revision 2), R1 and decision D15: the
  existing Tactical targeting interfaces on every ship are redesigned on shared HUD foundations, with button ids
  unchanged. Plan §5.4 puts a 3D target viewport at the centre of the Tactical console.
- **Builds on:**
  - [ADR-0050](0050-tactical-console-information-design-and-readiness-channel.md) and
    [ADR-0071](0071-phaser-arrays-weapon-banks-and-own-hull-interlock.md): the console and its pages;
  - [ADR-0119](0119-operations-console.md): the page tabs and number keys;
  - [ADR-0131](0131-seat-hologram-rig-and-display-classes.md): the seat HUD's pen and class glyph;
  - [ADR-0134](0134-hull-silhouette-knowledge-field.md): the disclosed hull shell.

## Context

The plan's Tactical v3 is a whole redesign: a holographic layout across every Tactical surface, on every ship. It is
too large for one reviewable change, and most of it is presentation the owner must judge by eye. The one piece with
no counterpart today is the 3D target viewport: the console shows the target only as text.

The seat HUD already draws the designated target as a turning hologram from disclosed data. It uses the class
glyph, then the contact's own shell once ADR-0134 has sent it. The Tactical console reads the same report from the
same kind of seat. The viewport can therefore be the seat HUD's drawing, given a rectangle on the console.

## Decision

### D1. A fourth page, Target

- `TacticalPage.TARGET` is appended. It is the fourth tab on the alert band, and number key 4 chooses it.
- It is drawn over the section boxes, as Plot and Banks are.
- **Left, 55% of the region:** the projector (`TargetProjector`), clipped to its frame. Its caption
  (`TargetViewportCaption`) agrees with the read-out beside it:
  - the designated contact's disclosed exterior shell, captioned **SHAPE RESOLVED**, once the server has sent it
    and the report still carries the field;
  - until then, the class glyph, captioned **CLASS GLYPH - SHAPE NOT RESOLVED**;
  - a designation the report no longer holds a contact for: an empty projector, **TARGET LOST**;
  - nothing designated: **NO TARGET DESIGNATED**;
  - no report at all: **NO SENSOR PICTURE**.
- **Right:** the target's read-out (`TargetStatus`, the same lines as every other Tactical surface, ADR-0066 D4) and
  every lock this seat holds, drawn by the shared lock indicator. A lock row that would not fit whole is counted in a
  `+N more` line instead.
- The model is coloured by the disclosed relation and sized by the disclosed size band. It turns about its own
  vertical, because no orientation is disclosed. It dims while the report is stale.

### D2. One pen for the seat and the console

- `TargetProjector` is the seat HUD's own pen (`HudInk`) and its hologram classes (`SilhouetteHologram`,
  `TargetHologram`), offered to any screen.
- The model is the same; the framing is not quite. The console sizes a contact with one size bucket at 0.75 where
  the seat uses 1.0, takes its colour from the console palette, and draws a ground ring where the seat draws a cone.
- The caption is drawn by the screen in its own type, so it matches the console's text at every GUI scale.

### D3. Nothing new on the wire, and no button ids

- The page is presentation of this seat's own Science report, locks and silhouette store, which the console already
  receives.
- It adds no command and no button id.
- Choosing the page sends nothing, as for every page.

## What this does not do

These are the rest of Tactical v3, still to come:

- **The other pages are not relaid.** Sections, Plot and Banks keep their ADR-0050 and ADR-0071 layouts. The plan's
  left column (own ship and weapons), right column (target card and contact stack), bottom radar globe and top ticker
  are later slices.
- **The other surfaces are untouched:** the standing combat HUD, the conformal overlay, the viewscreen strip, the
  Tactical monitor and the Science console's rows.
- **No classic/holo switch.** The plan keeps the classic layout for one release while a redesign replaces it. This
  slice replaces nothing: it adds a page.
- **No frame-time measurement.** The page draws at most 6,000 edges, `SilhouetteOutline`'s cap. Its cost is not
  measured.
- **Owner sign-off.** The page's look is the owner's call, from the stills in `verification/tactical-banks/`.

## Consequences

- An operator can see what they are shooting at, from their own sensors, without leaving the console.
- A fourth tab takes one more tab's width (48 px) from the alert band. The ENGAGE ALL line is now cut short at the
  tabs (`TacticalConsolePanelTest.aLongEngageLineStopsShortOfThePageTabs`, which fails without the cut).
- **Tests:**
  - `TargetViewportCaptionTest` (each caption from the report's state);
  - `TacticalPageTest` (the cycle, now four pages);
  - `TacticalLangKeysTest` (the page's name and every caption);
  - `TacticalConsolePanelTest` (every tab placed);
  - `ConsoleScreenLiteralsTest` (no literal text).
- **Live check:** `verification/tactical-banks/capture.sh` presses key 4 with the drone locked, photographs the page,
  and photographs it again once the drone's shell has had time to arrive. It asserts from the client's own store that
  the shell arrived.

## Review

An independent review (honesty, GUI correctness, interaction, harness) found no blocker and six should-fix findings,
all fixed:

- **A caption contradicting the read-out.** It said NO TARGET DESIGNATED beside TARGET LOST or NO PICTURE. Now
  `TargetViewportCaption`.
- **An unclipped hologram.** A boxy hull at its largest band ran out of the frame. Now scaled down and scissored.
- **Lock rows past the region.** Now drawn whole or counted.
- **The ENGAGE ALL line running under the fourth tab.** Now cut short.
- **The caption sized for a full-screen HUD.** Now drawn in the console's own type.
- **The harness change unrun.** Since run; see `verification/tactical-banks/README.md`.

Of the nits, these are taken:

- the shell is judged against the report being drawn;
- the class glyph is captioned as such;
- D2's claim is narrowed;
- the docs name the alert band.

`OverlayContacts.of` still runs per frame on this page, as in the projector and `TargetStatus`. It is uncached and
unmeasured.

## Amendment 1 (2026-10-16): Target page v2

The owner's feedback on the first stills (2026-10-16): the page "needs a little work". He asked for four things: a
bigger 3D ship as the page's hero, shields and damage on it, a cleaner layout with the key numbers large, and more of
a hologram's look. This amendment does all four, from disclosed fields only.

### What changed

- **One fold of the page's values (`TargetPageModel`, `voidcraft-client`).** The page decides nothing. The model folds
  this seat's report, locks and eye into what the page draws:
  - the full read-out (`TargetStatus`);
  - the designated contact as the hologram reads it;
  - the token-free readings drawn large or on the model.

  An absent field is a `TacticalReading.Unknown` with the sections' own reason (needs scan, not this role's, no
  data). The one exception is the one the sections already make: `SHIELD_PRESENCE` is an existence field, so at a
  depth that tells it, its absence reads **NONE DETECTED**. The readings carry no token, so a decoy with a hull's
  fields reads exactly as that hull does (`TargetPageModelTest`).
- **The projector is the hero (D1 amended).**
  - It takes 65% of the page's width (was 55%) and the whole height. The caption moves inside it, top left.
  - It is sized to fit a shield bubble round the model whether or not one is drawn, so the model does not jump when
    shields rise. The size band now scales it from 0.8 to 1.0 of that fit (0.9 when no size is disclosed).
  - It turns at half its old rate.
  - Every edge carries a second, soft glow pass (`HudInk.glow`).
- **Shields on the model.**
  - While `SHIELD_PRESENCE` is disclosed, an even ellipsoid bubble (`ShieldShell`) turns with the model.
  - Its brightness follows `SHIELD_STRENGTH_BAND`: from 0.2 with no band disclosed, up to 0.8 at the top band.
  - The band is also a segmented arc over the bubble, one cell per bucket, `index + 1` lit. With no band there is no
    arc.
  - The bubble is even because nothing more is known. `SHIELD_REGION_CHARGE` is one entry per raised region, and
    `ShieldTruthContributor` emits it with no region named. So no face is lit apart from another; the column's FACES
    row says `N raised, weakest x%` instead.
- **The hull integrity band** (`HULL_INTEGRITY_BAND`, `BETTER`) is drawn as segments along the projector's ground ring.
  They are coloured normal above half, warning above a quarter and critical below. With no band disclosed, the ring
  is plain.
- **The column (right, 35%).**
  - In large type (the font at twice its size, dropping to its own size when a value would not fit): the lock (one
    word, its progress or quality beside its label, a bar under it), the range and the closing rate.
  - The range is in metres from the operator's own eye (`CameraViewPose`, as the overlay view's read-out measures
    it), or the disclosed band without a position. It was always the band before.
  - The range is rounded to the finest of 10, 20, 50, 100, 200, 500 and 1,000 m no finer than the believed
    position's own error radius (`TargetStatus.roundedRange`), as the bearing already was. Every surface showing
    `TargetStatus` now does this, not only this page.
  - The closing rate's label reads **OPENING** when it is negative. Under half a metre a second it reads **RANGE
    RATE: STEADY**, and the read-out under it says `range steady`, not `opening 0 m/s`.
  - Then one labelled row each: SHIELDS, FACES (while shields are up), HULL, WEAK PTS, MOUNTS and SUBSYS. A value
    that was not told is drawn as UNKNOWN with its reason. Mounts are not damage, so they have their own label.
  - Under a rule, small and dim, the full read-out, then this seat's locks while they fit whole. The column stops
    above the command bar, which reaches under the page's right side.
- **The holo dressing (`TargetHoloMotion`, `HoloLook`):**
  - faint scanlines across the projector;
  - a boot-in whenever what it draws changes (another contact, or its shape resolving): the frame traces in over
    0.22 s, then the model assembles from the top down, cut at a bright printing line, by 0.6 s, with a brief flicker;
  - a scan sweep: a line that passes down over the model for 1.4 s of every 4.2 s and brightens the edges it crosses.
- **Accessibility.**
  - `motionReduced` stills the turn, the scanlines' drift and the sweep. The model fades in over the same 0.6 s
    instead of assembling.
  - `flashReduced` removes the sweep and the boot-in's flicker.
- **A language-file defect fixed.** `voidcraft.tactical.target.none` was defined twice in `en_us.json`: as this page's
  caption (NO TARGET DESIGNATED) and as the Combat page's target cell (none). The later one won, so the caption read
  "none". The captions are now `voidcraft.tactical.target_view.caption.*`. `TargetPageModelTest` fails on any key the
  file defines twice.

### What is honestly not drawn

- **Damage positions on the model.** `STRUCTURAL_WEAKNESS`, `WEAPON_MOUNT_CELLS` and `SUBSYSTEM_CELLS` are block
  cells in the target's own ship-local frame (`ComponentPlacement.cell`; on a Valkyrien Skies hull, shipyard
  coordinates in the millions). The shell (ADR-0134 D2) is laid over the hull's voxel extent (`ShipBlockPort.extentOf`),
  and that extent is never disclosed: neither its corner nor its length in blocks. So a cell cannot be placed on the
  shell without inventing that mapping. The page counts the cells instead and marks none:
  - `WEAK PTS 2`;
  - `MOUNTS 3 located`;
  - `SUBSYS 9 resolved, 2 at 0`.

  Disclosing the mapping would be its own disclosure decision (the extent says how many blocks long the hull is, which
  ADR-0134 D2 withholds on purpose).
- **Per-face shield arcs.** As above: the region charges carry no region.
- **Subsystem health as a percentage.** `SUBSYSTEM_HEALTH` is `ComponentHealth.current()` at exact precision, and the
  maximum is not on the wire. The page counts subsystems at zero points and claims nothing finer.
- **Subsystems on a Tactical seat.** `SUBSYSTEM_*` and `SHIELD_REGION_CHARGE` are gated to `SENSORS`. A Tactical seat
  holds `WEAPONS`, so it reads them as UNKNOWN (role); it sees weak points and mounts at `DEEP`.
- **Orientation** (ADR-0134 D6). The model still turns about its own vertical and points nowhere in particular.
- **Nothing from the client's blocks.** The model, the bubble and both gauges are drawn from the report and the
  silhouette store only.

### Tests

- `TargetPageModelTest`:
  - no report;
  - a lost designation;
  - a bare detection's absent fields read as needing a scan;
  - role-gated fields read as not entitled;
  - shields: none detected, raised with a band and faces, and the shell's brightness following the band;
  - damage counted;
  - range in metres, by band, closing and opening;
  - a range never finer than its fix (520 m on the tightest band, 600 m on a loose one);
  - a steady range rate, in large type and in the read-out alike;
  - the closing rate unknown, not zero, when the operator's own velocity is unknown;
  - the lock word, detail and bar, never another contact's lock;
  - a decoy with identical fields reads identically;
  - every key has a string, and no key is defined twice.
- `TargetHoloMotionTest`: the boot-in's order and restart, and the sweep turned off by either reduction.
- The existing `TargetViewportCaptionTest`, `TacticalLangKeysTest` and `TacticalPageTest` still pass.

### Live check

`verification/tactical-banks/capture.sh` gains a third Target frame, `06d-target-sweep`, taken while the sweep is over
the model by the page's own clock. The harness also prints the model's values (`TARGETMODEL`), folded from the
camera's eye as the page folds them. It ran three times on this container (2026-10-16), the last after the review's
fixes. Every run passed the Target beats; the 14 Banks failures are the pre-existing ones the harness's README
explains. Against the drone, the last run drew:
- her shell (230 edges) in a full shield bubble, band 16/16;
- FACES, SUBSYS unknown (role); HULL, WEAK PTS unknown (no data); MOUNTS 1 located;
- range 110 m, range rate STEADY.

The frames are in `verification/tactical-banks/target-page/`. Reduced motion and reduced flashing were not run live;
`TargetHoloMotionTest` covers their arithmetic.

### Review

**An independent review was made**, by a separate agent context of the same model family, with the brief
"disclosure honesty and rendering correctness", over `1597ea84..1ee32b64`. It found no blocker. All six of its
should-fix findings are fixed and re-run:

- **S1. Range more precise than the fix.** The range was always told to 10 m, though the believed position's error
  runs from 8 m to 128 m. It is now rounded by the error (`TargetStatus.roundedRange`), with a loose-fix test.
- **S2. "CLOSING 0 m/s" over "opening 0 m/s".** A rounded zero rate now reads STEADY in large type and `range steady` in
  the read-out (`OverlayKeys.TAG_STEADY`), with a test.
- **S3. The column could run under the command bar.** The bar reaches under the page's right side from panel row 244.
  The column now stops 2 px above `TacticalConsolePanel.fireSlot()`.
- **S4. Unknowns hidden although documented as drawn.** The FACES row and unknown analysis rows were dropped, and with
  nothing known only one reason was shown. Every row is now drawn with its own label, UNKNOWN with its reason where it
  was not told.
- **S5. The projector's gauge labels scaled with the window, not the GUI.** They are now in the console's own type.
- **S6. The harness logged the band but the docs called it a range from the eye.** The harness now folds its
  `TARGETMODEL` line from the camera's eye, as the page does, and logs `eye=`.

Of its nits, these are taken:
- large values and the lock detail now carry the text-alternatives cue (`TacticalConsolePanel.valueOf`);
- the lock detail is fitted to the room beside its label;
- mounts are labelled MOUNTS, not DAMAGE;
- tests were added for a zero closing rate, a loose fix's range, and an unknown own velocity.

Not taken: the per-frame allocations it listed (the boot-in key string, the looks, the rim arrays). They are a handful
of small objects per frame and are bounded.

Before it, the builder's own pass from the live frames had fixed four things:
- with reduced motion, the bubble and the emitter bloom were at full strength while the model faded in;
- the lock bar's fill ran 4 px past its track;
- `1 mounts located`;
- the projector's frame touched the key row under it.

## Amendment 2 (2026-10-16): the Plot page's radar

**Status:** Proposed, with the pull request that builds it; the owner signs off from the live stills.

Plan §5.4 puts a radar, or the 2D contact plot, at the foot of the Tactical v3 layout, with a toggle that keeps the 2D
plot for accessibility and low-end clients. This slice puts the radar on the console's existing Plot page, where the
2D plot is today. The plan's full relayout, with the radar in a bottom region, is still to come.

**What it replaces.** The first draft of this amendment (2026-10-14) drew a north-up 3D globe seen from above and
behind (`PlotGlobe`, `GlobeProjector`). The owner judged it poor and pointed to his reference's SENSOR RADAR: a flat,
nose-up disc with range rings, rim ticks, a sweep line, and contacts as small relation-coloured shapes. The cockpit HUD
gained such a radar first (`CockpitDash.sensorRadar`, ADR-0131 Amendment 2). The globe is removed; this records the
radar that replaced it. The globe's live stills stay under `verification/tactical-banks/target-page/` as
`06d-plot-globe*.png`, as the record of what was judged.

### A1. A Radar key on the Plot page

- The Plot page gains one key, **Radar**, in the designation row's third place. That place belongs to the View's zoom,
  which only the View shows, and the Plot page is never open under the View, so the two never show together.
- A press draws the page as the radar, and the key then reads **2D plot**, which turns back.
- The choice is local to the screen. It sends nothing, adds no button id, and survives a resize, as the page does.
  Nothing about it is saved, so nothing keeps the old "globe" name.
- The 2D plot stays the default, and its legend's page key and `]` act only while it shows.

### A2. Heading up, on the world's level

- **Frame.** Up the disc is her heading, the Helm's own (`ShipAttitude`, ADR-0062): her bow (`+Z`, ADR-0015) laid on
  the world's horizontal plane. Right is her heading plus 90 degrees (facing `+Z`, that is `-X`: Minecraft is
  right-handed). Height is the world's up. `PlotRadar.headingOf` reads the heading off the transform the client already
  renders her with (`VsClientShipTransforms.renderShipToWorld`). Every contact therefore stands exactly where the
  Helm's own heading-up plot (`NavPlot.place`) puts the same point, and `PlotRadarTest` checks that it does.
- **Why her yaw alone.** A `BEARING` is a compass bearing on the world's level with no elevation. The first build of
  this amendment turned contacts by her whole rotation. The independent review showed that this draws bearings where
  they were never told:
  - nose straight up, the sectors either side of north land on opposite rims;
  - rolled 90 degrees, east is drawn astern;
  - inverted, the disc is the Helm's plot mirrored;
  - climbing, a contact 200 m north is drawn on her own dart.

  On the level, none of that can happen. The cost is that the disc does not tilt with her deck. A contact's height is
  the world's, not above or below her deck.
- **No heading.** With her bow within 3 degrees of straight up or down she has no heading. `PlotRadar.Keeper` then holds
  her last good heading while she is the same ship. It also holds it for up to 10 frames with no transform, so a frame's
  miss does not flip the caption. Otherwise the disc is north up and its caption says `NORTH UP` instead of `HEADING
  UP`. Nothing it draws is ever NaN.
- **Whose heading.** The console's own ship is the ship that owns the bridge-station block the console was opened at
  (`VsClientShipTransforms.shipOwningPlacedBlock`, found once from the block under the crosshair). When that block
  cannot be read, it is the ship carrying the player, which is how every other value on this screen finds her. Off a
  ship, the disc is north up.
- **Placement, only what was disclosed:**
  - a contact with a disclosed estimated position at its horizontal place, at one scale on both axes. This uses the
    cockpit's own `RadarGlobe.of` and `DashGeometry.place`, given the heading frame. A tick rises (above her) or falls
    (below) for its height, at most a quarter of the radius;
  - one past the range (only past 10 km, the largest step) on the rim at its bearing with an outward chevron. One
    nearly straight above or below her (its level offset under 5% of its distance) stands at the centre with an up
    or down chevron by its height's sign;
  - one with a bearing sector but no position as a strobe on the rim at the sector's middle, whether or not a range
    band was told. A faint arc under it spans the whole sector, so a coarse bearing (a 0 to 90 degree sector) never
    reads as a sharp line. A band is not a distance, so it is never drawn at one, and the frame's corner says
    `Rim strobe: bearing only`. This is the radar's own arithmetic, not the cockpit's: the cockpit's radar draws only
    sectors with a band, because its globe places them at the band's share of the bands;
  - nothing for a contact with a range band alone, or with no plotted estimate (LOST).
- **What is left off is counted.** At most 64 contacts are drawn (`RadarGlobe.MAX_BLIPS`). Every candidate, positioned
  or strobe, banded or not, is ranked first: the designated first, then the locked. The cap then trims the rest. The
  frame's corner says `+N not on disc` for every contact of the report the disc does not draw, past the cap, band-only
  or LOST. It says `Target not on disc` when the designated contact is one of them.
- **Range.** The smallest of 250 m, 500 m, 1, 2, 5 and 10 km that holds every positioned contact (`RadarGlobe.RANGES`,
  `DashGeometry.radarRange`). Four rings; the half-range and full-range rings are labelled.
- **Dressing.** Rim ticks every 10 degrees, longer every 30. World north is a small amber triangle on the rim,
  labelled `N`. Her own mark is a dart pointing up her heading (a dot when north up). A sweep turns clockwise once
  every 4 s. The sweep is presentation: it does not show when the sensors looked.
- **Contacts.**
  - Shape and colour are the disclosed relation: hostile a triangle, friendly a square, neutral a diamond, unknown a
    circle, in the console's palette (`ConsolePalette`, so colour-safe when that setting is on).
  - A decoy reported as a contact is drawn exactly as a contact with the same fields
    (`PlotRadarTest.decoyIndistinguishable`).
  - An aged observation fades as on the 2D plot (`ContactPlotPresentation.fadeOf`); a degraded or stale track is drawn
    with broken edges.
  - The designated contact is ringed in the selection colour and drawn over the rest.
  - **A lock is marked by its own state.** `RadarGlobe.Blip` carries the lock's state. Its `locked()` is now true only
    for a lock record (acquiring, locked, degraded or broken), never for `UNLOCKED` or `RELEASED`, as its doc always
    said; the globe's ordering uses the same rule (`RadarGlobe.held`). The cockpit dash and the seat globe only ring
    a held lock with it, so an `UNLOCKED` contact is no longer ringed there. `HoloRigTest` and `DashGeometryTest` pass.
    On the disc: LOCKED is a turning three-arc lock ring; DEGRADED the same in the warning colour, with shorter arcs;
    ACQUIRING a single arc; BROKEN nothing, since a broken lock is no lock (the row names it).
- **No report is NO FEED.** With no sensor report the disc is drawn dim and empty with no sweep, and reads **NO FEED**,
  never an empty sky. A report older than 40 ticks dims the disc and the corner says `Stale report`. The 2D plot does
  not dim on a report's age; both fade each contact by its own observation's age.
- **Accessibility.** Reduced motion stands the sweep still, pointing ahead, and stops the lock ring turning. Reduced
  flashing steadies the acquiring arc's pulse. Relation is shown by shape as well as colour, and lock state by form.
- **Right of it:** the contacts as rows (`SeatHudModel.contacts`, the seat's own ordering), each with its lock's state
  by name (`ACQ n%`, `LOCK`, `LOCK DEGRADED`, `LOCK BROKEN`, `NO LOCK`), each drawn whole or counted as `+N more`.
- The words (`N`, the ring labels, NO FEED, the notes, the caption) are drawn in the console's own type, so they match
  its other labels. `RadarProjector` draws the light, with the seat HUD's pen, clipped to its frame.
- **Per frame.** The picture is folded again only when the report (by identity), the frame or the block the eye is in
  changes (`PlotRadar.Cache`). A still frame costs no fold. The range labels are made once each, and the icons are
  drawn without allocating.
- **Kept from the globe, on the seat's globe too:** `RadarGlobe` leaves out a track with no plotted estimate and gives
  each blip the 2D plot's fade and dash; the 250 m and 500 m steps.

### A3. What this does not do

- **Not the plan's layout.** The radar is on the Plot page, not in a bottom region under the target viewport.
- **Her heading is the client's render transform,** not a disclosed field: it is her own pose, which the client draws
  her hull with and the Helm already reads. No field about another ship is used to turn the disc.
- **The two pages still differ.** The 2D plot is north up and draws bearing and band regions; the radar is heading up
  and draws positions and rim strobes. A band-only contact is on the plot and counted off the radar.
- **No frame-time measurement.** At most 64 contacts and about 200 line segments of dressing are drawn. Their cost is
  not measured.
- **NO FEED, reduced motion and reduced flashing were not run live.** The harness cannot take the seat's report away
  mid-run. `PlotRadarTest` covers the still sweep's arithmetic; NO FEED is the screen's own branch on an absent report.
- **Owner sign-off.** The look is the owner's call, from the live stills under `verification/tactical-banks/target-page/`.

### Tests and live check

- `PlotRadarTest` checks every geometry case against the Helm's `NavPlot.place`, not against the radar itself. The
  cases:
  - at rest, her heading (`+Z`) is up the screen and her starboard (`-X`) right;
  - at every 30 degrees of heading, rolled 90, inverted (rolled 180), pitched 45, pitched 45 and yawed 30, and a mixed
    yaw, roll and pitch, each at twelve bearings: a positioned contact (40 m above her, which must not matter), a
    banded strobe and an unbanded strobe at the same bearing land where `NavPlot` puts that point;
  - nose straight up, straight down and 1.5 degrees off vertical: no heading, north up, equal to `NavPlot` at
    heading 180, never NaN;
  - the keeper holds the last good heading through a vertical bow and 10 frames without a transform, then goes north
    up, and another ship does not inherit it;
  - climbing 60 degrees, a contact level with her ahead is level and ahead, and one 200 m north is astern, not on
    her dart;
  - north up without her: east right, north ahead and on the top rim;
  - the frame is a symmetric reflection (determinant -1);
  - the 250 m step for a drone 106 m off, one scale on both axes, past 10 km the rim, and straight above or below at
    the centre with its height's sign;
  - a sector's span runs clockwise and its edges land where `NavPlot` puts them; a band alone is counted off the disc;
  - on a full disc a locked unbanded strobe, a designated strobe and a banded strobe stay, and the rest are counted;
    a designated band-only contact is named as off the disc;
  - LOST left off, fade and dash kept, each lock's mark by its state, UNLOCKED holds no lock;
  - a decoy drawn identically, the cache folding only on a change, the sweep, and the range labels.
- **Mutation runs** (each applied, run, and reverted):
  - Reading the frame's level rows as columns in the rim projection (`m[0] * wx + m[6] * wz`,
    `m[2] * wx + m[8] * wz`) is the reviewer's mutant against the first build. In the heading frame it passes every
    test. That is because it is an equivalent mutant: the frame is a rotation about the vertical composed with a
    mirror, which is symmetric, so its rows are its columns. `theFrameIsSymmetric` states it.
  - Swapping the bearing's world axes in the same line (`m[0] * wz + m[2] * wx`) fails five tests, `NavPlot`'s among
    them.
  - Mirroring the frame's starboard (`{az, 0, -ax, ...}`) fails seven.
- `DashGeometryTest` and `HoloRigTest` still pass with the lock state on `RadarGlobe.Blip`.
- `TacticalLangKeysTest` covers the lock-state keys the rows build from `LockState` and the caption key for each way
  up; `ConsoleScreenLiteralsTest` checks the screen carries no raw text.
- `verification/tactical-banks/capture.sh` presses number key 2 and then the Radar key with the drone designated and
  locked. Its `RADAR` line is read from the screen itself:
  - `radarDrawn`, the contacts the last frame drew (-1 when it drew no radar or had no report);
  - `radarUp`, `radarHeading` and `radarShip`;
  - where the designated drone stands in the picture the screen's own cache last made, which is the one it drew.

  Beside that, the harness computes where the Helm's `NavPlot.place` puts the same drone from the same eye and heading,
  and its own reading of her attitude. It asserts that the radar is heading up and LOCKED, and that the drone is placed
  inside the range where `NavPlot` puts it. It photographs the page twice, a second apart, and turns back to the 2D
  plot, after which the screen records no radar. At the end of the tour it yaws her to port with
  `/voidcraftdev helm <ship> yawleft`, then `stop`, and opens the radar again. It asserts that the heading follows
  her attitude, at least 10 degrees off where she started, and that the drone, dead ahead before, now stands to
  starboard where `NavPlot` puts it.

### Live runs

**Before the review.** Run twice on this container (2026-10-16; Xvfb, software rendering, 1280x720, GUI scale 2) with
the first build, which turned contacts by her whole rotation (`up=BOW`). Both runs gave 40 checks ok and the same 14
out-of-date Banks failures the harness's README explains; the four radar checks then were ok. The first run's frames
had the `N` under the rim running into the caption and both frames in one second; both were fixed before the second.

**After the review.** Run four more times. The tour now also yaws her at its end. The last run gave 42 checks ok and
the same 14 Banks failures; all six radar checks were ok:

- Before the yaw, the screen drew the drone 106 m off her bow where `NavPlot` puts it, and turned the disc by the
  console's own ship: `up=HEADING heading=3.976372232284091E-5 ship=CONSOLE range=250 selected=LOCKED
  at=PLACED(0.006,-0.423,h0.01) helm=(0.006,-0.423) attitude=0.0`.
- After `/voidcraftdev helm here yawleft` for 80 ticks and `stop`, she had turned 56 degrees to port:
  `up=HEADING heading=304.1359788275829 selected=BROKEN at=STROBE(0.921,-0.389,h0.00) helm=(0.921,-0.389)
  attitude=304.1`. The drone left her arrays' view, so the report kept only its bearing and the lock broke. The radar
  drew it as a strobe on the starboard rim, where `NavPlot` puts that bearing.
- The three runs before the last taught three things:
  - the client's ship id is not the server's (`helm 4` was `SHIP_UNKNOWN`; `here` works);
  - after the turn the drone had only a bearing, so the harness compares a strobe's direction with `NavPlot`'s;
  - the strobe was too faint beside its selection ring, so it was given two lines and a stronger sector arc.
- The frames under `verification/tactical-banks/target-page/` are the last run's:
  - `06e-plot-radar.png`: heading up, the drone ringed and locked dead ahead;
  - `06f-plot-radar-sweep.png`: a second later, the sweep a quarter turn on and the lock ring turned;
  - `06g-plot-radar-yawed.png`: after the yaw, north on the lower left rim and the drone a strobe to starboard.

  An aged bearing-only contact is drawn faded, as the 2D plot fades it, so in `06g` its selection ring reads more
  strongly than the strobe.

### Review

**An independent review was made** by a separate agent context of the same model family. It reviewed `fdcec2a`,
`64a1877` and `fc93fca` with the brief "geometry against the rest of the client, edge inputs, test strength,
per-frame cost, docs". It found these, and each is fixed and re-verified by execution (`PlotRadarTest`,
`DashGeometryTest`, `HoloRigTest`, `TacticalLangKeysTest`, `ConsoleScreenLiteralsTest`, the full build and the live
run above):

1. **The whole-rotation frame invented bearings.** A bearing has no elevation, so turning it by her pitch and roll put
   it where it was never told:
   - nose up, the sectors either side of north landed on opposite rims;
   - rolled 90 degrees, east was drawn astern;
   - inverted, the disc was the Helm's plot mirrored;
   - climbing, a contact 200 m north was drawn on her own dart.

   The reviewer also showed a transposed read of the frame passed every test. **Fixed:** heading up on the world's
   level, as A2 says, with `PlotRadarTest` comparing every case with `NavPlot` and the mutation runs above.
2. **A locked strobe on a full disc was dropped.** 64 positioned contacts and one LOCKED bearing without a band drew
   no strobe. **Fixed:** every candidate is ranked before the cap.
3. **A coarse sector was a single sharp line.** **Fixed:** the faint sector arc under the strobe.
4. **`RadarGlobe.Blip.locked()` was true for `UNLOCKED`**, against its own doc. **Fixed** (`RadarGlobe.held`). The
   seat's globe and the cockpit dash now leave an `UNLOCKED` contact unringed, as the doc always said.
5. **Contacts left off the disc were silent.** **Fixed:** the `+N not on disc` and `Target not on disc` notes.
6. **The disc turned by the ship carrying the player, not the console's.** A one-frame miss also flipped the caption.
   **Fixed:** the console's own ship from its block, falling back to the carrying ship, and `PlotRadar.Keeper` holding
   the last heading for 10 frames.
7. **A clipped contact straight above or below was drawn at the centre with no cue.** **Fixed:** an up or down
   chevron by its height's sign.
8. **Per-frame cost.** The picture, the contacts and the range labels were made every frame, and the icons allocated
   arrays. **Fixed:** `PlotRadar.Cache`, kept labels, and icons drawn edge by edge.
9. **Docs.** **Fixed:**
   - "drawn after the cockpit's Sensor Radar, its arithmetic unchanged" was wrong for strobes;
   - the harness's `at=PLACED` was the harness folding its own picture and is now the screen's;
   - the screen's stale-report comment said the 2D plot dims on a report's age, and it does not.

**Left, and why:**
- The reviewer's transposed-frame mutant passes against the heading frame. It is equivalent there, not missed: the
  frame is symmetric. `theFrameIsSymmetric` says so, and two non-equivalent mutants of the same lines fail.
- The console's own ship is found from the block under the crosshair when the screen first draws the radar. The menu
  carries no block position to the client, and adding one is a network change outside this slice. When that block
  cannot be read, the disc falls back to the ship carrying the player, as every other value on this screen does. The
  live run reports `ship=CONSOLE`.
- Before it, the builder's own pass (not independent) had found the dropped designated strobe on a full disc, fixed in
  `64a1877`; finding 2 is the same defect for a locked one.

## Amendment 3 (2026-11-21): the holographic console

**Status:** Proposed, with the pull request that builds it (Issue #505); the owner signs off from real-client stills
and from playing it.

The owner's direction (2026-11-21): the Tactical screens and the targeting marks read as generic boxes and text. He
asked for the whole console redesigned in 3D, judged a playable mock of it screen by screen, rejected the Weapons
screen twice (cones, then turrets, sticking out of the ship) and approved the third: a fire control board. This
amendment builds what he approved. Slice 1 (D1 to D3) and Amendments 1 and 2 stand: their models and their tests are
what the new console draws from.

### B1. One console, the whole window, five pages

- `TacticalHoloScreen` replaces `TacticalConsoleScreen` as the screen a Tactical console opens. It covers the window
  and is laid out in its own units (`HoloLayout`): one unit is a whole number of real pixels, chosen so the space is
  at least 640 by 360 units, in which the game's font is eight units tall. 1280 by 720 at GUI scale 2 and 1920 by
  1080 at the automatic scale are both 640 by 360; 1920 by 1080 at scale 2 is 960 by 540.
- The pages are `HoloPage`'s, on tabs at the right of the title bar and on the number keys 1 to 5:

  | Page | Replaces | What it is |
  |---|---|---|
  | Battlespace | Combat, Plot | The 3D holotank, the seat's own ship and banks beside it, the target card and the contact stack |
  | Target | Target | The designated contact as a solid hologram in its shield shell, with the same readings in large type |
  | Weapons | Banks | The fire control board (B4) |
  | Defense | Combat's own-shield table, Windows | The ship inside her six shield faces |
  | View | the View overlay | The view out, with the reticle (B3) |

- The command bar is on every page: NEXT TARGET, RELEASE, FIRE BEARING, TORPEDO, ENGAGE ALL, the camera key, CLASSIC
  and LEAVE SEAT, over the server's answer to the seat's newest press. Each key carries its keyboard key in its corner
  (T, R, Space, G, C, H, Esc), and each tab its number. The title bar carries the ship's condition and the newest of
  the alerts this seat is told, worded as the console alert strip words it (`ShipAlertDrawing.rowText`).
- **The classic console is kept for one release** (Issue #505). `-Dvoidcraft.tactical.layout=classic` opens it;
  CLASSIC (or H) on the holo console and H on the classic one switch for the session, on the same menu, without
  leaving the seat.

### B2. The holotank

- The seat's own ship stands in the middle, drawn from her own blocks (`OwnShipHull`, read through the Master Systems
  Display's bounded scan) in the attitude this client renders her with, on a level plane ringed in metres. The plane's
  radius is the smallest of 250 m to 10 km that holds every placed contact.
- A contact with a disclosed position stands at it, carried forward by its disclosed velocity exactly as the overlay
  carries it (`TacticalOverlay.carryTicks`), on a stem down to the plane. Behind it is the trail of where this seat's
  own reports put it before (`ContactTrails`); ahead of it, when a velocity was disclosed, a vector. The cloud round
  it is the seat's own error radius (`TacticalOverlay.errorRadiusMetres`).
- A contact is drawn as its disclosed shell (ADR-0134) pointed along its course, or as its relation's mark when no
  shell was disclosed. **No orientation is disclosed** (ADR-0134 D6), so a hull in the holotank points the way it is
  moving, which is disclosed, and claims nothing about where its bow is.
- A contact with only a bearing is a fan across its sector out to the rim, never a place.
- The designated contact carries the reticle, a lock line from the seat's own ship, and the beam of a shot the fire
  result says left.
- **Why this is not the globe Amendment 2 removed.** That was a bare north-up wireframe sphere with a dot. This is
  centred on the ship as she lies, shows her and the contacts as hulls, reads height from stems, and is the centre of
  the console and not a page beside it. The flat radar the owner chose then is still on the classic console.

### B3. The reticle and the lock sequence

- `ReticleMotion` folds, frame by frame, when the seat's designation last changed and when its lock was last made,
  degraded or lost, from the report's own `solution.contact` and lock row. It decides nothing about the lock.
- `HoloReticle` draws it: brackets that slam shut round the contact when it is designated, three rings that turn
  against one another and close as the lock component's own progress fills, a flash and an outward ring when the lock
  is made, an amber broken ring for a degraded lock, shards for a lost one. It flies from the contact designated
  before.
- On the View page **what is marked, where, how large and how sure is still `TacticalOverlay.compute`** (Issue #216):
  the marks are drawn differently, not decided differently. `TacticalOverlayLockOnTest` and
  `TacticalViewscreenAgreementTest` are untouched. A contact that is not the designated one is a small mark by its
  relation, so the view is not a wall of boxes.
- The console makes no sound of its own: the owner asked for the mock's look only, with Voidcraft's sounds left as
  they are (2026-11-21). An earlier draft's interface tones were removed.

### B4. The fire control board

- `WeaponsBoard` regroups the Banks page's own answers (`TacticalBanksView`, ADR-0071) so that one weapon family
  shows at a time: a card for each family the readiness report counted, the chosen family's six side keys, and its
  single mounts. Nothing is decided again: a side key is that side's bank row with the row's own FIRE command.
- **Every button keeps its id.** Six side keys times four families reach the twenty-four bank ids; the mount list
  reaches W1 to W64 and L1 to L16; FIRE BEARING, TORP SALVO, FLAK BARRAGE, NULLSTAR, NULL AUTO, PURSUE and the two
  point-defense keys are in one block. `TacticalButtonIdTest` is untouched.
- The ship in the middle is her footprint from above, cut from her own blocks, with every mount block of the chosen
  family lit where it sits. A mount block is lit amber when its side's bank bears on the target, by the report's own
  count, and an amber arc on the compass covers each side whose bank bears. **Which block is which slot is not
  something the report says**, so a block is named by a slot (W5, L2) only where nothing else could be meant: it is
  the one block of the family facing that side and the report puts exactly one mount on that side. Every other block
  is lit but not named. A phaser array is a sensor block by its name (`SchematicPalette`), so the hull model takes a
  weapon family from the block itself (`WeaponFamily.ofBlock`), not from that colour family.
- The NULLSTAR key asks twice: the first press arms it for three seconds, the second sends button 40.

### B5. Honest limits

- **Hits are placed on a face, not at a point.** A fire result names the face a shot struck (ADR-0067), so the wave
  on the target's shell crosses that face; nothing says where on it.
- **The target's shell is one shell.** `SHIELD_REGION_CHARGE` names no region (Amendment 1), so no face of it is
  lit apart from another. The seat's own six faces are exact, and are drawn so.
- **A wave on the seat's own shell is drawn when a face's reported charge falls**, across that face. The readout
  does not say where the hit landed.
- **Interference tears the holotank and speckles it; it never touches a read-out or a key.**
- **No shader was added.** Every hologram is position-and-colour geometry projected on the CPU (`HoloSolids`,
  `HoloPen`), the GUI's own path, so it is expected to draw the same on every renderer; it has not been run under
  Sodium, Iris or a shader pack, only under the development client's vanilla renderer (software, under Xvfb). The plan's hologram, hex-cell and cone shaders
  were not needed for the look the owner approved, which was drawn the same way.
- **The holograms disclose nothing; the camera pictures are the client's own world.** The View page and the TRACK
  CAM render this client's loaded world through the ship's cameras (B6), as the main viewer does (ADR-0078): what they
  show is what the player would see out of a window, the target's real hull in its real attitude included. "No
  orientation is disclosed" above is about the holograms, which are drawn from the seat's report.
- **Own-hull bars** (the mock's HULL bar on Battlespace and Defense) are not drawn: no own-hull integrity fraction
  reaches the Tactical seat. The mock's JAM key was its own simulator's control; its place holds CLASSIC.
- **The own hull is read through the Master Systems Display's scan** (`ShipHologram`): its bounded meshing and
  upload run while the console is open (and, since B8, while the combat HUD's tank shows a picture), though the console reads only its voxels and aims. A scan-only mode would
  save that work; it is bounded (ADR-0061) and was left as it is.
- **Built in B8, after this amendment's first PR:** the same reticle on the seat HUD and the main viewscreen, the
  standing combat HUD's miniature holotank, the Science console's rows and target card, and the Tactical monitor's
  face.

### B6. Looking out through her own cameras (the owner's direction, 2026-11-21)

The owner, after the first in-game View page, which was the operator's eyes on the bridge wall: the View should look
out through the ship's exterior cameras where she has them, and be dragged all round her, as the mock did, under
Voidcraft's rules.

- `HoloExteriorView` gives the View page eight sources, stepped by C or the camera key: CHASE, the six hull-camera
  sectors and OWN EYES. **It obeys the main viewer's rules** (ADR-0078): a source exists only while the ship's viewer,
  as this console's own status words carry it (`ViewerControlPanel.statusOf`, the same words every console is sent),
  reports a live or degraded camera for it, and CHASE only while one camera works (`ExteriorViewRules.allowed`,
  tested). **Which block a hull camera looks out of is the client's choice**, a camera block of hers facing that
  sector: the client is not sent component keys, so it cannot resolve the camera the viewer resolves (best state, then
  lowest key, ADR-0078 D1). The sector's state is the viewer's; the block may differ when she carries two. With none, the page is the
  operator's own eyes, as before, and says so (NO WORKING EXTERIOR CAMERA).
- **CHASE** stands off her at the chase view's own distance (0.9 of her largest side plus four metres). A drag swings
  it all the way round her and over her; the wheel moves it in and out. A new designation swings it to stand behind
  her on the line from the contact and look at the contact over her, which is TRACK (ADR-0078 D2), until the next
  drag.
- **A hull camera** looks out from one of her own `voidcraft:hull_camera` blocks facing that sector (found in the
  client's own copy of her blocks, `OwnShipHull.Camera`), and a drag turns it no further than its 45-degree gimbal
  (`ViewscreenPose.TRACK_GIMBAL_DEGREES`). The caption names the camera and how far it is turned.
- **The picture is this client's own local observer** (`ViewscreenRenderer.submitSeatView`, the command seat's camera
  feed's slot, ADR-0129): rendered from the world this client already has loaded, within the viewscreen pass's own
  budget (ADR-0083, ADR-0092), refused when the camera would stand beyond three quarters of the render distance or
  inside a block, and given back when the page is left. It changes nothing aboard: the ship's main viewer is still
  the viewer console's to choose.
- The camera is placed inside the world render (`WorldRenderEvents.AFTER_TRANSLUCENT`), where the viewscreen pass
  takes its requests. The first build placed it from the screen's own draw, after the pass had already run, so its
  request was a frame stale every frame and no picture was ever rendered; the live tour caught it.
- **The marks are projected through the camera the pixels came from** (`ViewscreenRenderer.seatPose`), by the same
  `TacticalOverlay.compute`, and the line of sight is tested from that camera's eye, so a contact behind her own hull
  from the chase camera is drawn as seen through it.
- **The mock's motion** (the owner, 2026-11-21: "the next target on view smoothly moves your camera to it"): for 1.6 s
  after a new designation, and when the View page opens, the view glides onto the designated contact by
  `1 - exp(-3.2 dt)` a frame, exactly the mock's rate: the operator's own head (turned on this client, as a mouse
  turns it), or a hull camera within its gimbal; the chase camera already turns on the target. A drag ends the glide.
  The mock's page wash, boot flicker, red flash on the View when she is hit (a face's charge falls), and a ping ring
  when a contact is first drawn are drawn too. The reticle's timings (slam 0.5 s, fly 0.38 s, snap 0.55 s, shards
  0.6 s, the ring speeds and radii) are the mock's own numbers.
- **The exterior picture is the local observer slot's own size, 512 by 288**, scaled up to the window: the slot is
  not given the panels' demand path, which is keyed by ship and would let a console preview borrow it. It refreshes
  at the viewscreen pass's own rate as below.
- While the View page shows, the game's hotbar, experience bar, held item's name, crosshair and action-bar line are
  not drawn (`GuiTacticalViewMixin`) and nor is the chat log (`ChatComponentTacticalViewMixin`). They are hidden, not
  cleared: the action-bar line runs out on its own timer as ever, and one still due when the page closes is shown;
  the chat log is whole when the page closes. Health and air are still drawn. The shield-impact overlay
  (`ShieldImpactHud`) draws neither its edge flash nor its status line over the View: the page draws its own flash,
  and sets the same status line (`ShieldImpactHud.status()`, its words, colour and accessibility answer) under the
  camera's name, so a viewer who has flashing reduced still reads which face was hit.
- **The exterior picture refreshes at the viewscreen pass's own rate** (ADR-0083 D1, ADR-0092: up to 20 a second
  near, slowed only to keep the passes under a tenth of the frame). The marks, the reticle and the glide are drawn
  every frame over it, projected through the pose the last picture was taken from, so they never disagree with it.
- The **Target page's TRACK CAM** is the same observer turned on the designated contact
  (`ViewscreenPose.chaseToward`), under the same rule, with a crosshair where the contact is believed to be. Only one
  local observer exists, and the two pages never show at once.

### B7. Words, sounds and keys after the review

- **Words have their own sizes, all from the layout's own unit**, so no word can outgrow the boxes laid out for it
  and, at every window of 640 by 360 or more, every size is a whole number of real pixels a font pixel
  (`HoloWordSizes`, checked at seven common windows by `HoloWordSizesTest`): data and values one unit, the size the
  layout was drawn for; a key's label three quarters of a unit, rounded; captions, headings and hints half a unit,
  rounded, never under one real pixel; the wordmark one and a half units, rounded; the page's large figures (LOCKED, a
  range) two units. At 1280 by 720 with the automatic GUI scale that is 16, 16, 8 and 32 pixels for data, key, caption
  and figure; at 1920 by 1080, 24, 16, 16 and 48; at 960 by 540, 8, 8, 8 and 16. Below 640 by 360 a unit is under a
  real pixel, no size can be whole, and captions and keys take the data's size, since anything smaller is unreadable.
  The press's answer, the newest alert and the ship's condition are values, at the data size; the holotank's contact
  tags and the Defense face names are captions, as the mock's are, and what the seat does not know (NOT RESOLVED) is a
  dim caption. The key hints and the own-ship ring's face names are captions.
- **The Weapons board's charge arcs and bars are per bank**: the report counts ready mounts per bank, not per block,
  so every mount on a side shows its bank's share, as an arc round its block and a segmented bar under its row at
  every size, under a BANK CHARGE heading. The designated contact stays on its true bearing on the board; a beam key it would land on steps above or
  below it.
- **The holotank's bank rows are the mock's**: an arc of the bank's charge and one word, from the seat's own
  readiness report. A bank that is fully ready reads RDY with no target, BEAR when it bears on the target and a dash
  when it does not; one that is part ready reads how many of how many, since it can still fire; one with none ready
  reads why, in the report's own reason (`BankHold`): CHG while it cycles or charges, RELOAD, NO PWR, HOT or OFFLINE.
  A LAUNCHED fire result for the designated contact draws a streak from her to it with a fading trail, the mock's
  torpedo, as the beam is drawn for a shot fired: the answer, not a track of the round.
- **No sounds.** The console adds none: the owner asked for the mock's look only and for Voidcraft's sounds to be left
  alone (2026-11-21), so the draft's tones (designate, lock, degrade, lose, the acquisition beep, boot, a new contact,
  a refusal, a camera swinging and a collapse alarm) were taken out with `HoloSounds`.
- **Keys the classic console has**: point defense OFF and AUTO for every mount (lit when every mount agrees) and
  MANUAL for the primary mount, as the classic console's key (lit from that mount's own mode),
  ALL PHASERS (109), and the mount list paged by the wheel, so every listed mount is reached; a mount beyond W64 or L16
  is fired with its bank, as on the classic console (`TacticalBanksControls.mountKey`).

### B8. The remaining surfaces (Issue #505, second PR)

Every other surface that shows a target now reads it the console's way, from the same reports and through the same
code:

- **The standing combat HUD** (`ScienceHud`) draws the console's own holotank, small, in the plot's square
  (`HudHoloTank`), with the plot's legend beside it unchanged (`ContactPlotPanel.render(..., plotElsewhere)`), north
  and the plane's scale marked on it, and its camera held still (the legend words bearings north-up, so it does not
  swing on a designation as the console's does). It is ADR-0094's HUD still (its north mark and scale at the legend's size): compact by default, never drawn larger
  than at GUI scale 2, cycled by H, and off while a console is open or a seat's rig is lit. What a tank cannot show
  the legend still says: a contact with only a range, or a band of range on a bearing (drawn as a fan to the rim), has
  no place in a tank, and the flat plot's stippled regions for a loose fix are point marks in a tank this small. The
  lock rows (`LockIndicator`, the one lock component) keep their words and layout; their quality meter is drawn in
  cells, so `verification/issue-163-lock-ui/`'s pictures predate it.
- **The seated pilot's canopy** (`CockpitTargeting`) and **the main viewscreen** (`ViewscreenTacticalOverlay`) draw the
  console's target reticle on the selected contact (`HoloTargetReticle`): it flies from the contact it leaves, its
  brackets slam shut, its rings close as the lock fills (the lock component's eased progress), it flashes when made,
  turns amber and shakes when degraded, shows a broken ring when broken and shatters when lost. It is drawn at the
  place and size the surface's own `TacticalOverlay.compute` decided, faded by that mark's own opacity, with a broken
  ring for a loose fix, and each surface keeps its own motion. On the viewscreen it replaces the overlay's selected
  bracket, hull box, selection ticks and lock ring (`TacticalOverlayView.reticleElsewhere`); the pip, tags, card and
  ADR-0066 D4's status strip are unchanged, and the strip's second line carries the lock's words. On the canopy it
  replaces the designator and the lock diamond, and writes the lock's word under itself. Its colours go through the
  viewer's colour-safe palette, and with flashing reduced a degraded lock does not flicker. At the viewscreen pass's
  lowest rates a brief flash may be held for a pass or missed between passes.
- **The Science console** keeps its keys where they were. Its contact rows are led by the console's relation mark in
  the relation's colour, the designated one ringed, from the same report decoded as every Tactical surface decodes
  it. A target card beside them (`ScienceTargetCard`) draws a target as the Target page does, small: its disclosed hull
  or the class glyph turning in its shield shell, who it is, the lock, and its range and closing rate, from the Target
  page's own fold (`TargetPageModel`). Designations are kept per seat and a Science seat has no designate key, so the
  card shows this seat's own designation when it holds one and otherwise **the ship's Tactical target** (titled so),
  from the ship's Tactical picture as the crew aboard are sent it (ADR-0066): nothing the crew aboard are not already
  sent. A contact number resolves only against the seat that minted it, so Tactical's target is named by its relation,
  not its number, and drawn as its class glyph: its hull is never looked up under this seat's own numbers. While the
  card shows (in a fight, whenever anyone has designated) the rows give it their width, at 201 pixels a fact row
  rather than 311, and reflow when it comes and goes; with no target to show they keep the whole section.
- **The Tactical monitor face** (`BridgeMonitorRenderer`) is restyled only: holo glass with a faint grid and the
  console's corner ticks, the holotank's rings and a sweep under the hull (still when motion is reduced), and bars in
  cells. Every word and number on it is unchanged, and the other roles' faces are unchanged.

The miniature tank's north mark is also drawn in the View page's corner tank. The console's lock words take the
reticle's colours, so under the colour-safe palette the words and the rings agree.

To share the code, the holotank's camera, the reticle's motion, the trails and the fire results' effects are one
object (`HoloTank`) that the console, the HUD's tank and the Science card each keep; a tank that has gone undrawn treats
what was answered meanwhile as history, so reopening one replays nothing. `ClientHoloFrame` gathers a frame outside a
console from the same client states the console reads, and only what its surface draws. The HUD's tank reads her own
hull through the Master Systems Display's bounded scan, as the console does, whenever it shows a picture. Frame time
on a GPU is the owner's to measure. The issue's Tactical Tractor page is the Operations console's since ADR-0073 and
was not in scope.

### B9. After the owner's first GPU run (2026-11-21)

- **The View page's picture and the Target page's TRACK CAM are as sharp as the glass they fill.** Both are ADR-0083's
  local seat view, which had always been drawn at the smallest viewscreen picture (512 by 288) and stretched to the
  window. Each frame the console now asks for the picture its box needs at the viewer's coverage setting
  (`ViewscreenImage.guiCoverage`, `forCoverage`): the whole window for the View page, half of it for the TRACK CAM,
  never above the player's own viewscreen cap (Voidcraft's graphics preset: 1280 by 720 at Medium, the default; 1920
  by 1080 at High). The pass's adaptive rate and its pool's limit are unchanged, so a large picture costs what a large
  main viewscreen costs.
- **The wheel moves the chase camera the other way:** wheel up pulls it back from her, wheel down brings it in.
  The hull cameras' zoom and the holotank's zoom are unchanged.
- **A contact's hull in the holotank is drawn at the whole disclosed shell** (`ContactMeshes.of(shell, true)`), not
  the 12-cell miniature, which only the small tanks' icons (the View page's corner, the combat HUD) keep. Every
  target picture (the Target page, the Battlespace's TARGET card and the Science console's card) draws the whole
  shell too. The shell is what
  ADR-0134 sends: 16 cells at BETTER and 32 at DEEP, so a contact the survey array has analysed to DEEP is drawn as
  finely as her own 26-cell outline, and one held only at BETTER at 16. A finer shell would need ADR-0134 changed on
  the server. Its size comes from the size band against her own hull's length: a band her own length falls in is her
  size, so a sister ship is drawn as large as she is; a band above or below is drawn at its middle length against
  hers, held to between 0.3 and 3 times her size. A contact with no size band, or a ship whose own hull is not yet
  sampled, keeps the old banded icon. The band says how big and never where, so this discloses nothing it did not.
- **The console follows the ship's target when its own seat designates nothing.** With ENGAGE ALL fighting, the
  ship's Tactical picture (ADR-0066) is its server seat's, so the main viewscreen showed the target locked while the
  console, which drew only the player's own seat (ADR-0096's consequence), said NO TARGET. Now, while this seat has no
  designation and the ship's picture this client is already sent has one, the Target page, the Battlespace's target
  card and reticle, and the track camera show that target, titled SHIP'S TARGET, with its lock, range, rate, shield and
  hull from the ship's picture. A contact number resolves only against the seat that minted it, so the console finds
  the same hull in its own report by place (`SameContact`: the nearest own positioned contact within both fixes'
  quanta and 4 m; two hulls never stand in one place) and draws it under its own number with its own disclosed shell;
  with no such contact it is named by its relation and drawn as its class glyph, and its number is given to nothing
  that looks contacts up (the reticle's motion and the cameras' follow get a reserved value). The two pictures are
  sent on cadences of their own, so the match allows for how far the target's disclosed velocity carries it in 0.4 s
  and holds the contact it matched while it stays within twice that reach, so it does not flap. The View page draws
  the reticle on this seat's own mark for the matched hull. Nothing new is disclosed, and every key still acts for
  this seat alone, as ADR-0096 D5 has it: the keys that act on a designation (RELEASE, PURSUE, a bank row's fire)
  stay dark under the ship's target, since pressing one would only take the console back from ENGAGE ALL. If the
  player's own seat is the ship's picture source (it was opened before ENGAGE ALL's seat), the picture carries this
  seat's empty designation and there is nothing to follow: which seat is the source is ADR-0066's server rule.

### Review

Four independent reviews by separate agents, each with a different brief: code (correctness, rules, threading),
the approved mock against the game (its code and pictures against the Java and the in-game stills), an open review
told only what the console is for, and the repository's rules. Their findings, each confirmed by reading the code,
are fixed here: among them a crash on capital hulls (a mount slot above 64 reached `TacticalBankButtons`' bound), a
glide that did nothing for a crew member held by artificial gravity (now through `Entity.turn` in the camera's frame),
H swapping consoles at key-repeat rate, the Defense trend state carried across pages, point-defense MANUAL missing,
shields not round their hulls, the vanilla HUD over the View, the type scale, the new mixins
missing from the obfuscation inventory, and untested pose maths. Each reviewer was then asked whether its findings
were fixed right and what else it saw, and those answers were worked through in turn. The re-verification by
`verification/tactical-holo/capture.sh` and `./gradlew build` is recorded in `verification/tactical-holo/README.md`.

### Tests

- `HoloCamTest` (the projection and its handedness), `ReticleMotionTest` (every cue once, and none replayed on
  opening), `BoxMeshTest` (outward faces only, a hollow shell filled, the face cap), `HexShellTest` (cell counts and
  faces), `ContactTrailsTest` (disclosed positions only, provenance leaves no mark), `WeaponsBoardTest` (the report's
  own counts, every bank on exactly one side key), `HoloLayoutTest` (nine window sizes, no region overlapping),
  `TacticalLayoutModeTest`, `TacticalHoloWordsTest` (no literal on a page, every key a string),
  `ExteriorViewRulesTest` (which camera may be looked through, the gimbal, aiming and projection) and
  `HoloRotationTest` (the ship's rotation against JOML's own, world to ship undoing ship to world).
- `verification/tactical-holo/capture.sh` is the real-client tour: `scenario fleet ship endeavour 3`, the Endeavour's
  own Tactical console opened by a right-click, and every page worked with the console's own keys while her corvettes
  shoot at her, including the chase camera swung round her by drag, the hull cameras stepped through, the Target
  page's track camera, and the window at 960 by 540 and 1920 by 1080. Its README records each run.
