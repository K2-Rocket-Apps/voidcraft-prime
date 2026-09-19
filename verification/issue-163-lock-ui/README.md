# Issue #163 — target lock UI: what a real client shows

Screenshots and a clip of the lock indicator, drawn by the real `LockIndicator` in a real development
client. This is the "Manual" item in the issue's Verification section. Read the limits below before
treating any of it as more than it is.

| File | What it is |
|---|---|
| [`lock-states.png`](lock-states.png) | every lock state, default palette. Left and middle columns: twelve locks covering every `LockState` and every reason line. Right column: a scripted lock, then three frames frozen mid-animation (a lock settling, a lock being lost, an arc at 62 %) |
| [`lock-states-colour-safe.png`](lock-states-colour-safe.png) | the same, with `colorSafePalette` on |
| [`lock-scenario.gif`](lock-scenario.gif), [`lock-scenario.mp4`](lock-scenario.mp4) | 14 s of one lock through a scripted loop: acquiring (the ring fills), locked and settling, degraded and jammed, lost, and acquiring again |
| [`capture.sh`](capture.sh) | takes all of the above |
| [`LockPreview.java.txt`](LockPreview.java.txt) | the temporary harness `capture.sh` needs, kept as `.txt` so no build tool picks it up |

## What was proved

- A real development client (Fabric Loom `runClient`, Minecraft 1.20.1) boots with this change under
  Xvfb 1280×720 with llvmpipe software OpenGL, and `LockIndicator` draws.
- **The widest string a row can show is 179 px from the row's origin** (`not classified — scan
  deeper`: 149 px of text after a 30 px ring column), measured with the client's own font. The
  indicator is laid out to 184 px, so nothing overflows in English. The measurements for every string
  are logged by the harness.
- Every state reads as a different thing, the quality number matches its meter's colour, the ring
  fills clockwise with progress, a freshly acquired ring is visibly larger than a settled one, and a
  lost lock's ring is brighter at the moment it breaks than after it has settled.

## What was not proved

- **The locks are synthetic.** The harness builds `LockRow`s in code, feeds them through the real
  `LockTracker`, and draws them with the real `LockIndicator` on the *title screen*. It shows how the
  component looks. It does **not** show a live server publishing real locks and the corner HUD
  following them in a world — nobody has run that.
- One GUI scale (2) and one window size (1280×720). Longer translations. Real hardware: the clip is
  software-rendered, so it says nothing about how the pulse or the 20 Hz easing feel at a real frame
  rate.
- The colour-safe capture shows *degraded* (orange) and *lost* (vermilion, dimmed) close in hue, as
  `AlertPalette`'s ramp is; they are told apart by the word and the ring, not by colour.

## Reproducing it

The harness is deliberately not part of the mod. To take the captures:

1. Copy `LockPreview.java.txt` to
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/sensor/LockPreview.java`.
2. In `VoidcraftClientBootstrap.onInitializeClient`, after `ScienceHud.registerAll();`, add
   `dev.voidcraft.adapter.fabric.client.sensor.LockPreview.register();`.
3. Under the Java 17 toolchain: `verification/issue-163-lock-ui/capture.sh states`, then `safe`, then
   `clip`. Output goes to `build/reports/lock-ui/` unless a directory is given. It needs `Xvfb`,
   ImageMagick's `import`, and `ffmpeg`, and does not install anything.
4. **Revert steps 1 and 2.** They must never be committed.

The crop in `capture.sh`'s `clip` mode assumes the scripted lock is drawn at the top of the third
column of a 640×360 GUI, which is where the harness puts it.
