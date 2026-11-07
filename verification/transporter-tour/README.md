# Transporter tour: ship to ship from a real client

`capture.sh` is the real-client check of the transporter's ship-to-ship transport: ADR-0152 Amendment 4 (moving
ships), Amendment 17 (the dissolve and the beam) and Amendment 24 (the SHIPS tab offers what her sensors hold). It
runs a development client with its integrated server under Xvfb, films it, and judges each beat from the client's own
log (`TRANSPORTERTOUR` lines).

```
verification/transporter-tour/capture.sh [out-dir]      # needs JDK 17, Xvfb and ffmpeg
TRANSPORTER_TOUR_TIMEOUT=2400 TRANSPORTER_TOUR_DISPLAY=:89
```

It copies `TransporterTour.java.txt` into the client source tree for one run, and takes it out again on exit, as the
other tours do. Run nothing else under Gradle meanwhile: it shares the build outputs.

## What it does, as a player would

1. Creates a superflat creative world and types `/voidcraftdev space go`.
2. Types `/voidcraftdev ship spawn endeavour`, then `/voidcraftdev ship spawn strake` off her bow, in front of her
   search arrays. The survey puts the Strake's near end 24 blocks past the point asked for, so her nearer rooms stand
   inside the 124 m in which a LIGHT core's lock on a landing site is stable (no emitter over a site, plan section
   10.5).
3. Stands at the Endeavour's Transporter Operations console and right-clicks it.
4. Waits for the Strake to appear on the SHIPS tab as a choosable FRIENDLY row. Her sensors must hold her first.
5. Clicks that row. The Strake's factory fit-out gives her pads, so the console chooses one; a ship without pads gets
   the green landing marker nearest our pad clicked instead. Presses LOCK and waits for LOCKED.
6. Presses ENERGIZE SELF, closes the console and steps onto the source pad the console names, as a lone crew member
   does.
7. If she did not beam, goes back to the console and reads why. Her own raised shield face blocks the beam on the way
   out (plan section 12.3, `SHIELD_BLOCKED_SOURCE`), and the Strake's on the way in. She clicks REQUEST WINDOW while
   the hologram's shield-path line shows a face shut: each press opens the next face (her own at once, a friendly
   ship's by its policy, 10 s each). She then presses ENERGIZE SELF again and steps onto the pad within them.
8. Waits until the client sees the player inside the Strake's world box.

## What it checks

| Check | From |
|---|---|
| The player was in `voidcraft:space` | the position line |
| An Endeavour and a Strake were spawned and reached the client | the find lines |
| Right-clicking the console opened `TransporterConsoleScreen` | the open line |
| Her sensors put the Strake on the SHIPS tab, choosable | `reached the Strake on the SHIPS tab` |
| Clicking her row chose her | the `view chosen` line's target |
| A landing place on her was chosen: her pad (her fit-out has them), or the nearest green landing site | the `landing on her pad` or `markers` line |
| LOCK reached LOCKED | `reached LOCKED` |
| A first ENERGIZE that did not beam named its reason | the `view refused` line's fault |
| After a shield refusal, REQUEST WINDOW opened every face the beam crosses | the last `path` line |
| ENERGIZE SELF beamed the player aboard the Strake | `reached aboard the Strake` |
| Every frame was taken, and the run was filmed | the PNGs and the MP4 |

## What it does not prove

- Software rendering under Xvfb: no frame time is recorded and no GPU is used. Sodium, Iris and shader packs are not
  in the run.
- One player: the bystander's view, a second client and a dedicated server are not covered here.
- Ships at rest: neither ship is flown during the beam.
- It judges arrival from the client's own view of where the player stands, not from the server's journal.
