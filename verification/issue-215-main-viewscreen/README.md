# Issue #215 — main viewscreen capture and timing record

This directory is the client evidence harness for the real `ViewscreenBlockEntityRenderer`,
`ViewscreenWorldRenderer`, and `ViewscreenFullscreenScreen`. It is intentionally not part of the
mod or a `/voidcraftdev` command: production remains ordinary camera blocks and a bounded client
render target, while this temporary harness exists only to make screenshots and a frame-time
record repeatable. `ViewscreenPreview.java.txt` creates a real VS fixture hull, locates its actual
shipyard cells, installs the fixture's real authoritative power topology, then places the camera and
screens in that ship-local hull. It never injects a camera texture or a state packet.

## Required capture set

Run the scenarios below on a clean development world with a real assembled Valkyrien Skies hull.
Record the host, GPU/driver, Java version, resolution, render distance, resource packs, shader
mods, and whether software rendering was used beside the output. Capture these files:

| Name | Setup and assertion |
|---|---|
| `01-live-1-target.png` | automated: one healthy powered 2×2 panel at rest; it shows the exterior, not the old velocity ring |
| `02-live-2-targets.png` | automated: two separate healthy panels show the shared physical camera, exercising both leases |
| `03-fullscreen-live.png` | automated: real interaction opens the live full-screen view |
| `04-unpowered.png` | automated: the harness removes the fixture's authoritative power topology; `UNPOWERED` text is visible |
| `05-no-signal.png` | automated: the harness breaks the selected physical camera; `NO SIGNAL` text is visible |
| `06-live-translation.png` | manual: a fixed external observer watches a real hull translate; the image remains welded to the camera face |
| `07-live-rotation.png` | manual: the hull rotates; the exterior view's forward axis rotates without inheriting ship translation |
| `08-degraded.png` | manual: damage the component below 50% while powered; the amber degraded treatment is visible |
| `09-reduced-motion.png` | manual: set `motionReduced:true`; degraded display is steady static/noise plus text, not an animated stale image |
| `10-two-target-limit.png` | manual: add a third eligible panel and confirm it cannot allocate a third target |

For each of 0, 1, and 2 visible eligible panels, after a 120-frame warm-up collect at least 300
render-frame samples with the game profiler. Record mean, p95, p99, renderer, resolution, and
target count in `timings.csv`; do not characterize a performance improvement without those fields.
The expected fixed target memory is about 0, 1.125, and 2.25 MiB for color plus 32-bit depth before
driver overhead.

## Reproduction setup

1. Copy `ViewscreenPreview.java.txt` to
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/viewscreen/ViewscreenPreview.java`.
2. In `VoidcraftClientBootstrap.onInitializeClient`, immediately after
   `ViewscreenRenderer.registerAll();`, add
   `dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenPreview.register();`.
3. Run `verification/issue-215-main-viewscreen/capture.sh`. It takes the first five frames with
   Minecraft's own screenshot path. It needs no package installation.
4. Use `/voidcraftdev helm <ship> forward` and `yawleft` for the translation/rotation frames. Keep
   the outside camera fixed for those frames: moving it with the hull would not demonstrate the
   transform boundary.
5. Exercise the degraded state through the real component/damage path. Do not fake a
   client packet: the purpose of this evidence is the server-owned block/entity status path.
6. Copy captures and the profiler export into this directory only after documenting the exact host
   and results. Never commit a capture from a different code revision under these names.
7. Revert the copied preview source and the one temporary bootstrap registration. Neither is
   production code.

## What the harness proves — and does not

It proves that one environment displayed the real camera pass, panel mapping, full-screen state
text, and reduced-motion treatment under the stated scenarios. It does not establish compatibility
with shader mods, every GPU, general server performance, or entity/chunk visibility rules beyond
the source/test guarantees: the pass never sends a request and only renders the client level that
is already loaded.
