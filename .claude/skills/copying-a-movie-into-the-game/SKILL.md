---
name: copying-a-movie-into-the-game
description: Use when an artifact page, web demo, film or recording is to be copied, ported or matched in Minecraft - its look, shaders, camera shots, motion, captions or sounds - or when the in-game version "doesn't look like the movie", feels less cinematic, or sounds different from the page.
---

# Copying a movie into the game

The page's own source is the specification. **Port its numbers, and run its own code to prove the port.** A movie
rebuilt from how it looks, or from effects the game already has, comes out as something else.

Two movies were copied this way: the warp (`…client.warp`) and the tractor beam (`…client.tractor.look`). Start from
the one that is closer.

## The order of work

1. **Get the source and keep it.** Fetch every file of the page, not only `index.html`. Commit the parts the port is
   checked against (the sound code, the shot and motion code) beside the script or test that runs them. Pages change
   and disappear. Where the source is incomplete or looks wrong (a function nobody calls, a fade that runs backwards,
   a `smoothstep` with its edges swapped), ask for the rest or for a recording: what the page shows decides.
2. **List everything in it,** with its time and its numbers: shots, moves, easings, shaders, lights, particles, shake,
   sway, captions, each sound. Beside each, write what the game already shows or plays at that event. Mark each one: *copy*, *made from what the game knows*, or *left out*. The small
   motions (sway, recoil, settling after a stop, a shake that fades) are what makes it cinematic, and what gets lost.
3. **Show the owner the plan and the questions below. Wait for the answer before writing code.**
4. **Decide what starts it.** The film follows what the server says happened. It never runs beside the game on a clock
   of its own.
5. **Build each part as in the table, test first.**
6. **Look at it in the running game,** beside the page's pictures at the same seconds. Then the owner judges: looks
   and sounds are theirs to approve, and green tests are not that approval.

## Ask the owner

- Is the new look only for the movie view, or is it how the thing looks **in the game from now on, for everyone**?
- Which sounds: all, or the effects without the music? Left without an answer, leave the music out.
- Real events rarely last as long as the film's. May a shot wait, be cut short or be skipped, or is a replay wanted?
- Does it replace an existing look or sound, or sit beside it? Never remove one without being told to.

Changing how long the real thing takes, its cost or its strength so that it fits the film is a **game rule change**:
ask for it by that name.

## How each part comes across

| Part | How | Look at |
|---|---|---|
| Shaders | New `core` shaders written from the page's GLSL with its constants, at GLSL 150. Registered only through `CoreShaders`. Light is drawn into `LightLayer` | `tractor_beam.fsh`, `TractorShaders`, `TractorShaderResourceTest` |
| Timing and motion | Pure functions of seconds since the event, in a class with no Minecraft types. New ones go in `voidcraft-client` | `BreachFilm`, `BeamFilm` |
| Camera | Each shot is a pure function of the real ships' sizes and places, scaled from the film's ship | `TractorShots`, `WarpShots` |
| What cuts to which shot | Server events become beats, and a reel picks the shot. The camera only watches: no key reaches the ship while it is open | `TractorBeats`, `TractorReel`, `TractorFilm`, `TractorCamera` |
| The `=` key | One key for every movie. `WarpCamera` owns it and calls `TractorCamera` by name. A new movie goes everywhere that class is called (search for `TractorCamera.`), and before it in the order: for a player who is not aboard a ship the tractor may open its picker, and the key is used up | `WarpCamera`, `TractorCamera.openIfWatchable` |
| Words | Titles and captions made from the real ship and real values | `TractorMovieCard`, `TractorCaptions` |
| Sounds | The page's own sound code is run without a window, with its random numbers fixed, and each effect is written as its own file. Loops are cut so that the end fades into the start | `tools/tractor/render_sounds.py` (in a browser), `scripts/warp-sound/render.mjs` (in Node) |
| What plays when | One pure class decides from server state, and each sound has exactly one source. What already sounds at that event is replaced or kept by the owner's word, never doubled | `TractorSoundCues`, `TractorSoundCuesTest` |
| 3D model | Baked from the page's GLB into a small file of our own | `tools/tractor/bake_emitter.py` |

## Prove that it matches

Run the page's code in Node for several casts (a small, a usual and a very large ship) and times, write the results to
a CSV, and compare the Java with it. Do this for the motion, the shots and every curve. Example:
`movie-away-oracle.js` writes `movie-away.csv`, and `ChaseAwayTest` reads it (both in
`modules/voidcraft-client/src/test`).

What no number can prove (colour, brightness, blur) is compared as pictures: the same second, field of view and light.

## What goes wrong

- **Mirrored or turned.** The page's axes, bow direction and field of view (vertical or horizontal) are not the game's.
  Those are in `docs/orientation.md`. Pin one known point in a test before porting any shot.
- **Too bright, too pale or lost by day.** A page has a black background. The game has daylight, fog and snow. Look at
  it by night, by day and in space; `LightLayer.day()` tells a shader how bright it is.
- **Drawn through walls, or cut off.** Our light has no depth of its own: the shader compares with the copied depth.
  Also look with the camera inside the effect, and from inside a cabin.
- **The camera stands in a hull or a hill.** A film has one ship and empty space. Check the view and pick another.
- **Right for one ship only.** Try the smallest and the largest, a tilted ship, two ships, and two events at once.
- **Jumps and repeats.** Packets come late, in bunches or twice. Play only what is fresh, hear a group once, and carry
  the picture smoothly between two packets.
- **Left behind.** It must stop on leaving the world, on a hit, when the ship is hidden, destroyed or unloaded, and
  when the engine or beam is cut. Viewscreens draw the world again (`RenderPass.secondary()`): do no per-frame
  update there.
- **Far from zero.** Ship blocks sit millions of blocks out. Subtract the camera in `double`, and only then use floats.

## Lists that have to know about it

- A sound: `CombatCue`, `CombatCueProfile`, `sounds.json`, a subtitle in `en_us.json`, `docs/combat-audio.md`, and the
  size limit in `ClientAssetCompletenessTest`, which is nearly used up. Raise that limit with a reason; never squeeze the sound to fit.
- A mixin: a row in `docs/ship-engine-inventory/voidcraft-mixins.tsv`, then `./gradlew writeObfuscationInventory` and
  the count in `ObfuscationInventoryTest`.
- Reduced motion and reduced flashing: both settings apply to films too.
- A dev scenario that plays it on demand, so that it can be watched again without waiting for a battle.
