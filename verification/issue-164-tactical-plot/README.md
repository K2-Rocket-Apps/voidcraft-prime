# Issue #164: the tactical plot as a real client draws it

These are screenshots of the HUD's tactical contact plot and the lock rows under it. They were drawn by
the real `ContactPlotPanel`, `ContactPlotSurface` and `LockIndicator` in a real development client.
They cover the issue's "Manual" verification item: zero contacts, several contacts at mixed confidence,
a stale contact, a jammed picture, and a decoy mixed in. Two more captures show the colour-safe palette
and the plot with text alternatives off. Read the limits before treating any of this as more than it
is.

| File | What it is |
|---|---|
| [`zero-contacts.png`](zero-contacts.png) | an empty Science report, in the Tactical console's plot view (the HUD draws nothing for one): compass, rings, and "No contacts held" |
| [`mixed-confidence.png`](mixed-confidence.png) | four contacts: a tight classified one (locked), a basic one, a degraded one at 30 %, and an analysed one |
| [`stale.png`](stale.png) | a live contact, a stale one eight seconds old, and a lost one that is listed but not plotted |
| [`jammed.png`](jammed.png) | severe interference: noise over the whole disc, the jamming line, and a lock degraded by interference |
| [`decoy.png`](decoy.png) | C7 and C11 carry identical disclosed values at different bearings. On the server C11 is a decoy, and the plot draws them alike; C11 is listed first only because the seat is acquiring a lock on it |
| [`colour-safe.png`](colour-safe.png) | the `jammed` inputs with the colour-safe palette |
| [`no-text-alternatives.png`](no-text-alternatives.png) | the `mixed-confidence` inputs with text alternatives off |
| [`console-plot.png`](console-plot.png) | the whole Tactical console, drawn by the real `TacticalConsolePanel`, with its plot view open over the jammed inputs, and the buttons that stay live |
| [`many-page-1.png`](many-page-1.png), [`many-page-2.png`](many-page-2.png) | 24 contacts: pages 1 and 2 of 5 of the legend, with only each page's contacts labelled on the plot |
| (state `benchmark`) | no picture: it times the 256-contact frame managed and unmanaged and logs the result to `states.txt` |
| [`states.txt`](states.txt) | machine-written: each state's inputs, every plot entry it decided, and the benchmark's timings |
| [`capture.sh`](capture.sh) | takes all of the above in one client launch |
| [`ContactPlotPreview.java.txt`](ContactPlotPreview.java.txt) | the temporary harness, stored as `.txt` |

## How the pictures were made

For each state, the harness builds the `ScienceProjection` a seat receives: contacts, one progress
entry per contact, locks, and the interference band. It builds them the way `PlotFixtures` does. It
feeds the report's locks to a real client `LockTracker`, exactly as `ScienceClientState.accept` does,
and advances the tracker 200 ticks so every eased value settles. Then it draws what `ScienceHud.render`
draws, in the same order:

1. `ScienceHudPresentation.plotOf`
2. `ContactPlotPanel.prepare` and `render` onto a `ContactPlotSurface`
3. one `LockIndicator.render` row per lock

The console states (`zero-contacts`, `console-plot`) instead draw the whole Tactical console as
`TacticalConsoleScreen.renderBg` does: `TacticalConsolePanel.render` from
`TacticalConsolePresentation.viewOf`, then `TacticalPlotView.render` with the plot view open. On top of
that come vanilla buttons at the slots `init` gives the buttons that stay live in plot view.

The window is 1280×720 at GUI scale 2. Each HUD PNG is the top-left 900×440 real pixels, and the
console PNGs are the whole window.

## What the captures do not prove

- **The reports are synthetic.** No server, sensor sweep, disclosure filter, decoy launcher or jammer
  ran. A live world would not have helped: no ship can carry a sensor array yet (#133), so it produces
  no contacts. `ContactPlotPipelineTest` runs the real server pipeline in a unit test instead. The disclosure, decoy and jamming claims are proved by the unit tests listed in
  [`docs/tactical-plot.md`](../../docs/tactical-plot.md). These pictures only show how those decisions
  look once drawn.
- **Drawn on the title screen, not in a world.** The HUD callback would draw the same panel at the same
  origin. The harness calls the same methods with the same arguments.
- **Software OpenGL under Xvfb.** Colours and alpha blending are llvmpipe's.

## Reproducing it

The harness is not part of the mod.

1. Copy `ContactPlotPreview.java.txt` to `ContactPlotPreview.java` in
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/sensor/`.
2. In `VoidcraftClientBootstrap.onInitializeClient`, after `ScienceHud.registerAll();`, add
   `dev.voidcraft.adapter.fabric.client.sensor.ContactPlotPreview.register();`.
3. Under Java 17, run `verification/issue-164-tactical-plot/capture.sh all`, or name the states you want.
   Output goes to `build/reports/tactical-plot/` unless you pass `--out <dir>`. The script needs `Xvfb`
   and `ffmpeg`, and it runs Gradle `--offline`.
4. **Revert steps 1 and 2.** They must never be committed. The harness also breaks
   `LockIndicatorConsumersTest` while it is in the source tree.
