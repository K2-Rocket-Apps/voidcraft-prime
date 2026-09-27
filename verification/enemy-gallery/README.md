# Enemy hulls — real-client gallery

Evidence for [ADR-0063 D12](../../docs/decisions/0063-shield-balance-impact-localization-and-combat-presentation.md):
the enemy hulls' industrial dressing as a real client draws it.

```
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 verification/enemy-gallery/capture.sh [output-dir]
```

It needs Xvfb and ffmpeg and takes about four minutes. It copies `EnemyGallery.java.txt` into the
client source tree with its one registration line, starts its own Xvfb display and a development
client, creates a superflat world, types `/voidcraftdev scenario shield-stress`, photographs every
ship within 300 m from two sides by day and by night, stops it, and does the same for
`/voidcraftdev scenario dogfight`. The screenshots land in the output directory (default
`build/reports/enemy-gallery/`) as `<scenario>-<day|night>-ship<N>-<a|b>.png`, biggest ship first,
and the source tree is put back as it was.

## What the frames are

| Frames | What it shows |
|---|---|
| `stress-*` | The Bastion (biggest) under the two gunboats' fire, and the gunboats |
| `dogfight-*` | The raider (biggest) and the Resolute, Issue #31's warship, which is the player's side and is not dressed |

Everything is the shipped mod: the scenarios build the ships, the crews fight, and the harness only
moves a spectator camera and takes screenshots.

## What it does not prove

- **That the fights still come out the same.** That is `EnemyHullDressingTest` and every scenario's
  in-process engagement on each build, and `scripts/combat-scenarios-live.sh dogfight` live.
- **Framing.** Ships are framed from their world bounding boxes at fixed angles, so a shot can catch
  a ship edge-on or with a neighbour in front of it; the first frame of a run can still show chat.
