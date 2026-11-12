# ADR-0121: The authoritative ship combat status, and a tube that launches only on power it was served

- **Status:** **Accepted.** The measure of DESTROYED (core loss *or* a structural threshold), fixing #239 in the same
  change, counting a loss of generation on its own, and disclosing the status to enemies only through their sensors
  were chosen by the repository owner from written options in the Issue #312 session on 2026-10-13. The numbers
  below (the 50% structural threshold, the 64-block floor, the one-second grace) are this record's defaults.
- **Decision date:** 2026-10-13
- **Owning issue:** [#312](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/312), on the M1 critical path of
  roadmap #335. It also closes [#239](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/239).
- **Builds on:** [ADR-0120](0120-fleet-battle-alpha-match-model.md) D4 (the per-ship states and their transitions),
  [ADR-0068](0068-one-ship-condition-and-honest-damage-control.md) (the one ship condition and its ledger),
  [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md) (the disclosure matrix), [ADR-0087](0087-engage-all-ship-automation.md),
  [ADR-0096](0096-console-engage-all-weapons-free-and-screenless-server-seats.md) and [ADR-0106](0106-fire-at-everything-pursue-and-destroy-and-return-fire.md)
  (ENGAGE ALL and return fire).
- **Amends:** ADR-0068 (two condition kinds), ADR-0031's matrix (one row), ADR-0096 D2 (a target out of the fight is
  never come back for), ADR-0106 (a pursuit stands down when its target is out of the fight).

## Context

ADR-0120 D4 defines three per-ship states and leaves their measure to #312. Before this record "out of the fight"
was three scripts: `FleetScenario.outOfTheFight` (a turret gone, or starved for three scores),
`CombatSteps.awaitDisabled` (a staged sequence of presses), and ENGAGE ALL setting a "disarmed" target aside
until nothing armed was left, then coming back to it. The last is why the Cosco kept firing at a wreck in the duel
(`verification/duel/README.md`): the wreck stayed in her sensors, and nothing said it was out.

#239 made "cannot fire" undefinable from power: a torpedo tube launched whether or not anything served it.

## Decision

### D1. One status per ship, with its cause

`ShipCombatStatus` is `OPERATIONAL`, `MISSION_KILLED` or `DESTROYED` (`dev.voidcraft.model.combat`), held in a
`ShipCombatRecord` with an immutable `CombatStatusCause`: which capabilities are lost, which rule destroyed her,
the hull's block counts, and up to 16 pieces of lost equipment (`LostEquipment`: component, type, cell, the
capability it served, how it was lost, and the `StrikeProvenance` of the committed damage that last struck it:
the source ship when the damage was attributed, the plan's cause reference, and the tick). `ShipCombatStatusSystem`
(`dev.voidcraft.domain.combat`) is the one place it is derived; `ShipCombatStatusRules` is the rule set as a pure
function.

`OPERATIONAL` and `MISSION_KILLED` move both ways, as ADR-0120 D4 requires: repair brings a ship back the moment she
can fight again. `DESTROYED` is terminal. `reset(ship)` returns a ship to a fresh record for the match runtime (#313)
and for `/voidcraftdev status reset <ship>`; `/voidcraftdev inspect status <ship>` reads the record (D11).

### D2. Mission-killed: a fielded capability lost

A ship is judged only on what she has **fielded**: a capability counts once it has been available at least once,
and then for good. A target drone with no gun is never mission-killed for having none, and a hull still being
built is not mission-killed by a gun not yet wired.

| Capability | Available while | Lost to damage when |
|---|---|---|
| Weapons | an intact core weapon (a `weapon/*` mount or `launcher/mount`) can fire or be powered to: a capacitor holding a shot, a tube its last allocation served (D7), or a network delivering power reaching it. A tube also needs an intact magazine feeding it a round its class fires (`NO_MAGAZINE` when none is); an empty one reloads, so it counts. | no core weapon is left intact |
| Propulsion | an intact propulsion actuator is reached by a network delivering power | no actuator is left intact |
| Power | an intact generator, and some network delivering power (generation or storage discharge) | no generator is left intact (which is D3's core loss) |

"Reached by a network" is read from the network the allocator would attach the load's cell to in the topology of
its last solve (`PowerAllocationSystem.networkAt`), and "delivering" from that solve's per-network flows. Point
defense, magazines and tractor emitters are not core weapons (as in ADR-0068's `SystemFamily.core`).

### D3. Destroyed: core loss or a broken hull

`DESTROYED` when either holds:

- **Core loss:** every generator she has fielded is destroyed or gone, and none is left intact or merely
  inoperative (a scrammed plant can be restarted). A generator taken off her whole, never struck by committed
  damage, is a refit, not a loss: it is subtracted from what she fielded, so a crew that swaps a reactor is not
  destroyed for it.
- **Structural:** her hull has lost at least **50%** of the most blocks it has held, once that peak is at least
  **64** blocks. The count is `ShipBlockPort.occupiedBlockCountOf`, which the Valkyrien Skies adapter answers from
  bounded resident section counts (at most 512 sections). It is taken on the first derivation and again after a
  structural change, at most once every 40 ticks per ship and for at most **one** ship a tick across the server, so
  a wave of structural changes cannot stack counts into one tick. Only a Voidcraft-committed change (a damage plan)
  can count toward destruction: a structural change with no plan (a builder breaking blocks by hand, a fixture
  rebuilt) re-baselines the peak to the count taken after it, so dismantling a hull is not destroying it. A hull too big for that bound (the Cosco, the Tempest) has no count,
  and the structural rule does not judge it; ADR-0120 D3 keeps those hulls out of matches.

### D4. Grace and cadence

A loss to damage (no core equipment of a capability left intact) counts at once. A loss with intact equipment
(no power reaching it, or a tube with no magazine) counts only after it has held for **20 ticks**: for a tick or
two after every hit a ship's topology is being rebuilt, and an unsolvable allocation is waited for (up to 40 ticks)
rather than read as no power. A return to `OPERATIONAL` counts at once, except that an allocation that cannot be
read never brings a ship back: while it is unknown she keeps the status she had, and an unknown read does not end a
grace already running. A network counts as supplied when it generates, discharges storage, or holds stored energy in
a battery the published topology places on it, so a ship running on her batteries is not called unpowered.

### D5. Change-driven derivation

A ship is derived again only when something that can change her answer changed: a committed component event of a
weapon, launcher, magazine, thruster or power component that moved its operating state or its readiness (a
capacitor crossing one shot, a tube gaining or spending its served power, a breaker thrown), a committed damage
outcome, a structural change, the expiry of a grace, or her allocation's topology version or set of supplied
networks changing. A derivation reads the capability indexes of her weapons, launchers, magazines and thrusters,
the `ComponentConditionLedger`'s generator tallies and lost power components, and her allocation's flows. At most
16 ships are derived per tick; the rest wait. It runs once per Voidcraft tick after every commit (after
`flight.commit`, before persistence and publication).

### D6. Persistence

Each ship's record is saved under `<world>/voidcraft/combat-status/ship-<id>.dat` (CRC32-framed, schema 1,
`CombatStatusCodec`), on the hazard persister's pattern: dirty records are written at P10, a retired ship's file
is deleted, an unreadable file is reported and left byte for byte (it is neither overwritten by a later save nor
deleted on retirement, and the ship is derived afresh), a file whose record names another ship than its file name
is unreadable, and a saved record is installed in P2 once its ship is active again. What it latches (fielded capabilities, the most generators, the peak block count) cannot be
re-derived from a ship that has since lost them; a grace in progress is not saved and starts again.

### D7. #239: a tube launches only on power it was served

`LauncherState` gains `powered`: true after a tick in which the tube asked for its launch power and was served all
of it, false after a launch, while cycling, and for a tube just registered. `LauncherPowerHeatMath.launch` refuses
an unpowered tube with `LauncherFaultCode.UNPOWERED` after cooldown and heat (the order a capacitor is checked in).
The fault is `INSUFFICIENT_RESOURCE` at the station boundary, `NO_POWER` on the fire-result channel and in the bank
planner, and CHARGE or NO PWR on the Tactical console's ordnance rows (and "unpowered", rather than "charging", in a bank's
hold reason when the allocation left it unfed). `LauncherExtensionCodec` writes schema 2 and
reads schema 1 as unpowered. `LauncherSystem.solve` no longer rewrites a tube whose state did not change.

Every rig that relied on the defect is repowered, not weakened: the Issue #31 torpedo boat's tube has a trunkless
warp-class plant of its own; the block-built placement test places a reactor core beside its tube. The developer
fixture rig's tube stays isolated as that rig documents, so `/voidcraftdev fire` on it is now refused for want of
power, and its station-path test serves it explicitly beside a new case that shows the refusal.

### D8. Publication

- **The match runtime:** `ShipCombatStatusSystem.addListener` delivers a `ShipCombatStatusChange` (before, after,
  tick) on every change of status.
- **Her own crew:** ADR-0068's one ship condition carries `MISSION_KILLED` (one cause per lost core component, or
  none when only power is lost) and `SHIP_DESTROYED`, both critical and announced to everyone aboard. They reach the
  console lights, the alert strip, the HUD and the systems display through the existing channels, with their
  subjects only for a seat whose role they are relevant to (Helm, Tactical, Engineering, Damage Control).
- **Anyone else:** only through their own sensors. `KnowledgeField.COMBAT_STATUS` is one coarse bit (in the fight,
  or out of it) disclosed from `BETTER` up with no role gate, contributed by `CombatStatusTruthContributor`. Which
  state, and every part of the cause, stay with her crew.

### D9. Automation

ENGAGE ALL and return fire read the bit from their own seat's knowledge, as ENGAGE ALL already read "disarmed". A
contact the seat sees out of the fight is never chosen, tracked or answered; a current target that becomes so is
dropped on the tick the seat learns it, and ENGAGE ALL re-evaluates at once. Return fire is the one exception: it
keeps answering a ship its seat sees out of the fight while that ship's own fire has struck her in the last 60 ticks,
so a mission-killed ship that still holds a charged shot (a capacitor keeps one; see Consequences) cannot fire it for
free. ENGAGE ALL does not take that exception: it is the issue's "stops shooting at a wreck", and return fire is the
automation that answers a shooter. When nothing in the fight is left it
completes and holds station, naming how many it left alone. A pursuit stands down as TARGET DESTROYED. A seat that
has only detected a contact has no evidence and fights it as before.

### D10. Scenario outcomes

`FleetScenario` reads the status: a corvette is out while it is not `OPERATIONAL` (or its hull is gone), VICTORY
when none is in the fight, DEFEAT when the Endeavour is `DESTROYED` or `MISSION_KILLED` for longer than ADR-0120
D4's 60 s window; its private `outOfTheFight` is gone. `CombatSteps.awaitDisabled` (dogfight, ambush) keeps its
scripted beats and calls its outcome only once the status says the ship is out, naming it. The flagship's
destruction is checked before VICTORY, so a tick that ends both sides calls DEFEAT.

### D11. Developer tooling

`/voidcraftdev inspect status <ship>` prints the record: status and since when, its cause, what she fielded, the
most generators and blocks, the count at the last derivation, a power loss held in its grace, and every listed piece
of lost equipment with the tick, ship and cause reference of the damage that struck it. `/voidcraftdev status reset
<ship>` calls `reset` (D1): the way back from a status that should not stand, such as one saved before a fixture was
rebuilt. It changes no block, component or power state. Both sit behind the dev-commands flag and permission level
4 like the rest of the suite (`DevCombatStatusCommandsTest`).

## Consequences

- A gunship corvette whose turret is gone but whose tube is still powered is still in the fight. The fleet battle is
  won by taking every weapon a corvette has out, not only the one it is using.
- A ship that never fires keeps a charged capacitor, and with it one shot: she stays `OPERATIONAL` until she spends it
  or loses the gun. That is the honest answer, and why the in-process wreck case gives the gunship a gunner.
- One knowledge field and one launcher fault are appended to their wire enums. The two alert kinds are inserted at
  the **top** of `ShipAlertKind`, because its declaration order is its priority; every ordinal after them moves by
  two. The alert codec carries kinds by ordinal and range-checks them, and client and server ship in one jar, so no
  saved or mixed-version state carries an old ordinal.

## Measured cost

`CombatStatusTickCostTest`: `scenario fleet 8` in-process (the Endeavour and eight corvettes, the corvettes
firing), 600 ticks after a 200-tick warm-up, on this session's container (Linux, OpenJDK 17, the fake Ship API):
the combat status stage costs p50 0.023 ms, p95 0.059 ms, max 1.240 ms, mean 0.033 ms a tick, against a whole tick
of p50 3.411 ms and p95 6.396 ms. It derived 7 ships in 600 ticks, never more than one in a tick. The test asserts
the bound (never more than 16 a tick, far fewer derivations than ship-ticks), not the wall time.

That figure is the fake adapter's block count, which is free. The Valkyrien Skies adapter's
`occupiedBlockCountOf` walks resident section counts and, for a section the bound clips, its cells: its cost on a
real server is **not measured**. The recount budget (one ship a tick, each ship at most once in 40 ticks) bounds how
often it runs, not what one run costs; a live measurement on the reference server is owed before matches run on it.

## Verification

- `./gradlew build`.
- Unit: `ShipCombatStatusSystemTest` (every status from registry and ledger state: partial weapon loss, a tube served
  0 W, a charged capacitor, the power grace, propulsion, repair, core loss, the structural threshold and its floor,
  the change-driven cost, install), `ShipCombatRecordTest`, `DisclosureMatrixTest`, `LauncherPowerHeatMathTest`
  (served 0 W, part, all; off its cycle; check order).
- Integration: `EngageAllIntegrationTest.ceasesFireOnAWreckHerSensorsStillHoldOnceItIsOutOfTheFight` (the duel case:
  real fire mission-kills a gunship, the cause names what her fire destroyed and her ship, ENGAGE ALL stops within
  20 ticks while her sensors still hold the wreck and completes, her crew are told one bit through the production
  projector and codec, the gunship's own Damage Control is told which gun), `FleetScenarioIntegrationTest` (VICTORY,
  DEFEAT on destruction, the repair window both ways), `LauncherFireIntegrationTest`
  (a tube behind an opened breaker cannot launch, and launches once it is closed).
- Persistence: `CombatStatusPersistenceTest` (round trip, corruption and future schema refused, restart restores,
  retirement deletes, an unreadable file is left byte for byte), `LauncherExtensionCodecTest`.
- Developer tooling: `DevCombatStatusCommandsTest` (a restored wrongful `DESTROYED` read and reset; a server
  without the system refuses both).
- Review: one independent review by a separate agent context of the same model family (not cross-model; the owner
  did not ask for one). It found three major issues: an out-of-the-fight ship that still holds a shot was never
  answered by return fire; a dismantled hull, a refitted generator or a scrammed plant could be called `DESTROYED`
  (and an unknown allocation could restore a ship); and the structural recount had no per-tick bound. It also found
  minor ones: an unreadable file overwritten by the next save, a battery-only network read as unpowered, a missing
  magazine reported as unpowered, a bank hold misworded, the flagship's destruction checked after victory. Each was
  fixed and re-verified by running the tests named above, with new cases in `ShipCombatStatusSystemTest`
  (dismantle, refit, scram, unknown power, batteries) and `CombatStatusPersistenceTest` (unreadable not
  overwritten, misnamed file). The VS adapter's count cost (Measured cost) is stated, not fixed.
- Not run: any live server or client script. `scripts/combat-scenarios-live.sh dogfight` was not run in this session;
  its outcome line now carries the status, and the in-process `DogfightScenarioIntegrationTest` shows it
  (`Raider DISABLED: DESTROYED, every generator lost; ...`).

## Alternatives considered

- **Server truth for automation.** Simpler, but a bot would know more than a human gunner at the same console. The
  owner chose sensor disclosure.
- **Routing around #239** (counting a tube as a weapon only while served). Smaller, but it left the defect in the
  game. The owner chose to fix it here.
- **Weapons or propulsion only.** Generation then counts only through its effect. The owner chose to count it on its
  own, so a ship whose plant is out is called out a second after it.
