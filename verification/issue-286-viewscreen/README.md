# One-click external views and lock-on v2 — real-client capture harness

Evidence harness for [ADR-0078](../../docs/decisions/0078-one-click-external-views-and-lock-on-overlay-v2.md)
(Issues #284 and #286).

```
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 verification/issue-286-viewscreen/capture.sh [output-dir]
```

**ADR-0083 (Issue #290) changed what this photographs** — the 9×4 screen, the passes lines, the A/B and
the `AUDIT panel` lines — and that version has not been run yet. The record below is the ADR-0078 run.

**Status: run live, 2026-09-28, PASS.** Host: the cloud build container (Linux, 16 GB, no GPU), with
Xvfb and Mesa llvmpipe. All 23 frames were captured.
- `audit.txt`: every viewer key fits (11 keys, 0 clipped). Every "AUDIT strip" line is ok: the
  header ends before its badge. The "AUDIT view" lines for frames 13 and 14 are ok: 9 keys on one row
  at y 344–356, and the read-out at y 280–341 above them.

The first valid capture of frames 13–14 found three overlaps:
- the header ran under TAC MANNED;
- the HUD drew a second target tag over the viewscreen's own tag;
- the View's keys sat across its read-out.

All three were fixed, and the re-capture shows them gone. Before that, frames 09–14 had been invalid,
because a gravity bug kept the player where their ship-space feet were (ADR-0079).

It copies `ViewerTour.java.txt` into the client source tree (package
`dev.voidcraft.adapter.fabric.client.viewscreen`, so it can read the render-target pool's counters), adds
its `register()` call to the client bootstrap, runs a development client (under `xvfb-run` when there is
no display), and puts both files back as they were, whatever happened. Screenshots, `client.log`,
`shots.txt`, `audit.txt` and `frames.txt` go to the output directory (default
`build/reports/issue-286-viewscreen/`). Do not run Gradle in the main tree while it runs.

## What it does, and what each frame should show

The client creates a superflat world and types `/voidcraftdev scenario sandbox`. Consoles are opened with
`MultiPlayerGameMode.useItemOn` and keys pressed with `handleInventoryButtonClick` — the two calls a
right-click and a mouse click make — so every press travels the station pipeline as a player's does.

| Frame | What happened first | What it should show |
|---|---|---|
| `01-endeavour-six-cameras` | the camera outside her port bow | the hull with its cameras on the nose, port rim, spine |
| `02-viewer-console` | right-click the viewscreen console at `(2, 2, 12)` | the rose of keys, every view key live, FWD lit, the preview showing the bow camera |
| `03-viewer-fwd` … `03-viewer-chase` | each view key in turn | that key lit, the heading and preview changing to that view; UP with the stern at the top, DOWN with the bow; CHASE from behind and above her |
| `04-viewer-hotkey-3-port` | typing `3` | PORT lit |
| `05-viewer-zoom-4x` | ZOOM + twice | `4×` in the heading, ZOOM + still live, the preview magnified |
| `06-viewer-track-nothing-designated` | TRACK TARGET | TRACK lit; the header saying nothing is designated |
| `07-viewer-reset` | RESET | FWD (the ship's default) lit, `1×`, TRACK off, "(ship default)" |
| `08-viewer-full-view` | `F` | the main viewer's picture across the window, the shortcuts along its foot |
| `09-main-viewscreen-aft`, `10-main-viewscreen-chase` | AFT, then CHASE, and standing 4.5 m before the 9×4 screen that is her front wall (ADR-0083) | the whole screen, deck to deckhead and side to side; its header reading `AFT CAM` / `CHASE VIEW` at the overlay's size for the panel; the picture astern; then her whole hull from behind |
| `11-captain-viewer-page`, `12-captain-viewer-fwd` | the Captain's console, `8`, then FWD | the same panel on the Viewer tab, pressed from the Captain's seat |
| `13-tactical-view-acquiring`, `14-lock-1..4` | Tactical: Designate next, then its View, with TRACK on from the Captain's page | in the viewscreen above the console, the drone tracked to the picture's centre with its hull box, bracket, lock ring closing as the acquisition fills and snapping at LOCKED, target card and range ladder; on the HUD, the same contact seen through the hull as a faint bracket and ring with **no** tag, card or ladder of its own; the View's keys (Next target, Release, ZOOM, Panel, Fire, All, Launch) on one row at the foot of the screen, over the hotbar, with the read-out standing on it and no key over any of its lines, the firing feedback as its last line, and the ship's alert strip on the read-out; and the viewscreen's header ending clear of its TAC badge |

The log's `AUDIT` lines give each viewer key's English label width in the client's own font against the
room its key leaves beside the shortcut digit; any `CLIPPED` is a failure of the layout the unit test
(`ViewerPanelLayoutTest`) only estimates. `AUDIT strip` lines give the main viewscreen's header as drawn at
frames 09, 10, 13 and 14 — both lines' widths, the Tactical badge's left edge and width, and the limit
the lines must end by; any `OVER_BADGE` is a failure of the rule `ViewscreenStripTest` pins. `AUDIT view`
lines give Tactical's View at frames 13 and 14 — how many keys it shows and the rows they span, and the
read-out's backing and line count, in GUI pixels; any `KEY_OVER_READOUT` names a key that reaches into the
read-out, a failure of the rule `TacticalConsolePanelTest.theViewsKeysStayClearOfItsReadout` pins. The run sets
`tutorialStep:none` and `sendCommandFeedback false`, so no tutorial toast or command echo lies over the
HUD's text in a frame. The `frames` lines give p50/p95/p99/max frame times over 240
consecutive frames in the full view, the AFT and CHASE views and Tactical's View with a lock, with the
number of exterior targets active. After each `frames` line a `passes` line (ADR-0083 D1) gives the hull-camera
pass's min, p50 and p95 in those frames, the scheduler's rate and the framebuffers created. The AFT view is
sampled three times: as played, with the pass off (the A/B that says what the viewscreen costs), and with
each pass timed through `glFinish` so its GPU work is counted. `AUDIT panel` lines (frames 09 and 10) give
the panel floods since the level was entered — one per panel per change of shape, never one a frame — and
each pooled framebuffer's size against the picture last rendered into it: 768×432 for the 9×4 wall.

## What it does not prove

- **It judges nothing by itself**; a person reads the frames and the log.
- **Frame times under Xvfb are Mesa's software rasteriser's**, a few frames a second: they compare the
  views with each other on one host, and say nothing about a GPU. ADR-0046's two-target budget and the
  overlay's allocation-free decision are pinned by tests, not here.
- **One ship, one arena, one target.** Several contacts, jamming, decoys and colour-safe palettes are
  covered in-process (`TacticalOverlayLockOnTest`, `TacticalOverlayDisclosureTest`) and by
  `verification/issue-216-tactical-overlay/`, not photographed here.
- **Refusals are not photographed**: an unseated player or a seat without the lease pressing a key is
  proven by `ViewerRequestStationPathTest`, not by a screenshot.
- **A restart** restoring the view is covered by `ViewerSelectionBookTest` and
  `ViewscreenPersistedStateTest`, not by this run.
