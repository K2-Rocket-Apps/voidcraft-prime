# Voidcraft tractor beam: MASTER prompt (paste this into Claude Code)

Redo the Voidcraft tractor beam fully, as a movie and as gameplay. Plan first, show me the plan, wait for my OK, then build it all in one PR. Copy the reference pages exactly, to a T.

## Where everything is (all four)
Fetch branch `claude/tractor-handoff-dec30` from K2-Rocket-Apps/voidcraft-prime and read `docs/tractor-handoff/` in place (don't merge that branch). The four pages, and their files:
1. **Build prompt** (the full instructions, part by part): `docs/tractor-handoff/BUILD_PROMPT.md`. Online: https://claude.ai/artifact/XaUi2nwKNmQGMJnvwEy4gY
2. **This master prompt**: `docs/tractor-handoff/MASTER_PROMPT.md`. Online: https://claude.ai/artifact/87MKWhgNZ5YLhCzsQoYRwX
3. **Tractor emitter in 3D** (the Graviton emitter and every animation): `docs/tractor-handoff/emitter3d/` (open `index.html` with a local web server). Online: https://claude.ai/artifact/WGWfRj5z2CkXC3zJhLNnfG
4. **Weapons and tractor beams** (the three tractor films: Tow line, Push off, Bringing her in): `docs/tractor-handoff/weapons-fx/`. Online: https://claude.ai/artifact/QaGrXKBw6XU7Ae4SUBwQXC

Also in that folder: `TRACTOR_LOGIC.md` (the game logic spec: every state, auto engage, 1 to 10+ emitters, the cinematic), `Voidcraft master plan.md`, and the Blender models and scripts under `emitter3d/models` and `emitter3d/blender`. The online pages need my claude.ai login, so use the files.

## What to do
1. **A full tractor movie on the = key, just like the warp movie.** Press = and the game plays the tractor movie with the real Cosco, the real emitters and the real systems. Copy the Tow line film shot for shot, and add Push off and Bringing her in the way the warp movie handles its variants.
2. **The Cosco tractor cinematic in live play.** When a tractor group locks on, strains, snaps or sync-latches, play the in-game cinematic shots (picture in picture on the Main Viewer and the Tractor console, full screen if the player chooses).
3. **Build the new Graviton emitter model inside Minecraft,** from the GLB and the Blender scripts, with every moving part and every animation, exactly like the 3D page.
4. **All the logic and all the modes:** the new emitter states (cold, booting, ready, charging, latching, holding, warm, closing, tripped, no power), warm and auto re-latch, quick start, auto engage, tractor groups for any number of emitters with the sync latch, HOLD, PULL, PUSH, TOW and DOCK, the Tractor console.
5. **Custom shaders from scratch** for the beam, motes, grip glow, shock ring, strain, snap and field bubble, and **the sounds**, at moderate volume.

Follow `BUILD_PROMPT.md` for how each part works and the order: plan in `docs/tractor-v2-plan.md`, stop for my OK, then strict TDD (red first, then green, in-game tests), then live Minecraft testing at the end. Your own branch off `develop`, one PR into `develop`, never merge. Don't touch the Captain's console. Keep the warp work you already have; reuse its movie and camera code for the tractor movie where it fits.

## Waiting on me (use these defaults until I say)
1. READY state for arming ahead of a fight: yes.
2. Cold start: 1.8 s boot + 1.2 s charge on a standard emitter.
3. Warm window 5 s, one warm re-latch per emitter per 10 s.
4. Auto re-latch on for HOLD, PULL, TOW, DOCK; off for PUSH.
5. Trip lockout until heat 300.
6. Standby draw: COLD 5%, READY 25%, WARM 25%.
