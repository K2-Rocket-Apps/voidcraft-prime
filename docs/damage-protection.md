# Server damage claims

Voidcraft reads `voidcraft/damage-claims.txt` under the server world's root at startup. Only a
permission-level-4 operator may reload it with `/voidcraft protection reload`. The file is server
owned; client packets cannot supply claims, attacker identities, or protection verdicts. When
`config/voidcraft-server.json` has a `protection.claims` array, those claims are used in place of the file
([`server-operations.md`](server-operations.md)).

Each non-comment line grants damage permission for one target ship:

```text
ship.12=550e8400-e29b-41d4-a716-446655440000
ship.13=550e8400-e29b-41d4-a716-446655440000,actor:71
```

The first principal is the owner; comma-separated principals are allies. Player UUIDs map to the
same stable actor key used by station sessions. `actor:<positive-id>` names a server automation
principal. Operators must obtain current `ShipKey` values from their server's authoritative ship
identity records; ship epochs are checked separately during damage admission. A claim for ship 12
does not authorize damage to any other ship. Adding a claim is an explicit grant. A ship no claim names
follows the `-Dvoidcraft.damage.unclaimed` setting below, which is `open` by default.

The file is capped at 1 MiB, 4096 ships, and 64 allies per ship. Duplicate or malformed entries
refuse the entire reload and retain the prior snapshot. Under `protected`, removing the file denies every
hit as `PROTECTION_UNCONFIGURED`, and a configured file with no target entry returns `CLAIM_UNKNOWN`.
Under `open`, both allow a hit whose attacker is known. A hit without server-resolved provenance returns
`ATTACKER_UNKNOWN`. A known but unentitled attacker returns `CLAIM_DENIED`. Claims are evaluated when damage resolves and again
immediately before the P8 physical commit. If a previously admitted claim changed, the commit
refuses with `CLAIM_CHANGED` and leaves hull, shield, journal, invalidation, and replication
unchanged. Durable pre-v2 queued damage migrates with unknown provenance and is denied until
replaced by an attributed server request.

Station shots use the actor and session from the validated live station lease. Automation shots
resolve their actor from `ServerAutomationActors`, bound to the source ship's exact incarnation
by trusted server automation state; the fire/launch request has no actor field. The production
registry starts empty, so automation fire is refused as `ATTACKER_UNKNOWN` until a server system
registers a principal. No public fire or launch overload accepts raw automation provenance.
Launched projectiles retain the resolved principal through flight and detonation. The
protection decision is never persisted as an
approval; retries, restarts, and delayed effects check the current claim.

## Ships nobody has claimed (ADR-0067 D6)

A claim — a file line, or a scope a trusted server system opened — always decides for the ship it
names. `-Dvoidcraft.damage.unclaimed` decides for every other ship, which on a server with no claim
file is every ship a player built:

- `open` (**the default**): any server-attributed attacker may damage an unclaimed ship. A hit with no
  attributed attacker is still `ATTACKER_UNKNOWN`.
- `protected`: Issue #23's original refusals — `PROTECTION_UNCONFIGURED` with no file,
  `CLAIM_UNKNOWN` for a ship a file does not name.

The server logs the setting at startup. Protecting every unclaimed ship by default meant a player
could build and arm a ship, fire on another and see nothing happen to it, with no in-game way to learn
why. A shot the claims refuse now reaches its Tactical seat as `NOT AUTHORISED`
([`tactical-console.md`](tactical-console.md)), so an operator who chooses `protected` leaves players
an answer. To protect particular ships under `open`, claim them in the file.

It fails closed when the intent is unclear. A claim file that exists but does not parse at startup
refuses **every** hit (`CLAIMS_FILE_INVALID`) until `/voidcraft protection reload` loads a valid one; a
later bad reload keeps the previous claims. A setting that is neither `open` nor `protected` means
`protected`, and the server logs the value it rejected. Existing servers with a claim file: ships the
file does not name are now open, where they used to be refused as `CLAIM_UNKNOWN`.

Minecraft/environmental damage uses the separate server-world principal
`actor:9223372036854775807`, with no fabricated source ship or IFF attacker relationship. This is
how a normal TNT or other world-engine explosion can be explicitly authorized without pretending a
player or another ship fired it. A protected ship must grant that actor just as it grants any other
attacker, for example `ship.13=actor:9223372036854775807`; otherwise the usual claim policy denies
the damage. See [ADR-0064](decisions/0064-generalized-shield-damage-boundary.md).

## Tractor beams ask the same question (ADR-0072 D9)

A tractor beam damages nothing, but it asks this policy before it latches, with the same principal
a station shot carries and a zero-energy probe (cause `tractor:engage`), so a claim decides who may
put a beam on a ship exactly as it decides who may shoot it: the owner and allies may, anyone else is
refused as `TARGET_PROTECTED`. The one refusal a tractor reads as permission is
`PROTECTION_UNCONFIGURED` — "nobody has said who may damage this ship" — because a non-damaging
interaction is allowed when protection is unconfigured (the owner's answer to the tractor plan's open
question 6). `ATTACKER_UNKNOWN`, `CLAIM_UNKNOWN`, `CLAIM_DENIED` and `CLAIMS_FILE_INVALID` still refuse.
An operator who wants a ship safe from tractors claims it in the file. See
[`tractor-beams.md`](tractor-beams.md).

## Scoped claims for ships the server created itself

A developer scenario ([ADR-0058](decisions/0058-one-command-combat-scenarios.md)) creates its own
ships and must say who may shoot at them without rewriting the operator's file.
`ScopedDamageClaims` holds claims that trusted server state grants, in memory, for ships it
created, under a scope (one scenario run) that revokes them all at once. The policy consults a
scoped claim only for a ship the file does not name: a grant for a ship the file claims is refused,
one scope cannot take another's ship, at most 64 ships hold scoped claims, and with no file and no
scoped claim a hit is `PROTECTION_UNCONFIGURED` under `protected` and allowed under `open`. Nothing grants a scoped claim outside
`/voidcraftdev scenario`, which needs `-Dvoidcraft.devCommands=true` and permission level 4.

## Match ships answer to their side (Issue #314)

A ship a match owns ([ADR-0123](decisions/0123-match-sides-crew-gated-consoles-and-side-claims.md)) is judged by her
side, before any scoped claim and whatever `-Dvoidcraft.damage.unclaimed` says. The file still speaks first for a
ship it names.

| Shooter | Verdict |
|---|---|
| A ship of the other side, or, with no source ship, a crew member of the other side | allowed |
| A ship of her own side, her own hull included | refused, `FRIENDLY_FIRE` |
| A ship outside the match, an actor who crews no match ship, or the environment | refused, `NOT_IN_MATCH` |

The match runtime writes the sides, and its reset clears them. Outside a match, nothing in this section applies.

## Collisions answer to responsibility (Issue #670)

Contact damage has no attacker, so claims cannot decide it by entitlement. The server measures who drove the contact
(each ship's own share of the closing speed) and decides
([ADR-0178](decisions/0178-collision-protection-and-ramming-attribution.md)):

| Contact | Verdict |
|---|---|
| Terrain | allowed |
| The damaged ship drove it (alone or head-on) | allowed |
| Same survival owner | allowed |
| Match ships of opposing sides | allowed (`-Dvoidcraft.match.ramming=off` refuses, `COLLISION_RAMMING_OFF`) |
| Match ships of one side | refused, `FRIENDLY_FIRE` |
| A match ship and a ship outside the match | refused, `NOT_IN_MATCH` |
| A protected ship (claimed, scoped, owned, or unclaimed while protected) that did not drive it | refused, `COLLISION_NOT_RESPONSIBLE` |
| Anything else | allowed |

A refused hull stands rigid in the crush split, so the rammer takes the work.

## Live verification

On a qualified Linux host with the repository's pinned JDK 17, run `./gradlew build`,
`scripts/dedicated-server-smoke.sh`, and `scripts/client-smoke.sh`. These check packaging,
server-only class loading, shutdown, and the client entry point. They do not by themselves
exercise an authorized combat hit. For that, run a dedicated server with the actual Voidcraft mod,
the Valkyrien Skies pin, and two clients. Before starting, put a claim for the intended target's
current `ShipKey` in the server world's `voidcraft/damage-claims.txt`; after any edit, issue
`/voidcraft protection reload` from the server console or a level-4 operator. Keep developer
commands disabled for this run.

Record the following from authoritative server state, including the claim-file revision, actor UUID,
source and target ship keys and epochs, queue IDs, policy reason, shield charge, block sample,
component health, journal entries, and the two clients' visible impacts:

1. Seat the entitled UUID at a real Tactical station, acquire its lease, fire at the claimed target,
   and confirm one attributed queue entry and one P8 commit. Verify actual shield loss and/or hull
   or component mutation and a matching committed causal outcome, with only entitled observers
   receiving the role-scoped damage projection.
2. Reload the same target claim with another UUID as owner and repeat the shot from the original
   station. Confirm `CLAIM_DENIED` or `CLAIM_CHANGED`, no committed shield/hull/component/journal
   effect, and no client impact packet. Also verify that an unknown actor fails closed, and that under
   `-Dvoidcraft.damage.unclaimed=protected` a missing target claim and a missing file do too, each with
   its own reason token.
3. Queue a shot, delay its P8 commit, change the claim, and confirm the saved principal is rechecked.
   Restart with an attributed queued shot and confirm its actor survives; replaying a pre-v2 queue
   entry must remain `ATTACKER_UNKNOWN`. Launch a guided round before claim change and confirm its
   delayed detonation retains the launch actor but obeys the current claim.
4. Seed a protection denial into the #107 block-loss smoke scenario and confirm the smoke reports
   failure while the block remains present. Remove the denial and rerun; the block must disappear
   through the normal physical commit path. Capture both runs and the #31 torpedo cascade with the
   configured provider, along with queue/commit CPU and allocation percentiles.

The #31 cascade regression suite uses a real claim file and reloadable production policy; its
denied variant asserts that the same launched round leaves no shield or hull impact. That fixture
does not replace the dedicated-server evidence above.
