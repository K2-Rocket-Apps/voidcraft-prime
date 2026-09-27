# Whole-ship systems display — real-client photographs and video

Evidence for [ADR-0061](../../docs/decisions/0061-whole-ship-systems-display-and-the-captains-feed.md):
the Captain's console aboard the *Endeavour* during `scenario fleet 3`, showing her own state as the
server changes it.

```
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 verification/systems-display/capture.sh [output-dir]
```

It needs Xvfb and ffmpeg and takes about three minutes. It copies `SystemsDisplay.java.txt` into the
client source tree, adds its `register()` call to the client bootstrap, starts its own Xvfb display
and a development client, creates a superflat creative world and runs `/voidcraftdev scenario fleet 3`.
It records the display from the moment the harness reports RUN, writes the screenshots it names and
`systems-display.mp4` into the output directory (default `build/reports/systems-display/`), and puts
both source files back as they were, whatever happened. Do not run Gradle in the main tree while it
runs.

## What the frames are

| Frame | What happened first | What the display should show |
|---|---|---|
| `01-msd-open`, `02-msd-under-fire` | The harness stands at her Captain's console and right-clicks it, which seats it there through the station protocol | Her hull, every system marked, all six faces full, her four reactors, both rooms breathable, the corvettes on the contact ring |
| `03-msd-turned`, `04-msd-close-overhead` | The same mouse drag and scroll a player uses | The schematic turned, then tipped overhead and zoomed |
| `05-msd-port-face-down` | Six `/voidcraftdev shield hit here …` on her port side | Port reads DOWN in red; the port wireframe flickers red |
| `06-msd-hull-damage`, `07-msd-breach-venting` | `/voidcraftdev damage inject here …` at six hull points, authorised for `actor:1` through the world's own `voidcraft/damage-claims.txt` | Hull breaches counted, a room open to space washed red and its pressure falling, a starved system marked |
| `08-msd-reactor-scram` | `/voidcraftdev reactor scram here <id>` on the first generator `inspect component` lists | That reactor reads SCRAMMED in red |
| `09`–`11` | Layers switched (air and damage; field and contacts; systems alone) | One layer at a time |
| `12-msd-hover` | The mouse over the middle of the schematic | The mark under it named |
| `13-msd-later` | Ten seconds more of the fight | The same display, moved on |

Every panel line and mark is the server's answer to those commands, arriving on the Captain seat's
own `ship_systems` projection. The hull's shape is the blocks the client holds.

## What it does not prove

- **The commands are an operator's, not a fight's.** `shield hit` and `damage inject` are developer
  commands; the corvettes' own beams are also landing, but the harness does not wait for them to
  break a face. The in-process `ShipSystemsDisplayIntegrationTest` is what proves the feed follows
  each authoritative change, on every build.
- **Frame rate.** Under Xvfb the client renders with Mesa's software rasteriser at a few frames a
  second, so the animation in the video is choppy.
- **Layer switching** is done by setting the screen's static layer set by reflection, not by
  clicking the buttons; the buttons' own hit-testing is not exercised.
- **One ship and one arena.** A larger hull that exceeds the component ceiling is exercised by
  `ShipSystemsProjectorTest`, not here.
