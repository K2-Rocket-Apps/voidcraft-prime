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
| `RESETTING` | until every match ship is gone from the directory | **200 ticks**; then `IDLE` anyway, with what is left recorded |

### D2. Composition outside dev gating

The scenario building blocks a match needs are composed in production: `ScenarioSystems` (the production systems a
scripted run acts through), the `FabricScenarioStage` (survey, force-loads, pads, plate creation and deletion through the
supported assembler workflow `VesselRuntime` already uses in production), and the scenario damage ledger's commit
observer, which is empty unless something watches a ship. `ScenarioRun`, `ScenarioContext` and the sandbox's Endeavour
and Strake builds are made public, the builds taking a slot's offset and label prefix. `ScenarioManager`, the scenario
catalogue, `HangarService`, `ShipSpawnService`, the picker and every `/voidcraftdev` command stay behind the flag,
unchanged.

A match's staging is a `ScenarioRun`, so it inherits the per-step watchdogs and `ScenarioResources`' newest-first
release. Its runs are numbered from **4,000,000**, clear of scenario runs, spawns (500,000) and hangar runs, shells and
captures (1,000,000 to 3,000,000), whose plan ids are all `ScenarioBuild.PLAN_ID` less their run number.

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
- each connected participant is put in **Adventure** for the match (ADR-0120 D8) and given their own mode back at the
  reset. **Nobody is put in Creative**: the participant port refuses Creative outright. Adventure is also the
  per-participant guard: a participant cannot break or place blocks, and consoles still work;
- one who disconnects is given their own mode back before they are saved, and put in Adventure again if they rejoin
  while the match holds them, so a crash cannot leave anybody in Adventure.

The runtime grants no damage claims. Unclaimed ships are open by default (`-Dvoidcraft.damage.unclaimed`), and match
claims derived from sides are #314's. The reset still revokes the match's claim scope, so a claim #314 files under it
is given back.

### D6. Automatic reset

`ENDED` holds the result for 30 s; then, and on any failure or abort, the reset gives back everything at once, each
part guarded so one failure does not stop the rest: the staging run is cancelled, its crews' seats closed, its claim
scope revoked, its resources released newest first (ships deleted, pads removed, force-loads released), and the
participants' game modes given back. It then waits for the match's ships to be gone from the directory and returns to
`IDLE` without operator input. Until #315's fixed arena and crash sweep land it is the existing survey and cleanup, so a
server that dies mid-match leaves that match's arena as a scenario's would be left.

### D7. Operator surface

`/vcmatch start [1|2] [seconds]`, `/vcmatch abort`, `/vcmatch status` (`MatchCommands`). It is not under
`/voidcraftdev`, needs no developer flag, and is gated by its own node, **`voidcraft.match.operator`**. No permissions
API is composed, so the node resolves to vanilla operator level **3** (the level of `/ban` and `/op`; the developer suite
is 4); `-Dvoidcraft.match.permissionLevel=<2-4>` changes it. A time limit is 10 to 3,600 s. `abort` always reaches
`IDLE`: from `RESETTING` at once, from any other state through a reset. The fuller admin surface is #324.

The arena is searched for beside `-Dvoidcraft.match.arena=<namespace:path>,<x>,<y>,<z>`, by default the overworld at
x = z = 2048, by the existing survey. Side A's line stands at the arena origin and side B's **240** blocks south of it,
slots **80** blocks apart. #315 replaces all of this.

### D8. Fault isolation

A step that throws or waits past its watchdog fails the staging run, and a failed run fails the match. A state that
outlives its own watchdog fails the match. An exception anywhere in the runtime's tick is caught there and fails the
match. A failed match is logged with its cause and moves to `RESETTING`; an exception during the reset ends it in
`IDLE` with the problem recorded for `/vcmatch status`. Nothing propagates into the server tick, and a match is never
left half-alive: either it holds its state, or it has given everything back. This extends `ScenarioManager.tick`'s
pattern; whole-tick containment is #329.

## Consequences

- A public server can run matches with the developer flag off. The developer scenarios are unchanged behind it.
- The scenario stage's Fabric hooks (the observer guard, a leaving observer's camera) are registered on every server.
  They do nothing unless a scenario secures an observer, which only the developer suite does.
- #314 assigns players and NPCs to sides and files match claims under the match's scope; #315 replaces the survey with
  a fixed arena and adds a crash sweep; #316 and #336 seat crew at the 8 consoles each hull offers; #318 spawns
  participants aboard and owns their kit and inventory; #319 turns `MatchResult` into a record and a screen; #322
  calls `start` with the queue's participants.

## Measured cost

MEASURED_COST_PLACEHOLDER

## Verification

VERIFICATION_PLACEHOLDER

## Alternatives considered

- **Composing `ScenarioManager` in production.** It is built around one player who starts, watches and stops a run,
  and its catalogue is developer scenarios. Wrapping it would have carried every single-player assumption into
  matches; the match reuses its parts instead.
- **Making the operator a participant always.** An operator at the console is not playing. Taking every connected
  player is the honest stand-in for the queue until #322.
- **A permissions-API node.** Adding a dependency is outside this issue (AGENTS.md: no unrelated dependency changes);
  the node's name is fixed now so #324 can bind it without changing the command.
