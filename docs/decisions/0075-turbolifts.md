# ADR-0075: Turbolifts — pads that are components, a car the server lists, and a ride it re-checks

- **Status:** **Accepted**
- **Decision date:** 2026-09-28
- **Owning issue:** #281 (USS Cosco program: fast deck transit)
- **Verification:** `TurboliftGatewayTest` (the fake ship world's real locator, frame, block and
  proximity ports and a real `ComponentRegistry`), `ClientAssetCompletenessTest`, every
  `./gradlew build`.
  **Live, 2026-09-28** — `verification/cosco-program-tour/capture.sh` (PASS, all nine checks), in a
  real development client on the Endeavour:
  - Two pads were set into her deck with `/setblock`, and their car panel listed both.
  - A ride to engineering landed the player 0.00 m from the pad's centre, and the ride back landed
    them 0.00 m from the bridge pad.
  - A ride taken with her under way at 31.4 m/s landed the rider 0.00 m from the aft pad in her own
    frame.
  The run was filmed. A ride between the Cosco's two bridges is still part of the Cosco live run.

## Context

The USS Cosco is hundreds of metres long and nearly twenty decks deep. Stairwells link every deck,
so the ship is walkable without any transit system. But walking from the battle bridge to the
shuttle bay takes minutes, and a crew answering a hull breach needs to be there in seconds. Star
Trek's answer is the turbolift. Minecraft has three native answers, and each fails on a moving
Valkyrien Skies hull:

- **Ladders and scaffolding** are the stairwells again, only slower.
- **Bubble columns and water elevators** need water. Water on a ship is a fluid VS carries badly,
  and an atmosphere system that models pressure and breaches would have to treat every lift shaft
  as a flooded compartment.
- **Minecarts on rails** are entities riding blocks that the ship moves underneath them. They derail
  the moment the hull turns.

A player-initiated move, done by the server on the server thread, is the only transit that is
exact on a flying ship: a ship-local destination carried through her live frame lands on the pad
wherever she is now. ADR-0063's #247 rule is about the *scenario observer* never being moved by a
script. A turbolift moves only the player who pressed its button, so that rule still holds.

## Decision

**D1. A pad is a component.** `voidcraft:turbolift` authors `voidcraft:transit/turbolift` through
an ordinary discovery rule (`TurboliftDiscoveryRules`, topic `COMPONENT_INDEX`). That gives a pad
what every other fitting has:
- a stable key a stop is named by;
- integrity that damage removes;
- placement and removal noticed by discovery, with no scan.

A car's stop list is read from the registry's capability index when the car is opened. Nothing is
cached, and nothing runs per tick.

**D2. Decks are counted from the top.** Every distinct height that holds a pad is a deck, numbered
from 1 at the highest, as a starship numbers them.
- A pad placed from an anvil-renamed item keeps that name (block-entity NBT, cut to 40 characters),
  and its stop is shown as "Deck N · <name>".
- An unnamed pad is told apart from the others on its deck by where it sits among them: Fore (+Z,
  the bow), Aft, Port (+X), Starboard or Midships. Both axes follow ADR-0062. The first cut called
  −Z Fore. The Cosco feature tour's live ride found the Endeavour's bridge pad labelled "Aft".
- Duplicate labels get an ordinal.
- A car lists at most 64 stops (two pages). On a larger ship it keeps its own pad and the pads
  nearest its own deck.

**D3. The client picks an index; the server decides the ride.** The car's menu keeps the list it
sent, and a button id is only an index into it. `TurboliftGateway.ride` then re-reads everything a
ride depends on, from authoritative state, when the ride is asked for:

| Check | Refusal |
|---|---|
| The pad used is an in-service pad of an active ship | `NOT_A_PAD` |
| The rider is within 4.5 m of it, by the ship's own proximity verdict | `OUT_OF_REACH` |
| The rider's feet are on its top, in the ship's own frame: within 0.5 m of the pad's cell across the deck and 0.5 m below to 1.5 m above its top, found from the server's record of their eye along her down (`TurboliftRider`). Under way, the box is also tried up to 0.25 s of her own travel back, because a client places its player through its copy of her transform, which trails the server's (measured live: 3.6 m aft at 28 m/s). That allowance lies only along her velocity, so across her deck and up through her hull the rule stays as tight as at rest | `OUT_OF_REACH` |
| The destination is not the pad itself | `SAME_PAD` |
| The destination is a pad of *this* ship; another ship's key is never a destination | `UNKNOWN_DESTINATION` |
| The destination is still in service | `DESTINATION_OUT_OF_SERVICE` |
| The rider has not ridden within 40 ticks | `COOLING_DOWN` |
| Two cells above the destination are clear | `DESTINATION_OBSTRUCTED` |
| The ship's frame and blocks can be read | `SHIP_UNAVAILABLE` |

Distance alone was the first cut's rule. A review found that a stranger on the hull over a pad, or
on the far side of a wall beside it, is within 4.5 m, and a ride from there carries them past every
airlock and bulkhead (ADR-0049). The panel opens, and stays open, only for a rider standing on the
pad by the same rule. It sends the client only each stop's label and deck and which one it is at:
a pad's key and ship-local cell are interior layout (ADR-0033, ADR-0040), and stay on the server.

Only then is the destination's top face carried through the ship's live frame
(`ShipFrame.toWorld`). The platform moves that one player there with `teleportTo`, on the server
thread. No position ever comes from a client. Each refusal has its own message.

The arrival also carries the same point in her own frame, `TurboliftRide.Arrived.shipFeet`. A
world point is hers only on the tick the server decides it: a ship under way has carried her pad
past it by the time the move reaches the rider's client. When her artificial gravity holds the
rider there, ADR-0079's hook sends that point with their gravity state, and their client lands them
on it.

**D4. No power, for now.** A pad draws nothing. Turbolifts are how a crew reaches a damaged
section, so a lift that stops when the power it is meant to help restore is lost would make repair
harder, not more interesting. Damage still takes a pad out of service. A powered variant is a
follow-up once ship-wide load shedding exists.

**D5. VS stays behind the Ship API.** The gateway uses `ShipLocatorPort`, `ShipStatePort`,
`ShipBlockPort` and `ShipProximityPort`. The adapter reads a pad's name from the block entity at the
pad's cell, because a ship's blocks are stored at their ship-local cell (`CoordinateSpace.MODEL`,
the identity `shipOwningPlacedBlock` already answers with). No Valkyrien Skies type appears.

## Consequences

- A builder places two or more pads on a ship, optionally names them in an anvil, and rides between
  them by using one. A single pad says it is the only stop.
- A ship that has flown, turned or rolled since the panel opened still delivers the rider onto the
  pad, because the world point is computed at the press.
- A ship still flying during the ride lands a rider her gravity holds on the pad exactly, from the
  ship-frame point. A rider she does not hold lands where the world point was, carried on by VS's own
  dragging.
- A destroyed pad disappears from every panel. A ride to one that was listed a moment ago says it
  is damaged, not that it never existed.
- The cooldown is per rider, and the remembered riders are bounded (256; stale entries dropped).
