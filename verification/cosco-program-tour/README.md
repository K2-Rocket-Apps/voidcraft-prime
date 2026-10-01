# USS Cosco program feature tour — real-client capture harness

Live evidence for the player-facing parts of the USS Cosco program that the Endeavour already carries:
- the ship picker ([ADR-0074](../../docs/decisions/0074-scenario-ship-picker.md));
- turbolifts ([ADR-0075](../../docs/decisions/0075-turbolifts.md)), including a ride taken under way,
  which relies on ADR-0079's ship-frame arrival;
- the upgraded Helm ([ADR-0077](../../docs/decisions/0077-helm-throttle-autopilot-and-navigation-target.md)).

```
verification/cosco-program-tour/capture.sh [output-dir]   # JDK 17, Xvfb, ffmpeg; default build/reports/cosco-program-tour
```

It copies `FeatureTour.java.txt` into the client source tree, adds its `register()` call to the client
bootstrap, runs a development client on its own Xvfb display (`FEATURE_TOUR_DISPLAY`, default `:94`) and
films it with ffmpeg. It puts both files back on exit, whatever happened. Do not run Gradle in the main
tree while it runs.

Every press is a call a real mouse makes:
- consoles and pads are opened with `MultiPlayerGameMode.useItemOn`;
- turbolift and Helm keys are pressed with `handleInventoryButtonClick`;
- the Helm's NAV tab is pressed through its own button.

Pads are set into her deck with `/setblock`. The waypoint is sent with the seated player's own
`/helm goto`, which the Helm's lease checks.

## What it asserts

From the client's own `FEATURETOUR` lines:

1. `/voidcraftdev scenario sandbox` with no ship opened the picker (`ScenarioPickerScreen`).
2. Choosing the Endeavour — the picker's second card, since the USS Cosco became its default — started
   the sandbox, and the server answered "Your ship: Endeavour". (The runs recorded below predate the
   Cosco joining the picker, when the Endeavour was its only and default card.)
3. The turbolift panel on the bridge pad listed both pads.
4. A ride to engineering landed the player on top of that pad, within 1 m of its centre and 0.6 m of its
   top.
5. The ride back landed them on the bridge pad the same way.
6. She was under way, at 2 m/s or more, for a third ride. The Helm's `forward` preset had been held for
   nine seconds first.
7. That ride landed the player on the engineering pad in her own frame, within 0.3 m of its centre,
   read from `CrewGravityClient.status()`.
8. The Helm's NAV page turned.
9. `/helm goto` moved her more than 20 m by autopilot.

## Last run — 2026-09-28, PASS (all nine)

Host: the cloud build container (Linux, 16 GB, no GPU), with Xvfb and Mesa llvmpipe software rendering.

| Check | Result |
|---|---|
| Rides to engineering and back | 0.00 m from the pad's centre, 0.00 m above its top |
| Ride under way | taken at 31.4 m/s, landed 0.00 m from the pad in her frame |
| Autopilot `goto` 90 m ahead | moved her 74.9 m in 30 s |

The world-frame reading of the ride under way (`horizontalOffset=2.21`) is taken through the render
transform. That transform trails her tick transform, so the ship-frame reading is the one that counts.

Frames: the picker, both turbolift panels, each arrival, the Helm's flight page, the throttle at 80%, the
NAV page, the autopilot en route and arriving, and the arrival under way. The film is `feature-tour.mp4`.

### Re-run after the server-side review fixes, 2026-09-28: PASS (all nine)

The review made a turbolift require the rider standing on the pad, in her frame, to open and to
ride. The first re-run failed the ride under way: the panel never opened. The new `DRIFT` samples
showed why. Through the whole acceleration the field held the player's feet exactly on the pad,
with no server moves and no re-boards. The server, though, judged the position through its own
transform, which the client's trails, and saw the player aft of the pad. The standing box is now
also tried back along her travel for 0.25 s (ADR-0075 D3). The re-run rode at 54.1 m/s, and the
rider landed 0.00 m from the pad in her frame.

### What earlier runs found

- **Fore and aft were swapped.** The first run found the Endeavour's bridge pad labelled "Aft". The
  turbolift directory called −Z "Fore", but the bow is +Z (ADR-0062). Fixed in `TurboliftDirectory`, with
  the test fixture and both docs.
- **The first ride under way was taken too early.** It was taken 5 s after `forward`, at 2 m/s, and the
  tour now waits 9 s.
- **One crash in four attempts.** The integrated server crashed during the autopilot leg with
  `ConcurrentModificationException` in `EntitySection.getEntities`. It was ticking the player's own travel
  (`ServerPlayer.doTick → Player.travel → Entity.collide`, through Valkyrien Skies'
  `collideWithShips`); the crash report is `crash-2026-09-28_15.57.02-server.txt`. Every frame on that
  stack is vanilla or Valkyrien Skies, and no Voidcraft code touches server entities off the server
  thread. It did not recur in the next three runs, nor in three gravity-tour runs that fly the same hull
  harder. It is recorded here, unexplained, until it can be reproduced.

## What this does not prove

- It does not cover the Cosco herself. This tour runs on the Endeavour; the Cosco's sandbox is proved
  in-process by `./gradlew capitalScenarioTest` and has no live run yet
  ([`docs/uss-cosco.md`](../../docs/uss-cosco.md)).
- Rendering is llvmpipe under Xvfb: frame rate and shading are not a GPU's.
- One rider, one client: a crowded lift is not exercised.
