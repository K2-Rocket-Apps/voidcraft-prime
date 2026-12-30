# Voidcraft tractor beam: build prompt (the full instructions)

You are building the new tractor beam for Voidcraft (Minecraft Fabric + Valkyrien Skies, repo K2-Rocket-Apps/voidcraft-prime). Plan first, wait for my OK on the plan, then build it all in one go. Copy the reference pages exactly, to a T.

## 0. Rules
- Your own branch off `develop`. One PR into `develop` at the end. Never merge it.
- Strict TDD: write each in-game test first, watch it fail (red), then make it pass (green). Game logic tests run in the real game test harness, not only unit tests.
- Don't touch the warp drive work, the Captain's console, or anything outside the tractor system, its emitter blocks, its console, its shaders, its sounds and its cinematic.
- Custom shaders written from scratch for this. Don't use generic or library effects.
- Sound at moderate volume. Each sound in `sounds.json` with a subtitle in `en_us.json`.
- When a number below is marked **(owner to confirm)**, put it in `TractorTuning` so it is one line to change.

## 1. Read these first
Everything is in the repo on branch `claude/tractor-handoff-dec30`, folder `docs/tractor-handoff/` (the same files are in `voidcraft-tractor-handoff.zip`). Fetch that branch and read the folder in place; don't merge it into your branch. Read:
1. `TRACTOR_LOGIC.md`: the full game logic design: every state, transitions, timings, auto engage, any number of emitters, the in-game movie. This is the spec.
2. `emitter3d/`: the "Tractor emitter in 3D" page (online at https://claude.ai/artifact/WGWfRj5z2CkXC3zJhLNnfG, which needs my login, so use the files). Open `emitter3d/index.html` through a local web server (for example `npx http-server docs/tractor-handoff/emitter3d`). **Graviton (design E) is the default emitter.** Aegis (D) and Array (F) are the other new designs; Iris, Orb and Reach are older. `emitter3d/models/*.glb` are the Blender models, `emitter3d/blender/*.py` the Blender scripts that built them, `emitter3d/em.js` every animation (idle, cold charge-up, quick charge, warm re-latch, fire and hold, strain and overheat, snap, power lost, push, pull and tow, close up), `tb-gl.js` the shaders, `tb-sound.js` the sound recipes.
3. `weapons-fx/`: the "Weapons and tractor beams" page with the three tractor films, Tow line, Push off and Bringing her in (online at https://claude.ai/artifact/QaGrXKBw6XU7Ae4SUBwQXC). `tb-film.js` and `tb-modes.js` are the films, `tb-grav.js` puts Graviton in them, `tb-gl.js` is the beam, motes, grip glow, warp net and bubble shaders, `tb-sound.js` the score. The lock-on and the beam stream in these films are approved as they are: copy them exactly.
4. `Voidcraft master plan.md`: the whole plan. Search it for "Tractor" (charge-up, warm re-latch, auto re-latch, the Tractor station rules, the Main Viewer, sensor replays). Where it and `TRACTOR_LOGIC.md` differ, `TRACTOR_LOGIC.md` wins.
5. The repo: `TractorSystem`, `TractorTuning`, `TractorSpringMath`, `TractorBehaviour`, the tractor packets, the Tractor console screen, the emitter blocks and their renderers.

## 2. Plan, then stop
Write `docs/tractor-v2-plan.md` in the branch: each part below, the classes you'll add or change, the tests you'll write, how each reference animation and effect maps to Minecraft, and anything you can't copy exactly and why. Then stop and wait for my OK before building.

## 3. What to build, and how each part works

**3a. The emitter state machine (server).** Each emitter has one state: OFFLINE, COLD, BOOTING, READY, CHARGING, LATCHING, HOLDING, WARM, CLOSING, TRIPPED, NO_POWER. A new `TractorEmitterState` per emitter steps once a tick. Transitions, triggers and per-state power and heat are in `TRACTOR_LOGIC.md`. Standard grade: boot 1.8 s + charge 1.2 s = 3 s cold start, quick start 1 s, warm window 5 s, closing 1.2 s, trip lockout until heat 300 (owner to confirm the split, the window and the lockout). Grade table in the spec. Keep today's rules: force tiers, range and falloff, 45° cone, strain (ask/cap - 1 a tick, break at 20), heat (+10 holding, -3 cooling, warn 600, damage 800, trip 900), POWER_LOST (under 25% for 20 ticks), modes, 12 m standoff, 2 m/s reel, PUSHED_CLEAR at 0.9 range. New: charging heats +5 a tick, READY and WARM hold heat level, draws COLD 5%, BOOTING 50%, READY 25%, WARM 25% (owner to confirm).

**3b. Warm re-latch, auto re-latch, quick start.** Exactly as the spec: same target inside the warm window latches with no boot or charge; one warm re-latch per emitter per 10 s; no warm window after NO_POWER, TRIPPED or OFFLINE; quick start for a cold emitter joining a target its ship holds or lost in the last 5 s; auto re-latch switch per emitter, on for HOLD, PULL, TOW, DOCK, off for PUSH (owner to confirm); "Can't hold her" after a second strain-out inside 10 s.

**3c. Tractor groups and auto engage, for any number of emitters.** One `TractorGroup` per held target. The crew picks a target and a mode (Auto group, the default); the group picks emitters (working, cone, range, sight, not in another group; ranked warm on this target, READY, COLD, then closest, then coolest), names a lead and standbys, sizes the linked count so the ask is at most 80% of combined cap, keeps 1 standby in READY, splits the ask by cap times falloff, moves a broken link's share to the others next tick, rotates out emitters past 600 heat with a 1 s overlap, gives 0.5 s of half-rate strain after a break so beams don't cascade, caps one target at 6 links. Manual mode and Auto catch (opt-in list of ships the ship may grab without a new order; never shielded, protected or another crew's ship without consent) as in the spec.

**3d. The film moment: one starts, breaks, then all lock together.** The lead boots and fires alone if it can carry the job; standbys boot in the background 0.15 s apart and wait in READY. Strain 10 of 20 calls in help, which starts a quick charge together. If the lead snaps first it goes WARM and waits. **Sync latch:** every emitter the group called fires on the same tick; the warm lead waits up to 1 s for the others, inside its warm window. Tests must prove the same-tick latch.

**3e. Network and client state.** Send each emitter's state and progress (2 bytes) when it changes, for all emitters. Raise MAX_BEAMS_PER_SHIP from 4 to 12; far beams can merge to one per group. Send group events for the cinematic: BOOT_START, CHARGE_START, LATCH, STRAIN_WARNING, SNAP, SYNC_LATCH, HANDOVER, TRIP, RELEASE.

**3f. The emitter in Minecraft: Graviton, copied to a T.** Build the Graviton emitter from the GLB and Blender scripts: the foundation with corner pedestals and amber chevrons, four clamp arms (upper arm, forearm with field coil, projector head), the black mirror mass, the accretion ring, the field bubble, the lightning onto the field. Use a block entity renderer with real meshes (bake from the GLB; keep the bevels and materials) and drive every moving part from the state and progress exactly like `emitterE` in `emitter3d/em.js`: arms swing up while BOOTING, bubble swells, ring spins faster while CHARGING, amber under strain, the trip pop, sagging on NO_POWER, folding on CLOSING. Plan how Aegis and Array would plug in as other emitter skins, but build Graviton first.

**3g. Shaders, from scratch.** Port the page shaders to Minecraft (Fabric rendering, your own GLSL; Iris/Sodium compatible if the project supports it): the raymarched beam volume against depth, the motes along the beam, the grip glow and the light wave on the hull where it lands, the shock ring at fire, the strain colour shift to amber, the snap tear, the field bubble (the Warp bubble's fresnel shader), metal and paint materials for the emitter with bevelled edge light. Match the page side by side; screenshot both.

**3h. Sound.** Rebuild the page sounds as game sounds: boot clunks and servo, field hum, the charge whine with the quickening pulse, the fire, the latch, strain groan, the snap, the trip vent, the power-down, closing. `combat.tractor_charge` and the rest, heard to 48 m, louder on the ship's own bridge, moderate volume.

**3i. The Tractor console.** Each group as a row: target, mode, emitters linked, force against need, strain, heat, each emitter's state as an icon. Buttons: Engage (mode), Release, Arm, Disarm, Stay armed, Auto re-latch, Release all, and the auto level (Manual, Auto group, Auto catch). Follow the station rules in the master plan (map of all ships, one click opens the deep view, a second click does the job).

**3j. The in-game tractor cinematic.** Client side only; never changes or slows the server. Group events start shots: close up on the lead while it boots and charges, a wide shot as the beam lands, the strain shot, the snap from outside slowed for the viewer only, the sync latch from behind the emitters as they all fire, the braid shot along the beams, a wide tow shot. Copy the camera work, timing and effects of the Tow line film. Shows as picture in picture on the Main Viewer and the Tractor console, full screen if the player turns it on, and as a replay afterwards. Never takes over the pilot's or gunner's view unless they choose it; any key skips; a settings switch turns it off; one shot at a time per player. Explain in the plan how shots are picked, queued and timed.

**3k. The full tractor movie on the = key, like the warp movie.** Redo the tractor as a full in-game movie, the way the warp movie works: press = (equals) and the game plays the tractor movie with the real ship and the real systems, not a video. Story: the Cosco's Tow line, copied shot for shot from `weapons-fx/tb-film.js` (drop out of warp, the bridge, lock-on, the Graviton emitter booting and charging, the beam reaching and landing, her engine relighting, strain, the snap, the sync latch with both beams, hauling her back, release). Same key handling, letterbox, skip and settings as the warp movie; reuse its camera and movie code where it fits. Also play Push off and Bringing her in from the same movie system (a picker or next-key, as the warp movie does for its variants). The movie runs on the same state machine and groups as live play, so what the movie shows is what the game does.

## 4. Tests (red first)
Everything in the spec's test list, plus: the = key starts and skips the tractor movie like the warp movie; the movie's beats come from the real state machine; the group sizes itself to the ask; heat rotation hands over with a 1 s overlap; no cascade after a break; the sync latch fires on one tick; 10 emitters on one ship and 3 targets at once stay under budget (time per tick); the client gets every emitter's state; the cinematic picks the right shot for each event and never runs for the pilot by default.

## 5. Live Minecraft testing at the end
Launch Minecraft into a test world with the Cosco and a target ship. Play the Tow line story for real: one emitter boots and holds, her engine fights it, strain climbs, it snaps, then the group sync-latches and hauls her back. Also try Push, Dock, a trip, a power cut, and 10 emitters on 3 targets. Record what you see, compare it to the films, fix what doesn't match, then open the PR into `develop` with screenshots, test results and anything still not exact. Don't merge.

## 6. Waiting on the owner (use these defaults until told)
1. READY state for arming ahead of a fight: yes.
2. Cold start split: 60% boot, 40% charge (standard 1.8 s + 1.2 s).
3. Warm window 5 s, one warm re-latch per emitter per 10 s.
4. Auto re-latch on for HOLD, PULL, TOW, DOCK; off for PUSH.
5. Trip lockout until heat 300.
6. Standby draw: COLD 5%, READY 25%, WARM 25%.
