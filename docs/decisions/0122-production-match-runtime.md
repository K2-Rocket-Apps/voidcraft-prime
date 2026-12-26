# ADR-0122: The production match runtime

- **Status:** **Proposed**, 2026-10-13, for the owner to accept with the Issue #313 pull request. It fixes no choice
  ADR-0120 left to the owner; it records how #313 implements ADR-0120 and the defaults ADR-0120 left to #313 (the
  60 s abandonment window, the operator command's name and permission node) and those it had to add (the countdown,
  each state's watchdog, the arena's origin, the slot layout, the default pairings).
- **Decision date:** 2026-10-13
- **Owning issue:** [#313](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/313), on the M1 critical path of
  roadmap #335.
- **Builds on:** [ADR-0120](0120-fleet-battle-alpha-match-model.md) D1 to D8 (the match model),
  [ADR-0121](0121-authoritative-ship-combat-status.md) D1 and D8 (the ship status and its listener),
  [ADR-0058](0058-one-command-combat-scenarios.md) (the scenario framework it reuses),
  [ADR-0059](0059-developer-simulation-timescale.md) (Voidcraft ticks).
- **Consumed by:** #314 (sides), #315 (arena and reset), #316 (crew), #318 (player lifecycle), #319 (results),
  #322 (queue).

## Context

Every way to stage a fight was developer tooling. `ScenarioManager`, `ShipSpawnService`, `HangarService` and the
picker were composed only inside `VoidcraftBootstrap`'s `-Dvoidcraft.devCommands` block, whose own log line says never
to set it where players other than developers can reach. A run that ended kept its battlefield until somebody typed
`scenario stop`; the fleet waited for a manual `fleet start`; a run continued to its 15-minute UNDECIDED whoever had
left; and a run answered to the one player who started it: announcements to them alone, Creative for them alone,
claims naming them alone, an arena guard for them alone. A public server cannot be babysat like that.

## Decision

### D1. One production runtime, one match

`MatchRuntime` (`dev.voidcraft.bootstrap.match`) owns at most one match per server process (ADR-0120 D7). It is
composed in production, outside the developer block, and ticked in P3 after the station drain, where a scenario is.
Idle, its tick is one field read. Its states are explicit and every transition is logged on `voidcraft-match`:

`IDLE -> STAGING -> COUNTDOWN -> LIVE -> ENDED -> RESETTING -> IDLE`

Every state but `IDLE` has a watchdog, counted in Voidcraft ticks:

| State | Length | Watchdog |
|---|---|---|
| `STAGING` | until every ship stands | each step's own (as ADR-0058), and **3,600 ticks** (3 min, twice D6's 90 s setup target) in all |
| `COUNTDOWN` | **200 ticks** (10 s) | its length + 200 |
| `LIVE` | until D4 decides it | the time limit + the repair window + 200 |
| `ENDED` | **600 ticks** (30 s of results, ADR-0120 D6) | its length |
| `RESETTING` | until no match ship is still loaded in the directory | **200 ticks**; then `IDLE` anyway, with what is left recorded |

### D2. Composition outside dev gating

The scenario building blocks a match needs are composed in production: `ScenarioSystems` (the production systems a
scripted run acts through), the `FabricScenarioStage` (survey, force-loads, pads, plate creation and deletion through the
supported assembler workflow `VesselRuntime` already uses in production), and the scenario damage ledger's commit
observer, which is empty unless something watches a ship. `ScenarioRun`, `ScenarioContext` and the sandbox's Endeavour
and Strake builds are made public, the builds taking a slot's offset and label prefix. `ScenarioManager`, the scenario
catalogue, `HangarService`, `ShipSpawnService`, the picker and every `/voidcraftdev` command stay behind the flag,
unchanged.

A match's staging is a `ScenarioRun`, so it inherits the per-step watchdogs and `ScenarioResources`' newest-first
release. Unlike a developer scenario it finishes at most one staging step a tick
(`ScenarioDefinition.oneStagingStepPerTick`), so a survey, a pad, a plate and a hull never share a tick, and it puts a hull
in over several ticks (`ScenarioDefinition.hullBlocksPerTick`; see Measured cost for both). Its runs are numbered from
**4,000,000**, clear of scenario runs, spawns (500,000) and hangar runs, shells and captures (1,000,000 to 3,000,000),
whose plan ids are all `ScenarioBuild.PLAN_ID` less their run number.

### D3. The match definition is data

`MatchDefinition` is a record: two sides, each a list of 1 or 2 hulls (the same count on both, ADR-0120 D2), the
outcome rule by name, the countdown, the time limit, the repair window, the results hold, the abandonment window and the
two watchdogs. The first definition is `alphaFleetBattle(n)`: one ship a side is a mirror of Endeavours, two a side is
an Endeavour and a USS Strake each (the ADR-0120 D3 roster; #323 decides the pairings). Each hull offers its 8 crew
consoles as seats (D2). The runtime reads nothing about a match that is not in the record, so a second definition is a
second value, not new code.

### D4. Outcome

`MatchOutcomeRule` is ADR-0120 D4 as a function of each ship's ADR-0121 status and the tick: a side with no operational
ship opens a **60 s** repair window that a ship's return closes; the window running out or every ship of the side
`DESTROYED` puts the side out; one side out is VICTORY for the other and DEFEAT for it; both out on one tick, or the
time limit with both in, is a DRAW. A ship whose hull is gone counts as `DESTROYED`. Each match ship is given a fresh
combat record (`ShipCombatStatusSystem.reset`) as the match goes live. The runtime listens to
`ShipCombatStatusSystem`'s changes and announces each ship going out of or back into the fight; it evaluates the rule
every live tick over at most four ships, a lookup each, and scans none.

D4 rule 6 is taken as written: a live match with **no participant connected for 60 s** ends **ABANDONED**, with no
winner, and resets. A match started with no participant at all (from the console of an empty server) is therefore
abandoned 60 s after it goes live, unless its time limit falls first.

### D5. Participants, not the starter

A match's participants are a list fixed at its start: every player connected when `/vcmatch start` is typed, until the
queue (#322) chooses them. Its staging run's request names **no** player, so the scenario framework secures no observer,
moves no camera and guards no arena for anyone. Instead:

- every announcement, staging's beats included (`ScenarioContext.audience`), goes to each participant and once to the
  log;
- each participant is put in **Adventure** for the match (ADR-0120 D8), at the start or on the first tick they are
  connected, and given their own mode back at the reset. **Nobody is put in Creative**: the participant port refuses
  Creative outright. Adventure is also the per-participant guard: a participant cannot break or place blocks, and
  consoles still work;
- one who disconnects is given their own mode back before they are saved, and put in Adventure again if they rejoin
  while the match holds them;
- vanilla's autosave can still save a connected participant in Adventure, so each participant's own mode is written
  to `<world>/voidcraft/match/held-game-modes.properties` (atomically, as it is taken and given back). A server that
  dies mid-match leaves the file; the next server gives each player listed there their own mode back when they next
  join.

The runtime grants no damage claims. Unclaimed ships are open by default (`-Dvoidcraft.damage.unclaimed`), and match
claims derived from sides are #314's. The reset still revokes the match's claim scope, so a claim #314 files under it
is given back.

*Amended by [ADR-0123](0123-match-sides-crew-gated-consoles-and-side-claims.md) (Issue #314).* The runtime now puts
each ship on her side and each participant aboard one ship in `MatchSideRegistry`. A match ship's side is her claim,
so she is no longer an unclaimed ship. The reset clears the registry before it deletes a ship.

### D6. Automatic reset

`ENDED` holds the result for 30 s; then, and on any failure or abort, the reset gives back everything at once, each
part guarded so one failure does not stop the rest: the staging run is cancelled, its crews' seats closed, its claim
scope revoked, its resources released newest first (ships deleted, pads removed, force-loads released), and the
participants' game modes given back. It then waits until no match ship is still loaded in Voidcraft's directory and
returns to `IDLE` without operator input. The stage has already verified each deletion with the engine; the wait is
for the directory, and it does not wait for `RETIRED`, because Valkyrien Skies publishes no disassembly event: a
deleted ship leaves the loaded set as `SUSPENDED` and is retired only after the adapter's six-hour retention window.
The first live run waited for `RETIRED` and reported both ships of each match as left over after 200 ticks, which is
how this was found; the fake adapter retires a deleted ship at once and had hidden it. Until #315's fixed arena and crash sweep land it is the existing survey and cleanup, so a
server that dies mid-match leaves that match's arena as a scenario's would be left.

### D7. Operator surface

`/vcmatch start [1|2] [seconds]`, `/vcmatch abort`, `/vcmatch status` (`MatchCommands`). It is not under
`/voidcraftdev`, needs no developer flag, and is gated by its own node, **`voidcraft.match.operator`**. No permissions
API is composed, so the node resolves to vanilla operator level **3** (the level of `/ban` and `/op`; the developer suite
is 4); `-Dvoidcraft.match.permissionLevel=<3-4>` changes it. A time limit is 10 to 3,600 s. `abort` always reaches
`IDLE`: from `RESETTING` at once, from any other state through a reset. The fuller admin surface is #324.

The arena is searched for beside `-Dvoidcraft.match.arena=<namespace:path>,<x>,<y>,<z>`, by default the overworld at
x = z = 2048, by the existing survey. Side A's line stands at the arena origin and side B's **240** blocks south of it,
slots **80** blocks apart. #315 replaces all of this.

*Amended by [ADR-0124](0124-fixed-match-arena-reset-and-crash-sweep.md) (Issue #315).* The arena is fixed, in
`voidcraft:space` by default, checked once at boot and never surveyed; ships spawn with no pad, bow to bow 160 m apart;
the reset retries deletions, removes crew entities and verifies a clean arena before `IDLE`; and a crash sweep removes
what a server killed mid-match left before the next match may start.

### D8. Fault isolation

A step that throws or waits past its watchdog fails the staging run, and a failed run fails the match. A state that
outlives its own watchdog fails the match. An exception anywhere in the runtime's tick is caught there and fails the
match. A failed match is logged with its cause and moves to `RESETTING`; an exception during the reset ends it in
`IDLE` with the problem recorded for `/vcmatch status`. Nothing propagates into the server tick, and a match is never
left half-alive: either it holds its state, or it has given everything back. This extends `ScenarioManager.tick`'s
pattern; whole-tick containment is #329.

### D9. One battlefield per server

When the developer suite is composed, a match, a developer scenario and a spawned ship refuse to start while either
of the others holds the server, whichever started first (`MatchRuntime.exclusiveWith`, `ScenarioManager.exclusiveWith`,
`ShipSpawnService.exclusiveWith`). They share one stage and its force-load budget, and ADR-0120 D7's one match per
server is meant as one battlefield per server.

## Consequences

- A public server can run matches with the developer flag off. The developer scenarios are unchanged behind it.
- The scenario stage's Fabric hooks (the observer guard, a leaving observer's camera) are registered on every server.
  They do nothing unless a scenario secures an observer, which only the developer suite does.
- #314 assigns players and NPCs to sides and files match claims under the match's scope; #315 replaces the survey with
  a fixed arena and adds a crash sweep; #316 and #336 seat crew at the 8 consoles each hull offers; #318 spawns
  participants aboard and owns their kit and inventory; #319 turns `MatchResult` into a record and a screen; #322
  calls `start` with the queue's participants.

## Measured cost

All on this session's container (Linux, OpenJDK 17, a shared cloud VM), not the reference server.

**Idle.** `MatchRuntimeIdleCostTest`: 200,000 calls of `MatchRuntime.tick` with no match, after a 50,000-call warm-up:
mean 38.8 ns, p50 28 ns, p99 79 ns, max 57 µs. Budget: 0.1 ms. The test asserts mean and p99 under 0.1 ms. This times
the runtime's own tick; it does not time the scenario stage's Fabric hooks or the scenario damage ledger's commit
observer, which D2 composes in production and which do nothing unless a run guards, observes or watches.

**Staging, in process.** `MatchRuntimeIntegrationTest` (fake adapter, two Endeavours): worst harness tick while
staging 70.4 ms.

**Staging, live.** `scripts/match-loop-smoke.sh`, one Endeavour a side, flat overworld, the whole server tick from its
start to the end of Voidcraft's end-of-tick work (`MatchRuntime.recordWholeTick`, fed by the composition root):

| Run | What it staged in one tick | Worst staging tick |
|---|---|---|
| 1 (as first written) | up to 16 steps a tick, as a developer scenario does | **1,254 ms** and 980 ms (matches 1, 2) |
| 2 (one staging step a tick, D2) | each pad, plate, blueprint commit on its own tick | 853 ms; **1,516 ms**, a tick that entered a Valkyrien Skies plate assembly |
| 3 (the same) | the same | 977 ms (no assembly in it) and 837 ms (an assembly) |

The first live run broke #313's budget of 1,000 ms for every staging tick: a survey, a pad, a plate and a
2,362-block blueprint commit could all finish in one tick. ADR-0058's runs finish up to 16 steps a tick; a match's
staging run now finishes at most one staging step a tick (`ScenarioDefinition.oneStagingStepPerTick`, which the
developer scenarios leave off). After that, the worst tick Voidcraft schedules was 977 ms. The ticks that still
exceed the budget enter `ScenarioBuild.ship`'s assemble step: one call into Valkyrien Skies' own assembler (the
supported assembler-item workflow; 2.4.11 publishes no ship-creation API), measured at 297 to 1,477 ms for that step's
own work across the four live hulls, which Voidcraft cannot split across ticks. The issue's own baseline for today's
small scenarios (232 to 979 ms) is the same path.

**The staging budget is therefore not met on this container**, and 977 ms leaves no headroom. The smoke asserts the
budget for the ticks Voidcraft schedules and prints the assembly ticks as NOTE lines.
[#473](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/473), filed with this record, owns the rest: measure
it on the reference server, and pre-build or reuse hulls (#315's fixed arena) so no match pays the assembler during
staging. Setup took 8 to 11 s per match for two Endeavours, inside ADR-0120 D6's 90 s.

**2026-12-22, Issue #473.** The long ticks that entered no assembly were the chunks of a ship's shipyard, taken on in the
tick after she was assembled, and let go of in one tick 100 ticks after the last match's ships were deleted, which was
often the next match's staging. Both now happen in steps ([ADR-0030](0030-ship-shipyard-chunk-residency-keep-alive.md)'s
fourth amendment, with the measurements). The staging line now names its worst tick: the tick number, the step, the
server thread's processor time and the time spent collecting garbage. The runtime also measures every tick from a reset
to the next match, or for 600 ticks when none follows, in a line of the same form, and the smoke holds those to 1,000 ms
too. `/vcmatch status` shows both lines.

CI then still failed one check: the tick that committed the first Endeavour's 2,388 blocks in one plan took 1,468 ms. On a
slow machine her first discovery, the tick after, was as long, and so was the tick that forced the arena's chunks, 1,472
of them. A match's staging therefore spreads its work further:

- A hull goes in at 256 blocks a tick (`MatchRuntime.HULL_BLOCKS_PER_TICK`), through the streamed build capital hulls use:
  a chunk that is not there yet is waited for, and the half-built ship is held still with her air held back until every
  component is found. Discovery then has a tick's blocks to look at, not a hull's. An Endeavour takes 10 ticks, a Strake
  about 40. Other scenarios and `ship spawn` still commit such a hull whole, because what their tests and players see
  would change.
- A ship that is deleted while she is built fails the match in the next tick, by name. The directory holds her as
  suspended, as it does a ship that only unloaded, so the build steps ask the physics engine whether it still has her. A
  ship that only unloaded is waited for.
- Each spawn's chunks come in ring by ring, about 160 a tick (`ChunkApproach`), and are forced once they are there.
- A ship's shipyard is forced in a tick that puts no block in. It was forced in the tick that found her, or the one after,
  when every system meets her for the first time.
- A plate, a turn or a hull does not begin in the tick after one of 250 ms or more, for at most four ticks, so that no two
  long ones add up. Nothing between a finished hull and the engineer who caps her warp cores waits: they would overheat.

`MatchHullInStepsIntegrationTest` and `MatchStagingPaceIntegrationTest` hold these, in blocks, chunks and steps a tick.

Measured with `scripts/match-loop-smoke.sh`, one Endeavour a side. The slow runs hold the server to two processors that
other work keeps busy, so that its assembly tick takes about what it takes in CI (a median of 1,088 ms, and 469 to
2,464 ms, over the 16 runs that failed). Each row is one run, each cell match 1 / match 2, in ms of wall time.

| Run | Plate assembly tick | Worst staging tick without one | Worst tick after the reset | Worst LIVE tick | Checks |
|---|---|---|---|---|---|
| Before, unslowed | 694 / 317 | 902 / 309 | 91 / 61 | 102 / 84 | 41/41 |
| Before, slow 1 | 1,775 / 1,590 | **1,554** / 897 | 238 / 641 | 159 / 443 | 40/41 |
| Before, slow 2 | 1,304 / 1,143 | **1,559** / **1,203** | 157 / **1,573** | 101 / 569 | 38/41 |
| Before, slow 3 | 1,573 / 985 | **1,479** / 627 | 165 / 658 | 169 / 420 | 40/41 |
| Before, slow 4 | 1,393 / 1,466 | **1,533** / 719 | 310 / 435 | 135 / 597 | 40/41 |
| After, unslowed | 211 / 356 | 209 / 125 | 78 / 60 | 155 / 73 | 41/41 |
| After, slow 1 | 1,342 / 757 | 627 / 702 | 224 / 184 | 394 / 387 | 41/41 |
| After, slow 2 | 890 / 459 | 539 / 503 | 246 / 122 | 413 / 280 | 41/41 |
| After, slow 3 | 1,062 / 404 | 431 / 509 | 119 / 137 | 302 / 333 | 41/41 |

"Before" is the first version of ADR-0030's fourth amendment, with hulls committed whole. In the slow runs the thread spends
most of the worst staging tick waiting for a processor or for garbage collection: after the change its own processor time
in it is 7 to 192 ms.

Two things to know. The slowest run of all, with an assembly tick of 2,051 ms, was made before the shipyard had a tick of
its own and had one staging tick of 1,170 ms, two after that assembly; no run of the final code was that slow. And on a slow
machine the ships' margins now widen during the first half of the fight, not while they are staged, a ring of 136 to 184
chunks in one tick each. So the first match's LIVE ticks have a p99 of 180 to 218 ms there where it was 81 to 112 ms; the
second's, where the last match's chunks used to be saved, one of 162 to 247 ms where it was 309 to 346 ms. On an unslowed
machine all of them are 58 to 63 ms.

The assembly tick is still one engine call and is still only reported.
[#473](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/473) stays open for it, and for the numbers on the
reference server.

## Verification

- `./gradlew build`, with:
  - `MatchOutcomeRuleTest` (9): the rule as a pure function: the window opens, closes on repair and runs out; all
    destroyed is out at once; both out on one tick and the time limit are draws; going out on the limit tick loses.
  - `MatchRuntimeIntegrationTest` (4): no dev flag; three matches in one process (VICTORY by the repair window, DEFEAT by
    destruction, a 10 s time-limit DRAW), each reset with nothing left (ships, force-loads, pads, pad blocks, crew,
    claims, watches, held modes, every seat its setup engineers opened) and announcements reaching both participants;
    abandonment after 60 s with nobody connected; a participant in Creative held in Adventure and given Creative back,
    and one offline at the start held the tick they connect; a match and a developer scenario refusing each other.
  - `MatchRuntimeFaultTest` (5): a throwing step, a step stalled past its 60-tick watchdog, a staging past the match's
    watchdog, an exception in the live tick (the server ticks on and the next match starts), and a ship lost during
    the countdown (a plain failure, not a caught exception).
  - `MatchRuntimeAbortTest` (4): abort from IDLE, STAGING, COUNTDOWN, LIVE, ENDED and RESETTING, each reaching IDLE
    with nothing left.
  - `MatchRuntimeIdleCostTest` (1) and `MatchCommandsTest` (3): the idle budget; `/vcmatch` parses at level 3, is
    refused at 2, is not the developer suite, and the level cannot be set below 3.
  - `ScenarioFrameworkTest`, the dogfight, ambush, damage-control, fleet, sandbox and spawn tests, unchanged and
    passing.
- `scripts/match-loop-smoke.sh` on a dedicated server with no developer flag: 31/31 (two matches, each STAGING to IDLE
  on its own, a time-limit DRAW each, no reset problem, no ship active, `forceload query` back to its baseline, every
  Voidcraft-scheduled staging tick under 1,000 ms, a clean stop). Its first runs failed two ways, both fixed: the reset
  waited for `RETIRED` (D6), and a staging tick reached 1,254 ms (Measured cost).
- Not run: any client. A participant's game mode, announcements and rejoin on a real client are proved only in
  process (`FakeMatchParticipants`); `FabricMatchParticipants`' persisted modes and offline restore are not exercised
  by a test. VICTORY and DEFEAT live need a fight, which needs #316 and #317.
- Review: one independent review by a separate agent context of the same model family (not cross-model; the owner did
  not ask for one), briefed on (a) lifecycle and fault paths and (b) authority and dev-gating leakage. It found no
  blocker, two majors and nine minors. Majors: a crash could leave participants saved in Adventure (now persisted and
  restored, D5), and this record's measured cost was a placeholder (now this section). Minors, all fixed: an abort while
  resetting recorded nothing left over; the permission level could be set to 2 (command blocks); an exception in the
  fault handler could escape the tick; a lost ship in the countdown was handled as an exception; a participant offline
  at the start was never held, and the adapter recorded a hold before it succeeded; a vacuous command test assertion;
  the smoke's per-match build check read the whole log; the fake participants never refused Creative; and nothing kept
  a match and a developer run apart (D9). Each was re-verified by running the tests above and the smoke. The live run
  then found the two defects the review could not (the RETIRED wait and the staging tick), also fixed and re-run.

## Alternatives considered

- **Composing `ScenarioManager` in production.** It is built around one player who starts, watches and stops a run,
  and its catalogue is developer scenarios. Wrapping it would have carried every single-player assumption into
  matches; the match reuses its parts instead.
- **Making the operator a participant always.** An operator at the console is not playing. Taking every connected
  player is the honest stand-in for the queue until #322.
- **A permissions-API node.** Adding a dependency is outside this issue (AGENTS.md: no unrelated dependency changes);
  the node's name is fixed now so #324 can bind it without changing the command.
