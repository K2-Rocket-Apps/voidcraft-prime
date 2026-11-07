# Transporter hologram: plan section 6.11's real-client captures

`capture.sh` is the real-client capture of the Transporter console's hologram (plan section 6.11, ADR-0152 Amendments
6, 7, 16, 18 and 20). It runs a development client with its integrated server under Xvfb, at 1920x1080 and GUI scale 3,
films it, and judges each view from the client's own log (`HOLOTOUR` lines).

```
verification/transporter-hologram/capture.sh [out-dir]      # needs JDK 17, Xvfb and ffmpeg
TRANSPORTER_HOLOGRAM_TIMEOUT=2400 TRANSPORTER_HOLOGRAM_DISPLAY=:89
TRANSPORTER_HOLOGRAM_REAL_DISPLAY=1 TRANSPORTER_HOLOGRAM_MODS=<dir with Sodium/Iris jars>
```

It copies `TransporterHologramTour.java.txt` into the client source tree for one run, and takes it out again on exit,
as the other tours do. Run nothing else under Gradle meanwhile: it shares the build outputs.

## What it does, with the console's own keys

1. **Setup.** It spawns an Endeavour in `voidcraft:space` and a Bastion off her bow, in front of her search arrays,
   then right-clicks the Endeavour's Transporter Operations console.
2. **Her own ship, Physical mode** (key 1, framed with R). It photographs her from four angles: bow-port (the framed
   view), stern-starboard (26 presses of ←), from above (↑) and from below (↓).
3. **Technical mode** (key 2). It photographs her six shield regions. It then fires a 100,000 hit off her bow
   (`/voidcraftdev shield hit here …`) and photographs again with her forward face collapsed.
4. **The Bastion.** Once the SHIPS tab offers her (her sensors hold her), it chooses her there. Her hologram arrives,
   with the shield-path line between the two ships, and it photographs her in Technical and in Physical mode.
5. **Cutaway** (key 3). It photographs each of the Bastion's decks, lowest first (Page Up between them).

Each view logs a frame-time window (`info` lines). These are recorded, not judged: under Xvfb they measure software
rendering.

## What it checks

| Check | From |
|---|---|
| The console opened | the open line |
| Each Physical and Technical view was taken with a hull drawn, not "No hull in view yet" | the screen's own record of its text (`AuditedScreen`) at each frame |
| The hit collapsed her forward face | the `shield hit` reply's `charge=0/…` |
| The Bastion was chosen from her sensors' SHIPS row | the `technical-bastion-path` view's target |
| Cutaway showed each of the Bastion's decks | the hologram's deck count and one frame per deck |
| No line of the console's text was drawn over another | the audit |
| Every frame was taken | the PNGs |

## Plan 6.11 items not covered here (and not claimed)

- **The in-world projection from a bystander's eye 2 m away.** It needs a second client:
  `scripts/transporter-ship-to-ship-smoke.sh` has the two-client rig, but no projection view yet.
- **The Strake and the Bastion as hostile contacts at BETTER and at DEEP.** This needs the automated count of
  interior-face pixels against a mask; it needs a hostile ship and a held scan.
- **Sodium and Iris.** Use `TRANSPORTER_HOLOGRAM_MODS` on real hardware (#616).
- **Recognizability.** The recognizability list in plan 6.4 is to be ticked by an independent reviewer from the frames.

## Last run (2026-11-07, run 3, 16/16)

Every check passed, and the text of all 15 frames was read (none empty). Key frames are kept as JPEG in `captures/`:

- `physical-bow-port` and `physical-stern-starboard`: the Endeavour in Physical mode;
- `technical-forward-collapsed`: Technical mode, with her forward face DOWN after the hit;
- `technical-bastion-path`: the Bastion chosen, with the shield-path line;
- `physical-bastion`: the Bastion in Physical mode;
- `15-cutaway-deck-4`: Cutaway at her fourth deck of seven.

The earlier runs passed their checks, but the frames showed where the harness was wrong:

- **Run 1 (16/16).** The Cutaway frames showed decks 1, 2, 2, 3, 4, 6, 6. Each frame was taken two ticks after its key,
  before the screen redrew.
- **Run 2 (16/16).** Two audits read the screen's text record between a clear and the next draw.

Both are fixed in the harness, and the judge now catches either.

Per-view frame times under Xvfb (software rendering) were 190 to 340 ms p50. They are recorded, not judged.
