# Issue #216: the conformal tactical overlay as a real client draws it

These are screenshots of the conformal tactical overlay drawn by the real `TacticalOverlayPanel`, through
the real `GuiOverlaySurface` and the lock component's own ring (`LockIndicator.renderRing`), in a real
development client. The marks come from the real `TacticalOverlay` decision. They cover the issue's
client-harness states:

- none
- one tight hostile, locked, with a lead pip
- bearing-only unknown contacts
- jammed
- saturated
- off-screen

Two more captures show the colour-safe palette and the overlay with text alternatives off. Every state is
also **audited**: each piece of text drawn is measured with the client's own font and checked for
overlapping other text, leaving the view, or being cut short. A `benchmark` state times the overlay at
its draw cap. Read the limits before treating any of this as more than it is.

| File | What it is |
|---|---|
| [`none.png`](none.png) | an empty Science report: the caption and "No contacts held", and nothing else |
| [`locked-hostile-pip.png`](locked-hostile-pip.png) | C7 is a DEEP hostile 900 m out, crossing east at 6 m/s: designated, locked (the closed ring), a tight crisp bracket, and a lead pip. C12 (neutral) and C15 (friendly) are classified on the 16 m grid, so their boxes are looser. C21 is degraded and unknown, so it is faded, dashed and in the unknown colour. Every contact but C7 steps back, because C7 is designated |
| [`bearing-only.png`](bearing-only.png) | two BASIC contacts with a bearing sector and no position: strobes along the sectors' edges, no box. C4's lock is acquiring; its ring is part-filled at the label |
| [`jammed.png`](jammed.png) | severe interference: noise over the whole view, the jamming line, a degraded lock, and a strobe |
| [`saturated.png`](saturated.png) | 256 contacts, 16 locks, moderate jamming: 24 marks, tags stacked clear of each other, of the marks and of the text column, "+232 more not marked", and a listing of twelve that says how many more there are |
| [`off-screen.png`](off-screen.png) | a contact dead astern (a doubled chevron pointing down), above (locked), left, right and behind-right, all positioned (solid), and a bearing-only contact behind (hollow). The right-edge chevrons' tags sit to their left |
| [`colour-safe.png`](colour-safe.png) | the `locked-hostile-pip` inputs with the colour-safe palette |
| [`no-text-alternatives.png`](no-text-alternatives.png) | the `locked-hostile-pip` inputs with text alternatives off: the listing is gone, the tags stay |
| (state `benchmark`) | no picture: it times the ceiling frame and logs the result to `states.txt` |
| [`states.txt`](states.txt) | machine-written: each state's inputs, every mark decided, the text audit, and the benchmark's timings |
| [`capture.sh`](capture.sh) | takes all of the above in one client launch |
| [`OverlayPreview.java.txt`](OverlayPreview.java.txt) | the temporary harness, stored as `.txt` |

## How the pictures were made

For each state, the harness builds the `ScienceProjection` a seat receives. That is its contacts, one
progress entry per contact, its locks, its designation and its interference band. It feeds the report's
locks to a real client `LockTracker`, exactly as `ScienceClientState.accept` does, and advances the
tracker 200 ticks so every eased value settles.

The view is synthetic: an eye at the origin looking north, level, standing still, with a 70° vertical
field of view, over the whole 640×360 GUI. Then the harness draws what `TacticalOverlayView.render` draws,
in the same order:

1. `TacticalOverlay.compute` into a pooled `OverlayFrame`
2. `TacticalOverlayPanel.prepare`
3. `TacticalOverlayPanel.render`, in one managed batch

**The lead pip.** It is solved for a harness-supplied round speed of 400 m/s. When these captures were
taken the real Tactical view passed no round speed and drew no pip. Since Issue #224 it leads for slot 1 of
the seat's readiness report, an energy weapon whose intercept is immediate, so in game the pip sits on the
contact's carried-forward position rather than 400 m/s ahead of it
([ADR-0053](../../docs/decisions/0053-iff-relation-from-observed-conduct-and-fire-control-lead.md)).

The window is 1280×720 at GUI scale 2, and every PNG is the whole window.

## The text audit

Every state's text was audited in the real client with the client's own font. Each piece of text drawn
was checked for overlapping other text, leaving the view, or being cut short. Every audit line is in
[`states.txt`](states.txt).

**Final run: 0 defects in every state.**

**The first run found real defects.** The unit tests had missed them:

- **Tags on the text column.** Tags lay across the text column. In the saturated state, 271 findings were
  tags on the listing and lines cut short.
- **Tags on the chevrons.** Tags lay across the chevrons they labelled, most visibly on the right edge.
- **Cut short.** The caption and most listing lines were cut short.

**The fixes:**

- **The stacker.** `OverlayTagStacker` now keeps every tag off the text column and off every mark's
  footprint. A tag goes to its mark's other side when that is nearer.
- **Right-edge chevrons** put their tag to their left.
- **The listing** is worded more compactly and caps at twelve contacts with a "+N more" line.
- **The column** is 270 pixels wide.
- **Tests.** `OverlayTagStackerTest` and `TacticalOverlayPanelTest` now check tags against marks and
  against the column too.

## What the captures do not prove

- **The reports are synthetic.** No server, sensor sweep, disclosure filter, decoy launcher or jammer
  ran. A live world would not have helped: no ship can carry a sensor array yet (#133), so it produces
  no contacts. `ContactPlotPipelineTest` runs the real server pipeline through the overlay in a unit test
  instead: truth against belief, and jamming. The disclosure, decoy and jamming claims are proved by the
  unit tests listed in [`docs/tactical-overlay.md`](../../docs/tactical-overlay.md). These pictures only
  show how those decisions look once drawn.
- **Drawn on the title screen, not over a world.** The starfield is decoration, drawn by the harness so
  the marks have something to sit on. The Tactical console's View button draws the same view over the
  real world from the real camera (`CameraViewPose`). That path's projection is proved by
  `ViewProjectionTest` and its wiring by reading `TacticalConsoleScreen`, not by these pictures.
- **Software OpenGL under Xvfb.** Colours and alpha blending are llvmpipe's.

## Reproducing it

The harness is not part of the mod.

1. Copy `OverlayPreview.java.txt` to `OverlayPreview.java` in
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/hud/`.
2. In `VoidcraftClientBootstrap.onInitializeClient`, after `ScienceHud.registerAll();`, add
   `dev.voidcraft.adapter.fabric.client.hud.OverlayPreview.register();`.
3. Under Java 17, run `verification/issue-216-tactical-overlay/capture.sh all`, or name the states you
   want. Output goes to `build/reports/tactical-overlay/` unless you pass `--out <dir>`.
   - **Tools.** The script needs `Xvfb` and `ffmpeg`.
   - **Offline.** It runs Gradle `--offline`. On a machine whose Gradle cache has never run the client,
     set `CAPTURE_ONLINE=1` once, so Loom can download Minecraft's assets.
4. **Revert steps 1 and 2.** They must never be committed. The harness also fails
   `OverlayLangKeysTest`'s literal-text check while it is in the source tree, because it draws its own
   caption.
