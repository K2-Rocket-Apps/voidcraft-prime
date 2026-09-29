# USS Cosco tour — real-client capture harness

This is the filmed, live check of the USS Cosco ([Issue #279](https://github.com/CrazyMan28/voidcraft-prime/issues/279),
[`docs/uss-cosco.md`](../../docs/uss-cosco.md)) in `/voidcraftdev scenario sandbox`, the sandbox's
default ship.

- `SandboxCoscoIntegrationTest` (`./gradlew capitalScenarioTest`) builds, fits and boards her end to
  end in process, over the fake Ship API adapter.
- The `cosco` package's static tests prove her plan, grid, thrust, shields and arcs from her blocks.
- This harness is the first run of her on Valkyrien Skies, in a real client, and the camera that shows
  her.

```
verification/uss-cosco/capture.sh [output-dir]   # JDK 17, Xvfb, ffmpeg; default build/reports/uss-cosco
```

The run itself:
- It uses a single-player development client with its integrated server and
  `-Dvoidcraft.devCommands=true`.
- The client JVM, which also runs the integrated server, gets `-Xmx7G` through `-Dvoidcraft.runHeap`
  (`COSCO_TOUR_HEAP`). 7 GB is the ceiling on a 16 GB machine with the Gradle launcher beside it; the
  scale probe of ADR-0069 held a million-block hull in 2.6 GB of server heap.
- The client runs on its own Xvfb display (`COSCO_TOUR_DISPLAY`, default `:95`), and ffmpeg films it.
- A timeout (`COSCO_TOUR_TIMEOUT`, default 3600 s) stops a hung run. Each step inside the harness has
  its own bound too; a step that runs out is logged `TIMEOUT` and the tour goes on.
- Do not run Gradle in the same tree while it runs.

For the run, the script makes three temporary changes and undoes all three on exit, whatever happened:
- it copies `CoscoTour.java.txt` into the client source tree;
- it adds `CoscoTour.register()` to the client bootstrap, before the client-tick registration;
- it sets `shipLoadDistance = 640.0` and `shipUnloadDistance = 720.0` in
  `run/config/valkyrienskies/vs-core-server.toml`, because she is 523 m long and the defaults are 128 m.
  The mod never edits Valkyrien Skies' configuration; the script does, and puts it back.

## What it does

It acts as a player would, and films what it does:

1. **The picker.** It types the bare `/voidcraftdev scenario sandbox`, so the ship picker opens with
   the Cosco preselected. It photographs the picker and presses its Launch key.
2. **The build.** It watches from 400 m off her port side as she streams in, photographs each stage,
   and times Launch to the briefing ("The USS Cosco is yours").
3. **The places.** It reads the briefing's `Tour:` line: the main bridge, her Tactical console, the
   battle bridge, main engineering, the shuttle bay, a corridor and a turbolift pad. Every place is a
   world position on the server's own frame.
4. **Outside.** In spectator mode it photographs her from the bow quarter, the stern quarter, her port
   side, and from above for her lettering. Each camera is placed in her own frame, from her world box
   as this client holds it.
5. **Inside.** In creative mode, flying, it stands at each place facing her bow and photographs it.
6. **Tactical.** It stands at the main bridge's Tactical console and opens it with `useItemOn`. It
   presses the view selector twice (Sections → Plot → Banks) and photographs the Banks page.
7. **The server.** It asks `/voidcraftdev inspect power|atmosphere|airlock <ship>` and logs the
   answers.
8. **Flight.** It flies her with `/voidcraftdev helm <ship> <maneuver>`: up, forward, back, port,
   starboard, yaw left and right, pitch up and down, roll left and right, and down. A chase camera
   follows. After each maneuver it presses `stop`. At each maneuver's start and end it logs where this
   client draws her centre of mass and her bow, port and up axes. It photographs her underside, and the
   lift grid on it, while she hovers.
9. **The stop.** It stops the scenario and counts the ships left within 800 m.

## What it asserts

The checks come from the client's own `COSCOTOUR` lines (`tour.txt`):

1. The client ran to the end, and the harness finished DONE with no step timed out.
2. The bare command opened the picker. The Cosco was its first, preselected card, the Endeavour was
   offered beside her, Launch was pressed, and the server answered "Your ship: USS Cosco".
3. The briefing arrived. The script reports the build time from Launch.
4. Her blocks were streamed in, and every interior door was put on automatic (shut, opening for whoever
   walks up to it: ADR-0049 D8).
5. This client found her hull where the briefing puts her bridge, at least 480 m long and 140 m high.
6. Frames were taken of:
   - the picker;
   - her bow and stern quarters and her port side;
   - her lettering from above;
   - her underside;
   - each of the six inside places.
7. The Tactical console opened. Its selector was pressed twice, and the Banks page shows FIRE ALL
   BEARING.
8. The server's answers:
   - her engineer opened every cross-tie between her two buses (the build's "bus A and bus B run apart"
     line), and `inspect power` counts two networks more than there are open ties — bus A, bus B and each
     open tie on its own — with nothing isolated;
   - `inspect atmosphere` counted her compartments;
   - `inspect airlock` counted eight airlocks.
9. Each maneuver moved her the way it names:
   - up rose at least 5 m, and down sank at least 3 m;
   - forward and back moved at least 5 m along her bow;
   - port and starboard moved at least 3 m across her;
   - the yaw, pitch and roll keys turned her at least 2° about their axis.
10. `scenario stop` reported "Cleanup complete", and no ship is left.
11. At least 25 frames were saved.

## What this does not prove

- **It is one client.** A second player, or a dedicated server's tick with no client rendering beside
  it, is not measured here. ADR-0069 D6's tick-time budget belongs to `scripts/cosco-scale-probe.sh`.
- **Rendering is llvmpipe under Xvfb.** Frame rate and shading are not a GPU's.
- **The flight checks are bounded.** They show each key moves her on its axis, not her full envelope
  or how she stops.

## Last run: 2026-09-29, run 6 at 3cb5136, 38 of 47 checks

The run was on the cloud VM (4 cores, no GPU, llvmpipe under Xvfb), and both build slots were held.

**Passed:**
- The picker opened with the Cosco preselected, and the Endeavour was offered beside her.
- She was the player's 209 s after Launch.
- All 2,749 interior doors opened and were put on automatic.
- Every exterior and interior frame was taken: 43 frames, plus a 13.7-minute film.
- Tactical opened to its Banks page, and `inspect power|atmosphere|airlock` answered: 1 network, 494 compartments, 8 airlocks.
- The Captain's Master Systems Display (ADR-0084) scanned her whole hull to READY in 47 s. The seven modes, a turn, a zoom and the deck cutaway were all photographed.
- She climbed 185 m, backed 133 m and slid 105 m to port.
- `scenario stop` left no ship.

**Failed: the nine maneuvers after port.** Starboard, both yaws, both pitches, both rolls, down and forward each moved 0 m and 0°.
- After the port hold she came to rest at x ≈ 228, outside the force-loaded arena, and never moved again.
- `inspect flight` in the middle of the yaw hold shows the whole chain working up to Valkyrien Skies:
  - it demanded 1.55×10¹¹ N·m, the saturated yaw torque, which matches `CoscoTickCostTest`;
  - the physics thread applied it;
  - the body was neither static nor asleep.
- But her speed stayed at 0.0071 m/s and her rotation at zero. That is Valkyrien Skies' load-freeze: forces are applied, velocity is kept, and the pose is frozen.
- The residency tickets of ADR-0030 (c5f4c76) did not hold her world footprint once she was at rest there. This is being fixed.
- Her yaw authority itself is not the problem: at 0.0067 rad/s² a 20 s hold turns her about 75°.

**Also seen:** the battle bridge's 12×4 screen (ADR-0083) shows the picture on its right two-thirds only.

