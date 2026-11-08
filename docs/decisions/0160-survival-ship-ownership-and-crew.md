# ADR-0160: Survival ship ownership and crew

- **Status:** Accepted, 2026-11-08.
- **Developer guide:** [`docs/survival-ownership.md`](../survival-ownership.md).
- **Verification:** `OwnershipBookTest`, `OwnershipCodecTest`, `FileOwnershipStoreTest` on every build.
  `scripts/survival-ownership-security-smoke.sh` is the two-client dedicated-server check. It is not part of `build`.
  A run is claimed only when `scripts/survival-ownership-security-judge.py` exits 0.

## Context

Boarding a hull, or sitting in its chair, is not a claim. Communicator pairing used to ask hull-field occupancy,
which waits on compartment classification, so a player standing on a ship that had just become active was told they
were not aboard. Fleet Battle already decides its own crew. Survival needs a separate record of who owns a hull and
what each person may do, enforced by the server in the same change that writes the record.

Issues #331 and #332 stay open. This record is per world and per ship. It is not a profile, a credit balance, or a
treasury. Principal kind `1` is a player UUID. Kind `2` and an origin of `PURCHASE` are rejected until a later ADR.

## Decisions

### D1. Origin is durable, and only two paths grant an owner

A row's origin is `PLAYER_ASSEMBLED`, `OPERATOR_COMMISSION`, `SYSTEM`, `MATCH`, or `UNKNOWN`. An owner is written
only when a real `ServerPlayer`'s `useOn` of `valkyrienskies:ship_assembler` returns after creating exactly one new
engine id, or when a permission-level-4 operator commissions the ship they are standing on. A null player, a thrown
use, and any other count of new engine ids grant nothing. A key that already has an owner is not granted again.
An `UNKNOWN` row created because the ship appeared before that use returned may still be adopted for that engine id.
`SYSTEM` and `MATCH` are not commissionable. A live match answers `MATCH` and does not read the survival row.
`UNKNOWN`, `SYSTEM`, and a match that is not live keep today's rules (`LEGACY`).

### D2. Permissions are named, and a role cannot grant past itself

`ShipAccessPolicy` answers one of fifteen permissions. Owner has all of them and may transfer. Captain has all
except configure and transfer. Officer has the stations except the captain's chair, plus transporter, pair, recall,
repair, cargo, doors, and hull. Crew has pair, recall, doors, repair, cargo, and Helm unless that switch is off;
hull only when that switch is on. Guest has doors only. A switch cannot give a Guest the captain's chair. A captain
cannot grant Owner or Captain, and can grant Officer only while that switch is on.

### D3. The server enforces the same record the commands write

On an owned ship, a denial refuses hull break, place, and bucket use, cargo containers (chest, barrel, shulker),
voidcraft interior doors, repair (including a level-2 operator who is not a member; level 4 is the commission path),
and station use after the match check and before proximity. Server seats are unchanged. Losing pair drops that
player's pairings on that ship. Losing a station permission releases that player's open session on that ship;
losing only `CONFIGURE_SHIP` (Owner becoming Captain after a transfer) does not. Another ship they belong to is
left alone. Vanilla doors, pistons, fluids, other mods' containers, and `/vs delete` are not covered.

### D4. Files

One file per ship at `<world>/voidcraft/ownership/ship-<ShipKey>.dat`, schema 1, CRC32, write to `.tmp` then move.
A file this runtime will not read is renamed `.dat.unreadable`. The game thread queues a snapshot. One thread named
`voidcraft-ownership` writes. Shutdown flushes. Bounds: 64 members, 16 invitations, 32 ships per player, invitations
last 72 hours, and the audit ring holds 32 lines. An engine id that does not match the row denies access. A retired
key is tombstoned. A new hull gets a new key. Match reset deletes only `MATCH` rows.

### D5. Players use `/shipcrew`

`/shipcrew` needs no developer flag and no operator level. The ship is the one carrying the caller when they are a
member, otherwise the ship they selected with `/shipcrew use`, otherwise their only ship. The client never supplies
a ship id. Refused commands write nothing. `/voidcraft ownership commission <player>` is permission level 4 and
commissions the ship the operator is standing on. The same service is what a later crew screen calls.

## Consequences

Existing unclaimed ships stay usable under today's rules until an operator commissions them. A scenario or dev ship
marked `SYSTEM`, and a match ship marked `MATCH`, cannot be commissioned. A creation path that forgets the mark
leaves the ship `UNKNOWN`: unclaimable by boarding, still commissionable by an operator. Losing recall cancels
that member's recall before its commit. Losing transporter operation aborts the pre-commit cycle they last
requested on that ship and leaves another member's cycle alone. A cycle that has already committed finishes.
Pairing is dropped when pair is lost. Open station sessions on that ship are dropped only when their
station permission was lost in the same mutation (losing only `CONFIGURE_SHIP` leaves them open).
