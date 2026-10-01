# Combat HUD cleanup: live check (ADR-0094)

`capture.sh` plays the owner's screenshot from a real development client with its integrated server:

- 1920×1080 at GUI scale 4, in `scenario fleet ship endeavour 3`;
- the fleet started;
- the player at the Endeavour's Tactical console with a corvette designated, then stepped back from it, so the
  HUD carries that seat's picture over the bridge.

It photographs the HUD in each density, cycled with the H key as a player presses it, and records the run.

| Frame | What it shows |
|---|---|
| `01-compact-gui4.png` | the default: the plot and one line for each of four contacts |
| `02-full-gui4.png` | FULL: the whole legend, at GUI scale 2's size |
| `03-off-gui4.png` | OFF: no contact picture |
| `04-compact-gui2.png` | COMPACT at GUI scale 2 |
| `05-compact-under-fire-gui2.png` | twenty seconds later, under fire |

It checks, from the client log:

- the HUD started COMPACT, and H cycled it to FULL, OFF and back;
- the seat held three or more contacts;
- alerts were raised on the server;
- no alert reached the player's chat.

```
verification/hud-cleanup/capture.sh [out-dir]   # needs JDK 17, Xvfb, ffmpeg
```

## Last run

**2026-09-30, 9/9 passed.**

- **Setup:** a 4-core VM with no GPU (Mesa llvmpipe under Xvfb, 1920×1080), client heap 4 GB. It was run
  from the commit that adds ADR-0094.
- **The seat:** her Tactical seat held three corvettes (one locked).
- **The key:** H cycled COMPACT → FULL → OFF → COMPACT.
- **Chat:** alerts were raised on the server (`Endeavour alert: SHIELDS_HIT` in the server log), and none
  reached the player's chat.
- **Before:** the owner's own screenshot at the same GUI scale, where the legend's five lines per contact ran
  across the middle of the screen.
