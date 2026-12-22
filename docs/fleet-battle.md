# Fleet Battle: the match runtime

The Fleet Battle is the Public Alpha's one mode ([ADR-0120](decisions/0120-fleet-battle-alpha-match-model.md)). This
page is the operator's and developer's view of the **match runtime** that runs it
([ADR-0122](decisions/0122-production-match-runtime.md), Issue #313): what a match is, what it does on its own, how an
operator starts and stops one, and what it does not do yet.

## What a match is

A match is a production server object, `MatchRuntime` (`dev.voidcraft.bootstrap.match`). The server holds at most one
(ADR-0120 D7). It is composed on every server, with or without `-Dvoidcraft.devCommands`, and moves through these states
by itself:

```
IDLE -> STAGING -> COUNTDOWN -> LIVE -> ENDED -> RESETTING -> IDLE
            \___________\__________\________\_____/^
                       any fault or watchdog, or abort
```

| State | What happens | Leaves when | Watchdog |
|---|---|---|---|
| `IDLE` | Nothing is held. A tick costs one field read. | an operator starts a match | none |
| `STAGING` | The fixed arena is taken and each spawn checked clear (Issue #315); each slot's ship is built where she spawns, with no pad, by the same steps the sandbox and `ship spawn` use, side B turned to face side A; a setup engineer caps her cores and stands down; the spawn chunks are let go. | every ship stands | each step's own, and 3 minutes in all |
| `COUNTDOWN` | The built battlefield waits; participants hear the count. | 10 s | 10 s + 10 s |
| `LIVE` | The fight. ADR-0120 D4 decides it from each ship's ADR-0121 combat status. | VICTORY, DRAW or ABANDONED | time limit + repair window + 10 s |
| `ENDED` | The result is held on screen. | 30 s | 30 s |
| `RESETTING` | Everything the match took is given back at once (each ship deleted and its deletion verified, crew entities removed); a ship still there is asked again, up to 3 times; then it waits until the arena is verified clean: no ship named for the match, no chunk it forced, no crew entity, no per-ship record of its ships. | the arena is clean | 10 s, then IDLE with what is left reported |

### How it ends

ADR-0120 D4, evaluated every live tick over at most four ships (`MatchOutcomeRule`):

- A side with no `OPERATIONAL` ship has **60 s** to repair one. If it does, the window closes; if not, or if every
  ship of the side is `DESTROYED`, the side is out.
- One side out: the other wins (**VICTORY** for it, **DEFEAT** for the loser).
- Both out on the same tick: **DRAW**.
- The **15-minute** time limit with both sides in: **DRAW**.
- No participant connected for **60 s**: **ABANDONED**, no winner.

A ship whose hull is gone counts as `DESTROYED`. Every ship starts the live match on a fresh combat record
(`ShipCombatStatusSystem.reset`), whatever staging did to her.

### The ships

`MatchDefinition.alphaFleetBattle(n)` is the first definition: one ship a side is a mirror of Endeavours; two a side
gives each side an Endeavour and a USS Strake. Ships are named by hull, side and slot (`Endeavour A1`, `Strake B2`).
Side A's bows point south and side B's north, slot 1 of A facing slot 1 of B with **160 m** between the two bows, slots
80 blocks apart along x (Issue #315, [ADR-0124](decisions/0124-fixed-match-arena-reset-and-crash-sweep.md) D3). Every
hull carries 8 crew consoles, so 8 seats (ADR-0120 D2). #323 decides the real pairings.

### The arena

Every match is fought in one fixed arena, by default in `voidcraft:space` at x = z = 40,000, y = 128: a play volume of
513 × 257 × 513 blocks, checked once when the server starts. `/vcmatch status` says whether it is ready and, if not, why
(`ARENA_HOLDS_CONTENT`, `ARENA_TOO_SMALL`, ...). There is no gravity there, so ships are built where they spawn and no
pad is laid; side B's hulls are turned to face side A by Valkyrien Skies' own `/vs teleport`, while each is still her
plate, so her bow stays the axis her Helm flies.

- **Bounds.** A ship within 32 m of the volume's edge: her own crew are told and an `ARENA BOUNDARY` alert lights on
  her consoles. Outside it: she has **10 s** to come back, then she counts as out of the fight (as a mission kill does,
  so her side's 60 s repair window opens) until she is back inside. Her own combat status is not changed.
- **Moving the arena.** `-Dvoidcraft.match.arena=<namespace:path>,<x>,<y>,<z>`,
  `-Dvoidcraft.match.arena.halfExtents=<x>,<y>,<z>` and `-Dvoidcraft.match.arena.spawnGap=<metres>`, until #324.
- **A server that dies mid-match.** What a match assembles and forces is written to
  `<world>/voidcraft/match/arena-ledger.properties` as it happens. On the next start, before any match may begin, the
  crash sweep deletes the match's ships (and any ship named `voidcraft-match-…`), removes every entity tagged
  `voidcraft.match.crew`, removes the per-ship records of the dead match's ships, releases the chunks it forced, and
  logs one `match crash sweep:` line naming what it removed. A crew entity in a chunk that loads later is removed as it
  loads.
- **The save does not grow.** Valkyrien Skies never reuses a deleted ship's shipyard, so each deleted match ship's saved
  region files are deleted once none of their chunks is loaded (within seconds of the reset; any left over by a crash at
  the next start). `/vcmatch status` counts them on its `Shipyards:` line.

### Participants

`/vcmatch start` makes every player connected when it is typed a participant (the queue, #322, will choose them
later). For the whole match each participant:

- hears every announcement (staging beats, the countdown, each ship going out of or back into the fight, the result,
  the reset), not only the operator who typed the command;
- is in **Adventure**, never Creative (ADR-0120 D8), from the start or from the tick they connect if they were offline
  then. Their own game mode is given back at the reset. One who disconnects is given it back before they are saved
  and put in Adventure again if they rejoin while the match runs. Each participant's own mode is also written to
  `<world>/voidcraft/match/held-game-modes.properties` while the match holds it, so if the server dies mid-match (and
  an autosave caught them in Adventure) the next server gives it back when they next join.

### Sides and crew (#314)

Each ship is on her slot's side from the tick she stands, and each participant crews one ship
([ADR-0123](decisions/0123-match-sides-crew-gated-consoles-and-side-claims.md)). Participants
are dealt in the order the match was started with: side A, then side B, alternately, and within a side to each ship
in turn. Each one is told which ship they crew. From that one server assignment:

- **IFF.** Two ships of one side read `FRIENDLY`, even with nobody seated aboard either. Ships of opposite sides read
  `HOSTILE` from the start. The scoreboard is not read for a match ship.
- **Consoles.** A ship's consoles seat only her crew, and server seats acting for her. Anyone else is refused with
  "you are not this ship's crew" (`NOT_CREW`), on sitting down, on a Captain's takeover and on every press.
- **Damage.** Her side is her claim. The other side may hit her. Her own side is refused as `FRIENDLY_FIRE` and
  answered `NOT AUTHORISED`. Anyone outside the match is refused as `NOT_IN_MATCH`.
- **ENGAGE ALL** never chooses, pursues or holds a ship of her own side.
- **Lumen is off.** A player aboard a match ship, or crewing one anywhere, gets no ship computer: every tool call is
  answered "Lumen is off in Fleet Battle" (`COMPUTER_OFFLINE`, `MATCH`), no computer seat is opened, and their client
  sends nothing to a local or cloud model
  ([ADR-0142](decisions/0142-lumen-off-in-fleet-battle.md)). Survival and ships no match owns are unchanged.
- **Blocks.** Nobody, participant or not, in any game mode, breaks or places a block on a match ship or in the arena.
  Consoles, doors and repair tools still work.

The reset forgets all of it before it deletes a ship.

### Seats, boarding and kits (#316)

Each participant holds one **seat** of their ship: one of her eight crew consoles (Helm, Tactical, Engineering,
Captain, Science, Damage Control, Operations, Aft Engineering;
[ADR-0143](decisions/0143-match-seats-boarding-kits-and-crew-repair.md)). Ships are dealt as above; within a ship each
participant gets the seat they asked for if nobody got it first, otherwise the first free one in that order. A match
that would put more people on a ship than she has seats is refused.

- **Boarding.** From the countdown on, each connected participant is put at their console, facing it, wherever the
  ship is and however she is moving, and told so. One who reconnects, or changes seat, is put at it again.
- **Kit.** When they are boarded, their own inventory is stored on the server
  (`<world>/voidcraft/match/held-inventories/`) and replaced with their seat's kit: every seat a conduit splicer, hull
  sealer and fire suppression with their materials; Engineering, Aft Engineering and Damage Control every repair tool.
  Kit items cannot be dropped, put in a chest or other container, or hung in a frame. A death loses the kit; the
  respawn puts them back at their console with a whole kit. Changing seat adds only the tools the new seat carries,
  and never refills what was used.
- **Repair.** A ship's own crew repair her with their kit in Adventure, with no operator rights. Nobody else may
  repair a match ship. Outside a match, repair still needs operator level 2, as before.
- **Afterwards.** At the reset each participant gets back their own game mode, their own inventory (and no kit item)
  and the place they stood before they were boarded.
- **No camouflage or cloak.** Match ships carry ADR-0148's hull field emitters and cloaking devices, but a match ship's
  Defense Console refuses camouflage and the cloak (`MATCH_FORBIDS`), and a ship that was stealthed when she joined
  drops her field at once. Polarization and breach fields work as anywhere else. Outside a match both are allowed.

### Changing seat

A participant types `/crew` to see their ship and seat, and `/crew role <seat>` (`helm`, `tactical`, `engineering`,
`captain`, `science`, `damage_control`, `operations`, `engineering_aft`) to move to a free seat of their own ship. They
are given its kit and put at its console. A seat a crewmate holds is refused with their name, and so is more than one
request a second. Seats no human holds will be crewed by NPCs once #336 lands; until then they are simply free.

## Operating it

`/vcmatch` is **not** a developer command. It needs no `-Dvoidcraft.devCommands`, and is not under `/voidcraftdev`.
It has its own permission node, `voidcraft.match.operator`, which resolves to vanilla operator level **3** (the level of
`/ban`). `-Dvoidcraft.match.permissionLevel=<3-4>` changes the level. `/vcadmin` is the fuller operator surface, with an
operator-run queue and a node a permissions mod can decide ([`server-operations.md`](server-operations.md)).

| Command | Does |
|---|---|
| `/vcmatch start [1\|2] [seconds]` | Starts a match: ships a side (default 1) and a time limit in seconds (10 to 3,600; default 900). Refused while another match, or (with the developer suite on) a developer scenario or spawned ship, holds the server; those are refused while a match does. |
| `/vcmatch abort` | Ends the match from any state. It always reaches `IDLE`: from `RESETTING` at once, from anything else through a reset. |
| `/vcmatch status` | State and how long it has held, participants connected, each ship and her status, staging's current step, time left and any repair window, the result, and, when idle, the last match and what its reset could not give back. Once measured, the worst server tick of the last staging and of the ticks after the last reset. |
| `/vcmatch history [n]` | Reads the most recent durable match summaries (default 5, range 1–100), under the same operator permission. Reports archive failures rather than hiding them. |

The arena is fixed (see "The arena" above); `/vcmatch start` is refused while the crash sweep runs and while the arena
is refused.

The log names every transition (`voidcraft-match`: `match 2: COUNTDOWN -> LIVE (countdown complete)`) and every result
with its cause (`match 2 result: VICTORY for Side B, DEFEAT for Side A: every ship of Side A is DESTROYED (...)`).

## Battle results (#319)

At `ENDED`, every connected participant receives the same final report, with a chat summary as a fallback.
An offline participant receives it if they reconnect before reset. The results HUD (#490) uses a near-black
glass frame, cyan and violet edge lighting, and a centered outcome emblem between the two team panels.
Wide layouts highlight kills, assists, repairs, shield/hull damage and shots/hits; compact layouts stack
the outcome, team counters and separate human and AI Combat and Engineering MVP cards. A losing crew member
sees **DEFEAT** from the server's published winner and their public crew-side assignment; a spectator or an
unknown or ambiguous viewer sees a neutral **COMPLETE** above the headline naming the winning team (a DRAW or
ABANDONED outcome is shown as published). This cosmetic label does not alter the report.
**Summary**, **Ships** and **Crew** share the bottom navigation dock. Ships and Crew open compact tables;
select a row with the mouse or arrow keys and press **Details** or Enter for its exact totals. Mouse wheel,
Page Up/Down and Home/End scroll; **Back** or Backspace returns to the table. Long names and values have
tooltips. Overview counters use compact units while selected details retain exact integers. The layout is
checked at 320×240 and 640×360 GUI sizes (GUI scale 2), and 427×240 (GUI scale 3), with Minecraft's actual font.
The HUD uses native GUI geometry and the existing font; it needs no shader or additional resource pack.
The report does not publish arena coordinates or duration, so the header shows only its mode and roster counts.

The server's event-driven `MatchLedger` observes committed damage, paid shots, launches, completed repairs,
station leases and combat-status transitions. Shield energy absorbed and hull energy spent are separate.
Ship and side damage taken are exact; each ship's damage taken is divided equally among her registered crew
(with a deterministic integer remainder). The actor detail labels this **crew share**: it is a statistical
share of ship damage, not damage to the player's avatar. Time alive and time in each role are simulation ticks.
Shots and hits are grouped as beam, spinal, torpedo, missile and other; a multi-target blast counts as one hit.

Each enemy ship awards at most one official mission kill per match. The latest committed hostile source
responsible for her initial loss of combat capability receives it; other hostile contributors in the previous
60 simulation seconds receive assists. Friendly fire, refused damage and unrelated failures award nothing.
Returning to operation and being knocked out again adds a **disable**, while later destruction is recorded
separately without another official kill. Combat MVP ranks kills, then assists, then damage; Engineering MVP
ranks completed repairs. Humans and AI are recognized separately. Match victory still reads actual ship combat
status and ADR-0120's repair window, independently of these statistics.
An operational ship counted out by #315's arena rule is labelled **OUT OF BOUNDS** in final results.
It gains no damage kill/disable credit; its arena eligibility explains the outcome without publishing positions.

The immutable public projection contains both sides' final totals and an opaque match UUID, with no participant
UUIDs, server actor/ship keys, enemy components, positions, loadouts or sensor-only state. Its worst permitted
encoding is 11,221 bytes including the packet prefix, below the 12 KiB wire cap. The alpha report allows four
ships, 64 actor histories and 32 participants. Observational watching also supports the nine-ship cost fixture;
every event queue is bounded and an overflow becomes a reported match failure. See
[ADR-0125](decisions/0125-match-results-and-committed-credit.md) for attribution and disclosure decisions.

Each ended, aborted or failed match is archived as schema-version-1 JSON at
`<world>/voidcraft/matches/<matchId>.json`: definition and pacing, participant UUIDs, outcome and authoritative
cause, full ledger, setup/live/reset timings and whole-server-tick percentiles. A bounded daemon writer makes
atomic replacements; after cleanup it updates reset timing under the same UUID without changing frozen combat
totals. `-Dvoidcraft.match.historyCount=<1-1000>` sets retention by count (default 100). Malformed or newer records
are preserved and diagnosed. Shutdown flushes with a deadline, and disk or queue failures remain visible.

## Cost

Idle, the runtime's tick is a field read (mean 39 ns). Staging two Endeavours took 4 to 5 s live. Each piece of
staging's world work gets a tick of its own, and a hull's blocks and the arena's chunks go in over several. The worst tick
Voidcraft schedules measured 209 ms on the quiet development container and 702 ms with that slowed to CI's speed.
The tick that assembles a hull with Valkyrien Skies' own assembler measured up to 1,342 ms there, over #313's 1,000 ms
budget; #473 owns it. The numbers are in ADR-0122's "Measured cost".

The ledger's measured callback sum in the Endeavour-versus-eight fixture was p95 34,800 ns and p99 81,200 ns per
simulation tick, with p95 296 B and p99 1,048 B allocated. These measure ledger callbacks, not the full tick;
ticks with no events cost zero in this measurement. Fixture, runtime, command and structured evidence are in
[ledger-cost.md](../verification/issue-319-match-results/ledger-cost.md).

## Faults

A step that throws, a step that waits past its own watchdog, a state that outlives the match's watchdog, and an
exception anywhere in the runtime's tick each **fail the match**: it is logged with the cause, the match moves to
`RESETTING`, and the server ticks on. An exception during the reset ends it in `IDLE` with the problem kept for
`/vcmatch status`. Whole-tick fault containment beyond the match is #329.

## Verification

- `./gradlew build` runs `MatchOutcomeRuleTest` (the rule as a pure function), `MatchRuntimeIntegrationTest` (three
  matches in one process: VICTORY by the repair window, DEFEAT by destruction, a time-limit DRAW, each reset with
  `assertNothingLeft`; and abandonment), `MatchRuntimeFaultTest` (a throwing step, a stalled step, a stalled staging, an
  exception in the live tick), `MatchRuntimeAbortTest` (abort from every state), `MatchRuntimeIdleCostTest` (the idle
  budget) and `MatchCommandsTest` (the command, its node, and that it is not the developer suite).
- `MatchArenaIntegrationTest` (Issue #315): bow-to-bow spawns for every slot within 5 degrees and exactly 160 m apart;
  a ship warned near the edge, counted out after 10 s outside and back when she returns; ten consecutive matches each
  leaving 0 ships, 0 forced chunks, 0 crew entities and 0 per-ship records; the reset's retried deletion; the crash
  sweep after a server killed mid-match (and with its ledger lost); and each arena refusal. `MatchArenaLayoutTest`
  covers the named turn, the layout, the bounds and the ledger file.
- `scripts/arena-crash-recovery-smoke.sh` is #315's live check: a match killed with `kill -KILL` and swept on the next
  boot, ten matches with the world's save growth measured, and, with one real client, a ship flown out of the volume
  and #294 re-run.
- `scripts/match-loop-smoke.sh` is the live check: a dedicated server with no developer flag, two consecutive matches
  started at the console, each reaching `ENDED` and `IDLE`, with `forceload query` back to its baseline and no ship
  active after each, and no server tick of 1,000 ms or more while a match stages (but for the engine's own plate assembly)
  or in the ticks after its reset, when the deleted ships' chunks unload. It also prints the worst tick of each fight.
- `./gradlew build` also runs `MatchLedgerTest`, `MatchResultsLifecycleTest` (two humans and an AI actor against
  real committed damage, conservation, frozen publication and reset), public codec/layout tests and archive
  round-trip, retention, restart and bounded-flush tests.
- `python3 scripts/match-results-smoke.py` boots a production dedicated server and two real clients, checks
  identical final packets and archive UUIDs, automatic reset and final durable timing, and audits all maximum
  roster table/detail pages with the real client font. Captures and logs are retained in
  `verification/issue-319-match-results/`. The extended #490 run also captures illustrative victory/draw/defeat
  fixtures through the production public codec and maximum-counter roster pages at GUI scales 2 and 3.
  See [the HUD evidence](../verification/issue-490-results-hud/README.md) for real framebuffer captures,
  exact commands and the distinction between live delivery and illustrative visual fixtures.
- `MatchSeatsTest`, `MatchCrewTest` and `MatchCrewIntegrationTest` (Issue #316): eight seats a hull with a floor and
  headroom at each; distinct seats, preferences and the fair default; four participants on two moving ships each within
  2 m of their console, kitted, never in Creative, given back mode, inventory and place; a conduit repaired by her own
  crew with their kit and refused to the enemy; role requests accepted, refused when held, unknown or flooded.
  `python3 scripts/match-crew-smoke.py` is the live check on a dedicated server with two real clients.
- `./gradlew :test --tests '*MatchLedgerFleetCostTest'` measures observer overhead in the existing fleet fixture.

## What it does not do yet

| Missing | Owner |
|---|---|
| NPC crew in every seat no human holds, their handover and reclaim (seats, boarding, kits and crew repair are done) | #336, then #316 item 5 |
| Bot crew that fight | #317 |
| Death, respawn aboard and the reclaim grace (role kits and stored inventories are #316's, done) | #318 |
| A lobby and queue that start matches without an operator | #322 |
| Crash damage switched off in a match (owner decision D-18): a match ship still takes it from the ground and from the other side's ships ([`collisions.md`](collisions.md)) | none yet |
| Several matches at once | #333 |
