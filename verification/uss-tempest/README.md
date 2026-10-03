# USS Tempest tour — real-client capture harness

This is the filmed, live check of the USS Tempest ([Issue #337](https://github.com/CrazyMan28/voidcraft-prime/issues/337),
[`docs/uss-tempest.md`](../../docs/uss-tempest.md), [ADR-0102](../../docs/decisions/0102-capital-hull-profiles-and-the-uss-tempest.md))
in `/voidcraftdev scenario sandbox ship tempest`. It is [`../uss-cosco/`](../uss-cosco/README.md) with the
Tempest's name, size and places, and it has the same shape and the same limits.

- `SandboxCoscoIntegrationTest` (`./gradlew capitalScenarioTest`) builds, fits and boards her end to end
  in process, over the fake Ship API adapter, for both capital hulls.
- The `cosco` package's static tests run over both hulls (`./gradlew build`).
- `scripts/capital-hull-server-compare.sh tempest` is her cost on a real dedicated server with no client.
- This harness is her first run in a real client, and the camera that shows her.

```
verification/uss-tempest/capture.sh [output-dir]   # JDK 17, Xvfb, ffmpeg; default build/reports/uss-tempest
```

The run itself:
- A single-player development client with its integrated server and `-Dvoidcraft.devCommands=true`.
- The client JVM, which also runs the integrated server, gets `-Xmx4G` through `-Dvoidcraft.runHeap`
  (`TEMPEST_TOUR_HEAP`). The Cosco's tour needs 7G.
- Its own Xvfb display (`TEMPEST_TOUR_DISPLAY`, default `:96`), filmed by ffmpeg.
- A timeout (`TEMPEST_TOUR_TIMEOUT`, default 3600 s) stops a hung run. Each step inside the harness has its
  own bound too; a step that runs out is logged `TIMEOUT` and the tour goes on.
- Do not run Gradle in the same tree while it runs.

For the run, the script makes three temporary changes and undoes all three on exit, whatever happened:
- it copies `TempestTour.java.txt` into the client source tree (`client/tempest/TempestTour.java`);
- it adds `TempestTour.register()` to the client bootstrap, before the client-tick registration;
- it sets `shipLoadDistance = 400.0` and `shipUnloadDistance = 480.0` in
  `run/config/valkyrienskies/vs-core-server.toml`, because she is 259 m long and the default is 128 m.
  The mod never edits Valkyrien Skies' configuration; the script does, and puts it back.

Check `git status` afterwards: the harness, the bootstrap line and the config must all be gone.

## What it does

It acts as a player would, and films what it does:

1. **The picker.** It types the bare `/voidcraftdev scenario sandbox`, so the ship picker opens with the
   Cosco still preselected (she stays the default). It photographs the picker, clicks the Tempest's card
   and presses Launch.
2. **The build.** It watches from off her port side as she streams in and times Launch to the briefing.
3. **The rest.** Valkyrien Skies lets her go from her hold on her drydock pylons, and the Tempest slides
   a little on them (see "What this does not prove"). The scenario's briefing waits until she has been
   at rest for three seconds (`RestWatch`, bounded at 90 s, and only counted once she has been seen to move), and so does this harness: its position is the
   server's own answer after that wait.
4. **The places.** It reads the briefing's `Tour:` line: the main bridge, the battle bridge, main
   engineering, the shuttle bay, a corridor and a turbolift pad.
5. **Outside.** In spectator mode it photographs her from the bow quarter, the stern quarter, her port
   side, and from above for her lettering, and her underside with the lift grid on it.
6. **Inside.** In creative mode, flying, it stands at each place facing her bow and photographs it.
7. **Tactical.** It opens the main bridge's Tactical console, presses the view selector twice
   (Sections → Plot → Banks) and photographs the Banks page.
8. **The server.** It asks `/voidcraftdev inspect power|atmosphere|airlock <ship>` and logs the answers.
9. **Flight.** It flies her with `/voidcraftdev helm <ship> <maneuver>`: up, forward, back, port,
   starboard, yaw left and right, pitch up and down, roll left and right, and down, each followed by
   `estop`. At each maneuver's start and end it logs where this client draws her centre of mass and her
   bow, port and up axes, and what `inspect flight` answers.
10. **The stop.** It stops the scenario and counts the ships left within 800 m.

## What it asserts (50 checks)

From the client's own `TEMPESTTOUR` lines (`tour.txt`):

1. The client ran to the end, the harness finished DONE, and no step timed out.
2. The bare command opened the picker; its preselected card is the Cosco; the Tempest and the Endeavour are
   offered; the Tempest's card was clicked; Launch was pressed; the server answered "Your ship: USS Tempest".
3. The briefing arrived, her blocks were streamed in with no residency wait, and every interior door was
   put on automatic (1,009 of 1,009).
4. This client found her hull where the briefing puts her bridge.
5. Frames: picker (default and Tempest selected), bow quarter, stern quarter, port side, top lettering,
   underside, and each of the six inside places.
6. The Tactical console opened, its selector was pressed twice, and the Banks page shows FIRE ALL BEARING.
7. The server's answers: her engineer opened every cross-tie (88 of 88); `inspect power` counts the two
   buses and each open tie, with nothing isolated; `inspect atmosphere` counts her compartments;
   `inspect airlock` counts eight airlocks.
8. **Each of the twelve maneuvers moved her the way it names**, from the pose this client draws: up and
   down along her up axis, in opposite senses; forward and back along her bow; port and starboard across
   her; each yaw, pitch and roll key at least 2° about its own axis, in the sense this client draws (yaw left
   +, pitch up +, roll left −; left and right, up and down must come out opposite) and more than about
   either of the other two. The line for each prints the distance along every axis and the rotation about
   every axis. (Before 2026-10-03's review the rotation checks asked only for 2° of any sign, so a swapped
   left and right would have passed; the third pass's numbers meet the stricter check.)
9. `scenario stop` reported "Cleanup complete", and no ship is left.
10. At least 25 frames were saved.

## What this does not prove

- **It is one client** with its integrated server, so the tick it runs under includes a software
  renderer. The dedicated server's tick is `scripts/capital-hull-server-compare.sh`'s.
- **Rendering is llvmpipe under Xvfb.** Frame rate (the film is choppy), shading and interior brightness
  (the dark interiors) are not a GPU's. The film is for what happened, not for how it looks on a graphics card.
- **The flight checks are bounded.** Each key was held for a bounded number of ticks, not a standard
  duration, so the distances are not comparable between maneuvers; they show each key moves her on its
  own axis. Her full envelope and her stopping distances are `CoscoPropulsionTest`'s and
  `CoscoTickCostTest`'s (in process) and `inspect flight`'s chain, which each maneuver's block of lines
  prints.
- **She rests tilted.** After the harness lets her go she slides on her packed-ice drydock pylons and
  comes to rest pitched (−7.2° in the last run) and rolled by a few degrees, with her heading off by a
  few degrees; the Cosco rests level. The first run of this harness read the briefing's coordinates
  before she had stopped, and its Tactical step failed because the console had moved. The rest wait fixed
  it. The tilt is run-dependent and is not a flight defect (in the last run the `up` maneuver itself took
  pitch and roll from −7.2° to 0 under the hover assist), but it is a property of her drydock, recorded
  in `docs/uss-tempest.md`.
- **The client's heap was not sampled.** The client JVM was started with `-Xmx4G` and the run finished
  with no out-of-memory error; its peak was not measured. The Tempest's heap on a dedicated server is in
  `docs/uss-tempest.md`.

## Last run: 2026-10-03, third pass, 50 of 50 checks

The run was on the cloud VM (4 cores, no GPU, llvmpipe under Xvfb), `-Xmx4G`.

- Launch to the briefing took 70.9 s (planning 8.1 s; the 242,485 blocks were committed in 69 plans over
  13 ticks; compartments and power settled at 33.1 s; 1,009 doors on automatic at 35.7 s; the rest wait
  and the breaker pass fill the rest).
- All 44 frames were taken, and the film is `uss-tempest.mp4`.
- Every maneuver moved her: up 127.7 m, forward 206.3 m, back 365.7 m, port 159.3 m, starboard 147.2 m,
  yaw left +122.8° and right −121.9°, pitch up +20.7° and down −20.6°, roll left −22.9° and right +23.2°,
  and down 32.2 m. The distances differ because the holds differ (`held=` ticks in each `FLY ... end`
  line), not because an axis is weaker.
- `scenario stop` left no ship.

The two earlier passes failed or were reverted, and said why: the first read stale coordinates (above),
and the second tried a wider drydock base, which left her stuck on her pylons with several axes dead and
was taken out again (ADR-0102).
