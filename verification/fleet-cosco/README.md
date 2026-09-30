# `scenario fleet ship cosco`: live check

`capture.sh` runs a real development client with its integrated server and films it. It copies
`FleetCoscoTour.java.txt` into the client source tree for the run and takes it out again. It also raises
Valkyrien Skies' ship load distance to 640 m for the run, as `verification/uss-cosco/` does. The harness
types only what a player types:

1. `scenario fleet ship cosco 3`. The Cosco is built as `scenario sandbox` builds her, three corvettes
   are laid on her, and the player is put at her main bridge's Tactical console. The fleet stages.
2. Three staged frames:
   - `01-bridge-staged`: her bridge;
   - `02-corvette-on-her-bow`: the corvette laid on her bow rim;
   - `03-fleet-staged`: the fleet from high off her bow quarter.
   Where the ships are comes from Valkyrien Skies' own client ship list.
3. `scenario fleet start`, then the same three views while the corvettes fire:
   - `04-bridge-under-fire`;
   - `05-corvette-firing`;
   - `06-fleet-under-fire`.

`scenario fleet status` is read before and after the start. The script decides every check from the
server's chat replies and the harness's own `FLEETTOUR` lines:

- she was built;
- her buses split;
- each corvette's station was announced;
- the player was put on her bridge;
- the client saw all four ships;
- nothing fired before the start;
- her shields were full before it and took hits after it;
- the fleet went ACTIVE;
- six frames and a video exist.

**What it does not prove.** It does not fight the battle to its end. `FleetCoscoIntegrationTest` covers
her build and the corvettes' fire in process; `FleetScenarioIntegrationTest` covers a player putting a
corvette out.

## Runs

**2026-09-29, 56c85ed, VM (Xvfb, llvmpipe): 16/16.**
- She was built from 1,180,242 blocks, and her buses were split.
- Corvettes 1 to 3 took their stations: dead ahead, off her starboard bow, and off her port beam. The
  client saw all four ships.
- She staged with the player at her main bridge's Tactical console.
- After `scenario fleet start`, her shields took 38 hits and absorbed 5,700, with no collapse. Her
  capital emitters recharged to 100% between two status reads, so the check reads the tally, not the
  percentages.
- On this VM's software renderer her bridge interior draws dark. The bridge frames show her HUD
  (`SHIELDS HIT`, `SHIELD IMPACT: light — Port`) and little of the room.

**Earlier run.** It passed 15/16, and the one failure was the percentage check just described. Its
exterior frames missed the corvettes:
- It chose the corvette with the farthest-forward box, which was the torpedo boat 190 m to her side.
- The player fell from each vantage.

It now picks the corvette beyond her bow nearest her centre line, and takes its frames as a spectator.
