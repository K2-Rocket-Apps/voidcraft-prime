# ADR-0092: The hull-camera pass budgets its share of the time, not its cost per pass

- **Status:** **Accepted**
- **Decision date:** 2026-09-30
- **Owning issue:** #290 (massive main viewscreens), under #269
- **Amends:** [ADR-0083](0083-massive-main-viewscreens-and-a-bounded-hull-camera-pass.md) D1's adaptive
  rule. Its rate caps, one pass a frame, the floor and the switch are unchanged.
- **Verification:** `ViewscreenPassSchedulerTest`, 10 cases, including:
  - the rate for each pass cost;
  - the owner's case, a 6 ms pass;
  - two leased pictures sharing the budget;
  - one outlier in a window;
  - a dear pass reaching the floor within 2 s.

## Context

The owner reported that the main viewscreen "renders so slow" and its picture's frame rate is very low.

ADR-0083 D1 halved the pass rate whenever a window's 95th-percentile pass was over 4 ms, and restored it only
under 2 ms. A pass's cost does not depend on the rate it runs at, so this was not a control loop. The rule
went on halving until it reached the 2 Hz floor, and stayed there.

A pass is a nested render of the level from the hull camera. Around a capital hull, on an ordinary laptop
GPU, that is more than 4 ms, so every such viewscreen showed two pictures a second. The rule treated a
frame's worth at 250 frames a second as the most a pass could cost, whatever that meant for the rest of the
frame.

## Decision

- **The share.** Every window (20 passes, or a second once there are 5), `ViewscreenPassScheduler` takes the
  mean pass cost. It stretches every picture's interval to `mean × leased pictures ÷ 10%`, and no further.
  - Over the window, the passes of every leased picture then take at most a tenth of the client's time.
  - The mean, not the 95th percentile, is what a rate multiplies into time spent. A single outlier among 20
    therefore moves the rate only by its share.
- **The caps are unchanged.** At most 20 pictures a second within 16 m and 8 beyond, one pass a frame, and
  no fewer than 2 a second.
  - While the rate is stretched, no two consecutive frames carry a pass, as before.
  - A window of cheap passes restores the full rate at once.
- **What that means per pass:**

  | Mean pass | One picture | Two pictures |
  |---|---:|---:|
  | ≤5 ms | 20 a second | 10 each |
  | 8 ms | 12.5 | 6.25 each |
  | 20 ms | 5 | 2.5 each |
  | ≥50 ms (llvmpipe) | 2 (the floor) | 2 each (the floor) |

- **Logged.** The `voidcraft/viewscreen` summary now reads the window's mean, p50 and p95, and the share it is
  held to.
- **Where a pass's time goes.** The owner's laptop measured about 30 ms a pass, and the number alone could not
  say on what. With `-Dvoidcraft.bridgeDiagnostics=true`, one pass every ten seconds now runs under a sampling
  profiler (`ViewscreenPassBreakdown`). It is swapped into the game in place of its own through
  `MinecraftProfilerAccessor` and put back when the pass ends.
  - `LevelRenderer.renderLevel` already names its stages to that profiler: `terrain`, `entities`,
    `compilechunks`, `terrain_setup` and so on. The pass names its own: `visibility`, `cull_frustum`,
    `overlay`, `finish` and `restore`.
  - A `viewscreen pass breakdown` line lists the costliest, in milliseconds, with the children of any taking
    more than 15%. The sections are render-thread CPU time. A GPU still drawing shows up only where a call
    waits for it.
  - The pass sits under `voidcraft_viewscreen` in the game's own profiler as well, so the F3 pie chart shows
    it on any machine.

## Consequences

- **What this machine can and cannot show.** On this VM, a pass takes 80–120 ms on Mesa's software
  rasteriser, so the floor applies both before and after. It cannot show the improvement.
- **What decides it.** The owner's laptop does. The summary line gives the rate and the pass's cost there,
  and `-Dvoidcraft.viewscreen.pass=off` is still the A/B.
- **The cost to the player's frame.** A pass still costs its whole price in the frame that carries it. A 10 ms
  pass at 10 a second is a 10 ms longer frame ten times a second. The share bounds the total, not the
  individual frame.

## Amendment: every frame during the crew's own warp (2026-12-27)

The owner found that the warp looked as if it ran at about 30 frames a second. The windows drew warp space every
frame, at over 200 a second on their laptop; the viewscreen's picture of the same streaks was capped at 20.

- While the crew's own ship charges (she is turning), jumps, is in transit or drops out, the 20 and 8 a second caps
  are lifted, both leased pictures may be drawn in one frame, and the share is five times as large: half the time at
  the default setting. The interval still follows the passes' mean cost, so a 20 ms pass gives 25 pictures a second
  rather than halving the game's frame rate.
- Outside a warp nothing changes.
- Warp space also runs on the client's own clock now. The level's clock, which it used, is put right by the server
  about once a second, and the streaks jumped with it.
