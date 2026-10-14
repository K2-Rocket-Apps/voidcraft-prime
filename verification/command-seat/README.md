# Command seat: real-client check

`capture.sh` is the live check for the Conn seat and its hologram rig:

- [ADR-0125](../../docs/decisions/0125-command-seats-seat-entity-and-seated-lifecycle.md): the seat and getting in
  and out.
- [ADR-0126](../../docs/decisions/0126-conn-role-and-seat-command-channel.md): the Conn role and the seat channel.
- [ADR-0127](../../docs/decisions/0127-seat-hologram-rig-and-display-classes.md): the hologram rig.

It runs in a real development client with its integrated server, under Xvfb, and the whole run is filmed.

```
verification/command-seat/capture.sh [out-dir]     # needs JDK 17, Xvfb, ffmpeg, python3 with Pillow
```

It copies `SeatTour.java.txt` into the client source tree for the one run and takes it out again, as the other tours
do. The harness does only what a player does:

| Action | How the harness does it |
|---|---|
| Starts the scenario | Types `/voidcraftdev scenario solo` |
| Sits | Right-clicks the Halcyon's Conn seat with `MultiPlayerGameMode.useItemOn`, as a mouse click does |
| Uses the seat's keys | Through Minecraft's own key bindings (`KeyMapping.click`, `setDown`), as a keyboard does |
| Cuts the power | Removes her reactors with `/fill` |
| Stands up | Holds Shift |

## Beats

1. **01–02.** The Halcyon from outside: bow quarter and stern quarter.
2. **03.** Her Conn seat, from the cockpit deck.
3. **Sit.** The player rides a `voidcraft:seat` and faces over the chair's front.
4. **04–07.** The boot, about 0.1, 0.4, 0.7 and 1.0 s after sitting.
5. **08–11.** The lit rig:
   - 08: straight ahead;
   - 09: turned 33° left (the left glass);
   - 10: turned 33° right (the right glass);
   - 11: looking down 30° (the dash globe, the focus displays and the hull miniature).
6. **Fly.** **W** held for three seconds: the seat channel's analog stick. The ship's own transform says how far she
   went.
7. **Release and retake.** **Backspace** held a second releases control and leaves the player seated; a tap takes it
   back.
8. **12.** Focus mode 3 (POWER), then back to 2 (COMBAT).
9. **13.** **Y** designates the contact nearest the reticle. **U** (Next Target) is pressed only if it did not.
10. **14.** **Left mouse** fires the selected group, *ALL BEARING*. The server answers with a bank salvo.
11. **15.** Ten seconds under the drone's fire.
12. **16.** Blackout: her three reactors and her storage removed.
13. **17.** Shift held until she lets the player up.

## Checks

`capture.sh` decides each check from the client's own `SEATTOUR` log lines and from the frames. "Hologram light" is
the count of bright blue-green pixels in a frame:

- the harness finished;
- `scenario solo` built the Halcyon, and the client found her Conn seat;
- right-clicking the seat sat the player on a Voidcraft seat;
- sitting turned the pilot to face over the chair's front;
- the server sent the seat's status, and the rig lit;
- the lit rig adds hologram light to the view, compared with the frame taken before sitting;
- the boot brightens as it runs;
- the left glass, the right glass and the dash each show hologram light;
- holding W at the seat flew her more than a metre, on the seat channel;
- holding Backspace released control and left the player seated;
- a tap of Backspace took control back;
- the drone opened fire once the Conn was held;
- the seat's own keys designated a contact;
- the seat's fire key fired her bank, and was answered on the fire-result channel;
- holding Shift stood the player up within 20 ticks, with the ship blacked out;
- the player is no longer seated;
- the rig shut down;
- every frame was taken and copied;
- the run was filmed.

## What it does not prove

- **Nobody else's view.** The crew view of a chair is plan Phase 2b and is not built yet.
- **Frame time.** The run is software-rendered under Xvfb, so no frame time is recorded. The rig's frame-time budget
  (plan §10) needs a run on a real GPU.
- **Every axis from the seat.** The run flies her forward only. The in-process `SoloScenarioIntegrationTest` asserts
  every Helm manoeuvre from the Conn **station** carries her weight, through a scenario server seat pressing the Helm's
  presets: it does not use the seat channel.
- **The other ways a seat ends.** Death, disconnect, dimension change and her ship unloading are not exercised here or
  by any other automated check yet.
- **Looks.** Whether the rig looks right is the owner's judgement from the frames, not a pixel count's.

## Last run

2026-10-14, on this container (Xvfb, software rendering): **21 of 21 checks passed**.

- Holding W flew her 14.8 m on the seat channel.
- Holding Backspace released control with the player still seated, and a tap took it back.
- The bow bank fired a salvo, three mounts fired and two hit, answered on the fire-result channel.
- Holding Shift stood the player up after 14 ticks with her reactors and storage gone.
- The rig shut down.

Two layout faults showed in that run's frames:

- The canopy's trigger and mouse-flight line sat over the lower focus displays. It now sits just above the hotbar,
  with the way-out hint and the hold bar above it. This move has not been re-run live yet.
- The overlay's contact tag can cross the left glass. That is by design: the conformal overlay is drawn over the view,
  not in the cockpit (ADR-0127 D1).
