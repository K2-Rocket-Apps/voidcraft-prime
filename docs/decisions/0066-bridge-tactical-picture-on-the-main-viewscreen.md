# ADR-0066: The bridge tactical picture on the main viewscreen, and one target read-out

- **Status:** **Proposed** — a new per-reader disclosure channel and the presentation built on it.
- **Decision date:** 2026-09-27
- **Owner:** the player-usability pass on the Endeavour's bridge (reticle misalignment, "I pressed Lock
  and have no idea what I locked", "the viewscreen needs the tactical information")
- **Prerequisites:** [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md),
  [ADR-0040](0040-target-locks-guidance-quality-ewar-and-bounded-spoofing.md),
  [ADR-0045](0045-bridge-readout-channel-and-role-scoped-console-disclosure.md),
  [ADR-0046](0046-main-viewscreen-exterior-camera-pass.md),
  [ADR-0052](0052-conformal-tactical-overlay-and-iff-bucket-meaning.md),
  [ADR-0056](0056-ship-alerts-aggregation-relevance-and-combat-hud.md),
  [ADR-0065](0065-viewscreen-secondary-pass-isolation.md)
- **Verification:** `TacticalPicturesTest`, `TacticalPictureCodecTest`, `ViewscreenDisplayIndexTest`,
  `TacticalPictureReachTest`, `TacticalViewscreenAgreementTest`, `TargetStatusTest`,
  `TacticalOverlayLineOfSightTest`, `ViewscreenOverlayProjectionTest`, `ViewZoomTest`, and the updated
  overlay and console tests, on `./gradlew build`. Live verification is listed under *Honest gaps*.

## Context

Three reports from the same seat:

1. **The reticle was in the wrong place.** Seated at the Tactical console in its View mode, looking at
   the bridge's main viewscreen, the operator saw the lock ring and tag drawn over the screen but not on
   the ship visible *in* the screen. The overlay projected believed positions through the player's eye.
   The eye is inside the hull; the ship is visible only in the screen's image, taken by a hull camera
   at another place and attitude with a 70° field of view and stretched across a 7×3 panel. A correct
   eye-space bracket (the contact really is in that direction, behind the bulkhead) was being read as a
   bracket on the ship in the picture. The bracket was also placed at the raw disclosed position, not
   carried forward over the fix's age, and the field of view was rebuilt from settings rather than read
   from the frame.
2. **Nothing tactical was on the main viewscreen**, so the operator had to keep reopening Tactical.
3. **Lock state was unreadable**: the console said "Tgt 7" in one box and "Lock locked" in another, with
   nothing tying the lock to a contact; Next target gave no feedback when it found nothing, and refusals
   were enum names.

A screen is not a sensor (ADR-0046): it may not request contacts, and a client may not decide what it
shows. The Tactical seat's picture is per observer (ADR-0031): tokens are minted per seat, and a player
who is not seated is sent a vacant report.

## Decision D1 — The screen shows the Tactical seat's own picture

Each ship's screens show one picture: the report its **Tactical seat** was built this tick, reduced by
`TacticalPictureProjection.of` — the same contacts under the same tokens, the same scan progress, the
same designation and solution, the same locks and the same interference band — with one section
removed, the point-defense array readout, which is a `WEAPONS`-gated console control and not a picture.
Nothing is added, merged or re-derived. With more than one Tactical seat on a ship, the source is the
first seated (lowest observer id). A ship with no Tactical seat publishes `UNMANNED`, which the screen
says in words; an empty sky would claim the sensors see nothing.

**Why this is the identity guarantee.** The Tactical console and the viewscreen cannot disagree about
which contact is designated or locked, the lock's state or quality, the believed position, or the
relation, because they are the same report. `TacticalViewscreenAgreementTest` pins it through the real
codec: equal knowledge, solution and locks; the same emphasised bracket in the same place from the same
eye; and the same target and lock in the read-out.

## Decision D2 — Who may read it: a player who can see a working screen

The picture is sent on `voidcraft:tactical_picture` to an online player who is **aboard** the ship (the
ship-space rule the alert HUD and station proximity use) **and** within
`TacticalPictures.DISPLAY_READ_RADIUS_METRES` (48 m, pinned equal to the client's viewscreen render
distance by `TacticalPictureReachTest`) of a screen tile that the ship's own server tick last resolved to
`LIVE` or `DEGRADED` (`ViewscreenDisplayIndex`, filled by `BridgeStatusSourceImpl.viewscreenStatus`,
two publish windows of memory, sixteen cells per ship). The reach test is the station proximity port.

This is deliberately wider than a seat and narrower than "aboard". ADR-0056 keeps sensor and lock
information off the aboard HUD because aboard is proximity, not allegiance; a boarder who reaches the
bridge and stands in front of the main screen can read it, as anyone could read a physical display, but
a boarder in the engine room is sent nothing, a screen showing static discloses nothing, and a ship
without a Tactical seat discloses nothing but "unmanned". The panel still requests nothing: the server
pushes to entitled readers, and a client that leaves range is sent a clear.

**What the reader learns** is exactly what the Tactical seat was told, so every knowledge boundary holds
by construction: an unknown relation stays UNKNOWN, a stale contact stays stale and dashed, a
bearing-only contact gains no position, a decoy is indistinguishable from a ship, jamming washes the
picture by band alone, and the believed position is the disclosed one.

## Decision D3 — The reticle is drawn into the picture, with the picture's own projection

`ViewscreenTacticalOverlay` draws the overlay into the viewscreen's render target immediately after the
exterior pass, with the pass's eye, axes and (zoomed) field of view (`ViewscreenPose.overlayView`), at
2× into a 256×144 logical view. Because the reticle is part of the image, it is on the ship in the image
on the physical panel, in the full-screen view, at every panel size and every zoom. The hull camera is
outside the hull, so nothing is ghosted. The compact layout carries brackets, strobes, edge chevrons
(off-screen and behind-camera contacts), lock rings, lead pips (when the reader's own ship holds a
readiness report naming the fire-control mount) and tags, plus a one-line status strip across the top
(`TargetStatus.compact`: `> #7 HOS · locked 80% · 1.2 km bearing 45° closing 20 m/s`, or `NO TARGET`,
or `TACTICAL UNMANNED`). The full-screen view adds the full read-out under the picture.

`ViewscreenOverlayProjectionTest` proves the overlay's pixel equals the pixel the world pass draws the
same point at (JOML perspective + the camera's own view rotation), for four hull attitudes including
roll and pitch and at 1×/2×/4×/8×; that a hull-fixed point stays put as the hull turns while a
world-fixed one sweeps; and that a point behind the camera has no place on the picture.

## Decision D4 — One read-out of the target, everywhere

`TargetStatus` is the one answer to "what is designated, what is the lock on it, how is it going, and
where is it", decided from one picture and shown by the Tactical console (panel and View mode), the
viewscreen strip and the full-screen view:

- **Selected is designated.** Next target asks the server to designate; there is no client-side
  selection cursor that could disagree with it. The designated contact is `solution.contact`; the lock
  reported is the lock on that same token; other live locks are counted apart.
- **Labels** are the contact's number as every surface prints it (`> #7` for the designated one), the
  relation as a word when disclosed (`HOSTILE`, else `UNKNOWN`), lock state and acquisition percentage or
  quality from the lock component's own readout, and the reason when the lock is not holding (jammed,
  contact lost, not classified, track too weak, not designated).
- **Geometry** is measured from the viewer's own eye to the believed position carried forward (D5):
  range in metres or kilometres, a compass bearing rounded to a step no finer than the fix's own error
  subtends at that range, and the closing rate when position, velocity and the viewer's velocity are
  all known; otherwise the disclosed range band and bearing sector, never a number inside them.
- **No target** is said as `NO TARGET — N contacts held; press Next target`.
- **Next target** steps to the next higher contact number, wrapping — the numbers printed on every tag,
  plot entry and read-out, so the order is visible and does not depend on list position. A press that
  finds nothing says `NO TARGET: this seat holds no classified contact to designate`. A refusal is worded
  (`message.voidcraft.console.refusal.*`, with the code spelled as words as the fallback). A refused
  designation is always `target unavailable`: `TargetSelectionHandler` deliberately collapses "not
  yours" and "not there" so the refusal cannot be used as a probe, and the wording says so.

## Decision D5 — The eye-space overlay: carried forward, ghosted through the hull, real field of view

In the Tactical console's View mode the overlay stays in eye space, and:

- **Carried forward.** A live track with a disclosed velocity is placed at the disclosed position
  carried forward over its age plus the client's hold time (the hold capped at 40 ticks) —
  `TacticalOverlay.carryTicks` — for the bracket, the range tag and the closing rate as well as the pip.
  Degraded and stale tracks are not carried. The bracket's size is still the believed error radius.
- **Ghosted through the hull.** A short ray (visual shapes, so glass does not block; from 1.5 m, so the
  console does not; to 64 m, so the question is "is the view looking out of the hull") tests the line of
  sight to each believed position. Only a block of the observer's own hull blocks it: Valkyrien Skies'
  `Level.clip` hits every ship, so the hit block's owning ship is compared with the ship carrying the
  player (both through `VsClientShipTransforms`), and the target's own plating does not ghost it. A
  blocked mark is drawn where the contact is believed to be, at 35 %
  opacity, broken, with no lead pip and no tag unless it is the designated target; the view says *Faint
  marks are behind the hull; the main viewscreen shows them on target*. Suppressing them outright was
  rejected: they still tell the operator which way to turn.
- **The real field of view.** The FOV is read as `GameRenderer.getFov` returns it each frame
  (`PlayerViewFov`, ADR-0065 D1), so the eased modifier and the zoom are included exactly.

## Decision D6 — Zoom narrows the camera that draws the picture

The Tactical View mode (a *ZOOM* button in the plot button's place, and the scroll wheel) and the
full-screen viewscreen (− / + buttons and the scroll wheel) offer 1×, 2×, 4× and 8×. A zoom narrows the
field of view of the camera actually rendering the view — the player's own world FOV for View mode, the
hull camera pass for the viewscreen — optically (`tan(fov/2)` divided by the zoom, `ViewZoom`), and the
overlay projects with the same number, so marks stay on target at every level (`ViewZoomTest`,
`ViewscreenOverlayProjectionTest`). The player's zoom returns to 1× when the view or the console closes;
the viewscreen's when the full-screen view closes. A viewscreen zoom changes only this client's own
images: every client renders its own panels.

## Budget

The picture is the Tactical seat's report, so its size is that report's (≤ 16 KiB encoded, the Science
report's own ceiling) and its cadence is that report's (`TacticalPictureCadence` on
`ScienceReportCadence`'s two gates, plus an immediate send on a change of ship or manning). A reader
sent their own Science report in the same tick is held back one tick, as the bridge readout is, so no
reader receives two whole pictures in one tick. The reader set and the display index are refreshed once
per `BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS`: one aboard lookup per online player and at most
thirty-two proximity checks per reader. No new work runs per tick per ship.

## Rejected options

| Option | Why not |
|---|---|
| Aboard scope, like the alert HUD | Sends sensor and lock knowledge to a boarder anywhere on the hull (ADR-0056's own reason for keeping it off the HUD) |
| Seated crew only | The operator who closes Tactical to look at the screen, and the Helm operator beside them, would see no reticle |
| A second, screen-owned lock or designation | Two authorities that can disagree; the issue forbids it |
| Re-projecting the seat's own report on the client for the screen | Non-seated readers are sent a vacant report; and the seat's tokens are per seat, so any other source would disagree |
| Suppressing eye-space marks inside the hull | Loses the "turn this way" cue; ghosting keeps it without claiming the ship is in sight |
| Dividing the FOV by the zoom | Not a magnification: the middle of a wide view would be magnified by less than the label says |

## Honest gaps

- **Not seen live.** The coordinator's check should, in `scenario fleet` from the Endeavour's Tactical
  seat: designate with Next target and watch the viewscreen's bracket, ring and strip name the same
  `> #n` as the console, see the ring fill and the strip's percentage rise, see `NO TARGET` after
  Release, and see a jamming reason when jammed; in View mode, see marks over the bulkheads ghosted with
  the banner, and the viewscreen image's reticle on the ship in the picture; zoom both views to 8× and
  confirm the marks stay on the ship; walk more than 48 m from the screen and see the strip disappear.
- **Multiple Tactical seats** show the first-seated seat's picture on the screens; the others' consoles
  show their own. A crew with two Tactical operators may see the screen follow the other one.
- **The picture is the seat's**, so a hand-built ship with no Tactical seat shows "unmanned" on its
  screens even if a Science seat holds contacts; routing Science's picture there would be another
  disclosure decision.
- The lead pip on the screen needs the reader's own `tactical_readiness` report, which only seated crew
  receive, so a standing reader sees no pip.
