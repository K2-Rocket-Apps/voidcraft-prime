# Survival ship ownership

A ship a player assembled, or a ship a level-4 operator commissioned, has an owner and a crew. Boarding it, or
sitting in a chair, does not claim it. Ships nobody has claimed keep working as they do today. Fleet Battle does
not read this record.

The rules are [ADR-0160](decisions/0160-survival-ship-ownership-and-crew.md).

## How a ship gets an owner

- The player who uses `valkyrienskies:ship_assembler`, when that use creates exactly one new ship, owns it.
- A permission-level-4 operator standing on an unowned ship that is not a scenario ship or a match ship can run
  `/voidcraft ownership commission <player>`.
- A scenario ship, a developer-spawned ship, and a match ship cannot be commissioned.

## Commands

`/shipcrew` needs no operator level and no developer flag. The ship is the one you are standing on if you belong
to it. Otherwise it is the one you picked with `/shipcrew use <index>`, or the only ship you belong to.

| Command | What it does |
|---|---|
| `/shipcrew roster` | Members of the chosen ship. Invitations, if you may administer crew. |
| `/shipcrew invites` | Invitations waiting for you. |
| `/shipcrew invite <player> <captain\|officer\|crew\|guest>` | Invite that player. |
| `/shipcrew cancel <player>` | Withdraw an invitation. |
| `/shipcrew accept <id>` | Accept an invitation. The id is the number `invites` prints. |
| `/shipcrew decline <id>` | Decline it. |
| `/shipcrew remove <player>` | Remove a member. |
| `/shipcrew role <player> <captain\|officer\|crew\|guest>` | Change a member's role. |
| `/shipcrew leave` | Leave. The owner cannot leave. |
| `/shipcrew transfer <player>` | Offer the ship to a member. |
| `/shipcrew transfer-accept` | Accept the offer on the ship you stand on / chose, or the only open offer. You become the owner. The previous owner becomes captain. |
| `/shipcrew transfer-decline` | Decline the offer (same ship resolution as accept). |
| `/shipcrew use <index>` | Pick one of your ships by the number `roster` listed when you are not standing on one. |

A refused command changes nothing. You cannot grant a role above your own. A captain cannot transfer the ship and
cannot grant captain. Guest can use doors and nothing else.

## What an owned ship refuses

Someone who lacks the permission cannot, on that ship only: pair or recall a communicator, use its stations, repair
it, open its chests, barrels, and shulkers, use its Voidcraft doors, or break, place, or empty a bucket on its
blocks. Taking a permission away drops that player's communicator pairings when pair is lost, closes each open
station session whose station permission was lost (transfer Owner→Captain keeps Helm), cancels their recall
when recall is lost, and aborts a transporter cycle they requested that has not yet committed, on that ship.
Another ship they belong to is unchanged. A cycle another member requested, and one that has already committed,
is left to finish.

A match in progress uses the match's own crew. Operator level 2 does not bypass repair on an owned ship. Level 4
is how an operator commissions a ship, not a way past the crew list.

Vanilla doors, pistons, fluids, containers from other mods, and `/vs delete` are not covered.

## Files

`<world>/voidcraft/ownership/ship-<id>.dat`. A file this version cannot read is renamed beside it with
`.unreadable` and is not overwritten. Restarting the world keeps the crew. Resetting a Fleet Battle deletes only
the match's rows.
