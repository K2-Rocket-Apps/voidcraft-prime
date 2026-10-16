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
    `ShieldTruthContributor` emits it with no region named. So no face is lit apart from another; the column says
    `faces raised N, weakest x%` instead.
- **The hull integrity band** (`HULL_INTEGRITY_BAND`, `BETTER`) is drawn as segments along the projector's ground ring.
  They are coloured normal above half, warning above a quarter and critical below. With no band disclosed, the ring
  is plain.
- **The column (right, 35%).**
  - In large type (the font at twice its size, dropping to its own size when a value would not fit): the lock (one
    word, its progress or quality beside its label, a bar under it), the range and the closing rate.
  - The range is in metres from the operator's own eye (`CameraViewPose`, as the overlay view's read-out measures
    it), or the disclosed band without a position. It was always the band before.
  - The closing rate's label reads **OPENING** when it is negative.
  - Then one line each for shields, hull and damage.
  - Under a rule, small and dim, the full read-out, then this seat's locks while they fit whole.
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
  coordinates in the millions). The shell (ADR-0133 D2) is laid over the hull's voxel extent (`ShipBlockPort.extentOf`),
  and that extent is never disclosed: neither its corner nor its length in blocks. So a cell cannot be placed on the
  shell without inventing that mapping. The page counts the cells instead and marks none:
  - `weak points 2`;
  - `mounts located 3`;
  - `subsystems 9, 2 at 0`.

  Disclosing the mapping would be its own disclosure decision (the extent says how many blocks long the hull is, which
  ADR-0133 D2 withholds on purpose).
- **Per-face shield arcs.** As above: the region charges carry no region.
- **Subsystem health as a percentage.** `SUBSYSTEM_HEALTH` is `ComponentHealth.current()` at exact precision, and the
  maximum is not on the wire. The page counts subsystems at zero points and claims nothing finer.
- **Subsystems on a Tactical seat.** `SUBSYSTEM_*` and `SHIELD_REGION_CHARGE` are gated to `SENSORS`. A Tactical seat
  holds `WEAPONS`, so it reads them as UNKNOWN (role); it sees weak points and mounts at `DEEP`.
- **Orientation** (ADR-0133 D6). The model still turns about its own vertical and points nowhere in particular.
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
  - the lock word, detail and bar, never another contact's lock;
  - a decoy with identical fields reads identically;
  - every key has a string, and no key is defined twice.
- `TargetHoloMotionTest`: the boot-in's order and restart, and the sweep turned off by either reduction.
- The existing `TargetViewportCaptionTest`, `TacticalLangKeysTest` and `TacticalPageTest` still pass.

### Live check

`verification/tactical-banks/capture.sh` gains a third Target frame, `06d-target-sweep`, taken while the sweep is over
the model by the page's own clock. The harness also prints the model's values (`TARGETMODEL`). Two runs on this
container (2026-10-16) both passed the Target beats; the 14 Banks failures are the pre-existing ones the harness's
README explains. Against the drone, the page drew:
- her shell (230 edges) in a full shield bubble, band 16/16;
- faces unknown (role), hull integrity unknown (no data);
- mounts located 1;
- range 110 m.

The frames are in `verification/tactical-banks/target-page/`. Reduced motion and reduced flashing were not run live;
`TargetHoloMotionTest` covers their arithmetic.

### Review

**No independent review was made.** The agent that built this amendment could not start a separate review agent from
its own context, so the review bar of `AGENTS.md` is not met here. It is owed before the owner signs off. The
builder's own pass, from the live frames and a read against "disclosure honesty and rendering correctness", fixed:
- with reduced motion, the shield bubble and the emitter bloom were drawn at full strength while the model faded in;
- the lock bar's fill could run 4 px past its track;
- `1 mounts located` (now `mounts located 1`, and the other counts alike);
- the projector's frame touched the key row under it.
