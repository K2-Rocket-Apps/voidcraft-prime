# USS Tempest tour — real-client capture harness

This is the filmed, live check of the USS Tempest ([Issue #337](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/337),
[`docs/uss-tempest.md`](../../docs/uss-tempest.md), [ADR-0110](../../docs/decisions/0110-capital-hull-profiles-and-the-uss-tempest.md))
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
3. **The hold.** The Tempest is not let go after her build: her drydock clamps keep her held, level, where
   the build left her, until the first thrust is published for her (Issue #340, ADR-0110 D9 as amended). So
   the briefing's places stay true for as long as the tour needs them, and this harness no longer carries
   them along with a creeping hull. From the briefing to the first maneuver it asks the server for her pose
   (`inspect flight`) every five seconds and logs how far this client draws her from where the briefing put
   her (`HELD`), and `capture.sh` fails the run if either moved.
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

## What it asserts (57 checks)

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
7. The server's answers: her engineer opened every cross-tie (91 of 91); `inspect power` counts the two
   buses and each open tie, with nothing isolated; `inspect atmosphere` counts her compartments;
   `inspect airlock` counts eight airlocks.
8. **She stayed where the briefing put her until the first maneuver (Issue #340)**: the server was asked for
   her pose at least five times and its answer did not move (0.1 m); it had her level (1.0°); it had her pinned
   static by the clamps at every answer; the first maneuver freed her (`static=false` while `up` was held); and
   this client was asked where it draws her at least eight times and she had not moved or turned (0.1 m, 0.1°).
9. **Each of the twelve maneuvers moved her the way it names**, from the pose this client draws: up and
   down along her up axis, in opposite senses; forward and back along her bow; port and starboard across
   her; each yaw, pitch and roll key at least 2° about its own axis, in the sense this client draws (yaw left
   +, pitch up +, roll left −; left and right, up and down must come out opposite) and more than about
   either of the other two. The line for each prints the distance along every axis and the rotation about
   every axis. (Before 2026-10-03's review the rotation checks asked only for 2° of any sign, so a swapped
   left and right would have passed; the third pass's numbers meet the stricter check.)
10. `scenario stop` reported "Cleanup complete", and no ship is left.
11. At least 25 frames were saved.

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
- **The creep is gone because she is not let go, not because a free Tempest rests still.** Before Issue #340
  the scenario let her go and waited for her to rest, and in this client, whose integrated server shares four
  CPUs with a software renderer, she went on creeping after the scenario called her at rest: by the first
  flight maneuver she had pitched −1.4°, rolled −1.7° and moved 4.9 m aside of where the briefing put her. The
  harness carried every briefed position along with the hull (`rebase`) to cope, which hid the creep. A
  dedicated server with no client reproduced it in one run in eight (`docs/uss-tempest.md` "Her rest pose").
  Now she is held; `rebase` is gone; `TEMPEST_TOUR_CLAMP=off` starts the client with the clamps off to
  reproduce the free release, and the checks that she was held fail there by design. What this run shows is the
  held hull, in a client, for a hundred and thirty seconds of tour. It does not show that a free Tempest, in a
  client, would rest still: she would not.
- **The client's heap was not sampled.** The client JVM was started with `-Xmx4G` and the run finished
  with no out-of-memory error; its peak was not measured. The Tempest's heap on a dedicated server is in
  `docs/uss-tempest.md`.


## Run on the merged head: 2026-10-06, `d15077c`, 57 of 57 checks

`TEMPEST_TOUR_DISPLAY=:96 verification/uss-tempest/capture.sh`, on the cloud VM (4 cores, no GPU, llvmpipe under Xvfb),
`-Xmx4G` (not sampled), nothing else running beside it. Exit 0, **57 of 57** checks: the briefing arrived 51 s after Launch;
the server had her level (0.00°) and pinned by the clamps at every one of 24 answers before the first maneuver, and the first
maneuver freed her; all twelve maneuvers moved her in their own sense (the table in `docs/uss-tempest.md`, "Flying her", is this
run's); the scenario stopped with 'Cleanup complete'. It ran on the code with #390's clamp fixes, which the run below predates.
The harness patched and then restored the client source tree, and the tree was clean afterwards.

## Last run before it: 2026-10-03, Issue #340's code, 57 of 57 checks

The run was on the cloud VM (4 cores, no GPU, llvmpipe under Xvfb), `-Xmx4G`, on the code of
`claude/issue-340-tempest-rest-pose` as first pushed (`d25c16f`, on `e281cbb`); commits after it change documents and add
one assertion to a test. The console output is the script's own; the client's `tour.txt` carries the
`TEMPESTTOUR` lines. The client's heap was not sampled (see above). It ran at 19:21 to 19:36, between other work on the
same VM, which took the build to 100 s where the previous run took 52 s.

- Launch to the briefing took 100 s (`TEMPESTTOUR BUILD` beats: planned in 18.0 s; 243,707 blocks built in 70 plans
  over 13 ticks at 47.0 s with no residency wait; compartments and power settled at 86.8 s; 1,009 of 1,009 doors on
  automatic at 90.2 s). **There is no rest wait**: she is held.
- **She did not move before the first maneuver.** The server was asked for her pose 27 times over 130 s of the tour:
  largest drift 0.000 m, largest tilt 0.00°, `static=true` at all 27 answers, and `static=false` as soon as `up` was
  held. This client drew her where the briefing put her at all ten places it checked (`HELD ... moved=0.00
  dPitch=0.00 dRoll=0.00 dYaw=0.00`), including before the first maneuver.
- All 44 frames were taken, and the film is `uss-tempest.mp4`.
- Every maneuver moved her the way it names. The distances differ because the holds differ (`held=` ticks in each
  `FLY ... end` line) and because she coasts between them (see `docs/uss-tempest.md` "Flying her": `back` reached
  147 m/s, more than the ten seconds its 200 client ticks name, which says the integrated server ran more ticks than the
  client counted; I did not look further):

  | Maneuver | Held (ticks) | Result |
  |---|---:|---|
  | up | 300 | 145.5 m, 142.9 m of it along her up axis; no pitch or roll (the previous run's started at −1.4° and −1.7° and came to 0) |
  | back | 200 | 1,924 m against her bow |
  | port | 200 | 198 m, 131 m of it to port |
  | starboard | 200 | 204 m, 73 m of it to starboard |
  | yaw left / right | 400 | +50.9° / −125.6° |
  | pitch up / down | 100 | +20.8° / −20.9° |
  | roll left / right | 100 | −18.6° / +23.8° |
  | down | 100 | 47.4 m, all of it against her up axis |
  | forward | 120 | 220.6 m along her bow |

- `scenario stop` reported "Cleanup complete" and no ship was left within 800 m.

**The control, `TEMPEST_TOUR_CLAMP=off`** (same code and VM, run right after, on the branch merged with #339's head;
49 of 57 checks, exit 1): the harness sees what it used to hide. The first maneuver started with her pitched −1.43° and
rolled −1.60° (the numbers #337's tour found), the server's pose had moved 5.89 m and tilted to 2.75°, the engine had not
pinned her, this client drew her 5.51 m and 2.3° from where the briefing put her, and the Tactical console step timed out
because the console was not where the briefing said (the failure `rebase` used to mask). Those are the checks that fail
there by design; the other 49 pass.

The previous run (50 of 50, before Issue #340) is in the history of this file. Earlier passes of this harness failed or
were reverted, and said why: the first read stale coordinates, and an earlier attempt at a wider drydock base left her
stuck on her pylons with several axes dead and was taken out again. `docs/uss-tempest.md` ("Her rest pose") and ADR-0110
D9 record what was tried and what holds her now.
