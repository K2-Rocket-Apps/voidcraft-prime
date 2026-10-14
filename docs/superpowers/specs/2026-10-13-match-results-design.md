# Issue #319: authoritative match results

The owner approved these rules in the Issue #319 implementation chat on 2026-10-13.
One official hostile mission kill is credited per ship per match. Further operational-to-disabled
transitions count as disables. Destruction is recorded separately. The latest committed hostile
damage responsible for the lost capability receives the kill; other contributors within 1,200
Voidcraft ticks receive assists. Friendly, refused, environmental and unrelated failures earn none.
Repairs never erase totals or mint another official kill. Combat MVP ranks kills, assists, then
committed damage; Engineering MVP ranks completed repairs. Humans and AI receive separate awards.
Victory remains solely ADR-0120's status-based rule.

Observe production damage outcomes, paid shots/launches, committed repairs, combat-status changes
and station occupancy. Damage uses exact shield-absorbed energy and hull armor/toughness spend,
excluding exited or stopped unused energy. Keep ship, actor and side totals and enforce conservation.
Alpha results contain at most four ships and 64 actor histories. The observer can watch 64 ships
so the existing Endeavour-versus-eight cost fixture exercises every ship; per-target credit maps
remain bounded. Clear all
live state at reset; freeze immutable results before resetting.

Every participant, including spectators, receives a single results packet no larger than 12 KiB.
Both sides' final statistical totals are public. Server actor keys, UUID roster, ship identities,
component provenance, locations, loadouts and sensor state do not travel in the public projection.
The client opens a scrollable results screen, with chat summary fallback. Recognize AI by ship and
station and preserve separate occupants' own role time through handovers.

Write schema-versioned readable JSON to <world>/voidcraft/matches/<matchId>.json when any match
ends (normal, aborted, abandoned or failed), then update reset timing after cleanup. Capture the
definition, UUID roster, ledger, setup/live/reset durations and bounded server tick statistics.
Use an immutable snapshot and bounded serialized writer; atomic replace and bounded retention.
Expose retained history through the existing production operator permission on /vcmatch history [n].

Verification: conservation with two human actors and AI through the production damage pipeline;
credit, assist, repeated disable, repair and destruction regressions; strict maximum packet and
disclosure tests; JSON round-trip and retention tests; real clients receiving results and a client
font layout/screenshot harness; Endeavour-versus-eight event-cost measurement; full Gradle build.
NPC entities themselves remain #336's: this issue consumes their ordinary actor/station events.
