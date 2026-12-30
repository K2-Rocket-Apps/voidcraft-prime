# ADR-0097: A capital fleet keeps loaded only its ground, and holds her still while she is built

- **Status:** **Accepted**; Amendment 1 (2026-12-28: a busy server finishes the chunks a build waits on)
- **Decision date:** 2026-10-01
- **Owning issue:** #269 (the owner's request of 2026-10-01, task #54: "fleet mode with 8 takes a long time and
  shit, I need it fixed … also fix lag")
- **Amends:** [ADR-0069](0069-streamed-capital-hulls-and-the-cosco-size.md) (the streamed build) and
  [ADR-0058](0058-one-command-combat-scenarios.md) (what a scenario holds loaded).
- **Verification:**
  - `FleetCoscoIntegrationTest.eightCorvettesAreLaidUnderTheBuildLimit` (`./gradlew capitalScenarioTest`):
    eight corvettes round the Cosco with the build limit brought down to 200 once she is built. Every plate is
    laid under it, the arena is narrowed, and she is let go once whole.
  - `FleetScenarioIntegrationTest.youAgainstThreeCorvettes`: the Endeavour's fleet is narrowed too, and every
    pad it laid is still under a forced chunk.
  - `verification/fleet-cosco/capture.sh` with `FLEET_COSCO_COUNT=8`: the owner's run, live; its README has every
    run.

## Context

The owner ran `scenario fleet ship cosco 8` on their laptop. It failed at the fourth corvette:

> `FAILED at step corvette-4-assemble: Corvette 4: the test plate would sit outside the buildable height of
> minecraft:overworld (y 429, limits -64 to 319)`

The server then stayed 2–4 s behind, about every 18 s, for three hours, with only the Cosco and three corvettes
standing and nothing running.

### Why a plate stood at y 429

A corvette is laid level with the point of her skin that reaches farthest toward its station (task #39). The
fourth station is off her port quarter, where her highest point is the top of her port nacelle. She is 156
blocks tall and the survey keeps her top under the limit where she is built. So for that point to stand at
y 432 she must have moved after she was built.

The first live run of eight corvettes on this machine found how. Her blocks are streamed into her shipyard
section by section (ADR-0069), and she stands on her drydock the whole time with only part of her weight in
place. In one run of two she slid 22 m sideways and dropped 8 m mid-build; in the other she did not move. A
523 m hull that tips 20–30° raises a nacelle well over 100 m.

### Why it lagged

The first live run measured every server tick by phase and recorded the server with Java Flight Recorder.
While she stood staged with eight corvettes and nothing firing:

| Where the server thread's time went | Share |
|---|---|
| Vanilla chunk ticking (random ticks and spawning checks, per loaded chunk) | 39% |
| Valkyrien Skies' post-tick (a lookup for every loaded chunk) | 27% |
| Voidcraft's whole tick | 13% |

Both of the large costs scale with the number of loaded chunks, and the fleet's arena round the Cosco is 659 ×
920 blocks: 2,436 chunks force-loaded for the whole run, plus 700 for her shipyard and 49 for each corvette's.
On real terrain every one of them random-ticks its grass and leaves.

### Why setup takes minutes

The same run timed every scenario step. Setup took 178 s. All eight corvettes together took about 10 s; the rest
was the Cosco herself (her topology settling 84 s, her streamed fit 28 s, her plan 16 s, splitting her buses 13
s). Corvettes are not what makes the fleet slow.

## Decision

### D1. A capital hull is held still while she is built

`ScenarioStage.holdStill(ship, still)` holds a ship still in the physics engine or lets her go. The Fabric stage
reaches it through `ScenarioShipFactory`, and Valkyrien Skies' public `ServerShip.setStatic` does it
(`VsTestShipFixture.holdStill`).

- **When.** `ScenarioBuild.streamedShip` holds her from the tick she is assembled.
- **Until.** `CoscoSandbox`'s last build step, `cosco-let-go`, lets her go once she is whole, her topology has
  settled, her doors are set and her buses split. Her weight then stands over the pylons raised for it. The step
  then waits for her to come to rest (Issue #337, ADR-0110 D9): she must be seen to move, then stay under 1 cm/s
  and 0.0005 rad/s for three seconds, bounded at sixty seconds (it was ninety until `bed68e9`), after which the run
  goes on and says so. **A hull the drydock clamps hold (the Tempest) is not let go here at all** (Issue #340,
  ADR-0110 D9 as amended): she stays held, level, where her build left her, until the first thrust is published for
  her, and her pylons stop short of her plating. The Cosco is let go as before.
- **If the run stops first.** The run's resources let her go as it ends.

### D2. A corvette's plate is laid under the build limit

A corvette is laid on the mount of hers that reaches farthest toward its station *among those it can be laid
level with*: a mount whose plate, three cells under it, stands at least 16 cells under the build limit
(`FleetScenario.CORVETTE_HEADROOM`). A mount lower on the same side is as good a thing to lay a turret on. The
plate's height is also clamped under that limit, so a corvette is never refused for the world's height.

Every corvette's plate and the point it is laid on are written to the server log (`Corvette N laid at …`), which
is what a report like this one needs and did not have.

### D3. Once the ships stand, only their ground is kept loaded

`ScenarioBuild.keepGroundLoaded` runs once every ship of the fleet stands (and once the Cosco sandbox's drone
does). It releases the surveyed arena and force-loads only the ground the run laid for its ships to stand on:
every pad and drydock pylon, with a chunk each side.

- **What stays.** Round the Cosco with eight corvettes, 226 of the arena's 2,436 chunks: her pad, her six pylons
  and the eight corvette pads.
- **Why nothing else is needed.** Nothing in the fight reads the open ground between the ships. A weapon's
  trace and a round's flight read ship blocks only (`ShipBlockPort`). What must stay is what a ship rests on,
  or she falls when its chunk unloads. The rest loads as players go near it, as any world does.
- **Each ship's own shipyard** is narrowed the same way once discovery has authored her: from the ±48 blocks round
  her plate she was built in to the chunks her blocks stand in (`ScenarioBuild.keepOnlyHerExtent`).
- **The escape hatch.** `-Dvoidcraft.scenario.keepWholeArena=true` keeps the whole arena loaded, as before. It
  is for measuring the narrowing against the old behaviour, and for telling a ship that falls where the arena
  was released from one that falls for another reason.

### D4. The arena and her shipyard are loaded a strip a tick, in the background

`ServerLevel.setChunkForced` loads every chunk it adds on the server thread, inside the call. The survey forced
the whole arena in one tick, 2,436 chunks round the Cosco with eight corvettes, and that tick took 8 to 11 s on a
superflat world. On generated terrain it costs more, and the 60 s watchdog of a dedicated server is within reach.
Her streamed build forced her shipyard the same way, and that tick took 3.9 s.

Both now go through `ScenarioBuild.ChunkLoad`, which does this:
- It forces 32 chunks a tick (`CHUNKS_FORCED_PER_TICK`).
- It forces them with `ScenarioStage.forceLoadInBackground`. On Fabric this does what `setChunkForced` does except
  the load: the chunk joins the world's saved forced set and gets its FORCED ticket, exactly as before, and the
  chunk system loads it on its own threads and in the server's spare time.
- Once every strip is forced, it waits until `areaLoaded` says every chunk is there.

**Why a strip a tick.** Adding the tickets alone was not enough. In the first run with background loading, the
tick that added all 2,436 tickets at once still took 4.9 s. JFR put 87% of its samples in vanilla's
`DistanceManager.runAllUpdates`, scheduling every new chunk's load. That is about 2 ms of the server thread a
chunk, so 32 a tick keeps the tick near 64 ms.

**Nothing reads or writes a chunk before it is there.**
- The survey already judged an arena only once `areaLoaded`.
- Her build streams nothing into her shipyard until it has loaded, and she is held still (D1) from the moment
  she is assembled.

`release` is unchanged. The corvettes' small shipyards and the ground D3 re-forces are already loaded, so they
still force at once.

## Measurements

All on 2026-10-01, `verification/fleet-cosco/capture.sh` with `FLEET_COSCO_COUNT=8`, from a real development
client and its integrated server under Xvfb on the development VM (4 CPUs, 16 GB, the client given `-Xmx7G`). A
server tick's time is read from the server's own `tickTimes` every client tick, so every tick of the run is counted
in the phase it fell in.

**Before (render distance 24).**
- Setup took 178 s, and all 21 checks passed.
- She held level in this run, with her keel at y −56.
- While staged, ticks ran 32.4 ms median and 56.1 ms p95.
- In a second run of the same code she slid 22 m and dropped 8 m mid-build (D1).

**A/B at render distance 12** (an ordinary client's), both with D1 and D2, both 21/21:

| Phase | Whole arena (`keepWholeArena`) | Narrowed to the ground (D3) |
|---|---|---|
| Staged, median / p95 | 35.1 / 66.3 ms | 31.7 / 58.4 ms |
| Staged, ticks over 50 ms | 201 of 1,152 (17%) | 120 of 1,207 (10%) |
| Firing, median / p95 | 35.4 / 59.4 ms | 31.9 / 56.3 ms |
| Firing, ticks over 50 ms | 326 of 2,500 (13%) | 239 of 2,532 (9%) |
| Her keel | −59 → −56, on her pylons | −59 → −56, on her pylons |

The narrowing takes a tenth off the median and two-fifths of the ticks that overran the 50 ms budget. The arena in
this test is a superflat world, whose only random-ticking block is grass; on real terrain each released chunk
also stops ticking its leaves, vines and water, so the owner's world gains more than this.

**What is left** (the narrowed run, staged, JFR on the server thread):

| Where | Share |
|---|---|
| Vanilla chunk ticking: the player's own simulation range, and the shipyard chunks the ships' builds force-load | 40% |
| Valkyrien Skies' post-tick: one map lookup for every chunk holder the server has, each tick | 22% |
| Voidcraft's whole tick | 13% |

Both of the large rows still scale with loaded chunks. D3 therefore also narrows each ship's own shipyard
force-load, once discovery has authored her, from the ±48 blocks she was built in to the chunks her blocks stand
in: a corvette twenty blocks long held 49 chunks for it.

**Narrowing the shipyards measured nothing.** In a third run at render distance 12, with the ground and every
ship's shipyard narrowed (21/21), staged ticks ran 33.5 ms median and 64.7 ms p95, with 169 of 1,154 (15%) over
50 ms. Firing ticks ran 32.5 / 57.0 ms, with 272 of 2,611 (10%) over 50 ms. Run to run, that is no better than
the ground alone. The shipyard narrowing is kept because it holds no chunk a ship does not stand in, but it is
not claimed as a speed-up.

**One stall every run had.** Each of the five runs above stalled once, 8.2 to 10.8 s in a single tick, about
11 s into setup. The stall is the survey (D4).

**After D4** (render distance 12, ground narrowed, 21/21 each):

| Setup | Background, all at once | A strip a tick |
|---|---|---|
| Longest tick | 4.9 s (the survey's tickets) | 1.6 s (streaming her sections) |
| Next longest | 3.9 s (her shipyard, still synchronous) | 1.1 s |
| Seconds behind | 45.1 | 38.5 |
| Setup | 179 s | 169 s |

With a strip a tick, the survey took 14 s, her plan was ready 29 s into setup as before, and her shipyard loaded
in 4 s with no tick over a second. Staged ticks ran 32.5 ms median and 55.6 ms p95, with 107 of 1,185 (9%) over
50 ms. The ticks left over a second are her section stream (ADR-0069). Setup takes about as long as it did:
most of it is her own settle, which now reports what it waits for every ten seconds (`scenario status`).

## Consequences

- **The Endeavour's fleet** is narrowed too (it lays pads under every ship), and so is the Cosco sandbox.
- **A held ship ignores thrust.** Nothing flies her while she is built; she is let go before the player is put
  aboard.
- **Setup time is unchanged by this.** The corvettes were never the slow part; her own build is ADR-0069's,
  and ADR-0089 already moved the stalls out of it.

## Amendment 1 (2026-12-28): a busy server finishes what a build waits on

**What failed.** The far-ship gallery of 2026-12-28 (ADR-0182) built its fifth ship, a Tempest, in `voidcraft:space`
10 km from the only player, beside a standing Cosco, two Endeavours and a Tempest. Her plate was assembled and
discovered at once ("lifecycle ship 10 ACTIVE", "held still"), and then `uss-tempest-assemble` waited 600 ticks and
failed. The world's own save named the condition that never came true. At the autosave 22 s into the wait, only the
ten chunks under her plate had been saved as whole (`minecraft:full`). The other 218 of her 228 shipyard chunks were
saved once the failed build released them, at `structure_starts`, `biomes`, `carvers`, `initialize_light` and
`spawn`: started, never finished. The same step for the Tempest at 3 km, a few minutes earlier, loaded the same 228
chunks in one second. The survey just before the failure took 15 s where its earlier ones took one.
Each of the step's timeouts also read "engine ship N has not become an active Voidcraft ship", which hid a waiting
shipyard behind a ship that was already active.

**Why, measured (2026-12-29).** The first fix of this amendment (withdrawn, below) did not hold: the owner ran the
gallery again on the Overworld and the same fifth ship, a Tempest built right after the Cosco, failed the same way
("228 chunks forced, not all loaded yet"). The wait was then measured on a dedicated server with no window, in a
world of its own, with a probe that sampled the box once a second: each chunk's status, its ticket level, the chunk
priority sorter's queues, the light engine's queue, the worker pool, the main-thread queue, and every task the build
ran.

- Nothing was stuck. The light queue held no tasks, the sorter's worldgen and light queues and its mailbox were empty,
  every worker thread was parked idle (thread dumps), and all 228 chunks kept their forced tickets.
- What waited was the sorter's main-thread queue. A chunk's last steps (made whole, its block and entity ticking, its
  entities shown) run on the server thread, and the sorter hands that thread one chunk's step at a time, delivering
  the next only after the last has run, by way of a worker thread. Vanilla runs those steps between ticks, from
  `MinecraftServer.waitUntilNextTick`, only while `haveTime()` is true. Read from the 1.20.1 bytecode, that is
  `now < (mayHaveDelayedTasks ? delayedTasksMaxNextTickTime : nextTickTime)`, and `mayHaveDelayedTasks` turns false at
  the first poll that finds nothing. A server behind its schedule therefore runs tasks after a tick only until the
  first empty poll: one chunk's step, since the next is still on its way through the sorter.
- The server was behind its schedule throughout: 17 ticks a second over the 45 s of the slow wait, and
  "Can't keep up! ... 15012ms or 300 ticks behind" in the middle of it. Its periodic ticks of 0.5 to 0.7 s were not
  garbage collection (no pause in that window was over 40 ms).
- The measured result was 374 sorter pops in 780 ticks, about 9 chunk steps a second. The Tempest's 240-chunk arena
  took 45.5 s with no share at all and 29.5 s with the first share. Her shipyard took 2.6 s and 24.6 s, and at
  that rate a busier machine passes 600 ticks. The first share had the same fault as vanilla: it stopped at the first
  empty poll. It ran 16 to 55 tasks a second, 0.05 ms of its 4 ms a tick.
- A Cosco alone does not cause it: the Tempest built right after a Cosco and nothing else loaded her shipyard in
  0.3 s. What matters is a server that has fallen behind, which four or five standing ships and a loaded machine
  bring about.

**What changes.**
- `ScenarioStage.finishLoading` is `areaLoaded` for a rectangle a caller waits on. On Fabric it gives the level's own
  main-thread chunk queue (`ServerChunkCache.pollTask`, as vanilla runs it between ticks and inside any `getChunk`
  that has to wait) a share of 4 ms of the tick (`FabricScenarioStage.CHUNK_WORK_NANOS_PER_TICK`). Within the share it
  runs each step as it arrives and, when none has arrived yet, waits 50 µs and polls again (`ChunkWorkBudget`). It
  stops once the rectangle has loaded or the share is spent. Every caller in one tick shares those 4 ms, a task
  already started finishes, and none is started past the share. The wait is a spin (`Thread.onSpinWait`), because
  `LockSupport.parkNanos` below a millisecond sleeps a millisecond or more on Windows and would overrun the share.
- `ChunkLoad`, used by the survey, a streamed hull's shipyard and a ship copy's scan, and `fixedArena`'s spawns wait
  through `finishLoading`. `LedgeredStage` passes it on.
- A streamed ship's assembly step is judged by progress, as the steps after it are: it fails after
  `STREAMED_STALL_TICKS` (600) ticks in which she was not assembled, her construction was not admitted, no strip of
  her shipyard was forced and no more of it loaded (`ChunkLoad.progressed`, `ScenarioStage.loadedChunks`). A fixed
  600 ticks was a limit on work whose speed depends on the machine.
- Its failure names the first of its three conditions not met: no Voidcraft ship yet, the construction not
  admitted, or her shipyard not loaded, with "N of M chunks loaded" (`ScenarioBuild.assemblyWait`).

**Verified.**
- `ChunkWorkBudgetTest` (6) models the sorter with a step delivered 0.4 ms after the last. Four of its tests failed
  on the first share (it ran 1 step where 7 fit in the share, and it stopped waiting when nothing had arrived).
- `BackgroundLoadOnABusyServerTest` (6) adds a shipyard that loads a chunk every 50 ticks and takes 800 in all, which
  must build, and one that stops after 10 chunks, which must fail 600 ticks after the last one, saying
  "26 of 32 chunks loaded". Both failed on the fixed 600 ticks, and the shipyard that never loads now says
  "16 of 32".
- Live, on a headless dedicated server on Windows: the gallery's order of ships, ending with a Cosco and then a
  Tempest, on the same machine. With the new share the Tempest's arena loaded in 1.3 s, where it took 29.5 s with
  the first share and 45.5 s with none. Her shipyard loaded in 2.1 s, and the share ran 1,000 to 2,000 tasks a
  second for it. The ship stood 63 s after she was asked for, at 17 ticks a second.
- Not verified: the owner's machine, a Linux server, and a client online during the build.

**The first fix, withdrawn.** The amendment first gave the chunk queue 4 ms of each tick and stopped at the first empty
poll, on the inference (not measured then) that a busy server had no spare time at all. It stopped where vanilla does,
one step short, and the owner's run of 2026-12-28 on the Overworld failed as before. Its tests modelled a queue that
was always full, which is why they passed.

## Amendment 2 (2026-12-29) — a streamed hull's own shipyard is narrowed too

D3's `keepOnlyHerExtent` ran only for the arena's ground. A streamed hull's shipyard stayed force-loaded at the box her
build was planned in plus 16 blocks, as large as the plan allowed, long after she was built. Now the step that discovers
her components (`<name>-discovered`) narrows it to her own extent (`ChunkLoad.narrowTo`): the old tickets are released
and her own chunks forced again in rows of at most `CHUNKS_FORCED_PER_TICK`, all in that tick, so no call exceeds the
stage's per-call cap and no chunk of her is ever unforced in between. `-Dvoidcraft.scenario.keepWholeArena=true` keeps
the whole box as before. `CoscoBuildScenarioTest` checks every chunk of her extent is still forced and none of the ring
two chunks round it; `ScenarioChunkLoadTest` narrows a box to 594 chunks, more than one call may force, and checks all
594 are held and all released after. Measurements are in
[ADR-0030](0030-ship-shipyard-chunk-residency-keep-alive.md)'s fifth amendment.
