# The holographic Tactical console, in a real client

[Open the Windows Tactical playtest and command sheet](PLAYTEST.md) for a fresh world, a live Tactical seat,
a powered six-ship engagement and an optional automated firing check. The historical Linux capture tour follows.

Issue #505, [ADR-0135](../../docs/decisions/0135-tactical-v3-target-page.md) Amendment 3. Evidence tooling, not a
gate.

## What it does

`capture.sh` copies `HoloTour.java.txt` into the client source tree, adds its `register()` call to the client
bootstrap, starts Xvfb (`:76`, 1920x1080), runs `./gradlew runClient`, films the display with ffmpeg from the moment
the harness goes aboard, and puts both source files back exactly as they were, whatever happened. The harness:

1. creates a superflat world (`holo-tour`, deleted first), runs `/voidcraftdev scenario fleet ship endeavour 3`,
   waits for `STAGED:`, sends `scenario fleet start` and waits for `OPEN FIRE`;
2. stands at the Endeavour's own Tactical console and opens it with a right-click;
3. works every page with the console's own keys while her corvettes shoot at her: NEXT TARGET until locked, FIRE
   BEARING, the holotank's camera modes, the Target page and its TRACK CAM, the fire control board (phasers, tubes, a
   torpedo salvo, point defense), Defense, and the View page, where it drags the chase camera all the way round her
   and over her, steps through her hull cameras, turns one, and ends on the operator's own eyes;
4. sets the window to 1920x1080 and 960x540, switches to the classic console and back (H);
5. sets a second Tactical console on her roof with `/setblock`, in the open, and works the View from it;
6. photographs Issue #505's other surfaces (ADR-0135 Amendment 3 B8) with live reports: the combat HUD's miniature
   holotank (`34`), the main viewscreen with the console's reticle in its picture (`35`, `35b`), the Tactical
   console's monitor face (`36`) and the Science console's rows (`37`) and its TACTICAL TARGET card (`37b`). For `34` and `35` the console's
   screen is put away with `setScreen(null)`, which tells the server nothing: the seat stays at Tactical and keeps
   being sent its picture, as when a player looks up from the console (as `verification/hud-cleanup/` does).

**One harness substitution, still `37b` only.** A Science officer's target card shows the ship's Tactical target
while somebody is seated at Tactical, and one player cannot be at both consoles. For that still the harness keeps the
Tactical seat's last live report as it leaves the console and hands it to the client as the ship's Tactical picture
(`TacticalPictureProjection.of`, the server's own construction). Every value in it is one the server sent.

The seated pilot's canopy is not in this tour: `verification/command-cockpit/capture.sh` flies the Halcyon against the
drone from her own seat, and its stills show the reticle there.

Each step logs `HOLOTOUR step <name> screen=<class> state=[page designated lock contacts keys own camera cameras]`,
and every named still is written by Minecraft's own `Screenshot.grab`.

```bash
verification/tactical-holo/capture.sh
```

Output: `build/reports/tactical-holo/` (the stills, `tactical-holo.mp4`, `client.log`). Needs JDK 17, Xvfb and
ffmpeg, and Gradle's build outputs to itself: run nothing else under Gradle meanwhile.

## What it proves, and what it does not

- That the console opens from a real right-click on a real ship, that every key sends the button id the classic
  console sends (the server answers: the lock goes ACQUIRING then LOCKED, a bank fires and the fire result is shown),
  and that every page draws from the seat's own projections at three window sizes.
- That the View page's exterior pictures are real: rendered by the game's own viewscreen pass from the ship's chase
  camera and hull cameras (`camera=CHASE` in the step line), not a mock-up.
- **Software rendering.** Xvfb has no GPU, so the frame rate here says nothing about a player's: the film is choppy
  for that reason only. No frame time is claimed.
- It does not judge whether it looks right. The owner does, from the stills and the film and from playing it.

## Runs

| Date | Result | Notes |
|---|---|---|
| 2026-11-21 (run 4) | flow passed; frames dark | the dim fill was batched and drawn over the holograms; fixed |
| 2026-11-21 (run 6) | 42 stills | every page drawn black: the pen drew its batches with whatever shader the last words left; fixed by setting blend and shader at each draw. View never left the operator's eyes: the camera was asked for after the frame's viewscreen pass had run; fixed by placing it inside the world render |
| 2026-11-21 (run 7) | 44 stills | chase camera and TRACK CAM live, drag swings round her and over her; hull cameras fell back to own eyes (sector matched by raw steps, not `ViewerSector.of`); fixed with four layout collisions |
| 2026-11-21 (run 8) | 43 stills | hull cameras refused as BLOCKED: the chase camera's clearance test was applied to a camera flush with her plating; fixed |
| 2026-11-21 (run 9) | 43 stills | every source live (`camera=CHASE`, `FWD` ... `DOWN`), the bow camera turned to 45° of its gimbal, the glide onto a new target; then four independent reviews |
| 2026-11-21 (run 10) | 43 stills | the reviews' fixes: vanilla HUD hidden on View, shields fitted to hulls, point-defense MAN, Weapons headings, words at their own scale (found too small at 720p by the re-review; three steps since) |
| 2026-11-21 (run 11) | 43 stills | three word sizes; numbers shown as `#%S`: a capitals pass had upper-cased the placeholders. Fixed, and `TacticalHoloWordsTest` now fails on one |
| 2026-11-21 (run 12) | 43 stills | numbers right, fine labels back at 720p, track cam fills its panel, larger Weapons ring with charge bars; the re-reviews found keys overflowing at 1920x1080 and 960x540 and data still caption-sized: every size is now derived from the layout's unit |
| 2026-11-21 (run 13) | 45 stills | sizes from the layout's unit: keys whole at 960x540, 1280x720, 1600x900 and 1920x1080; the re-reviews found the larger data words colliding (holotank tags, View edge labels, Defense faces), the Weapons target over its beam key, a cut mount state, and the answer line and alert at caption size; fixed |
| 2026-11-21 (run 14) | 45 stills | holotank tags, View edge labels and the Weapons target clear; "! NOT BEARING" still cut (the SIDE column was sized for VENTRAL) and STBD's Defense label on the shell; fixed |
| 2026-11-21 (run 15) | 45 stills | both fixed; the re-reviews found that caps added for windows under 640x360 applied at every size, drawing captions, keys and the wordmark at fractional pixels (smeared at 960x540, uneven key labels at 720p). The sizes moved to `HoloWordSizes`, with a test that every size is whole at seven windows |
| 2026-11-21 (run 16) | 45 stills | every word size whole again: crisp at 960x540 and 1920x1080 (GUI scale 2) |
| 2026-11-21 (run 17) | 49 stills | adds Weapons, Battlespace, Target and View at 1920x1080 with the game's automatic GUI scale (a unit of 3: captions 16 px, data 24); #1's tag lay on her own hull in the TOP view; fixed |
| 2026-11-21 (run 18) | 49 stills | the holotank's bank rows (arc and word), mount bars at every size, readable fine labels and the own-hull keep-out, all seen |
| 2026-11-21 (run 20) | 49 stills | Issue #505's other surfaces, first look: the HUD's tank (`34`), the monitor face (`36`) and the Science rows (`37`) right; the viewscreen's selected contact lay off the picture's edge, so its still showed the overlay's edge arrow, not the reticle; the tour now steps the designation with the HUD hidden |
| 2026-11-21 (run 21) | 57 stills | the viewscreen's reticle on a selected contact inside its picture (`35c`) and the Science TACTICAL TARGET card (`37b`, taken before the card was changed to name Tactical's target by relation and glyph only) |
