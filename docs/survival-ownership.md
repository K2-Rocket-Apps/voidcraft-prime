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

## The crew page

The Captain console's Crew tab (key 0, after the Viewer tab) and the Voidcraft menu's Crew invitations page call
`/shipcrew`'s service. They do not decide permissions. The server picks the ship. An invitation accept sends the
invitation id only.

The Captain tab can invite (using the selected role), set a member's role, withdraw a pending invitation, remove a
member, leave, and offer an ownership transfer. Remove and transfer each take a second confirm click (`Sure?`) on
the same name; Withdraw next to Transfer aborts an armed transfer confirm. The roster marks each member online or
offline. The inbox shows each invitation's remaining time and any ownership offer waiting for the player; Accept
ownership / Decline name that ship's display name so the server matches the offer without a client ship id.

The owner's switches are on that tab: Crew Helm, Crew hull, and whether a Captain may grant Officer. Turning a
switch off takes that permission from the crew who had it, on that ship, through the same path as removing them.

`voidcraft:crew_notice` is one line. It waits while a screen is open and does not take the mouse. Joining with
invitations waiting sends that line and the inbox. `voidcraft:crew_query`, `voidcraft:crew_action` and
`voidcraft:crew_snapshot` carry the page's asks, presses and answers.

`scripts/survival-crew-gui-smoke.sh` is the two-client check of that page and the inbox. It counts only when
`scripts/survival-crew-gui-judge.py` exits 0.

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

An owned ship is also protected from collisions she did not drive (Issue #670,
[ADR-0178](decisions/0178-collision-protection-and-ramming-attribution.md)). A stranger who rams her crushes only
their own hull: hers stands rigid. A head-on, where both ships closed, crushes both. Two ships of the same owner
always crush each other, and a ship always takes the damage of terrain she flies into, unless she was being towed
by somebody else's tractor beam.

## Files

`<world>/voidcraft/ownership/ship-<id>.dat`. A file this version cannot read is renamed beside it with
`.unreadable` and is not overwritten. Restarting the world keeps the crew. Resetting a Fleet Battle deletes only
the match's rows.
