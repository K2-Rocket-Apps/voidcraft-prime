# ADR-0124: A fixed match arena in space, bow-to-bow spawns, bounds, a verified reset and a crash sweep

- **Status:** **Proposed**, 2026-10-13, for the owner to accept with the Issue #315 pull request. The owner ruled five
  choices in the Issue #315 session (see "Decision record"); the rest is this record's proposal.
- **Decision date:** 2026-10-13
- **Owning issue:** [#315](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/315), on the M1 critical path of
  roadmap #335.
- **Amends:** [ADR-0122](0122-production-match-runtime.md) D6 (the reset) and D7 (the arena's origin);
  [ADR-0030](0030-ship-shipyard-chunk-residency-keep-alive.md) and
  [ADR-0097](0097-capital-fleet-arenas-hold-their-ground-and-their-ship.md) for a match: a match keeps no arena chunk
  forced while it is fought.
- **Builds on:** [ADR-0120](0120-fleet-battle-alpha-match-model.md) D2, D3, D4 and D7,
  [ADR-0121](0121-authoritative-ship-combat-status.md), [ADR-0123](0123-match-sides-crew-gated-consoles-and-side-claims.md),
  [ADR-0111](0111-production-vessel-spawning-from-content.md) D2 (a hull in `voidcraft:space` needs no ground).

## Context

ADR-0122's match surveyed for an arena beside a configured origin at the start of every match, laid pads, built side A's
line facing south and side B's line 240 m south of it facing south as well, and held the ground forced. A server that
died mid-match left its ships (named `voidcraft-match-…`), the chunks it forced (vanilla saves them in
`ForcedChunksSavedData`) and, once #336 lands, its NPC crew saved in world chunks, with nothing to say they were a
match's: the staging run's record of them was in memory. The reset deleted each ship once, and a deleted ship stayed in
Voidcraft's directory as `SUSPENDED` for the adapter's six-hour retention window, so every per-ship store kept her
`ship-<key>.dat` until then.

## Decision record

The owner was asked on 2026-10-13, with the recommendation first, and chose:

| # | Question | Options offered | Chosen |
|---|---|---|---|
| 1 | Out of bounds (#311 left it open) | out after 10 s, back when she returns (rec.); destroyed after 10 s; warning only; out after 30 s | **Out after 10 s**, back when she returns |
| 2 | Spawn range (#323 not done) | 110 m (rec., inside the Endeavour's 128 m beam); 160 m; 240 m (today's) | **160 m** bow to bow |
| 3 | Where the arena is | an overworld region (rec.); a `voidcraft:space` region; a new dimension | **Space, with no pads: ships just spawn** |
| 4 | NPC crew cleanup (#336 not built) | a generic tag sweep, proved with a stand-in (rec.); leave it to #336 | **Generic tag sweep** |
| 5 | Save growth (16.5 MB a match, measured) | purge at the next boot (rec.); record and file upstream; purge and shrink loads | **Delete it**: "is there a way around it by deleting [something]; we can't have that every time" (D7 deletes it within a second of each reset) |

## Decision

### D1. One fixed arena, checked once

`MatchArena` is a box of play volume in one dimension, configured and never surveyed. By default it is in
`voidcraft:space`, centred at x = z = 40,000, y = 128, 513 × 257 × 513 blocks (half-extents 256, 128, 256), clear of the
default content pack's Cradle (x = 150,000) and belts (3.6 million metres out). Until the operator config (#324):
`-Dvoidcraft.match.arena=<ns:path>,x,y,z`, `-Dvoidcraft.match.arena.halfExtents=x,y,z` and
`-Dvoidcraft.match.arena.spawnGap=<m>`.

The runtime checks it once, on its first idle ticks after the crash sweep (D5), and refuses every `/vcmatch start` with
the reason until it passes: the dimension is loaded (`ARENA_DIMENSION_MISSING`); the volume is inside the build height
less 4 m (`ARENA_OUTSIDE_BUILD_HEIGHT`); it reaches no shipyard (`ARENA_IN_SHIPYARD`); no space content would be
realized inside it (`ARENA_HOLDS_CONTENT`, the same query a scenario survey makes); and every definition's ships fit
inside it, clear of the edge warning and of each other (`ARENA_TOO_SMALL`).

At each match, staging's first step (`ScenarioBuild.fixedArena`) force-loads each spawn's footprint plus 8 blocks in
the background (since Issue #473 one after the other and ring by ring, ADR-0122) and, once loaded, fails the match by name
if anything is there: an entity or another ship (`ARENA_SPAWN_OCCUPIED`) or content that would be built into it
(`ARENA_SPAWN_RESERVED`). A fixed arena has nowhere else to go, so it never moves. Since 2026-12-28 the failure also
says how to clear what stands there: `/voidcraftdev ship despawn <n>` for a ship `ship spawn` or `ship copy` built
(named `voidcraft-spawn-<n>-...`), and to fly or move anything else.

The warp scenarios (`scenario warp`, `transwarp`, `riptide`, and their `watch` forms) borrowed this step for their one
place in open space, and live on 2026-12-28 an Endeavour 2 spawned beside the player 3 s into `scenario warp` stood
inside its spawn's 8-block margin; once the scenario was stopped (the spawned ship rightly stayed) every later start
failed `ARENA_SPAWN_OCCUPIED`. Their place does not matter to them, only that it is open space, so they use
`ScenarioBuild.openSpaceArena` instead: the configured place, then the eight round it in a fixed order
(`openSpaceSpots`: +x, -x, +z, -z, then the diagonals), spaced twice the spawns' clear span plus 32 blocks, rounded to a
whole chunk (192 blocks for the Endeavour), so a ship as large as hers parked in one place is not in the next and no
chunk is forced for two places. Each place is judged as above, one spawn's chunks a tick; a refused place's chunks are
let go before the next is forced, and the run's site is the place taken, so her plate and everything read from her
frame follow it. Nothing in the way is moved or deleted. When all nine are taken the step fails naming what is in each
and how to clear it. A match keeps its one place and its refusal: its ledger, bounds and crash sweep are of that place
(`MatchArenaIntegrationTest.anOccupiedSpawnFailsTheMatchByName`; `WarpArenaSpotsTest`).

### D2. No pads: ships are built where they spawn

`voidcraft:space` has no gravity (ADR-0025 D9, measured in ADR-0111), so a hull is assembled from her plate where she
spawns and stays there; no pad or pylon is laid. Once every ship stands, staging releases the spawn chunks it forced
(`ScenarioBuild.releaseSpawns`): each ship keeps the chunks her own physics needs loaded (D4).

### D3. Bow-to-bow spawns through a named turn

`MatchSpawnLayout` places side A's bows south (`+Z`) and side B's north, slot `i` of A facing slot `i` of B, slots
80 blocks apart along x, every plate at the arena's centre height. The plates of a pair are set so the outer faces of
the two foremost blocks are exactly `spawnGap` (160 m) apart.

A hull is **never** turned by turning her blocks (`Blueprint.turned`): the Helm flies ship-local `+Z`
(`FlightController.FORWARD`), so a half-turned blueprint would fly backwards. Her whole frame is turned instead, while
she is still her 7 × 7 plate, before anything is committed to her (`ScenarioBuild.turn`), through Valkyrien Skies'
own `/vs teleport @v[id=N] x y z (0 <yaw> 0) (0 0 0) (0 0 0)` command (`VsTestShipFixture.turn`), reached as
`/vs delete` already is: by engine id from a suppressed permission-4 source. 2.4.11 publishes no rotation API, as it
publishes none for creation or deletion, and the command is what an operator would type. Two facts about the command
were found live and decide how it is sent: its angle and velocity triples parse only in parentheses (the first form
written, unparenthesised, never parsed and failed every match at staging), and it moves the ship to the dimension of
the command's *source*, so the source is put in the ship's own level (from a console source, a plate in
`voidcraft:space` was moved to the overworld and fell). The fixture then re-reads her rotation and reports the turn as
done only within 1° of the yaw and in her own dimension. The step then waits until her own frame's forward is within
**5°** of the facing it was told, or fails the match. `SpawnOrientation` is the named
ship-local → world conversion, and the one place a yaw is chosen (south 0°, east 90°, north 180°, west −90°).

### D4. Bounds and the out-of-bounds rule

Every tick of `COUNTDOWN` and `LIVE`, the runtime reads each match ship's plate centre in the world (at most four frame
reads) against the volume (`MatchBounds`):

- within **32 m** of a face: her crew, and only her crew, are told, and `ShipAlertKind.ARENA_BOUNDARY` is raised on her
  at CAUTION (a new kind, declared last so no existing kind's wire number moves);
- outside: her crew are told she has 10 s, and the alert is CRITICAL;
- outside for **10 s** (200 ticks): she counts as `MISSION_KILLED` in the match's standings ("outside the arena for
  more than 10 s"), and everyone is told she is out of the fight; her side's ADR-0120 D4 repair window opens as for any
  mission kill;
- back inside: she counts as whatever her own status is again, and the window closes if she was her side's last.

Her ADR-0121 combat record is never touched: the overlay is the match's reading of her, not a fact about her hull.

**Residency.** Nothing new holds her loaded: `VsShipAdapter` already tickets every shipyard chunk her blocks are in and
every world chunk under her bound stretched 3 s along her velocity (ADR-0030 as amended, `ShipPhysicsResidency`), up
to 4,096 world chunks per ship, refused (logged by name) and never truncated past it. That holds wherever she flies, in
the volume or out of it, so a ship at its edge keeps being integrated. The match itself holds no arena chunk forced once
staging ends; what it holds forced while it is fought is each ship's shipyard (`ScenarioBuild.ship`, narrowed to her
extent), measured below.

### D5. A durable ledger and the crash sweep

`MatchArenaLedger` writes `<world>/voidcraft/match/arena-ledger.properties` (atomically, a temporary file moved over
the old) the moment the match assembles a ship (her engine id), discovers her (her key) or forces a chunk, and crosses
each off as it is given back (`LedgeredStage`, the stage every match stages through). A clean reset empties it, so a
ledger found at boot is always a match that did not finish its reset.

On the first idle ticks of every server, before any match may start (`/vcmatch start` is refused while it runs), the
crash sweep:

1. deletes every engine ship the ledger lists and every engine ship named `voidcraft-match-…` (found even when the
   ledger is lost), each asked up to **3** times, one ask a tick;
2. removes every loaded entity carrying the scoreboard tag `voidcraft.match.crew`, again once a second for
   **100 ticks** while the listed chunks' entities load;
3. releases every listed chunk that is still forced;
4. records each deleted ship's shipyard claim for D7's purge;
5. logs one line: `match crash sweep: match N was left by the last server: deleted … ship(s) [engine ship …], released
   … forced chunk(s), removed … crew entities and … per-ship record file(s)`, or `nothing was left`, and empties the
   ledger; anything it could not delete is named (`MATCH_SHIP_UNDELETABLE`) and kept in the ledger for the next boot,
   and for the next match's reset, which asks again (the ledger read at boot is held in memory, so a match started
   after an unclean sweep writes it back with its own rather than over it).

**Per-ship records.** The composition root removes the `ship-<key>.dat` of every key the ledger lists from every
per-ship store (`VoidcraftBootstrap.PER_SHIP_STORES`) **before any store loads**: removed after a store had loaded it, a
store would keep the record in memory and write it back. A listed key names a ship the match built and the sweep is
about to delete; if the engine re-mints that key for another ship after the crash (ADR-0111 fact 5), the records under
it were the match ship's and are wrong for her too. One case is accepted rather than guarded: a listed ship the last
sweep could not delete has her records removed too, though she is still in the engine; she is a match ship the sweep
is about to try to delete again, and nothing in the ledger pairs a key with an engine id to tell her apart.

**Crew entities that load later.** Vanilla saves an entity in the chunk it stands in, and a dead match's crew stood
wherever their ship was, which may load only when someone goes near it. `MatchEntityGuard` (Fabric `ENTITY_LOAD`)
queues every entity that loads carrying `voidcraft.match.crew` and not the running match's own tag
(`voidcraft.match.<session>.<n>`, `MatchRuntime.crewTag()`) and discards it at the end of that tick. #336 tags its crew
with both.

### D6. The reset retries, waits for retirement, and verifies a clean arena

The reset gives everything back as ADR-0122 D6 did, then each tick asks the engine again to delete any ship the ledger
still lists (up to 3 times; one still there is `MATCH_SHIP_UNDELETABLE` and stays in the ledger). Once the ships are
gone, and then at most every 10 ticks, it removes every `voidcraft.match.crew` entity (a resetting match's own tag no
longer spares its crew from the entity guard either), and releases any listed chunk still forced.

A ship Voidcraft deleted, and that the engine confirms it holds nowhere (not in `getAllShips()`, loaded or not), is
retired at once rather than after the six-hour window (`VsShipAdapter.retireDeleted`,
`LifecycleReason.DELETED_THROUGH_ENGINE`): she still leaves the loaded set through `QUIESCING` and `SUSPENDED` as any
ship does, and the next sweep retires her, which is what makes every per-ship store prune her record. The window
exists because an unloaded ship may come back; a deleted one cannot.

Before `IDLE`, the reset asserts the arena is clean: no engine ship named for the match, no chunk it forced still
forced, no crew entity, and no per-ship record of any of its ships. It waits for that up to the reset watchdog (200
ticks); what is left is an `ARENA_NOT_CLEAN` problem, logged and shown by `/vcmatch status`, and the ledger is kept so a
crash still finds it. A clean reset logs `match N: reset verified clean` and empties the ledger.

### D7. Deleted ships' saved shipyards are purged

Valkyrien Skies gives every new ship a fresh shipyard claim (256 × 256 chunks, aligned to 256) and never reuses one,
so each ship a match deletes left her saved chunks in the dimension's region files for good: measured live, the save
grew **16.5 MB a match** (11.5 MB to 177 MB over ten), all of it in `dimensions/voidcraft/space/region`, about four
region files per deleted Endeavour. The owner asked for it to be deleted, not recorded.

So `LedgeredStage` reads each match ship's claim (`Ship.getChunkClaim()`, public in `core.api`) while the engine still
has her, and once she is deleted the ledger lists the claim to purge. At most once a second while idle, ended or
resetting, the runtime asks the stage to purge each listed claim (`ScenarioStage.purgeShipyard`, `FabricScenarioStage`):

- only a claim made of whole region files is touched (a file reaching outside it could hold another ship's or the
  world's chunks), and only the files inside it are deleted;
- while any chunk of those files is held at any load level, it waits (`WAITING`) and is tried again;
- otherwise it flushes the chunk storage's pending writes, then on the storage's own file thread (the only thread that
  touches its cache of open region files, reached through `IOWorker.submitTask`) closes each cached file of the claim,
  drops its blending cache entry and deletes it.

- a claim the engine holds for a live ship is never purged (Valkyrien Skies saves its claim allocator only with the
  world, so after a crash a listed claim could in principle be handed out again);
- the region files are named by floor division on both axes and each is checked to lie inside the claim before
  anything is deleted (a shipyard's x is negative on every server; a truncating division named the next claim's first
  region, which the review found and `ShipyardPurgeRegionsTest` now pins).

Each purge blocks the server thread for one `flushWorker()` of the dimension's chunk storage (every dirty region file
of the level, not only the claim's) and one task on its file worker; the 22 measured live purges did not show in the
tick numbers, but the cost is the flush's, not bounded by this record. To avoid competing with ship assembly or
interrupting combat, pending claims remain in the ledger during staging, countdown and live play; the first
eligible maintenance ticks resume the purge.

The claims stay in the ledger across a clean reset and a restart until each is purged, so a crash before a purge is
finished at the next boot. Only the `region` folder is purged; a shipyard's `entities` and `poi` files were measured at
0 bytes. The accessors are in `voidcraft-adapter-fabric` (`ChunkStorageAccessor`, `IOWorkerAccessor`,
`RegionFileStorageAccessor`, `ChunkMapInvoker`); no Valkyrien Skies type leaves `voidcraft-adapter-vs`.

## Consequences

- A match needs no player near it to stage, and its arena is the same every time, so #473 can pre-build or reuse hulls
  at known places.
- `/vcmatch status` gains the arena and whether it is ready, the crash sweep's summary, the engine's ship count and how
  many are named `voidcraft-match-*`, the crew entity count, the ledger, the crew tag, and each ship's zone, depth and
  position.
- #336 tags each crew member `voidcraft.match.crew` and `MatchRuntime.crewTag()`; nothing else is needed for reset and
  crash cleanup.
- #324 replaces the three system properties.
- `match-loop-smoke.sh` now stages in `voidcraft:space` (the default arena).

## Measured cost and save growth

All on the development container (Linux, OpenJDK 17, a shared 4-core cloud VM, headless), with
`scripts/arena-crash-recovery-smoke.sh`; `verification/issue-315-arena/` holds the judge's lines. Not the reference
server's: #326 and #473 own those.

| What | Measured |
|---|---|
| Whole server tick, a live 1-a-side match, 40 s, nobody flying | p50 **10.34 ms**, p95 **17.64 ms**, max 43.38 ms, 0 ticks over 50 ms (800 samples) |
| Chunks forced while it is fought | **16**: each Endeavour's shipyard extent, 8 apiece; no arena chunk |
| Chunks loaded in `voidcraft:space` | 5,768, held by the two ships' own residency tickets (ADR-0030) |
| Spawn chunks forced during staging, then released | 40 |
| Save growth per match, before D7 | **16.5 MB** (11.5 MB to 177 MB over ten matches), all in `dimensions/voidcraft/space/region` |
| Save growth per match, with D7 | match 1: 3.05 MB (the arena's world chunks, saved once); then 8,354 B, 38 B, and 8 to -3 B a match (`7,656,883` bytes after ten); 22 shipyards purged, 173 MB |
| Staging per match (two Endeavours) | 7 to 8 s, the turn included |

**The bound.** With D7, a match leaves the save the size it found it, give or take a few bytes of world metadata,
once its deleted ships' unloaded shipyards are purged (within about a second of the reset here). The only lasting
growth is the arena's own world chunks, written the first time a match loads them (3 MB here) and rewritten in place
after that. A purge that waits (a chunk still loaded) is retried during eligible maintenance ticks and remains
durably queued across matches and restarts.

## Verification

- `./gradlew build`, with:
  - `MatchArenaIntegrationTest` (9): every slot's spawns bow to bow (forwards opposed within 5°, each bow at the other,
    the bow faces exactly 160 m apart, both well inside the volume, side B turned by the stage, no pad); a ship warned
    near the edge (her crew only, a CAUTION `ARENA_BOUNDARY` alert, still ACTIVE and her pose updating every tick),
    told she left, counted out after 10 s, back in the fight on her return, and her side's DEFEAT when kept out past
    the repair window, her own status untouched; ten consecutive matches each leaving 0 ships, 0 forced chunks, 0 crew
    stand-ins, 0 per-ship records of any ship ever built, an empty ledger and every shipyard purged; a deletion the
    engine refuses once (retried and answered) and one it always refuses (named, kept in the ledger, swept at the next
    boot); the crash sweep after a server killed mid-match (two ships a side, two crew stand-ins, nobody else's
    entity touched, the four shipyards purged, the next match clean); what an unclean sweep keeps surviving the next
    match and its reset removing it; the sweep finding a match's ships by name when the ledger is lost; an arena
    refused for content, for size and for build height; an occupied spawn failing the match by name.
  - `MatchArenaLayoutTest` (4): the named turn against the rotation for every facing; the layout's 160 m and opposed
    forwards for one and two a side; the bounds' zones and grace; the ledger's file round trip and an unreadable one
    set aside.
  - The #313 and #314 match tests, unchanged in what they prove, over the fixed arena.
- `scripts/arena-crash-recovery-smoke.sh` (live, a dedicated server, no client): `crash` and `recover` 30/30, `fly`
  12/12. See `verification/issue-315-arena/README.md`.
- Review: one independent review by a separate agent context of the same model family (not cross-model; the owner did
  not ask for one), briefed on lifecycle and fault paths, the adapter change and the `/vs teleport` command, geometry,
  the Fabric pieces, the tests and the smoke. Its first pass found one blocker, four majors and six minors, all fixed and re-run:
  the turn command's syntax and dimension (blocker; also found by the first live run); a crash sweep's leftovers
  erased by the next match's ledger; record files deleted under stores that had loaded them (now removed before any
  store loads); the judge reading the wrong sweep line; the script's ship regexes; per-tick world scans during the
  reset and the sweep; crew loading during a reset not removed; the sweep able to delete an undeletable ship's records;
  a ledger write failure escaping the reset; leftover chunks never retried. The live runs then found two more, also
  fixed: the save growth (D7, which the owner asked to delete rather than record) and the unload queue rewriting a
  purged file. A second pass by the same reviewer over the fixes and D7 confirmed nine of the eleven fixed and found
  two majors in D7 (the truncating x division naming the next claim's region; the blending cache removed without its
  monitor) and three minors (a ledger write that could throw from the purge into the tick; a re-issued claim; the
  flush's cost), all fixed or recorded above; one original finding (a still-present ship's records) is recorded as
  accepted.

## Not established

- NPC crew: #336 is not built; armour stands carry its tags.
- A client's view of the arena, the turn or the bounds alerts (the runs are headless; the alerts are proved in
  process).
- The bounds rule ending a match live: headless, ADR-0120 D4 rule 6 abandons a match 60 s after it goes live, before a
  60 s repair window can run out; the live run proves the ship counted out and her side's window open, and
  `MatchArenaIntegrationTest` the DEFEAT.
- The reference server's numbers, and an alpha roster of two a side live (staged in process).

## Alternatives considered

- **Turning the blueprint** (`Blueprint.turned`, as hangar craft and content vessels do). Rejected for a crewed hull:
  her bow would no longer be ship-local `+Z`, and the Helm and autopilot fly `+Z`.
- **An overworld arena**, recommended to the owner. The owner chose space; there is no ground to keep loaded and no
  pad to lay or clean up.
- **Keeping the volume force-loaded.** ADR-0097 measured forced chunks as most of a fleet's server tick; the per-ship
  residency already keeps exactly what each ship's physics needs, so a match keeps nothing of its own.
- **Scanning every entity every tick for stray crew.** The entity guard judges only an entity as it loads, and the
  sweep scans loaded entities once, at a reset or a boot.
