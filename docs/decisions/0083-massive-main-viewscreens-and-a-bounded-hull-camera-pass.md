# ADR-0083: Massive main viewscreens and a bounded hull-camera pass

- **Status:** **Proposed**. D1 (the bounded pass) landed first, on its own, from live profiler data; the
  massive-screen decisions follow in the same issue.
- **Decision date:** 2026-09-29
- **Owning issue:** #290 (massive main viewscreens), under #269
- **Amends:** [ADR-0046](0046-main-viewscreen-exterior-camera-pass.md) D3's refresh cadence (every frame
  within 16 m, every third frame to 48 m) and [ADR-0065](0065-viewscreen-secondary-pass-isolation.md)'s
  cost: the pass is now bounded by time and by frame.
- **Verification:** `ViewscreenPassSchedulerTest`, `ViewscreenRenderPlanTest`, `ViewscreenPassTimingsTest`
  (voidcraft-client). Live: see *Honest gaps*.

## Context

The owner asked for the main viewscreen to be massive (Issue #290). Before any screen grew, a live
profile showed the pass it would feed was already too expensive. The coordinator ran the USS Cosco in a
real client under JFR (`verification/cosco-lag/`) with Mesa's software rasteriser:

- At the main bridge's Tactical console, 14% of render-thread samples were in
  `ViewscreenRenderTargets.finishFrame` → `ViewscreenWorldRenderer.render`, the nested
  `LevelRenderer.renderLevel`. That is Java time only; the GL work of drawing the ship's thousands of
  sections again is on top.
- 20 m from the screen, where a pass ran every third frame: 1.19 frames a second. At the console, inside
  16 m, where it ran every frame: 0.66.
- The owner's own laptop drops from 300 frames a second to 9 for about a second walking up to a station
  on the bridge, worse while the ship moves.

Issue #215's cadence tied the pass to the frame rate. At 300 frames a second a near screen was 300 world
renders a second, both pooled pictures could render in the same frame, and every pass left the hull
camera's frustum list in `LevelRenderer`, so the player's next frame re-applied its own
(`SecondaryPassVisibility` sets `prevCamRot` to NaN on exit) — and Valkyrien Skies rebuilds its ship
section list whenever the frustum is applied.

What the code shows about the suspects the owner's report raised:

- **Allocation on approach: no.** A slot's framebuffer is created the first time the slot is leased and
  kept until the level changes (`ViewscreenRenderTargets.Slot.ensureTarget`, `close()` only on a level
  change or disconnect). Walking up to a screen leases a slot; it does not allocate one. The harness now
  counts allocations so a live run can confirm it.
- **Re-rendering the world every frame near a screen: yes**, as above.
- **Extra chunk compilation for the camera's frustum: bounded, and independent of screen size.** The pass
  calls `LevelRenderer.compileChunks` with the hull camera, so it schedules asynchronous rebuilds of dirty
  sections in the player's visibility graph that fall in the camera's frustum — and, only under the
  "Chunk Builder: Nearby" option, rebuilds dirty sections within √768 ≈ 27.7 m of the *hull camera*
  synchronously (read from the 1.20.1 bytecode). The frustum is the camera's 70°×102° field, whatever the
  panel's size or the picture's resolution, so a bigger screen compiles nothing extra. What the pass costs
  in compilation scales with how often it runs, which D1 bounds.

Whether the viewscreen is the whole of the owner's hitch is not established by this record: the live
profile attributes 14% of render-thread samples to it on llvmpipe, and the owner's laptop has not been
profiled. D1 makes the pass bounded and measured, and gives the owner a switch to take it out of the
picture entirely.

## Decision D1 — The hull-camera pass runs at a bounded, adaptive rate, one pass a frame

`ViewscreenPassScheduler` (voidcraft-client, pure) decides when a leased picture is rendered:

- **A rate, not a cadence.** A picture whose panel is within 16 m refreshes at most 20 times a second; one
  beyond, at most 8, and only on every third frame as before. A new lease's first picture — a view change
  is a new lease, as is walking into range — is due at once, so the screen never shows a picture left by
  another lease.
- **One pass a frame.** Of the two pooled pictures, at most one renders in a frame: a new lease's first
  picture before anything, otherwise the more overdue (time since its last picture over its interval),
  and on a tie the one that did not render last. Two due pictures therefore alternate across frames.
- **Adaptive.** Each pass is timed with `System.nanoTime` from entering the pass to finishing its overlay
  (`ViewscreenPassTimings`, the last 512 passes). Every 20 passes, or every second once there are five,
  the scheduler takes their 95th percentile. Over 4 ms — a frame at 250 frames a second — it halves the
  rate; under 2 ms it doubles it back, to the full rate and no further. The rate never falls below 2
  pictures a second (near 20 → 10 → 5 → 2.5 → 2; distant 8 → 4 → 2). While it is halved, no two
  consecutive frames carry a pass. A pass that stays over budget takes the rate from full to the floor
  in about five seconds (`ViewscreenPassSchedulerTest.aSlowRateStillAdjusts`).
- **Logged.** On `voidcraft/viewscreen`, a change of rate and, every ten seconds while passes run, a
  summary: both rates and the last window's p50 and p95. `DEBUG`, or `INFO` with
  `-Dvoidcraft.bridgeDiagnostics=true`.
- **A switch.** `-Dvoidcraft.viewscreen.pass=off` turns the pass off at start-up: every panel shows its
  status field. It exists so a frame-time problem can be put on the viewscreen, or cleared of it, by
  comparing two runs.

The panel itself is drawn every frame at the ship's current pose; only the picture on it — and the
tactical overlay drawn into it with the picture's own pose (ADR-0066 D3) — changes at the pass rate. The
player's frustum is re-applied after a pass only: `SecondaryPassVisibility.enter`/`exit` run inside a
pass and nowhere else, so a frame without a pass leaves the player's frustum, and Valkyrien Skies' ship
section list for it, alone.

*Rejected:* restoring the player's frustum list instead of re-applying it. Valkyrien Skies keeps its own
per-ship section lists, built in the same `applyFrustum`, which a copy of vanilla's list would not restore;
reaching them would take Valkyrien Skies' implementation types, which ADR-0002 forbids.

*Rejected:* a frame-count cadence scaled by frame rate. It is the defect: the cost has to be bounded in
time, because frame rate is exactly what it takes away.

## Consequences

- A near picture is up to 50 ms old at the full rate, and up to 500 ms at the floor. A ship turning at
  speed shows its view update in steps at the floor rate; the panel itself moves smoothly with the ship.
- On a machine where one pass costs more than a frame (software rendering), the floor of 2 a second
  still means a pass on most frames at one or two frames a second; there the gain is one pass a frame
  instead of two, and every other frame without one while throttled. On a GPU at a high frame rate the
  gain is the difference between 300 passes a second and at most 20.
- The adaptive rate is per client, not per screen: two expensive screens halve each other's rate.

## Honest gaps

- **No live run.** No client was launched for this decision. The frame-time and pass-time percentiles
  before and after are to be recorded by the coordinator's live rig and
  `verification/issue-286-viewscreen/`.
- The pass is timed on the CPU. `GL11.glFinish` before and after a pass (the harness's `syncTiming`) folds
  the GPU's work in, at the cost of stalling; it is off in play.
