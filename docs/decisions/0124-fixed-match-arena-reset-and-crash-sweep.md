# ADR-0124: A fixed match arena in space, bow-to-bow spawns, bounds, a verified reset and a crash sweep

- **Status:** **Proposed**, 2026-10-13, for the owner to accept with the Issue #315 pull request. The owner ruled four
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
the background and, once loaded, fails the match by name if anything is there: an entity or another ship
(`ARENA_SPAWN_OCCUPIED`) or content that would be built into it (`ARENA_SPAWN_RESERVED`). A fixed arena has nowhere
else to go, so it never moves.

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
own `/vs teleport @v[id=N] x y z 0 <yaw> 0 0 0 0 0 0 0` command (`VsTestShipFixture.turn`), reached exactly as
`/vs delete` already is: by engine id from a suppressed permission-4 source. 2.4.11 publishes no rotation API, as it
publishes none for creation or deletion, and the command is what an operator would type. The step then waits until her
own frame's forward is within **5°** of the facing it was told, or fails the match. `SpawnOrientation` is the named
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
2. removes every loaded entity carrying the scoreboard tag `voidcraft.match.crew`, again every tick for **100 ticks**
   while the listed chunks' entities load;
3. waits, up to 400 ticks, for a listed ship it deleted and that the server had already discovered to be retired, then
   removes the `ship-<key>.dat` of every listed key no live ship holds, from every per-ship store
   (`VoidcraftBootstrap.PER_SHIP_STORES`); a key the server knows as a live ship is left alone and logged;
4. releases every listed chunk that is still forced;
5. logs one line: `match crash sweep: match N was left by the last server: deleted … ship(s) [engine ship …], released
   … forced chunk(s), removed … crew entities and … per-ship record file(s)`, or `nothing was left`, and empties the
   ledger; anything it could not delete is named (`MATCH_SHIP_UNDELETABLE`) and kept in the ledger for the next boot.

**Crew entities that load later.** Vanilla saves an entity in the chunk it stands in, and a dead match's crew stood
wherever their ship was, which may load only when someone goes near it. `MatchEntityGuard` (Fabric `ENTITY_LOAD`)
queues every entity that loads carrying `voidcraft.match.crew` and not the running match's own tag
(`voidcraft.match.<session>.<n>`, `MatchRuntime.crewTag()`) and discards it at the end of that tick. #336 tags its crew
with both.

### D6. The reset retries, waits for retirement, and verifies a clean arena

The reset gives everything back as ADR-0122 D6 did, then each tick asks the engine again to delete any ship the ledger
still lists (up to 3 times; one still there is `MATCH_SHIP_UNDELETABLE` and stays in the ledger), and removes every
`voidcraft.match.crew` entity.

A ship Voidcraft deleted, and that the engine confirms it holds nowhere (not in `getAllShips()`, loaded or not), is
retired at once rather than after the six-hour window (`VsShipAdapter.retireDeleted`,
`LifecycleReason.DELETED_THROUGH_ENGINE`): she still leaves the loaded set through `QUIESCING` and `SUSPENDED` as any
ship does, and the next sweep retires her, which is what makes every per-ship store prune her record. The window
exists because an unloaded ship may come back; a deleted one cannot.

Before `IDLE`, the reset asserts the arena is clean: no engine ship named for the match, no chunk it forced still
forced, no crew entity, and no per-ship record of any of its ships. It waits for that up to the reset watchdog (200
ticks); what is left is an `ARENA_NOT_CLEAN` problem, logged and shown by `/vcmatch status`, and the ledger is kept so a
crash still finds it. A clean reset logs `match N: reset verified clean` and empties the ledger.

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

*Filled from `scripts/arena-crash-recovery-smoke.sh`; see Verification.*

## Verification

*See the pull request; filled once the live run is recorded.*

## Alternatives considered

- **Turning the blueprint** (`Blueprint.turned`, as hangar craft and content vessels do). Rejected for a crewed hull:
  her bow would no longer be ship-local `+Z`, and the Helm and autopilot fly `+Z`.
- **An overworld arena**, recommended to the owner. The owner chose space; there is no ground to keep loaded and no
  pad to lay or clean up.
- **Keeping the volume force-loaded.** ADR-0097 measured forced chunks as most of a fleet's server tick; the per-ship
  residency already keeps exactly what each ship's physics needs, so a match keeps nothing of its own.
- **Scanning every entity every tick for stray crew.** The entity guard judges only an entity as it loads, and the
  sweep scans loaded entities once, at a reset or a boot.
