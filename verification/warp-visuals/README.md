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
It cloaks a Strake whose field is full and fails if she can still go to warp or if anybody is told of her after that.
Its steps `dead` and `eyes` need no camera: a crew member dies on the Endeavour's deck as she spins up and is
photographed behind the death screen; and a departure and an arrival are seen through the player's own eyes, where it
reads from the projection the game drew with how far the shot turned the view, and that reduced shake and reduced motion
keep it still.
Then it starts the client again with Fabulous graphics and, with `--mods <folder of jars>`, with Sodium and Iris and
under the shader pack whose zip lies beside the jars (without a zip, under one that changes nothing).
`WarpOutsideWitness.java.txt` is its camera: it holds the clock of the outside view at exact moments and takes each in
the settings asked for; it counts what the outside view drew, and a picture with nothing in it fails the step. The
evidence goes to `build/reports/warp-outside/<name>/`; whether the pictures are any good is judged by looking at them.

## Beside distant terrain, and stepping off

`ground.py <name>` runs one real client under Xvfb (display `:85`) in a singleplayer world of hills, always the same
seed, with [distant terrain](../../docs/distant-terrain.md) on. The two never share a frame: distant terrain is drawn
over a planet's surface, and a ship can only go to warp in space. The run is about what one leaves behind for the other.
An Endeavour among the hills has no route and is refused ARM for it (`NO_ROUTE`), is taken to space with
`/voidcraftdev ship space` and charges; the player steps off while she does, and from then on the client's own numbers
must say that nothing of the inside is drawn and nothing of it sounds. She goes, the player is back over the hills while
the shot is still drawn, and the hills must look the same before and during her warp home. Then she jumps to Earth, and
must come out of the door the server said three seconds before, though the planet moves 39 m every tick. At the end she
stands among the hills again. `WarpGroundWitness.java.txt` makes the world, types the commands and says what is drawn
and heard. The evidence goes to `build/reports/warp-ground/<name>/`.

It was run once, on 2026-12-26, and did not reach its end. Everything up to and with the jump to Earth passed but one
check: the script expected ARM over the hills to be refused as `NOT_IN_SPACE`, and the drive asks for the route first.
Nothing of the inside was drawn or heard after the step off, the two pictures of the hills are the same byte for byte,
and she came out 0.00 m from the door shown 60 ticks before. Then the server stopped as she was put back over the hills:
`Player not watching chunk that we thought they were`, from Valkyrien Skies 2.4.11. When a ship changes dimension, it
first tells the players there of the parts of her within 128 m and then takes all of her back from them, and it throws
if somebody had only a part. The player stood 137 m from her middle. A warp stays in one dimension and cannot meet this.

That run has no picture of her with the hills. `ship spawn` lays a ship's pad on the ground, and the script looked up at
a point 215 m high where she never was: `over-the-hills.png` is byte for byte the picture taken while she was away, and
no check asked. So nobody has yet seen a ship drawn before distant terrain in this run, going or coming back.

The script now expects `NO_ROUTE`, watches her where she stands, brings her back there while the player waits in space,
and fails if she is not in both pictures (on the pictures of that run this check fails). It has not been run since.

All these runs build their ships 40 km from the middle of Sol, so their servers run with `-Dvoidcraft.environment=off`:
with its heat and radiation on, hull and crew burn there (ADR-0180).

## What lies here

`prototype/index.html` is the approved prototype; open it in a browser. `boreshot/` holds the numbers the Java is tested
against. `captures/` is `capture.sh`'s last full run, made small, and the contact sheets of `outside.py`'s last two:

- `boreshot-*.jpg`: the contact sheets of the poses. `boreshot-pack.jpg` was taken with Sodium 0.5.13, Iris 1.7.6 and
  Complementary Reimagined r5.9.3 (its Potato profile) in a run of 2026-12-23 and is not of the last one;
  `boreshot-put-back.jpg` before any warp and after the last.
- `01` to `09` and `10-sol-to-centauri.mp4`: the real warp from her bridge; `11` to `14` the way home, seen by somebody
  left outside. Those stills are taken by the server's clock and this client is slow: in `13` she has not gone yet, and
  the film has all of it.
- `checks.txt`: what the run said of itself.
- `inside-room-light.jpg`: her bridge at rest, in transit before the corrections of 2026-12-23, and since. Before, the
  light lay over the walls like fog, and the player's hand and the crew were black. The other pictures here show her
  rooms as they are since; under a shader pack (`boreshot-pack.jpg`) this light is off.
- `inside-end-of-a-warp.jpg`: seven frames, one after the other, of an emergency drop-out, before and since. Before, the
  view snapped from 78 to 70 degrees, and one frame was drawn without a single block. The ship and the place are the
  same; the moments are not, for this client draws only a few frames a second.
- `outside-*.jpg`: the outside view of a small ship (the Halcyon) and a very large one (the Bastion), going and coming;
  the settings, an emergency, and other places to stand; under Complementary Reimagined (its first six pictures), with
  Sodium and with Fabulous graphics; and the shot's light on a ship parked beside it. The pictures after the shot are
  taken with the clock held, all but `outside-arrival-halcyon-as-it-happened.jpg`, where a late hull is seen as it was.
- `outside-shakes-the-view.jpg`: a departure by the player's own eyes. Below, a corner of a planet eight times as large
  at six moments after the shot: without settings it moves by up to 5 pixels, with reduced shake it stands still.
- `outside-dead-crew.jpg`: what a crew member sees who died on her deck as she spun up: her bridge, and once she has
  gone from under them, the shot.
- `15` to `31`: the star map and the warp panels, from an earlier run with `WARP_VISUALS_UI=1`.

## What the pictures do not show

The client draws on Mesa's software rasteriser. No frame time or frame rate here means anything, and none is recorded.
`WARP_VISUALS_MODS=<folder of jars>` runs it with Sodium and Iris; with a shader pack's zip beside the jars, the poses
called `pack.*` are taken with that pack switched on, and all the others without it. A viewscreen draws a new picture a
few times a second and the camera does not wait for it: in the `bridge` column of `boreshot-pack.jpg` the screen is one
moment behind in the last three rows, and in the `viewscreen` column of `boreshot-normal-1.jpg` in the row `jump-0.12`,
and in the film `10` for some tenths of a second as she jumps.
