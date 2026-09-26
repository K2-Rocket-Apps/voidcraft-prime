# ADR-0055: Live fire through a server-origin station seat, the cascade rig, and who mints a damage sequence

- **Status:** **Proposed** — Issue #107 adds `/voidcraftdev fire`, `/voidcraftdev door`, and
  `/voidcraftdev fixture cascade`; Issue #108 replaces the contact fuse's end-of-tick point sample
  with a swept test; and Issue #31's live run, `scripts/torpedo-cascade-smoke.sh`, drives the whole
  torpedo cascade on four real dedicated-server boots. The run found one shipped defect that lost
  every hit after a restart (D5); it is fixed here.
- **Decision date:** 2026-09-25
- **Owner:** [Issue #107](https://github.com/CrazyMan28/voidcraft-prime/issues/107),
  [Issue #108](https://github.com/CrazyMan28/voidcraft-prime/issues/108), and
  [Issue #31](https://github.com/CrazyMan28/voidcraft-prime/issues/31)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0018](0018-station-command-protocol.md),
  [ADR-0026](0026-placed-block-ship-ownership.md),
  [ADR-0027](0027-authoritative-production-damage-engine.md),
  [ADR-0036](0036-guided-weapons-lock-contract-and-point-defense.md), and
  [ADR-0037](0037-end-to-end-cascade-vertical-slice.md)
- **Verification harness:** `DevStationCommandsTest`, `DevCascadeRigTest`,
  `DevCommandsFirePermissionTest`, `StationProtocolTest.serverSeatWaivesOnlyProximity`,
  `SweptContactFuseTest`, `SegmentCellWalkTest`, `DamageStateTest`,
  `CascadeFixtureTest.theNamedCellsAreTheLiveRigs`, `scripts/torpedo-cascade-smoke.sh`, and the
  opt-in live experiment in `scripts/gate-failure-experiments.sh`

## Context

Until now no developer command fired any weapon on a live server, so every combat acceptance run in
this repository stopped at the in-process tier. Issue #31's cascade proved the chain against the
fake Ship API; its live half, its restart half, and Issue #107 were blocked on the same absence.
Issue #107 is explicit about the trap: a developer verb that calls a weapon system directly proves
the weapon system works and proves nothing about the path a crew member's press travels.

## Decision D1 — A server-origin seat waives the proximity query and nothing else

`StationAccessMode` gains `SERVER`, declared last so the ordinal the bridge readout already carries
for the other two modes is unchanged. `StationProtocol.requireContext` answers a `SERVER` seat
without asking the Ship API proximity port, because a headless server has no body to measure.
Everything else stage 0 to stage 10 checks still runs: the session and incarnation, the rate
budget and replay watermark, the role table, the lease (an operator already holding an exclusive
lease keeps it), the station's binding and the ship's liveness, and the handler's own refusal.

No transport can ask for it. The only session a client packet opens is `PhysicalStationHost`'s,
which hardcodes `PHYSICAL`. The mode is narrower than `helm`'s developer grant, which replaces the
station lease itself, and it is the shape server-run automation crew will need too: automation is
"not remote by nature" (`StationPolicy`), and it is not physical either.

## Decision D2 — `fire` and `door` submit through `StationGateway`, exactly as a console does

`DevStationCommands` opens a `SERVER` seat for the invoking actor at the lowest-numbered station on
the firing ship whose role the shipped `StationPermissions` table lets issue the command's domain
— a placed Tactical console for `fire`, a Damage Control console for `door` — acquires its lease,
and submits the envelope. The bus drains it on the next P3 through the shipped
`LauncherFireHandler`, `WeaponFireHandler`, or `AtmosphereDoorHandler`; the composition root hands
that drain to `DevStationCommands.report`, which logs the outcome and closes the seat. The seat
uses one reserved transport session id rather than the actor's own, because a physical console
keys its session on the actor (ADR-0019 D9) and a later incarnation of that id would close the
seat a player is sitting in.

The attack principal is the one `StationAttackPrincipal.from(AdmittedCommand)` mints for the seated
actor, so whether the hit commits is decided by the server's configured damage claims
(`DamageProtectionPolicies.configured`), never by the verb.

`fire` differs from today's Tactical console in two ways, both deliberate: it aims each mount along
its own authored `forward` and names the target ship for a guided launch. The console aims every
mount along ship-local `+Z` and launches with no target, so it cannot launch a guided round at all
— filed as [Issue #235](https://github.com/CrazyMan28/voidcraft-prime/issues/235).

Refusals are named: `MOUNT_NOT_FOUND`, `NOT_A_WEAPON`, `NO_FIRE_CONTROL_STATION`,
`NO_DAMAGE_CONTROL_STATION`, a held lease, a submission-stage code, and afterwards the handler's own.
The flag and the permission level are the suite's: the command tree is registered only under
`-Dvoidcraft.devCommands=true`, and its root requires level 4.

## Decision D3 — The cascade rig is the in-process hull, committed as blocks

`fixture cascade <ship>` commits Issue #31's canonical hull onto the untouched 7x1x7 plate
`ship spawnfixture` assembles, through `ShipBlockPort.commit` — the path damage and repair write
blocks through — and adds Helm, Engineering, and Damage Control consoles on Deck 1. It registers no
component: production discovery authors every conduit, reactor, thruster, life-support unit, door,
emitter, and console from the blocks. The geometry is `DevCascadeHull`, and `CascadeShip.blocks()`
now delegates to it, so the live run and the in-process gate fire at the same hull by
construction; `CascadeFixtureTest.theNamedCellsAreTheLiveRigs` pins the names both suites assert
against.

**Building it for real changed it once.** Placed as blocks, the four auxiliary `power_generator`s
scrammed in turn under the hull's own ~80 W of life-support and thruster demand, and life support
starved. The in-process fixture never saw this; the shared plant is now four `reactor_core`s. The
whole in-process cascade is green on the new plant, and the in-process instrument figures ADR-0037
records are re-measured rather than assumed.

The live hull also differs from the in-process one in two named ways that neither suite hides:
production discovery associates the Deck 5 emitter with `DORSAL`, where the in-process harness
installs it on `PORT` by hand, so a live port hit meets an uncharged region and is bypassed (the
in-process gate owns absorption); and a hull built from blocks starts every room at vacuum, so only
Deck 6, which has life support, is pressurised live.

## Decision D4 — The contact fuse sweeps each armed tick's path (Issue #108)

An armed round's tick segment is walked cell by cell against every ship whose claim the path
samples. `SegmentCellWalk` is an exact Amanatides–Woo traversal in ship-local space, capped by the
segment's own length, which is one tick's travel and so bounded by the munition's top speed.
Candidate ships are found with `shipManagingChunkAt` every half metre along the path — the same
lookup the point sample used — and each candidate is then walked for real occupancy.

**The multi-cell rule:** a path that crosses several solid cells, or two ships, detonates at the
first cell in path order across every candidate, and the detonation point sits a millimetre inside
that cell's entry face so the damage pipeline's own world-to-cell conversion lands on it. The
arming rule is untouched: an unarmed round's path is never tested.

**Cost,** measured with `ProjectileDensityBenchmarkTest` (256 live torpedoes, 30 ticks, this
four-vCPU container, three runs each): per-tick p50 **1.67–3.03 ms** before, **3.04–3.30 ms**
after — about 5 µs per round per tick, dominated by the half-metre claim lookups. Not a budget
claim; ADR-0003 D6 reserves those for `ref-server`.

## Decision D5 — The damage pipeline mints a request's sequence, not its producer

The live restart run fired a second torpedo after two server restarts. It detonated and nothing
happened. `DamageState` keeps one durable replay watermark per **target** ship (ADR-0027 D1), but
weapons and projectiles carried their **attacker's** station command sequence — per session, and
back at 1 in a new process. Every hit on a ship that had been hit before the restart was refused
`STALE_SEQUENCE` and silently lost, and even without a restart two attackers with different
counters could refuse each other.

`DamageState.mintRequestSequence(ship)` mints strictly above both the durable watermark and every
sequence minted this process. `ProjectileSystem`, `WeaponSystem`, and the damage developer command
mint at the moment they build a request. ADR-0027 D1's guarantee is kept exactly: a request already
accepted is refused if it is submitted again, including after a restart.

## Decision D6 — What the live smoke proves, and what it does not

`scripts/torpedo-cascade-smoke.sh` boots four dedicated servers and asserts 53 checks from the
server's own `inspect` output and the bus's drain outcome, never from the verb's own success line:
the refusal paths; the launch through the Tactical station; block loss; compartment topology and
power-graph change; the aft run isolated; the port thruster `POWER_STARVED` and Helm's feasible
actuators falling from four to three; the armed door closing itself; Deck 6 port venting while
starboard holds; `/voidcraftdev` absent without the flag; the outcome surviving two restarts
unchanged; and a second hit, stopped mid-vent, finished exactly once by the next boot. Against a
seeded launcher handler that reports every launch applied without launching, it fails 25 checks.

It does not observe a rendered frame or a played sound, and its torpedo is unguided — guidance
quality comes from the firing crew's sensor knowledge, and a headless server has no seated observer
to hold a lock — so the attacker is placed exactly abeam of the aim point and guidance stays the
in-process gate's (`CascadeCompositionTest`). It does see Valkyrien Skies integrate gravity with no
player connected: a plate assembled ten metres up falls, so both plates stand on the ground and the
launcher is carried up on a column.

## Consequences

- Issue #107's blocker on every combat acceptance run is gone; the next weapon issue has a verb and
  a rig.
- A server restart no longer silently eats hits, which was reachable by any player whose ship had
  been hit before the server last restarted.
- The canonical cascade hull is one definition, and building it for real is part of the gate.
