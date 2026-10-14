# ADR-0125: Match results and committed credit

- Status: Implemented for Issue #319; integration through a pull request into `develop`.
- Pull request: https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/479
- Owning issue: https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/319
- Date: 2026-10-13
- Builds on ADR-0120, ADR-0121, ADR-0122, ADR-0123, ADR-0124 and ADR-0067.

## Decision

`MatchLedger` observes the production damage pipeline's final outcome, which contains both its
committed plan and captured actor/ship/session provenance. Shield damage is `shieldAbsorbed`; hull
damage is `armorSpent + toughnessSpent`, excluding unused exit/stopped energy. Ship and side totals
retain all committed damage received. Actor damage taken is a conserved, equal crew share of ship
damage, with deterministic integer remainders; it does not claim damage to an avatar's health.

Paid beam/spinal shots and launches count through existing observers; a correlation with the queued
request or projectile counts at most one hit per shot, even when an explosion hits multiple hulls.
Repair completion gains a read-only observer after the physical transaction and material consumption.
Its exceptions are counted and contained, so accounting cannot undo the repair. Lease grant/end events
account each occupant's time in role. Death, respawn and connection events account human time alive;
NPC producers use the same actor registration and alive-event surface when #336 supplies their bodies.

The owner chose one official mission kill per ship, a 1,200-tick assist window, further disables and
destructions as separate statistics, and separate human/AI Combat and Engineering MVPs. A kill joins
the lost equipment's exact committed cause, tick and source ship back to its actor. Power/ammunition
loss with no causal damage proof stays unattributed, including a surviving gun losing power after a
different gun was damaged earlier. Repairs preserve the first-kill latch. Status and the ADR-0120
rule decide the winner; the ledger never controls combat or simulation.

`ShipCombatStatusChange` carries optional destruction `StrikeProvenance`. Combat status retains the
latest committed block-removal strike until the bounded hull recount consumes it, clearing it after
a successful count or manual rebaseline. Environmental and friendly removal evidence also supersedes
prior hostile evidence. Structural destruction therefore follows its own finishing hit despite a
delayed recount; core-loss destruction follows the latest destroyed/removed generator, independently
of earlier weapon losses. The ledger resolves the event's exact cause/tick/source to a committed actor.
The existing three-argument event constructor remains available; the combat record's persisted schema
does not change. Automatic AI fallback names contain public ship/role labels, never server actor keys.
Disconnected participants retain names from Minecraft's profile cache; an unknown participant is
labelled "Crew member". Private participant UUIDs are never used as public name fallbacks.
Issue #315's arena ledger remains separate from the statistics ledger. A physically operational ship
counted out by its bounds is labelled `OUT_OF_BOUNDS` in final results; this eligibility flag never
awards a damage kill or disable and reveals no coordinates. The existing arena rule decides victory.

`MatchRuntime` freezes an immutable `MatchResults` at normal end, abort, abandonment, failure or
shutdown, before any ship or crew is released. It sends the public projection once to each connected
participant, including a spectator, with chat fallback; an offline participant can receive it if they
return during ENDED. The projection strips actor keys, participant UUIDs, server ship identities and
internal causes. An opaque match UUID remains so duplicate/stale deliveries cannot reopen the screen.
Both sides' totals are public by the owner's choice. The maximum wire, including its length prefix,
is 11,221 bytes, below 12 KiB. Client presentation is read-only and font-measured.

The server writes a schema-1 UTF-8 JSON record at end and updates the same UUID's record after reset
with the actual reset duration. The record contains the definition/pacing, participant UUIDs, outcome
cause, complete totals and role/family breakdowns, setup/live/reset ticks and server tick statistics.
The statistics retain at most 16,384 samples for percentiles and the all-match sample count/maximum.
Records go to `<world>/voidcraft/matches/<matchId>.json` through a bounded serialized writer with
owned immutable snapshots and atomic replacement. UUID filenames prevent run counters from overwriting
previous servers' matches. Count retention defaults to 100; `voidcraft.match.historyCount` accepts
1–1,000. Corrupt/unknown records are preserved and reported. `/vcmatch history [1-100]` reads retained
summaries through the existing operator permission; it is available without developer commands.
Restart scans stream all entries while retaining only the newest configured count in memory, so a
lowered retention setting still prunes older valid records and cannot omit the newest by directory order.

## Bounds and verification

Production matches have at most four ships, 32 participants and 64 human/NPC actor histories. The
observer's 64-ship watch bound also admits the existing nine-ship fleet cost fixture; the public
alpha report stays four ships. Outstanding shot correlations are capped at 512, retained causal
credits at 256 per target, and contributors at the actor bound. Overflows are reported, never silently
presented as complete accounting. Reset clears live ledger state without changing a frozen result.

Tests cover committed damage conservation with two human actors and AI in a real in-process match,
repeated disables and repair, assist boundaries, destruction, reused mount causes, unrelated starvation,
role handover, shot-hit deduplication, immutable snapshots, all end paths, exact JSON round-trip,
retention/restart, operator access and maximum/malformed/disclosure packets. The two-client and font
capture runner is `python3 scripts/match-results-smoke.py`; its reports and screenshots are under
`verification/issue-319-match-results/`. The fleet cost fixture is `MatchLedgerFleetCostTest`.
