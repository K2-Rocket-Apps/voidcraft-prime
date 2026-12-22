# Warp to Luna and Mars, and land: live evidence for ADR-0170 A7 (Issue #870)

The owner's report of 2026-12-21: on Windows they could warp to Luna and Mars but not enter them.
[ADR-0170 A7](../../docs/decisions/0170-production-planet-handoff.md) names the causes; this directory is the
reproduction and the check of the fix.

## Run

Java 17, Python 3, a display and a GPU, a Minecraft asset cache (`./gradlew downloadAssets` once, online), and terrain
sets for `luna` and `mars` made with [`tools/planet-terrain`](../../tools/planet-terrain) (ADR-0176) in one directory.
Run nothing else under Gradle meanwhile: the harness is copied into the source tree for the run and removed on exit.

```bash
python verification/issue-870-luna-mars/live.py --terrain <dir> --body luna
python verification/issue-870-luna-mars/live.py --terrain <dir> --body mars
python verification/issue-870-luna-mars/live.py --terrain <dir> --body luna --cancel
```

`PlanetLandingTour.java.txt` plays the pilot with the game's own screens and keys in a singleplayer world: it spawns
the Endeavour in `voidcraft:space`, opens her Helm, picks the body itself on the star map (not its orbit), confirms the
route, engages the warp, and then holds Down from orbit to the ground. With `--cancel` it withdraws the automatic entry
and goes on with the star map's GO THERE · ENTER ORBIT key. Output is `build/reports/issue-870/<body>[-cancel]/`
(`client.log`, `tour.txt`, screenshots).

## What it found

Picking the planet itself asked for nothing on arrival, and the star map then had no key for its orbit. With both fixed
and their unit tests green, the first live run still sat beside Luna:

```
WARP-PLANET-ENTRY ... nobody at a Helm console holds her lease
```

The warp itself had ended the pilot's lease, with their Helm screen still open. The console now seats them again
(`RESEATED ... at the helm after the ship moved`, once on departure and once on arrival).

The first `--cancel` run that reached the map found the key gone 12 s after arrival: Luna had moved past her 8 km
arrival radius and the map offered a 29 s flight to a body she cannot catch. The key now stays while the body is less
than 50 km past that radius.

## Recorded runs

2026-12-21, Windows 11, a real GPU, a real client with an integrated server, NASA terrain sets `luna` and `mars`.
Trimmed transcripts are in [`judged/`](judged/).

| Run | Arrival to upper orbit | Holding Down to the ground | Result |
|---|---|---|---|
| `luna` | 6 s, automatic | 4 min 32 s | `LANDED body=luna y=71.4 groundTop=73` |
| `mars` | 7 s, automatic | 5 min 42 s | `LANDED body=mars y=90.0 groundTop=88` |
| `luna-cancel` | cancelled, then the key; 5 s from the key | 4 min 33 s | `LANDED body=luna y=53.0 groundTop=50` |

`luna` and `mars` were flown before an independent review narrowed whom the console seats again (only whoever held it
when the ship moved); `luna-cancel` was flown with that and the 50 km key in place.

Not covered: a dedicated server, two clients, Linux, the way back up to space, and the rest of Issue #870's criteria.
