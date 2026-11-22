# The Endeavour flown up from her Helm console: live evidence for ADR-0170 A5

The owner's report of 2026-11-22: flying the Endeavour up from the Overworld at full speed, "when it said scanning
ship it disappeared after a few secs and Endeavour got teleported" — she crossed into space and he was left behind.
[ADR-0170 Amendment 1, A5](../../docs/decisions/0170-production-planet-handoff.md) is the decision; this directory is
the reproduction and the check of the fix.

## Run

Java 17, Xvfb, a Minecraft asset cache (`./gradlew downloadAssets` once, online). Run nothing else under Gradle
meanwhile: the harness is copied into the source tree for the run and removed on exit.

```bash
verification/planet-ascent-helm/capture.sh
```

```bash
ASCENT_STALL=700 verification/planet-ascent-helm/capture.sh
```

`PlanetAscentTour.java.txt` plays the owner's flight as a player: a singleplayer superflat world (an integrated
server), `/voidcraftdev ship spawn endeavour`, Survival, standing at her Helm console with its screen open, the
throttle slider dragged to 100% and Up pressed on the console. It then only watches, logging once a second where the
player is, in which dimension, how far her Helm is from them and whether the client still holds her, until 30 s in
`voidcraft:space`, or 60 s left in the Overworld with no ship within 2 km (`LEFT BEHIND`). `ASCENT_STALL=<ms>` holds
the client's tick thread that long every 10 ticks from 44 km up, as a slower machine's frame hitch holds it.
`ASCENT_MODE=view|closed` puts up the flight view or closes the console after Up. Output is
`build/reports/planet-ascent-helm/<mode>[-stall<ms>]/` (`client.log`, `tour.txt`, screenshots).

## What it found

With no hitch the crossing carried him (run `console`). With the client held 0.7 s or 1 s every half second, the
unfixed code lost him at the first hitch, every time it was run:

```
Issue #513: the local player was let go: TRANSFORM_MISSING from ship 4 ...
Issue #513: gravity released Player585: UNREADABLE ... from waiting for report, world (-13.20, 44221.32, -884.67), her speed 500.1 m/s
PLANET-ROSTER ship=1 players=0 passengers=0 []
PLANET planet transfer 1 ASCEND ended DESTINATION in 6894 ms
ASCENTTOUR LEFT BEHIND: no ship within 2 km of the player in the Overworld for 60 s
```

Her field holds a player's server copy only from fresh reports of his feet, and Valkyrien Skies' dragging is switched
off for him, so during the hitch nothing moved it while she flew on at 500 m/s. Within a second she was hundreds of
metres from it; the engine stopped sending her to that client (`shipsNear=0` the next second), the client lost her
transform and let go, and the server judged him `UNREADABLE`. At the release height the roster, reading his world
position against her envelope, found nobody, and she crossed alone.

The fix (A5): while her field holds him and no fresh report has come, his server copy is kept at his last
server-accepted feet through her current transform, but only through a real hitch (a report was accepted for this
hold and no movement packet has moved him since); and a crossing's roster counts every player her own field holds.
The hold's grace is unchanged, so a hitch longer than about 1.2 s still ends it (ADR-0170 A5).

The `after` runs are the first commit; an independent review then found the pin also fired when the client was moving
(a refused report, a hold just acquired), and the `after2` runs are the code with that narrowed.

## Recorded runs

2026-11-22, a 4 vCPU Xeon @ 2.10 GHz container, 15 GiB, OpenJDK 17, Xvfb software rendering; transcripts in
[`judged/`](judged/).

| Run | Code | Result |
|---|---|---|
| `console` | before | carried: rostered, crossed, held aboard in space (no hitch) |
| `console-stall300` | before | carried (0.3 s hitches) |
| `before-console-stall700` | before | **left behind**: released `UNREADABLE` at 44.2 km on the first hitch, `players=0`, she crossed alone |
| `before-console-stall1000` | before | **left behind**: the same, `LEFT BEHIND` after 60 s |
| `after-console-stall700-run1` | fixed | carried through 15 hitches: rostered (`players=1`), crossed in 7.1 s, her field held him aboard in space, `PLANET-CREW-HOLD settled=true` |
| `after-console-stall1000` | fixed | carried through 10 one-second hitches: the same |
| `after2-console-stall1000` | fixed, after review | carried through 11 one-second hitches: the same |
| `after2-console` | fixed, after review | carried (no hitch): boarding, the climb and the crossing unchanged |

In every run the field's one release is `SHIP_GONE` at the native move's fence, which ADR-0170 A3's placement then
answers.
