# Tractor beam presentation — capture harness (issue #277, ADR-0073)

**Status: run live, 2026-09-28: all 16 shots taken and looked at.** Host: the cloud build container
(Linux, 16 GB, no GPU), with Xvfb and Mesa llvmpipe software rendering; the run was filmed. Issue
#277's "Captures are recorded" is met by this run, within the limits below.

What the frames show:
- **Direction.** PULL's chevron points at the emitter and PUSH's at the target; HOLD draws none.
- **Near-break flicker.** Band 3's two frames three ticks apart differ (53,071 pixels by more than 8 grey levels).
- **Reduced motion.** The two frames ten ticks apart are identical, except for 1 pixel.
- **Reduced flash.** Band 3 with reduced flash does not flicker. Its two frames differ in 2,613 pixels, which is the sweep, not a dark frame.
- **Colour-safe palette.** The beam turns sky blue and the chevron stays the same.
- **Range.** At 120 m, `shots.txt` records one quad: the single ribbon.
- **Break.** The fade takes six ticks, and the last frame draws nothing (`drawn beams: 0`).

The first attempt refused to start because the Java check read only the first line of
`java -version`. When `JAVA_TOOL_OPTIONS` is set, that line is a notice. The check now matches the
version line wherever it appears, as the other capture scripts do.

What was checked earlier without a client: `TractorBeamPreview.java.txt` compiled against the source
tree with its `register()` call installed.

## What the harness does

`TractorBeamPreview` runs entirely from the client tick, in the pattern of
[`issue-149-beam-vfx`](../issue-149-beam-vfx/README.md): it creates a superflat creative world,
assembles two developer fixture plates 40 blocks apart with `/voidcraftdev ship spawnfixture`, finds
both real Valkyrien Skies ships, and for each shot poses the spectating camera, hands one beam sample
to the real `TractorBeamClientState` store, and asks Minecraft for a screenshot of the frame
`TractorBeamRenderer` drew.

Everything that decides the pixels is the shipped code: `TractorBeamEffects` (fades, caps),
`TractorBeamStyle` (colours, sweep, chevron, flicker), both ships' render transforms through
`VsClientShipTransforms`, `TractorBeamGeometry`, the viewer's `AccessibilityConfig`, and the additive
pass.

**The packet is the one synthetic part.** The harness supplies the emitter point, target id, latch
point, mode, strain band and phase a `voidcraft:tractor_beam` packet would have carried. The wire is
covered by `TractorBeamPacketTest`, the server's cadence by `TractorBeamCoordinatorTest`, and the
latch the server commits by `TractorAuthorityTest`. A live latch through the Tactical station pipeline
is `scripts/block-built-tractor-smoke.sh` on a dedicated server and, with motion, the T6 scenario.

## The shots it takes

| File | What it should show |
|---|---|
| `01-pull-side.png` | PULL, band 1, midnight, 24 m side-on: brightness sweeping home, chevron pointing at the emitter |
| `02-push-side.png` | PUSH from the same pose: the chevron points at the target |
| `03-hold-side.png` | HOLD: no chevron, the beam shimmering in place |
| `04-near-break-a/b.png` | HOLD, band 3, three ticks apart: the near-break flicker (one frame dark, one bright) |
| `05-colour-safe.png` | the colour-safe palette: Okabe–Ito sky blue, the chevron unchanged |
| `06-reduced-motion-a/b.png` | reduced motion, ten ticks apart: the two frames should be identical |
| `07-reduced-flash-a/b.png` | band 3 with reduced flash, three ticks apart: no flicker |
| `08-noon-lit.png` | noon, camera above the plates: the beam against lit stone |
| `09-far-120m.png` | 120 m: past 96 m the beam is a single ribbon |
| `10-broken-0-held … 3.png` | a held band-3 beam, then BROKEN: fading over six ticks, then gone |
| `shots.txt` | the harness's own log: every shot, both ends' ranges and the quad count the geometry built |

## Reproducing it

1. Copy `TractorBeamPreview.java.txt` to
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/tractor/TractorBeamPreview.java`.
2. In `VoidcraftClientBootstrap.onInitializeClient`, before the `ClientTickEvents.END_CLIENT_TICK`
   registration, add `dev.voidcraft.adapter.fabric.client.tractor.TractorBeamPreview.register();`.
3. Under the Java 17 toolchain: `verification/tractor-beam-vfx/capture.sh`. Output goes to
   `build/reports/tractor-beam-vfx/` unless a directory is given. It needs a display; on a headless
   host it falls back to `xvfb-run` and software rendering.
4. **Revert steps 1 and 2.** They must never be committed.

The harness changes the viewer's accessibility settings per shot through `AccessibilityHolder.set`,
which persists them to `run/config/voidcraft-accessibility.json`, and restores the settings it found
when it finishes. A run that is killed part way leaves the last shot's settings in that file.

## What it cannot prove, even once run

- **The packet is synthetic**, as above: a capture shows what a client does with a beam it was told
  about, not that a server told it.
- **The fixture plates do not move.** A beam welded to two moving hulls is pinned by
  `TractorBeamGeometryTest` against real transforms (each end through its own ship's transform); a
  moving capture needs the T6 `scenario tow` with a real client.
- **Sound is not captured.** The engage and break one-shots are played by
  `TractorBeamClientNetworking` from the store's transitions, which this harness bypasses by writing
  to the store directly, and a screenshot has no audio. `TractorBeamEffectsTest` and
  `TractorLoopControllerTest` cover when each cue sounds.
- One GPU, one driver, one resolution; no shader mod (shader work is #251).
