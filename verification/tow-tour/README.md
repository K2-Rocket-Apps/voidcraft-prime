# Tow tour — real-client capture harness

This is the filmed, live check of `/voidcraftdev scenario tow` ([ADR-0072](../../docs/decisions/0072-tractor-beam-simulation.md), issue #278).

- `TractorScenarioIntegrationTest` and `TowOnTheGroundTest` prove the same scenario in process, on
  frictionless and frictional ground respectively.
- `scripts/combat-scenarios-live.sh tow` fights it on a dedicated server. Its camera, though, stands
  wherever the player spawned, and its film shows a ship with nothing happening.
- This harness is the camera that follows the fight.

```
verification/tow-tour/capture.sh [output-dir]   # JDK 17, Xvfb, ffmpeg; default build/reports/tow-tour
```

The run itself:
- It uses a single-player development client with its integrated server and `-Dvoidcraft.devCommands=true`.
- The client runs on its own Xvfb display (`TOW_TOUR_DISPLAY`, default `:93`), and ffmpeg films it.
- A timeout (`TOW_TOUR_TIMEOUT`, default 1800 s) stops a hung run.
- Do not run Gradle in the same tree while it runs.

For the run, the script makes two temporary changes and undoes both on exit, whatever happened:
- it copies `TowTour.java.txt` into the client source tree;
- it adds `TowTour.register()` to the client bootstrap, before the client-tick registration.

## What it does

The harness types exactly one command, `/voidcraftdev scenario tow`. From then on, the scenario's
scripted crews press every key, and the harness only watches:

- **It reads the scenario's beats** from chat. It uses the arena line to frame the build. It uses
  "Tug is at x y z" to find the four hulls on the client, where `TowScenario` places them: the Drone
  30 m astern, the Corvette 32 m ahead and the Bastion 34 m to port.
- **It keeps a spectator camera side-on** to the Tug and to whichever hull the latest beat is about.
  The camera stays on the starboard side, and above, so the Bastion to port never stands in front of
  the beam. It eases toward its mark each tick, and cuts when the mark jumps more than 60 m.
- **It photographs every beat**: the build, the refusal, the latch, the run, the tear-off, the
  pull, the burn, the tow, the push and the let-go.
- **It logs a `SAMPLE` every half second**: where each hull is drawn, as its centre of mass through
  this client's render transform, and how many tractor beams the client's own store is drawing.
- **At each tow beat it logs a `MEASURE`**: the Tug and the Drone, and the distance between them.

## What it asserts

The checks come from the client's own `TOWTOUR` lines (`tour.txt`):

1. The client ran to the end, and the harness finished DONE.
2. The one command started the scenario.
3. All four hulls were found where the briefing puts them.
4. The Bastion's raised face refused the port beam (`REFUSED TARGET_SHIELDED`).
5. The forward beam latched the Corvette, and this client drew it while it held.
6. She ran more than 30 m out and tore it off (`BROKE OVERSTRAINED`), and the Tug's crew was told
   `TRACTOR BEAM LOST`.
7. The stern beam latched the Drone, and this client drew it.
8. PULL reeled her in by more than 3 m, as this client drew the two hulls.
9. From the start of the Tug's Helm burn, the Drone moved more than 5 m, with the beam drawn.
10. PUSH carried her more than 5 m further out than the reel left her, until the beam let go
    `PUSHED_CLEAR`.
11. This client drew the stern beam in at least 6 half-second samples.
12. The scenario reported TOW COMPLETE, and `scenario stop` reported "Cleanup complete".
13. At least 15 frames were saved.

## Last run — 2026-09-28, PASS (21 of 21)

Host: the cloud build container (Linux, 16 GB, no GPU), with Xvfb and Mesa llvmpipe software rendering.
It ran on the branch with ADR-0072 D13 merged, which added the load integral and the Tug's main engines.

| Beat | As this client drew it |
|---|---|
| Corvette | Latched at 20 m. She ran 47.7 m out, and the beam tore free at 36 m. |
| Pull | The Drone was 30.0 m from the Tug's centre of mass. She was reeled in to 21.0 m (beam 12.9 m). |
| Tow | The Tug burned 28.2 m, and the Drone followed 29.8 m on the beam. |
| Push | She was pushed out until the beam let go at 92.0 m. |
| Beams | The client's store drew the stern beam in 110 half-second samples. |

The run saved 19 frames and a film, `tow-tour.mp4`.

The first run of this harness was made before D13, on 2026-09-28. It filmed the refusal and the
tear-off. It then failed exactly as the dedicated-server run had: PULL was applied, but the Drone
did not move (30.0 m → 29.6 m). That was the failure D13 fixed.

## What this does not prove

- **Distances are measured between centres of mass**, as the client draws them, not along the beam.
  The scenario's own beats give the beam's length.
- **Sound is not captured.**
- **Rendering is llvmpipe under Xvfb:** frame rate and shading are not a GPU's.
- **It is one client**, on an integrated server. The dedicated-server path is
  `scripts/combat-scenarios-live.sh tow`.
