# Fleet battle — real-client photographs and video

Evidence for [ADR-0060 D11](../../docs/decisions/0060-shield-balance-impact-localization-and-combat-presentation.md)
(`/voidcraftdev scenario fleet [count]`) and D12 (the enemy hulls' industrial dressing): the crewless
*Endeavour* against five scripted corvettes, fought by hand from her own Tactical console.

```
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 verification/fleet-battle/capture.sh [output-dir]
```

It needs Xvfb and ffmpeg and takes about six minutes. It copies `FleetBattle.java.txt` into the
client source tree, adds its `register()` call to the client bootstrap, starts its own Xvfb display
and a development client, creates a superflat creative world and runs `/voidcraftdev scenario fleet 5`.
It records the display from the moment the harness reports RUN, writes the screenshots it names and
`fleet-battle.mp4` into the output directory (default `build/reports/fleet-battle/`), and puts both
source files back as they were, whatever happened.

## What the frames are

| Frames | Source | What it shows |
|---|---|---|
| `01-overhead-*`, `02-port-quarter-*`, `03-over-the-bow` | Real | The five corvettes laid on her from ahead, both beams, astern and her starboard quarter (the files keep the `port-quarter` name they were captured under before [ADR-0062](../../docs/decisions/0062-ship-handedness-port-is-plus-x.md)), firing in turn; her shields taking it, in the default blue |
| `04-tactical-console`, `05-tactical-designated` | Real: the harness stands the player at her Tactical console, right-clicks it and presses its buttons | The console the player fights from, a contact designated |
| `06-tactical-firing-*`, `07-tactical-after` | Real: the harness presses the console's fire button whenever the turret is ready | Her beam turret firing down the line at Corvette 1 |
| `08-corvette-1-after`, `09-overhead-after` | Real | Corvette 1 out of the fight; the rest still firing |
| `10-status` | Real | `scenario status` |
| `11-tactical-shields-blue`, `12-tactical-shields-green` | Real: the harness presses the console's Shields colour key (button 71, GREEN) | The title-row control reading BLUE, then GREEN once the server has applied it (ADR-0060 D13) |
| `13-green-bubble-*`, `14-green-overhead-*` | Real | Her bubble, lit green by the corvettes' next hits: the colour travels on each impact packet, so every observer sees the crew's choice |

Nothing is staged: the corvettes are the scenario's scripted crews at their own consoles, the
player's shots go through the station pipeline, and "out of the fight" is scored from committed
state (the turret destroyed, or starved of power).

## What it does not prove

- **The player is scripted too.** The harness presses the Tactical console's buttons on a timer; it
  does not aim, and it fights only Corvette 1, which lies on her turret's fixed line.
- **Frame rate.** Under Xvfb the client renders with Mesa's software rasteriser at a few frames a
  second, so the video is choppy and a still may show a frame drawn a few ticks before its tick.
- **One arena.** The run is a superflat world with the default arena survey; the in-process half
  (`FleetScenarioIntegrationTest`) is what covers the scoring and cleanup on every build.
