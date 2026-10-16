# ADR-0134: Tactical targeting interface v3, slice 1: the Target page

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
  - [ADR-0130](0130-seat-hologram-rig-and-display-classes.md): the seat HUD's pen and class glyph;
  - [ADR-0133](0133-hull-silhouette-knowledge-field.md): the disclosed hull shell.

## Context

The plan's Tactical v3 is a whole redesign: a holographic layout across every Tactical surface, on every ship. It is
too large for one reviewable change, and most of it is presentation the owner must judge by eye. The one piece with
no counterpart today is the 3D target viewport: the console shows the target only as text.

The seat HUD already draws the designated target as a turning hologram from disclosed data. It uses the class
glyph, then the contact's own shell once ADR-0133 has sent it. The Tactical console reads the same report from the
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
