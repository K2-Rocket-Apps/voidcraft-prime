# Block render audit

A real-client check of every registered `voidcraft:` block: does it bake, what does it cost to draw,
and what does it look like in the world. It exists so a model or texture change — in particular the
Blockbench/Blender kits of #424–#427 — arrives with its render cost measured against what it
replaces, rather than discovered later on a capital hull.

This is evidence tooling. It is not a gate, not part of the mod, and it judges nothing about how a
block should look.

## What it does

`capture.sh` copies `BlockRenderAudit.java.txt` into the client module, registers it from
`VoidcraftClientBootstrap`, launches `./gradlew runClient` under `xvfb-run`, and removes both edits on
exit, including when the run fails or is killed. The harness creates a superflat creative world and,
from the client tick:

1. **Every block.** Places each registered `voidcraft:` block in a gallery (facing north where it has
   a facing), and for each one fails the run if its baked model is the missing model, has no quads,
   or draws any quad with the `missingno` sprite. It logs the block's **baked quad count** and takes a
   close photograph. This is the in-client half of what `ClientAssetCompletenessTest` checks
   statically: it sees what Minecraft actually baked.
2. **A sample section.** A wall of hull, machinery and open structure photographed at about 5 m,
   14 m and 41 m by day and at 14 m at midnight. Edit `buildSection` to show the families a kit
   changes.
3. **Three timed scenes**, each built, then left until the chunk builder reports nothing pending or
   uploading for 40 ticks (a scene that never settles fails the run), then timed frame by frame for
   15 s:
   - **interior**: a closed 33×9×33 room with a grate floor, conduit runs, ribs, rows of consoles and
     machinery, and catwalk mezzanines;
   - **exterior**: a 64×24×48 hull seen from outside, with armour, plate, viewports and mounted
     components;
   - **worst**: a solid 24×24×12 mass layered from the open models (grate, catwalk, rib, both
     conduits) — the case where nothing hides anything.

It also logs the GL renderer, CPU, options, the block atlas's size, mip levels, sprite count and
computed memory, and the machine's load average at each measurement.

Frame intervals count only the player's current world, outside a secondary viewscreen pass, while
OpenGL's draw target is the actual main framebuffer. Each summary records accepted main passes,
rejected passes and first-to-last interval time so its sample count and FPS can be reconciled.
Vanilla's 240-slot `FrameTimer` ring advances once at the end of `Minecraft.runTick`; repeated
callbacks in the same actual game frame are rejected, and skipped ring positions fail the run.
The game-reported FPS is logged as a separate cadence check. Minecraft 1.20.1 treats max-FPS
option 260 as unlimited; high callback counts alone do not establish an error.
These are main-world END-to-END wall-clock intervals; they are not GPU timer queries. Older unfiltered runs
may count nested world-camera renders as extra frames and do not qualify a player-frame budget.

`compose.py` lays the runs out for review: contact sheets, baseline-above-candidate section shots,
the scene frames, `frames.md` (per run, against a stated budget) and `quads.md` (every block's quad
count, baseline beside candidate, largest first).

## Running a comparison

Make a worktree at the commit being replaced, then alternate runs so machine load moves both sides
alike:

```sh
git worktree add --detach ../baseline <old-commit>
h=verification/block-render-audit/capture.sh
$h /tmp/cand1 && TREE=../baseline $h /tmp/base1 && $h /tmp/cand2 && TREE=../baseline $h /tmp/base2
python3 verification/block-render-audit/compose.py /tmp/cand1+/tmp/cand2 /tmp/base1+/tmp/base2 /tmp/audit
```

`capture.sh` needs Java 17 (it looks in `JAVA_HOME`, `/usr/lib/jvm` and `~/.gradle/jdks`) and
`xvfb-run`; `BLOCKAUDIT_DISPLAY=host` uses `$DISPLAY` and the real GPU instead, which is what a kit
issue that asks for named-GPU numbers needs. `--budget-ms=<n>` on `compose.py` sets the mean-frame
budget the table checks; the default of 50 is the interim pass's stated budget, so a kit issue
should pass its own. Attach the composed output to the pull request; it is not
committed, because the pictures of today's blocks stop being true the day the blocks change.

## What it found first

Its first use compared #447's interim models (`9fd5d47e`) with the placeholders they replaced
(`46d95788`) on llvmpipe, 2026-10-08, in four alternating runs: mean frame time in the dense interior
went from about 23 ms to 38 ms, and in the solid mass of open models from about 19 ms to 54 ms; the
exterior did not get slower (about 22 ms to 20 ms). A later single pair with this reduced harness
agreed: 21.9 to 32.8 ms, 22.4 to 53.3 ms, and 26.1 to 21.2 ms. `quads.md` showed why: every
#447 model draws its faces unconditionally — none declares a `cullface`, so no face is skipped when a
neighbour hides it — and `grate` is 15 elements, 90 quads, where a cube is 6 quads culled to almost
none inside a solid mass. That is the cost to keep out of the 3D kits.

## What this does not prove

- Under `xvfb-run` it measures llvmpipe, which rasterises on the CPU. Software numbers are a
  pessimistic bound and say nothing about a GPU; use `BLOCKAUDIT_DISPLAY=host` for that.
- It counts frames and quads, not triangles submitted, overdraw, or GPU memory.
- One run is not a statistical comparison; percentiles are within-run, and load from other
  processes moves the numbers (it is logged with every scene).
- It does not compare pictures. Ship-level fixed viewpoints are #137's, and deciding whether a block
  looks right is the reviewer's.
