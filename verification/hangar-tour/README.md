# Hangar tour — real-client capture harness

The live check for [ADR-0076](../../docs/decisions/0076-hangars-shuttles-and-escape-pods.md)'s hangar
procedure. [`docs/hangars-and-shuttles.md`](../../docs/hangars-and-shuttles.md) is the player guide it
follows. `HangarServiceTest` proves the same procedure in-process, over the fake adapter. This run
proves it on a real Valkyrien Skies world, from a real client.

```
verification/hangar-tour/capture.sh [output-dir]   # JDK 17, Xvfb, ffmpeg; default build/reports/hangar-tour
```

It follows `verification/cosco-program-tour/`'s design:
- a single-player development client with an integrated server, and `-Dvoidcraft.devCommands=true`;
- `HangarTour.java.txt` is copied into the client source tree;
- `HangarTour.register()` is added to the client bootstrap, before its client-tick registration;
- the client runs on its own Xvfb display (`HANGAR_TOUR_DISPLAY`, default `:92`) and ffmpeg films it;
- both files are put back on exit, whatever happened;
- a timeout (`HANGAR_TOUR_TIMEOUT`, default 1800 s) stops a hung run.

Do not run Gradle in the same tree while it runs.

## What it does

It acts as a player:
- it opens consoles with `MultiPlayerGameMode.useItemOn`, on the face toward the player;
- it presses panel keys with `handleInventoryButtonClick`, and only a key the panel shows enabled;
- it walks with the movement keys;
- it flies with creative flight between camera points.

Chat commands are used only where a player has no other way:
- `/voidcraftdev scenario hangar`, `hangar status`, `hangar recover`, `door` and `scenario stop`;
- `/helm goto` and `/helm autopilot hold`, typed at her open Helm, as the Helm guide says;
- `/tp`, to stand the player at a console and to place the camera.

| # | Step | How |
|---|---|---|
| 1 | Start the scenario | `/voidcraftdev scenario hangar` in a fresh superflat creative world. No picker may open, because the hangar offers no ship. |
| 2 | Read the briefing | Parses both consoles' world coordinates, the carrier's ship key and the pod hatch's two door ids. Finds each console block in the Tender's shipyard near the point the briefing gave. Both consoles must agree on her blueprint origin. `hangar status` gives the bay numbers. |
| 3 | Photograph the Tender | From astern; status must show both bays DOCKED. |
| 4 | LAUNCH & BOARD | Opens the shuttle console from the deck in front of it, photographs the panel and presses LAUNCH & BOARD. Waits for "Shuttle launched" and "You are aboard the Shuttle at her Helm". Finds her Helm beside the player and logs where the player stands in her cells. |
| 5 | Fly her back in | Opens her Helm. Sends two `/helm goto` legs to her docked place (below), waits for each to arrive, sends `/helm autopilot hold` and closes the Helm. |
| 6 | Leave her | Walks aft into the cabin, into the lock and out of the outer hatch, waiting at each hatch for the hatch keeper to open it (below). |
| 7 | RECOVER | Waits for her to come to rest, walks to the console and presses RECOVER until it reports. Then `hangar status` must show the Shuttle Bay DOCKED. Photographs the panel and the bay with her shell back. |
| 8 | LAUNCH, then recover from outside | Presses a plain LAUNCH and waits for "Shuttle launched". Presses RECOVER and types `/voidcraftdev hangar recover <bay>`; both must be refused NOT_IN_BAY. Photographs her on the apron. |
| 9 | The pod | Presses LAUNCH POD with the hatch closed, which must be refused DOOR_CLOSED. Opens both leaves with `/voidcraftdev door <carrier> <door> open` and waits until the client sees both open. Presses LAUNCH POD and waits for "Escape Pod launched". Photographs her outside the hatch and logs where she is 3 s apart. |
| 10 | Stop | `/voidcraftdev scenario stop` must say "Cleanup complete", and `hangar status` must then list no bays. Logs how many ships the client still sees within 160 m. |

Every wait is bounded, and a wait that runs out says so in a `TIMEOUT` line; the tour then goes on.
Some failures leave nothing after them in their part of the tour able to work, such as a console
that never opens, a shuttle that never boards or a Helm that never takes an order. Such a failure is
logged as `ABORT`, and the tour skips ahead:
- from the shuttle's round trip to her second launch, which still shows the NOT_IN_BAY refusals
  whether or not she was recovered;
- from the second launch to the pod;
- from the pod to the stop.

A run with any `ABORT` ends FAILED rather than DONE.

### Why LAUNCH & BOARD comes first

A bay holds one craft. After a plain LAUNCH, LAUNCH & BOARD and `hangar board` are refused NOT_DOCKED
until she is recovered. The only way aboard her is then her rear hatch. So the tour boards with LAUNCH
& BOARD first. After flying her back and recovering her, it does the plain LAUNCH and the NOT_IN_BAY
refusals on her second launch. This also shows that a recovered bay launches again. It leaves a craft
out, and the stop must clean that craft up.

### How she is flown in

The autopilot flies the ship's centre of mass (`ShipFrame.worldAnchor`) to a waypoint. Docked, her
hull origin sits on the bay's dock cell, `(0, 1, -8)` in the Tender's blueprint, with the same heading
she launched with. So the harness sends her centre of mass there, measured from her own hull origin,
raised 1 m so she never scrapes the deck's edge. She is 4 m high and the bay 8, so raised 1 m she is
still wholly inside it, as a recovery requires.

GO TO turns a ship to face her travel while she is more than 20 m from the waypoint. The first leg
therefore stops 14 m astern of the dock, with her stern just inside the mouth. The second leg goes on
to the dock. Each leg is under 20 m, so she reverses in with her bow still facing out, as her shell
lies. A leg counts as arrived when her centre of mass has been within 3 m and moved under 0.5 m in a
second, three seconds running. That is the autopilot's own arrival test.

### How the player leaves her

The hatch keeper cycles her one-cell airlock for the crew of her bay as they walk up to it. The
harness walks to the cabin by the inner hatch and waits for that hatch to open. It walks into the lock
and waits for the outer hatch, then walks out astern of her. If any of that runs out of time, it
teleports the player to the console instead. The `EXIT` line says which happened, and why.

## What it asserts

From the client's own `HANGARTOUR` lines (`tour.txt`) and the integrated server's hangar lines
(`server.txt`, from `voidcraft-hangar`):

1. The client ran the tour to its end, and no section was abandoned.
2. `/voidcraftdev scenario hangar` started at once ("Starting scenario: HANGAR"), no picker opened, and
   no ship was named.
3. The briefing named both consoles, the carrier and two hatch doors. Both consoles stand on one hull,
   at the cells the Tender's blueprint gives them.
4. `hangar status` listed the Shuttle Bay and the Pod Bay DOCKED.
5. The shuttle console opened on a DOCKED bay offering `[LAUNCH, LAUNCH_AND_BOARD, RECOVER]`.
6. LAUNCH & BOARD was accepted, the player was moved aboard ("You are aboard the Shuttle at her Helm"),
   and the server logged `HANGAR bay N LAUNCH_AND_BOARD ok`.
7. The player stands in her cockpit, within 1 m of it and 0.6 m of its deck.
8. Her Helm opened, took both GO TO legs, brought her to rest at her dock (`FLY leg-2 ARRIVED`) and took
   HOLD.
9. An `EXIT` line says how she was left. If she was left on foot, the hatch keeper cycled the lock to
   the interior and then to the exterior.
10. RECOVER reported "Shuttle recovered", the server logged `HANGAR bay N RECOVER ok`, status showed the
    Shuttle Bay DOCKED, and the open panel followed her to DOCKED.
11. A plain LAUNCH worked (`HANGAR bay N LAUNCH ok`, and a second "Shuttle launched").
12. With her outside, the console's RECOVER and `/voidcraftdev hangar recover` were both refused
    NOT_IN_BAY ("she reaches X m outside Shuttle Bay").
13. The pod console showed DOCKED, Launch Pod and "Exterior door: CLOSED (2 of 2 leaves)". LAUNCH POD
    was refused ("The bay's exterior door is closed: 2 of 2 leaves closed"), and the server logged
    `LAUNCH_POD refused DOOR_CLOSED`.
14. Both hatch leaves opened, and the panel then read "Exterior door: open".
15. LAUNCH POD reported "Escape Pod launched", and the server logged `HANGAR bay N LAUNCH_POD ok`. The
    pod is outside, beyond the hatch.
16. `scenario stop` said "Cleanup complete", `hangar status` then listed no bays, and the server released
    both bays.
17. Every frame it took was saved, at least 14.

The flight's arrival, the exit method, each recovery press and the pod's positions are printed as `info`
lines after the checks.

## Status

**Run live, 2026-09-28: PASS, all 40 checks, on the first run.** Host: the cloud build container (Linux,
16 GB, no GPU), with Xvfb and Mesa llvmpipe.
- **LAUNCH & BOARD.** The player was put at the shuttle's Helm, 0.00 m off.
- **Flying her back.** Her autopilot's two GO TO legs brought her to rest 0.96 m from her dock in
  the Tender's bay. The player walked out through her rear hatch, and the hatch keeper cycled it
  interior, then exterior.
- **Recovery.** RECOVER stowed her shell, and the bay read DOCKED. A plain LAUNCH put her out again.
  RECOVER was then refused `NOT_IN_BAY` from both the console and the command.
- **The pod.** LAUNCH POD was refused `DOOR_CLOSED` with the hatch shut. With both leaves opened, the
  pod launched and drifted outside the pod bay (x −25.97 in the Tender's cells; she has no engines).
- **Stop.** `scenario stop` reported "Cleanup complete" and released both bays.

The run saved 14 frames and a film, `hangar-tour.mp4`.

## What this does not prove

- One player, one client, one carrier. The server's limit of 8 craft out is `HangarServiceTest`'s, not
  this run's.
- The flight is the autopilot's, not a hand-flown approach. It proves the bay can be flown into from
  her Helm, not that a player can do it with the keys.
- The exit teleports if the walk or either hatch stalls. The `EXIT` line decides whether the hatch
  keeper was exercised.
- Rendering is llvmpipe under Xvfb: frame rate and shading are not a GPU's.
