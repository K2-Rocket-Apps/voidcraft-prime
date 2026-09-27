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
| `06-live-translation.png` | automated: the real full-screen panel remains open while a real held Helm command translates the hull; after a normal player teleport lets ordinary client streaming catch up, the rendered camera remains welded to its camera face and static-world landmarks shift |
| `07-live-rotation.png` | automated: from the same real full-screen panel, the hull rotates; after ordinary client streaming catches up, the exterior view's forward axis rotates across the static-world landmarks without inheriting ship translation |
| `08-degraded.png` | automated: the real damage pipeline reduces the camera below 50% while powered; the amber degraded treatment is visible |
| `09-reduced-motion.png` | automated: set `motionReduced:true`; degraded display is steady static/noise plus text, not an animated stale image |
| `10-two-target-limit.png` | automated: add a third eligible panel and confirm it cannot allocate a third target; the temporary capture-only card reads the actual completed renderer frame and records `3 eligible physical panels` with `2 / 2 render targets leased` |

For each of 0, 1, and 2 visible eligible panels, after a 120-frame warm-up collect at least 300
render-frame samples with the game profiler. Record mean, p95, p99, renderer, resolution, and
target count in `timings.csv`; do not characterize a performance improvement without those fields.
The expected fixed target memory is about 0, 1.125, and 2.25 MiB for color plus 32-bit depth before
driver overhead.

## Captured environment and frame times

The committed files were captured on 2026-09-24 in the Fabric development client on Windows with
an NVIDIA GeForce RTX 4070 Laptop GPU (driver 617.14), Java 17.0.20.1, an 854×480 client window,
and render distance 16. The harness writes its own minimal `options.txt`; no resource pack, shader
mod, or software renderer was enabled. The rendering backend reported
`NVIDIA GeForce RTX 4070 Laptop GPU/PCIe/SSE2`.

| visible targets | samples after warm-up | mean ms | p95 ms | p99 ms |
|---:|---:|---:|---:|---:|
| 0 | 300 after 120 | 2.629 | 3.625 | 4.664 |
| 1 | 300 after 120 | 3.587 | 4.748 | 5.100 |
| 2 | 300 after 120 | 5.768 | 7.713 | 9.021 |

## Reproduction setup

1. Copy `ViewscreenPreview.java.txt` to
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/viewscreen/ViewscreenPreview.java`.
2. In `VoidcraftClientBootstrap.onInitializeClient`, immediately after
   `ViewscreenRenderer.registerAll();`, add
   `dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenPreview.register();`.
3. Run `verification/issue-215-main-viewscreen/capture.sh`. It starts a clean preview world, writes
   only that world's server-owned `voidcraft/damage-claims.txt` with `ship.1=actor:1` before
   startup, and takes every frame with Minecraft's own screenshot path. The temporary claim is
   necessary because `damage inject` carries the stable developer automation principal; the real
   policy still evaluates it at P7 and P8. The harness fails if its fresh fixture is not ShipKey 1.
   It needs no package installation.
4. The harness uses `/voidcraftdev helm <ship> forward` and `yawleft` for the translation/rotation
   frames and builds colored landmark towers in the disposable flat world. Before the real yaw
   hold, it adds red, white, and blue static-world markers at the camera's post-translation pose;
   the harness fails unless the live render transform changed by at least the configured threshold
   (the committed capture logged 2.668 degrees). After each real maneuver it teleports the player
   to the moved camera's real-world pose; that is ordinary player loading, not a viewscreen request
   or forced chunk load. The landmarks are ordinary loaded world blocks, not screen data, so their
   motion in the camera proves the ship-local camera pose crossed the transform boundary.
5. The third-panel image is also a strict gate, not a painted claim: the temporary capture-only HUD
   reads `ViewscreenRenderer`'s post-frame scheduler observation only after all visible block
   entities submitted. It is then immediately removed, so it cannot affect production UI or later
   capture frames.
6. The harness exercises degraded state through the real component/damage path. It does not fake a
   client packet: the purpose of this evidence is the server-owned block/entity status path.
7. Copy captures and the profiler export into this directory only after documenting the exact host
   and results. Never commit a capture from a different code revision under these names.
8. Revert the copied preview source and the one temporary bootstrap registration. Neither is
   production code.

## What the harness proves — and does not

It proves that one environment displayed the real camera pass, panel mapping, full-screen state
text, and reduced-motion treatment under the stated scenarios. It does not establish compatibility
with shader mods, every GPU, general server performance, or entity/chunk visibility rules beyond
the source/test guarantees: the pass never sends a request and only renders the client level that
is already loaded.

**Correction (2026-09-27).** The committed frames predate four renderer fixes recorded in
[`docs/viewscreen.md`](../../docs/viewscreen.md) ("What the exterior pass must do"): the pass drew
every exterior looking due north, clipped terrain at 128 m, left the picture transparent where
nothing was drawn and drew it without depth testing, and turned each tile's slice upside down.
None of these could show here. The fixture camera's view happened to agree with an unrotated pass, a 2.7-degree
yaw is too small to tell a rotating view from a fixed one, and a 2×2 panel's flipped tiles look
like a plausible scene. `verification/sandbox-tour/` is where a south-facing camera on a real hull
now shows the fixed pass. Re-capture this set before citing it for orientation.
