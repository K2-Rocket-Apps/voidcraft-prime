# `/voidcraftdev ship spawn`: live check

`capture.sh` runs a real development client with its integrated server and films it. It copies
`SpawnTour.java.txt` into the client source tree for the run and takes it out again. The harness types
only commands a player types:

1. `scenario sandbox ship endeavour`, left running: the sandbox's Endeavour and drone.
2. `ship spawn endeavour`, then `ship spawn drone`, while the sandbox runs.
3. `ship spawned`, `scenario status` and `ship list`.
4. Four frames:
   - the spawned Endeavour;
   - the spawned drone;
   - all four ships from above;
   - the same view after step 5.
5. `ship despawn 1`, then `ship spawned` and `scenario status` again.

The script decides every check from the server's own chat replies, which the harness logs as
`SPAWNTOUR reply` lines:

| Check | From |
|---|---|
| The sandbox built its Endeavour and handed it over | `[SANDBOX] Endeavour is yours` |
| `ship spawn endeavour` built an Endeavour while the scenario ran, with at least 100 components | `[SPAWN] Endeavour spawned as ship#N at cell(...): K components` |
| `ship spawn drone` built a drone | `[SPAWN] Target Drone spawned as ship#M` |
| Both are listed as built | `ship spawned` |
| The scenario is RUNNING before and after, with the same two ships, neither of them a spawned one | `scenario status`: its `Scenario SANDBOX ...` and `Ships:` lines |
| The despawn gave back what the build held | `spawned ship 1 (Endeavour) despawned; everything its build held was given back` |
| Only the drone is listed afterwards | `ship spawned` |
| Four frames and a video | the files |

**What it does not prove.** The frames show where the ships stand, not what their systems do. That the
spawned Endeavour's consoles are bound and free, and her cores capped, is `ShipSpawnServiceTest`'s job
(in process).

## Runs

**2026-09-29, 1ca1c5d plus later merges, VM (Xvfb, llvmpipe): 13/13.**
- The sandbox's Endeavour was ship#1 and its drone ship#2.
- `ship spawn endeavour` built ship#3 at cell(-40, -59, -6), with 288 components discovered.
- `ship spawn drone` built ship#4 at cell(34, -59, 0).
- `scenario status` read RUNNING both times, with `Ships: Endeavour=ship#1, Target Drone=ship#2`.
- `ship despawn 1` gave everything back, and afterwards only `2  Target Drone  ship#4  built` was listed.

The first two runs passed every check but framed the overview badly. The harness left the player in
Creative, not flying, so they fell from the vantage before the frame was taken. It now switches to
spectator for its frames, and the script raises Valkyrien Skies' ship load distance to 320 m for the run.
