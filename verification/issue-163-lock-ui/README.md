# Issue #163 — target lock UI: what a real client shows

Screenshots and a clip of the lock indicator, drawn by the real `LockIndicator` in a real development
client. This is the "Manual" item in the issue's Verification section. Read the limits below before
treating any of it as more than it is.

| File | What it is |
|---|---|
| [`tactical-console.png`](tactical-console.png) | the **Tactical console panel** with locks the real server pipeline produced: acquiring, locked, degraded-and-jammed |
| [`tactical-console-quiet.png`](tactical-console-quiet.png) | the same panel: a lost lock, a seat holding no locks, and a console bound to no ship |
| [`tactical-console-state.txt`](tactical-console-state.txt) | what the server and the client each held for every row in those two shots |
| [`TacticalPreview.java.txt`](TacticalPreview.java.txt) | the temporary harness the two Tactical captures need |
| [`lock-states.png`](lock-states.png) | every lock state, default palette. Left and middle columns: twelve locks covering every `LockState` and every reason line. Right column: a scripted lock, then three frames frozen mid-animation (a lock settling, a lock being lost, an arc at 62 %) |
| [`lock-states-colour-safe.png`](lock-states-colour-safe.png) | the same, with `colorSafePalette` on |
| [`lock-scenario.gif`](lock-scenario.gif), [`lock-scenario.mp4`](lock-scenario.mp4) | 14 s of one lock through a scripted loop: acquiring (the ring fills), locked and settling, degraded and jammed, lost, and acquiring again |
| [`capture.sh`](capture.sh) | takes all of the above |
| [`LockPreview.java.txt`](LockPreview.java.txt) | the temporary harness `capture.sh` needs, kept as `.txt` so no build tool picks it up |

## What the Tactical captures add

The Tactical shots are the answer to this issue's own outstanding note, which was that the locks in
every other capture here were typed in. These are not. The harness builds a `KnowledgeLedger`,
observes the target, designates it, and then runs the **real** `LockSystem` tick by tick; each tick
goes through the production report path (`ScienceReplicationHook.reportOf`), through the real
`ScienceProjectionCodec`, and into the real client `LockTracker` the corner HUD reads — inside the
running client, before anything is drawn. `tactical-console-state.txt` records what the server
held and what the client showed for every row in the pictures, so the shots can be checked against
the systems rather than admired:

```
acquiring: server=ACQUIRING/PROGRESS shown=ACQUIRING/CLEAN quality=0 progress=170 band=NONE
locked:    server=LOCKED/SUSTAINED   shown=LOCKED/CLEAN     quality=900 progress=1000 band=NONE
jammed:    server=DEGRADED/INTERFERENCE shown=DEGRADED/JAMMED quality=0 progress=1000 band=SEVERE
lost:      server=BROKEN/RETAINED    shown=BROKEN/UNDESIGNATED quality=0 progress=0 band=NONE
```

The `lost` row is the one to read twice: the server has already overwritten the cause with
`RETAINED`, and the client still says *not designated*, because the tracker kept the cause it saw
go by. That is the memory `docs/target-lock-ui.md` describes, working end to end.

**They still are not an in-world run.** The panels are drawn on the title screen, the ships are
`ShipKey(1)` and `ShipKey(2)` rather than hulls anybody assembled, and no sensor suite swept
anything — the observation is placed into the ledger directly, which is the one input a real sweep
would have supplied. Nobody has yet sat at a console in a world and watched a lock acquire, and
nobody can: nothing in the game sends `TARGETING_SELECT`, so no target can be designated from
inside a world at all yet. See `docs/target-lock-ui.md`.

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

- **The `lock-states*.png` locks are synthetic** — those captures only. `LockPreview` builds
  `LockRow`s in code, feeds them through the real `LockTracker`, and draws them with the real
  `LockIndicator` on the *title screen*. They show how the component looks. The two
  `tactical-console*.png` captures are the exception: their rows came out of the real `LockSystem`
  through the production report path, as the section above describes.
- **Neither set is a live in-world run.** Nothing here shows a server publishing locks to a client
  in a world with ships in it, and as that section says, nothing in the game can designate a target
  yet, so nobody can run one.
- One GUI scale (2) and one window size (1280×720). Longer translations. Real hardware: the clip is
  software-rendered, so it says nothing about how the pulse or the 20 Hz easing feel at a real frame
  rate.
- The colour-safe capture shows *degraded* (orange) and *lost* (vermilion, dimmed) close in hue, as
  `AlertPalette`'s ramp is; they are told apart by the word and the ring, not by colour.

## Reproducing it

Neither harness is part of the mod. To take the lock-state captures:

1. Copy `LockPreview.java.txt` to
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/sensor/LockPreview.java`.
2. In `VoidcraftClientBootstrap.onInitializeClient`, after `ScienceHud.registerAll();`, add
   `dev.voidcraft.adapter.fabric.client.sensor.LockPreview.register();`.
3. Under the Java 17 toolchain: `verification/issue-163-lock-ui/capture.sh states`, then `safe`, then
   `clip`. Output goes to `build/reports/lock-ui/` unless a directory is given. It needs `Xvfb` and
   `ffmpeg` (and uses ImageMagick's `import` for stills when it is installed), and installs nothing.
4. **Revert steps 1 and 2.** They must never be committed.

And for the Tactical captures:

1. Copy `TacticalPreview.java.txt` to
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/bootstrap/sensor/TacticalPreview.java`
   — that path, because it calls `ScienceReplicationHook.reportOf`, which is package-visible on
   purpose, and running the production report path is the whole point of this harness.
2. In `VoidcraftClientBootstrap.onInitializeClient`, after `ScienceHud.registerAll();`, add
   `dev.voidcraft.bootstrap.sensor.TacticalPreview.register();`.
3. `capture.sh tactical`, then `capture.sh tactical-lost`. Both were cropped to the panel band with
   `ffmpeg -vf crop=1266:414:7:3` before being committed.
4. **Revert steps 1 and 2.**

The crop in `capture.sh`'s `clip` mode assumes the scripted lock is drawn at the top of the third
column of a 640×360 GUI, which is where the harness puts it.
