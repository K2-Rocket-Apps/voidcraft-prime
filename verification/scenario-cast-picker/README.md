# Scenario cast picker — real-client check (ADR-0136)

`capture.sh` runs a real development client (an integrated server, `-Dvoidcraft.devCommands=true`) under Xvfb with
`CastPickerTour.java.txt` copied into the client source tree for the run, and takes it out again. The harness acts
as a player would: it types commands and clicks the open screen (`mouseClicked`), and the server decides
everything. The script then judges the client's own `CASTTOUR` lines.

```
verification/scenario-cast-picker/capture.sh [out-dir]   # needs JDK 17 and Xvfb; about 5 minutes after assets
```

It checks, each PASS or FAIL:

1. The bare `/voidcraftdev scenario tow` opened the cast picker, with its four roles (tower 2, towed 1, runner 2,
   shielded 4 ships).
2. A click on the Tower dropdown opened its list.
3. A click on the list's second row chose the Endeavour, and the server's own record (the menu's synced data slot)
   then held it.
4. Launch started the tow with that cast: the reply reads
   `Cast: tower Endeavour, towed Drone (default), runner Corvette (default), shielded Bastion (default)`.
5. After `scenario stop`, the bare `scenario dogfight` opened its picker, with two roles.
6. Its Opponent list opened.
7. Escape closed the open list and left the picker open.
8. Cancel closed the picker, and `scenario status` reads `no scenario is running`.
9. A typed `cast fighter=strake opponent=bogus` was refused by name.

## Last run — 2026-10-24, this container (Xvfb, software rendering, 1280×720, GUI scale 2)

All ten checks passed, the nine above plus "the harness reported no failure". `captures/tour.txt` is the run's
`CASTTOUR` transcript. Between Launch and the stop, the integrated server built the refitted Endeavour tower, and the
tow ran its first beats live: the port beam refused `TARGET_SHIELDED`, the Corvette broke the forward beam
`OVERSTRAINED`, the stern beam reeled the Drone in to the standoff, and the Helm burn followed.

| Frame | What it shows |
|---|---|
| `captures/01-cast-picker-tow.png` | the tow's picker: one row per part, each default marked, the single-ship Towed row unlit, the Tug's card |
| `captures/02-tower-list-open.png` | the Tower list open over the rows below it |
| `captures/03-tower-endeavour.png` | the Endeavour chosen, held by the server, her card shown |
| `captures/06-opponent-list-open.png` | the dogfight's Opponent list open over the card and the Launch key |

The first run found a defect, now fixed. The open list's rows let the card's text and the Launch label show through.
GUI text is batched until the frame flushes, so text the screen wrote earlier was drawn over the list. `HoloDropdown`
now flushes before drawing the list, and the list's backing is opaque. The second run lost a race after the tow's
cleanup: the server answered `scenario dogfight` a second after the harness looked for the picker. The harness now
waits up to ten seconds for a screen the server opens.

## What it does not prove

- Keyboard use beyond Escape. Up, Down, Enter and Space on a focused dropdown are not pressed here.
- A dedicated server and a remote client. The integrated server shares the client's process; the button-id path
  and the data-slot sync are the same vanilla menu code either way.
- The tow, capture and dogfight casts themselves. The in-process `*CastIntegrationTest`s and
  `DogfightTempestCastTest` run them to their outcomes.
