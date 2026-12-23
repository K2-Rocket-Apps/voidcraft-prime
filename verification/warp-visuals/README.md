# What a warp looks like

`capture.sh` runs a dedicated server and one real client under Xvfb (display `:82`) and photographs the warp from
inside and on her hull (ADR-0171 Amendment 8). Run nothing else under Gradle meanwhile.

```bash
verification/warp-visuals/capture.sh                                             # the poses, then a real warp
WARP_VISUALS_POSES='^normal\.cockpit' WARP_VISUALS_LIVE=0 verification/warp-visuals/capture.sh
WARP_VISUALS_POSES=off verification/warp-visuals/capture.sh                      # the real warp only
WARP_VISUALS_POSES='^sky' WARP_VISUALS_LIVE=0 WARP_VISUALS_PROPS=-Dvoidcraft.warp.sky=plain \
    verification/warp-visuals/capture.sh                                         # what a shader pack gets
python3 verification/warp-visuals/sheets.py build/reports/warp-visuals/poses <folder>   # contact sheets (Pillow)
```

- **The poses** (`poses.py`, `BoreshotWitness.java.txt`). The clock the display is drawn by is held at an exact moment,
  and the records a server would have sent up to it are made up in the client. All after that is the mod's own. Every
  stage is photographed from the Halcyon's cockpit, ahead and to the side (her canopy is real glass); from the
  Endeavour's bridge, at her main viewscreen and at her windows; and from outside on her hull. Six sets: normal,
  emergency, reduced motion, reduced flash, colour-safe and Fast; and a few with Fabulous graphics. The names are the
  prototype's moments.
- **The real warp.** Sol to Alpha Centauri and back, every record the server's own, with film.
- **`judge.py`** fails a missing or blank frame, a frame at the wrong stage, an OpenGL error, a shader that did not load,
  a stage the server or the client never reached, and a light map that is not the very same after the warp as before.

## A warp seen from outside

`outside.py <name>` runs a dedicated server and one real client under Xvfb (display `:84`) and photographs departures
and arrivals from outside the ship (ADR-0171 Amendment 9): an Endeavour, the Bastion and the Halcyon from several
distances, two ships at once, one with a planet beside her, from inside the cage, and one whose watcher logs in halfway.
It cloaks a Strake whose field is full and fails if anybody is told of her after that. Then it starts the client again
with Fabulous graphics and, with `--mods <folder of jars>`, with Sodium and Iris and under the shader pack whose zip
lies beside the jars (without a zip, under one that changes nothing). `WarpOutsideWitness.java.txt` is its camera: it
holds the clock of the outside view at exact moments and takes each in the settings asked for; it counts what the
outside view drew, and a picture with nothing in it fails the step. The evidence goes to
`build/reports/warp-outside/<name>/`; whether the pictures are any good is judged by looking at them.

`prototype/index.html` is the approved prototype; open it in a browser. `boreshot/` holds the numbers the Java is tested
against. `captures/` holds contact sheets of the last full run, and its stills of the real warp.

## What the pictures do not show

The client draws on Mesa's software rasteriser. No frame time or frame rate here means anything, and none is recorded.
`WARP_VISUALS_MODS=<folder of jars>` runs it with Sodium and Iris; with a shader pack's zip beside the jars, the poses
called `pack.*` are taken with that pack switched on, and all the others without it.
