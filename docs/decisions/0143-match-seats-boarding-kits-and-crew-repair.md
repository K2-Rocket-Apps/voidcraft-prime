# ADR-0143: Match seats, boarding, kits and crew repair rights

- **Status:** Proposed, 2026-10-26, for the owner's review with Issue #316's pull request.
- **Decision date:** 2026-10-26
- **Issue:** [#316](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/316)
- **Builds on:** [ADR-0120](0120-fleet-battle-alpha-match-model.md) D2 (a seat is a crew console, eight a hull) and D8
  (Adventure, a role kit, the player's own inventory stored and given back), [ADR-0122](0122-production-match-runtime.md)
  (the match runtime) and [ADR-0123](0123-match-sides-crew-gated-consoles-and-side-claims.md) (a ship's side and crew).
- **Leaves to others:** NPC crew in every seat nobody holds (#336, then #316's item 5), death, respawn aboard and the
  reclaim grace (#318), the queue and its role-preference menu (#322).

## Context

Issue #313 runs a match and #314 deals every participant to a ship, but nothing put a player aboard: they stood where
they were when `/vcmatch start` was typed, in Adventure, holding whatever they carried, and the only way to repair a
match ship was to be an operator at level 2 in a build-capable game mode, which no participant is.

## Decision

### D1. Seats come from the hull's own blueprint

`MatchSeats` reads each alpha hull's blueprint for her crew consoles: Helm, Tactical, Captain, Science, Damage Control,
Operations and two Engineering consoles (the one nearer her bow is `ENGINEERING`, the other `ENGINEERING_AFT`). The
viewscreen console and the Computer Station are not seats. A console's facing is the side its operator stands on, so
the standing cell is the cell it faces. `MatchSeatsTest` checks both hulls offer all eight once and that every standing
cell has a floor and two blocks of headroom.

### D2. Assignment: #314's dealing, then distinct seats

`MatchCrew.assign` keeps #314's dealing of ships unchanged. Within each ship, participants in start order are given the
seat they asked for if nobody on her was given it first, and everyone left the first free seat in the fair default
order: Helm, Tactical, Engineering, Captain, Science, Damage Control, Operations, Aft Engineering. No two people of one
ship ever hold one seat, and a match whose dealing would put more people on a ship than she has seats is refused at
`start` (ADR-0120 D2: one human a seat). `MatchControl.start` takes a preference map, which the queue (#322) will fill;
`/vcmatch start` passes none. Parties (#322) are not modelled yet.

### D3. Boarding through a named conversion, every tick until aboard

During `COUNTDOWN` and `LIVE`, every connected participant not yet at their console is put there:
`MatchSeats.feet` takes the standing cell (a blueprint cell), makes it ship-local with `ScenarioShip.local` and a world
point with the ship's frame **this tick**, and `ScenarioStage.boardPlayerAcross` moves them there facing the console.
Unlike a scenario's `boardPlayer`, it crosses a dimension change: the production arena is in `voidcraft:space` and
participants start wherever they stood (the first live run found that `boardPlayer` silently boarded nobody). A moving
or turned hull therefore takes the point with her. A participant who disconnects, or changes seat, is boarded again.
Once everyone is aboard the pass reads one size comparison. Where each stood before their first boarding, dimension
included, is kept and given back at the reset; one who is offline then is moved back when they next join. The place
is also written to `<world>/voidcraft/match/held-returns/<uuid>.properties`, so a server that stops mid-match moves
them back on their next join rather than leaving them where a match's ship was.

### D4. Kits and match items

`MatchKit` derives each seat's kit from the server's own repair recipes, so a kit always holds the tool and material a
repair asks for. Every seat carries the conduit splicer, hull sealer and fire suppression with 16 of each material;
Engineering, Aft Engineering and Damage Control carry every repair tool with 32 of each material. Nothing else.

The kit is issued **aboard**, the moment a participant is boarded, never where they stood while the ships were built.
The participant port closes any open screen (so the cursor and crafting grid go back into the inventory), stores their
own inventory server-side (`<world>/voidcraft/match/held-inventories/<uuid>.dat`, written before the inventory is
cleared, so an inventory that could not be stored is never taken; the match then issues no kit and does not retry until
they reconnect) and gives the kit, every stack tagged `VoidcraftMatchItem`. A stored file this server did not write and
that a stopped server did not leave is never trusted as their own: no kit is issued over it.

Tagged stacks stay in the match:

- **Drops.** A drop by key, by clicking outside a screen or by death is refused: the living keep the stack, the dead
  lose it.
- **Containers.** A container slot that is not the player's own inventory refuses a tagged stack (`Slot.mayPlace`):
  chests, barrels, ender chests, hoppers, crafting grids and anvils. Item frames and armor stands refuse one too.
  Slot classes that override `mayPlace` without asking the base (shulker boxes, furnace fuel, brewing stands) are not
  covered; none is aboard an alpha hull, and Adventure cannot place one.
- **Repairs.** Material a repair holds is refunded tagged, and the reset interrupts every participant's repairs (which
  refunds into the kit) before it gives inventories back.

A respawn issues a whole kit again, aboard: the respawned participant is boarded at their console first. A seat change
issues only what the new seat carries that they were never issued, and a reconnect gives back the kit as they carried
it, so neither refills a kit.

The match's end interrupts repairs, closes any open screen, clears what the player carries and loads their own
inventory back. One who is dead then gets it on their respawn, because a dead body's inventory is not copied to the
respawned player. One who leaves mid-match is given their own inventory before they are saved, and on their return the
kit is given back as they carried it. A server that stops mid-match gives the stored inventory back on the next join.

### D5. Repair authority on a match ship is crew membership

`MatchRepairAccess` wraps the repair access port. A ship no match holds is judged by the shipped operator rule exactly
as before. On a match ship, her own crew are judged by `FabricRepairAccess.validateCrew`, which keeps the exact tool in
hand, reach and spawn protection but asks for neither operator level 2 nor a build-capable game mode; anyone else, enemy
or bystander, is refused `ACTOR_UNAUTHORIZED`. Because vanilla 1.20.1 never calls an item's `useOn` for a player who may
not build, `AdventureRepairUse` offers a repair tool's click to the repair gateway itself, and only where the gateway
has an open task under the click, so every other click is decided as before.

### D6. Role swap is a validated request

`/crew` tells a player their ship and seat; `/crew role <seat>` asks for another seat on their own ship. The command
names only a seat: the player is the command's own source, never a typed name. The runtime refuses a seat another human
of their ship holds, an unknown seat (never echoing control characters), a request outside `STAGING`, `COUNTDOWN` and
`LIVE`, a non-participant, and more than one request a second. An accepted request reissues the seat's kit and boards
the player at its console. Until #336 there are no NPC crew, so every seat no human holds is free.

## Consequences

- A participant is at their console, with their seat's kit, from the countdown on, and has their game mode, inventory
  and place back after the match.
- A match ship can be repaired by her crew in Adventure, with no operator rights, and never by the enemy.
- Issue #316's item 5 (a seated NPC in every unheld seat, zero `SERVER` sessions on match ships, handover and reclaim)
  remains open until #336 lands an NPC crew entity.

## Alternatives rejected

- **Hard-coded seat cells per hull.** A second copy of every console cell, which drifts the first time a hull is
  redesigned; the blueprint already knows.
- **A `CanPlaceOn` tag on each kit tool.** Repair targets are destroyed cells and neighbours of many block types; the
  tag would have to list every block a repair might be aimed at, and still would not cover a cleared cell.
- **Survival for crew.** ADR-0120 D8 chose Adventure so that a player cannot grief their own hull or repair by building.
