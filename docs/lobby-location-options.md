# Where the lobby lives (Issue #322): options for the owner

Issue #322 needs "a configured lobby region or dimension" where a player lands on first join, after a match and after
leaving one. Nothing is decided yet. These are the two options, worked out far enough to choose between. This note is
for the owner's choice; it is not a decision record.

## Option 1: a configured region in an existing dimension (recommended)

**What it is.** The lobby is a box in a dimension that already exists, by default the overworld around world spawn.
The operator sets it the way the match arena is set today
(`-Dvoidcraft.match.arena=<dim>,<x>,<y>,<z>`, ADR-0124), for example
`-Dvoidcraft.lobby=minecraft:overworld,0,100,0` plus a radius, and later in #324's server config file.

**How it would work.**

- **Landing.** A player who joins for the first time, whose match has ended, or who leaves the queue is teleported to
  the lobby's spawn point inside the box. The match runtime already puts every participant back where they stood
  before boarding (#316), so the lobby only has to be where they stood.
- **Protection.** Inside the box, players are held in Adventure, and the guard Voidcraft already uses for the match
  arena (`MatchBlockGuard`, #314) refuses breaking and placing there. PvP and item use are refused by the same kind of
  event guard. Nothing outside the box changes, so a server can keep ordinary survival play elsewhere.
- **Building it.** Either the operator builds the lobby by hand in that box (a hall, signs, a queue board), or
  Voidcraft places a small default platform the first time the box is empty. Because it is an ordinary place in an
  ordinary world, it is saved, backed up and edited with the tools every operator already knows.
- **Showing queue state.** Queue status, the current match's time left and score, and the next match's ETA go on the
  HUD or the action bar for anyone inside the box. That works the same in a region or a dimension.
- **Checks at boot.** Like the arena (ADR-0124 D1), the box is checked once: its dimension is loaded, it fits the
  build height, and it does not overlap the match arena, a shipyard or space content. A bad setting is refused by name
  at boot rather than found by a player.

**Cost and risk.** Low. No new dimension, no new world generation, no registration or migration of saved worlds, and
it reuses the arena's configuration, checks and block guard. The lobby is one bounded region, so the guard's check per
block event is a box test.

**Trade-off.** The lobby shares a dimension with whatever else the server runs. On a server that is only Fleet
Battle that does not matter. On a mixed server, the operator must keep the box clear of other play, and the boot check
says so if it is not.

## Option 2: a dedicated lobby dimension

**What it is.** A new `voidcraft:lobby` dimension with a generated platform, used for nothing else.

**What it adds over option 1.** Total isolation: nothing else can be built there, and the whole dimension can be
protected without a box test.

**What it costs.** A new dimension type and generator, registered on every server and client; saved-world migration
for servers that already exist (the same kind of work #415 did for the taller space dimension); a dimension change on
every join and every match end; and the platform has to be generated and kept in step with the code rather than
built by an operator. It is more code, more tests and more ways for a world to break, for isolation that a protected
region already gives a Fleet Battle server.

## Recommendation

Option 1. It does everything #322 asks for, reuses what #314, #315 and #316 already built, and leaves room to move to
option 2 later without changing the queue or match code, because both only ask "where is the lobby" and "is this block
in it".
