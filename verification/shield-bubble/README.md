# Shield bubble — real-client photographs and video

Evidence for [ADR-0060 D10](../../docs/decisions/0060-shield-balance-impact-localization-and-combat-presentation.md):
the shield drawn as a glowing ellipsoid around the ship, met by shots on the server, lit only by
committed shield events.

```
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 verification/shield-bubble/capture.sh [output-dir]
```

It needs Xvfb and ffmpeg and takes about four minutes. It copies `ShieldBubblePreview.java.txt` into
the client source tree, starts its own Xvfb display and a development client, and runs
`/voidcraftdev scenario sandbox`. It records the display from the moment the script starts, writes
the screenshots the harness names and `shield-bubble.mp4` into the output directory (default
`build/reports/shield-bubble/`), and puts the source tree back as it was.

## What the frames are

| Frames | Source | What it shows |
|---|---|---|
| `01`–`07-drone-beam-*`, `11-real-beam-after` | **Real.** The drone's own beam, fired with the `/voidcraftdev fire` line the sandbox briefing prints, through the station pipeline | The tracer ends at the bubble, not the hull; the struck section glows from the point of impact, part of the way round, with a flash; then it fades |
| `12-aft-heavy`, `13-port-weak`, `14-volley` | Staged: impacts pushed into the real client effect store, anchored exactly as the server anchors a strike half a metre inside the bubble on a beam's path | Reach by severity; three faces lit at once |
| `15-port-collapse-*` | Staged | The whole bubble lit as a face falls, then fading |
| `16-port-recovery`, `17-port-strained` | Staged | The bubble re-forming from the face that came back; a strained face's dim glow |
| `18-noon-*` | Staged | The same in daylight |

The staged events stand in for the server's packets. Everything else is the shipped mod: the
world, the ship, its render transform, the bubble shape, the effect store, the palette, the
geometry, the textures and the renderer.

## What it does not prove

- **The colour, since ADR-0060 D13.** These captures predate D13 and show D10's fixed green. A
  bubble is now drawn in its ship's crew-chosen colour, blue by default, so a re-run draws both
  ships blue, the staged frames included (they push impacts without a colour, which means the
  default). The captures were not retaken for D13.
- **The collapse flicker is in the video, not the stills.** Under Xvfb the client renders with
  Mesa's software rasteriser at a few frames a second, so a screenshot taken on a given tick shows a
  frame drawn some ticks earlier. The `15-port-collapse-t7` still was meant to catch an off beat and
  did not. The video does catch it: sampling brightness across the collapse gives lit, lit, dark, lit,
  lit, dark, lit, dark, then fading.
- **No real collapse in part one.** The Endeavour's forward face out-recharges one drone beam every
  three seconds, so the drone never brings it down. That is D1's balance working.
- **Frame rate.** Nothing here measures client frame time. `ShieldImpactRenderBenchmarkTest` bounds
  the work and times the mesh build.
