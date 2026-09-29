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

The display is ADR-0061 D8's Master Systems Display: the hologram, the chips, the mode card and
the seven mode tabs. The harness changes mode the way a player does, by pressing the number keys
on the open screen.

| Frame | What happened first | What the display should show |
|---|---|---|
| `01-msd-open`, `02-msd-overview` | The harness stands at her Captain's console and right-clicks it, which seats it there through the station protocol | The Overview: her hull as a hologram, every system marked, chips reading full shields, power, three ready weapons, both rooms breathable and the corvettes as contacts; "All systems nominal" |
| `03-msd-turned` | The mouse drag a player uses | The hologram turned |
| `04a-msd-shields-swinging`, `04-msd-shields` | `2` | The camera swinging down to the bubble; then each face labelled with its charge in her field colour, and the rosette in the card |
| `05-msd-power` | `3` | Power pulsing out from her reactors along the conduits, each core's rings turning, the card listing output, load, storage and the four cores |
| `06-msd-weapons` | `4` | A fan along each mount's bearing, the contacts on the ring |
| `07-msd-sensors` | `7` | A plan view, bow up: range bands, the sweep, each contact with its bearing |
| `08-msd-shield-hit-flash`, `09-msd-port-face-down` | `2`, then six `/voidcraftdev shield hit here …` on her port (+X) side | The port face lit by each hit, then down in red with its callout |
| `10-msd-breach-flash`, `11-msd-damage` | `5`, then `/voidcraftdev damage inject here …` at six hull points, authorised for `actor:1` through the world's own `voidcraft/damage-claims.txt` | A shockwave where the breach opened; then hit blocks glowing, breaches ringed, callouts pinned to them, the Hull and Air chips critical |
| `12-msd-atmosphere-venting` | `6` | Her rooms filled to their pressure with their kPa on them, the breached one venting |
| `13-msd-scram-flash`, `14-msd-power-after-scram` | `3`, then `/voidcraftdev reactor scram here <id>` on the first generator `inspect component` lists | A shockwave on the scrammed core, then that core crossed in red, its callout, and the Power chip critical |
| `15-msd-overview-hurt` | `1` | The Overview again, the worst alerts pinned to where they are on the hull |
| `16-msd-hover` | The mouse over the middle of the hologram | The mark under it named |
| `17-msd-sensors-later` | `7`, and six more seconds of the fight | The plan moved on |
| `18-msd-zoomed` | `1`, then six scroll clicks on the stage | ADR-0084's hull near: lit plates, panel lines and crisp feature edges; the marks still on their blocks |
| `19-msd-cutaway` | `I` | The hull cut away above her widest deck: the floor, the rooms' walls, the cut plate as pale section; "Deck N of M" in the footer |
| `20-msd-cutaway-up` | `]` | The cut a deck higher |
| `21-msd-cutaway-atmosphere` | `6` | The rooms filled to their pressure, those above the cut left off |

Every chip, card line, overlay and callout is the server's answer to those commands, arriving on
the Captain seat's own `ship_systems` projection. The hull's shape is the blocks the client holds.

## What it does not prove

- **The commands are an operator's, not a fight's.** `shield hit` and `damage inject` are developer
  commands; the corvettes' own beams are also landing, but the harness does not wait for them to
  break a face. The in-process `ShipSystemsDisplayIntegrationTest` is what proves the feed follows
  each authoritative change, on every build.
- **Frame rate.** Under Xvfb the client renders with Mesa's software rasteriser at a few frames a
  second, so the animation in the video is choppy and a transition takes more frames than it does
  on a real GPU. The per-frame hull budget is pinned by `HullScanTest` and `HologramBudgetTest`, not here.
- **Mouse hit-testing of the tabs and chips** is not exercised: modes are chosen with the number
  keys, which go through the same `select` the clicks do.
- **One ship and one arena.** The million-block Cosco is not photographed here: this harness boards
  the Endeavour by her blueprint. Her hologram's mesh is measured by `CoscoHologramTest` and
  `HologramBudgetTest` (ADR-0084); a hull coarsened past the GPU budget, or too large to scan, by
  `HologramBudgetTest` and the display's own status line.
- **The GPU path under Mesa.** Xvfb renders with llvmpipe, which runs the hologram's shaders on the CPU;
  frames show what is drawn, not how fast. The frame budget is ADR-0084's bounded scan and upload.
