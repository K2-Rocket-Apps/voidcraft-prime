# ADR-0131: Tactical targeting interface v3, slice 1: the Target page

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
  - [ADR-0127](0127-seat-hologram-rig-and-display-classes.md): the seat HUD's pen and class glyph;
  - [ADR-0130](0130-hull-silhouette-knowledge-field.md): the disclosed hull shell.

## Context

The plan's Tactical v3 is a whole redesign: a holographic layout across every Tactical surface, on every ship. It is
too large for one reviewable change, and most of it is presentation the owner must judge by eye. The one piece with
no counterpart today is the 3D target viewport: the console shows the target only as text.

The seat HUD already draws the designated target as a turning hologram from disclosed data. It uses the class
glyph, then the contact's own shell once ADR-0130 has sent it. The Tactical console reads the same report from the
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

## Amendment 1 (2026-10-14): the Plot page's radar globe

**Status:** Proposed, with the pull request that builds it; the owner signs off from the live stills.

Plan §5.4 puts a 3D radar globe, or the 2D contact plot, at the foot of the Tactical v3 layout, with a toggle that
keeps the 2D plot for accessibility and low-end clients. This slice puts that globe on the console's existing Plot
page, where the 2D plot is today. The plan's full relayout, with the globe in a bottom region, is still to come.

### A1. A 3D globe key on the Plot page

- The Plot page gains one key, **3D globe**, in the designation row's third place. That place belongs to the View's
  zoom, which only the View shows, and the Plot page is never open under the View, so the two never show together.
- A press draws the page as a radar globe, and the key then reads **2D plot**, which turns back.
- The choice is local to the screen. It sends nothing, adds no button id, and survives a resize, as the page does.
- The 2D plot stays the default, and its legend's page key and `]` act only while it shows.

### A2. The same picture as the command seat's globe, north up

- `PlotGlobe` is ADR-0127's `RadarGlobe` turned north up, because the 2D plot beside it is north up and the console
  has no chair facing to turn it by.
- It is seen from above and behind at a fixed 28-degree tilt.
- **It places only what `RadarGlobe` places:**
  - a disclosed estimated position, on a stalk from the equator;
  - for a contact with a bearing sector and a range band but no position, the sector's middle at the band's share of
    the bands, as a strobe on the equator with no height claimed. That distance is not on the globe's scale, and the
    caption says `STROBES BY BAND` whenever one is drawn;
  - nothing for a contact with only one of a bearing and a band, or neither, which the 2D plot does draw;
  - nothing for a track whose state carries no plotted estimate (LOST), as the plot and the overlay leave it out.
- So the two pages do not place contacts identically: the globe uses the disclosed position, with height, where the
  plot draws the bearing and band region.
- Its range is the smallest of 250 m, 500 m, 1, 2, 5 and 10 km that holds every positioned contact; beyond that a
  contact is pinned to the shell, fainter. The two shorter steps are new, for the seat's globe too: the first live run
  put a drone 106 m off on the 1 km globe, on top of the own-ship mark.
- Colour is the disclosed relation, or unknown. A decoy reported as a contact is drawn exactly as a contact with the
  same fields, as on the seat's globe (`HoloRigTest.globeDecoyIndistinguishable`).
- `GlobeProjector` draws it with the seat HUD's pen, clipped to its frame, fainter on the far side and while the
  report is stale; the sweep stops under reduced motion.
- **Contact state, on the seat's globe too.** `RadarGlobe` now leaves out a track with no plotted estimate and gives
  each blip the 2D plot's fade for its observation's age (`ContactPlotPresentation.fadeOf`) and whether it is degraded
  or stale. The console draws a degraded or stale track hollow; the cockpit's dash globe dims it.
- A lock the seat holds in any state but released is ringed. The ring does not say which state; the row does.
- **Right of it:** the contacts as rows (`SeatHudModel.contacts`, the seat's own ordering), each with its lock's state
  by name (`ACQ n%`, `LOCK`, `LOCK DEGRADED`, `LOCK BROKEN`, `NO LOCK`), each drawn whole or counted as `+N more`.
- The north mark is drawn in the console's own type, so it matches its other labels.

### A3. What this does not do

- **Not the plan's layout.** The globe is on the Plot page, not in a bottom region under the target viewport.
- **Not a volumetric mesh.** It is the GUI's lines, like the target viewport.
- **No frame-time measurement.** At most 64 blips (`RadarGlobe.MAX_BLIPS`) and about 400 line segments are drawn.
  Their cost is not measured.
- **Owner sign-off.** The look is the owner's call, from the live run's still `06d-plot-globe.png`, kept under
  `verification/tactical-banks/target-page/` once the run has been made.

### Tests and live check

- `PlotGlobeTest` checks:
  - north is the front and drawn at the top, and east is right;
  - a strobe points the way `ContactPlotLayout`'s own offsets do, at eighteen bearings;
  - height reads as height, with a vertical stalk;
  - depth;
  - the caption's range;
  - a LOST track is left off, and an aged, stale one fades to the plot's floor and is marked degraded.
- `TacticalLangKeysTest` covers the lock-state keys the rows build from `LockState`; `ConsoleScreenLiteralsTest`
  checks the screen carries no raw text.
- `verification/tactical-banks/capture.sh` presses number key 2 and then the 3D globe key with the drone designated
  and locked. It asserts from the screen's own record of its last frame (`globeDrawn`, the blips it drew; -1 when it
  drew no globe) that the globe was drawn with at least one blip, and from the client's report that the designated
  drone's lock is LOCKED. It photographs the page and turns back to the 2D plot, after which the screen records no
  globe.
