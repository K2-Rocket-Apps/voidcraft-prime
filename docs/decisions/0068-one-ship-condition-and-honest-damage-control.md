# ADR-0068: One ship condition, derived once, and a Damage Control console that shows the damage

- **Status:** **Accepted**
- **Amended by:** [ADR-0121](0121-authoritative-ship-combat-status.md): the condition also carries `MISSION_KILLED` and
  `SHIP_DESTROYED`, read from the ship's combat status.
- **Decision date:** 2026-09-27
- **Owning request:** the repository owner's report that a visibly wrecked Endeavour — hull ~87%,
  power ~2%, weapons 0/3, sensors 0, atmosphere unavailable, eighteen thrusters offline — read
  `Ship condition: NOMINAL` on the Master Systems Display and "All systems nominal" on its Overview,
  "Condition NOMINAL" on Tactical with the forward face at 0% and the turret gone, and "No open
  hazards or repairs" / "No active breaches" on Damage Control after whole sections had been blown
  off. There is no separate GitHub issue.
- **Amends:** [ADR-0056](0056-ship-alerts-aggregation-relevance-and-combat-hud.md) D5 (what the ship
  level is, and the passenger's level); [ADR-0019](0019-bridge-stations-alerts-and-external-view.md)'s
  `BridgeAlertView` invariant; [ADR-0061](0061-whole-ship-systems-display-and-the-captains-feed.md) D3
  (one more field on the wire) and the Overview's priority list.
- **Verification:** `ShipConditionIntegrationTest` (the sandbox Endeavour hit through the production
  `DamageEngine`, every surface projected through its production projector, repaired through
  `RepairSystem`, back to nominal), `ShipConditionDerivationTest`, `ComponentConditionLedgerTest`,
  `RepairDamageListenerTest`, `PowerConsumerShareIdleTest`, two new `PowerAllocatorTest` cases,
  `DamageControlReadoutWireTest`, `DamageControlFitTest`, the widened `BridgeReadoutPacketTest` worst case,
  `SystemsDisplayConditionTest`, `ShieldCardLayoutTest`, every `./gradlew build`.

## Context — why the screens disagreed

There were three independent "ship condition" pipelines, and none of them looked at component
health or at power loss:

1. `BridgeAlertSystem` → `voidcraft:bridge_readout` → the MSD header, Tactical's, Engineering's and
   Helm's condition lines, the console arrays and the border colours. Its only inputs were reactor
   heat, a reactor not producing (at most `CAUTION`), network overload, shield alarms, active
   decompression and fires.
2. `ShipAlertConditions` → `voidcraft:ship_alerts` → the alert strip and the combat HUD: (1) plus
   propulsion, weapon heat and jamming, plus events, and never reconciled with (1) — so the strip read
   `WARNING` while the header above it read `NOMINAL`.
3. The Captain's client, which classified the ship again from the systems projection and admitted
   only breaches, scrams, collapsed faces, hot cores and destroyed or offline components to its
   Overview.

Beneath them:

- A hull breach was a 10-second event, not a condition.
- `PowerConsumerShare.fraction()` returned `1.0` at zero demand, so an isolated idle thruster read
  as fed until the stick moved. That is why PROPULSION OFFLINE flickered.
- `RepairSystem` created work orders only from `DamageEngine` commits. Reactor overheat, emitter
  overload, weapon overheat and fire damage components through the registry directly, and fires
  burn blocks through `ShipBlockPort.commit`, so all of that damage produced no task.
- Damage Control's breach list was the decompression channel's pressure sources *this tick*. A room
  that had finished venting read "No active breaches", and so did a hull whose solve had degraded.
  Its bulkhead list held only the tick a door acted. Its task list never carried the decompression
  system's seal and bulkhead tasks, although the decompression channel did.
- A damage plan's cause reference may run to 256 characters. `DamageControlTaskContext` accepts 32.
  `RepairSystem.damageControlTasks` (and `HazardSystem.solve`) therefore threw on a long one, and the
  seat lost its whole bridge readout — condition included — until the task went away.

## Decisions

### D1. One derivation, `ShipConditionSystem`, and every surface reads it

`dev.voidcraft.domain.condition.ShipConditionSystem` derives one `ShipCondition` per ship, a level and
its causes, from committed state. It is cached for `BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS`
however many surfaces ask. The policy itself is the pure function `ShipConditionDerivation.derive`.
Its causes are typed `ShipAlertCondition`s, and its level is the worst cause's level clamped into
its kind's range, exactly as `ShipAlertBook` clamps a held condition. The alert channel's level and
the readout's level are therefore the same number by construction.

- The bridge readout: `BridgeAlertSystem.withConditionLevel(conditions::level)` composes the level
  onto Issue #19's entries. `BridgeAlertView.shipLevel` is now the condition. It is at least the
  worst entry, and an entry-free view may be above nominal. The MSD header, Tactical, Engineering
  and Helm condition lines, the console arrays (`BridgeStatusSourceImpl`) and the console borders
  all read it.
- The ship-alert channel: `ShipAlertConditions` no longer derives anything. The book's held
  conditions are the condition's causes, handed over the tick the shared condition is re-derived.
  `ShipAlertView.shipLevel` is the worst held level, which is the condition.
- The Captain's Overview reads the readout's level and the alert kinds the Captain's overview scope
  holds (D6).

### D2. The ship level is the condition — for every scope

**An event is a row, not a condition.** A torpedo inbound, a lock lost or a shield hit keeps its own
severity as a row, and it never moves "Ship condition". A seated strip can therefore show
`[CRITICAL] TORPEDO INCOMING` under `SHIP CONDITION: WARNING`, and that is the truth: the ship is
damaged, and something is also inbound.

**A passenger's HUD shows the condition too.** ADR-0056 D5 held the HUD level to "what the console
lights show". The lights now show the condition, so a passenger sees the same level and, as before,
none of the causes behind a seat.

`ShipAlertProjection`'s invariant loosens to match: only a *held* entry may not exceed the level.

### D3. Severity policy

| Level | When |
|---|---|
| **CRITICAL** | The ship has lost a whole capability. That means every core component of a family is destroyed or inoperative: generators, weapon mounts and launchers, sensor arrays, shield emitters, life-support units, or thrusters. It also means under 10% of demanded power served, any durable breach cell (the hull is open to space), every raised shield face down, a collapsed face, and every Issue #19 alert already critical (decompression, damaging heat, a big fire). |
| **WARNING** | Part of a capability is lost: any component destroyed or inoperative, or a destroyed block not yet rebuilt (`HULL_DAMAGED`). Also: supply under 75%, a raised face at 0% or unfed, intact equipment cut off from every generator (`SYSTEMS_UNPOWERED`, isolated or unsolved), coolant-path damage, an overload, weapon overheat, heavy jamming. |
| **CAUTION** | Impaired but working: a component below full health, supply under 98%, a face under a quarter charge, equipment shed for supply rather than cut off, a reactor not producing. |

A ship with any destroyed component, destroyed block or breach is never `NOMINAL`, however much hull
is left. It returns to `NOMINAL` exactly when every input is clear again:

- components back to full health (or removed and rediscovered);
- the destroyed blocks rebuilt, by the repair tool or by hand;
- the breach cells sealed;
- supply restored;
- the fires out.

The integration test drives that whole round trip.

Nine kinds join the vocabulary. All are condition-only with `LIGHTS` visibility:

- `POWER_SUPPLY_LOW`;
- `POWER_DAMAGED`, `WEAPONS_DAMAGED`, `SHIELD_EMITTERS_DAMAGED`, `SENSORS_DAMAGED` and
  `LIFE_SUPPORT_DAMAGED`;
- `HULL_DAMAGED` and `SYSTEMS_DAMAGED`;
- `SYSTEMS_UNPOWERED`.

`HULL_BREACH` is also held as a condition for as long as a durable breach cell exists.
`PROPULSION_OFFLINE` is also raised from the component tallies, so a destroyed thruster is reported
even before the propulsion solver runs. A worn but working thruster is `SYSTEMS_DAMAGED`, not offline.

### D4. Bounded cost

The derivation never walks a ship's components.

- **Component tallies.** `ComponentConditionLedger` keeps per-family tallies from the registry's commit
  events, in constant time per event. It builds a ship's tally from the registry's list once, on
  first use and after a lifecycle transition, because a restore emits no events. If the tally's count
  ever disagrees with the registry's constant-time count, it rebuilds rather than trusting itself.
- **Other inputs.** Each is one read of a bounded committed view: Issue #19's view (at most 32
  entries), one propulsion solution, one allocation's shares, the first 64 breach cells and the
  constant-time count, one shield view, one thermal view, the repair queue's destroyed-block cells
  (bounded by its 128-task cap), the weapon mounts through the capability index, and one interference
  value.
- **Unsolvable allocations.** An allocation the solver could not solve says nothing about supply. The
  last solved one is used instead, so the tick or two of `DIRTY` after every hit does not flash the
  ship to "no power".

### D5. Damaged versus unpowered, and repair work for every kind of damage

- **Idle loads.** `PowerConsumerShare.fraction()` at zero demand is `1.0` only when the allocation named
  no shed reason. The allocator now names a reason for an idle load that supply could not reach:
  `PRIORITY` when its network has nothing left, `ISOLATED` when it is on no network. An idle thruster
  on a dead network is starved whether or not the stick is moving, and the flicker is gone
  (`PowerAllocatorTest`).
- **What counts as unpowered.** `ShipCondition.unpowered` lists intact equipment the allocation
  refused, with the allocation's own reason. A destroyed or inoperative consumer is its own damage and
  is left out. Nothing on that list is a work order.
- **Where repair work comes from.** `RepairSystem` is now also a registry commit listener and a
  structure listener.
  - Events are noted as they arrive and settled at the next `advance`, so a plan the engine rolls back
    leaves nothing behind.
  - A component a `DAMAGE` mutation left below full health, and whose block still stands, is owed a
    `COMPONENT` task, once. If the block went with it, it is owed the block's rebuild instead.
  - A component healed by any path, removed, or moved to another ship loses its task.
  - A fire that burns a block through reports it through `ShipBlockHazardBlockDamagePort`'s observer.
    It is owed the same rebuild as a hit.
  - A block task whose cell was rebuilt by hand is dropped. An emergency cable over a lost conduit is
    not a rebuild.
- **The fence.** The component repair fence moves from the task's revision to the component's health
  when work began. Heat and power shares rewrite a damaged weapon's record every few ticks, and the
  revision fence had made such a component unrepairable. A component hit again mid-repair is still
  refused and refunded.

### D6. Damage Control shows the damage whole

`DamageControlStationProjection` gains the following; each list is bounded and counts its overflow:

- **Tasks:** one merged task list (`DamageControlWork.merge`, the rule the decompression channel now
  shares), carrying decompression's seal and bulkhead tasks, with an omitted-task count.
- **Breaches:** the durable breach cells, each marked venting or open to space.
- **Bulkheads:** the doors decompression last decided about, with their state now
  (`DecompressionSystem.retainedBulkheads`, the last eight).
- **Unpowered:** the intact equipment offline because of damage elsewhere, and why.

The console draws four sections from it: Open Tasks, Hull Breaches, Bulkheads, and "Offline: Damage
Elsewhere". **Positions are measured from the seat's console.** Every cell the projection carries is
converted in `DamageControlStationProjector.offset` into the offset from the observing seat's own
console cell (resolved from the station registry), along the ship's axes, and the console words it as
"12 fwd, 3 port, 1 down" (`DamageControlPresentation.position`). An earlier revision printed raw
shipyard cells — "Breach at (-28671990, 66, 12290046)" — which no crew member can use. A seat whose
console the registry no longer holds is sent no Damage Control detail rather than shipyard cells. Every
line is fitted to the panel's width with the client's font (`ConsoleChrome.fit`). Wire cost at the caps is about 0.6 KiB more, inside the readout's 12 KiB ceiling
(`BridgeReadoutPacketTest`).

**Hardening:**

- `DamageControlTaskContext.fit` fits free text at the producers.
- `DamageControlStationProjector` fits it again at the projection.
- `BridgeReadoutProjector` sends the member omitted if it cannot be built.
- `BridgeReadoutSend` retries a readout that will not encode without its Damage Control detail. The
  seat keeps a current condition and says in the log why it has no Damage Control detail.

### D7. The Captain's display is honest

- **The Overview card.** It lists the widened priorities — lost hull, a short supply, worn and starved
  systems, a critically low face — and it never reads "All systems nominal" while the condition is
  not. When the hull marks explain nothing, it names the condition and the alert kinds behind it.
- **The Hull chip.** It counts destroyed blocks (`ShipSystemsProjection.destroyedBlocks`, codec
  version 2, two bytes).
- **The Sensors chip.** Its state follows the arrays' health as well as the contact count.
- **The Shields card.** It fits a row for all six faces: its plan shrinks, then the rows go compact
  (`ShieldCardLayout`). The dorsal and ventral rings are labelled with their charge. A raised face
  at 0% reads "DOWN", and a face with no emitters says so.

### D8. A caution must hold before it shows (Issue #279 amendment)

On the owner's laptop, the USS Cosco's Captain's display went CAUTION and back to NOMINAL every few
seconds after she reached RUNNING. The ship-alert channel raised and cleared POWER_SUPPLY_LOW with it,
and every console's alert light (`BridgeStationBlock.ALERT_LEVEL`) was rewritten with each change.
Several CAUTION causes sit on thresholds a live ship crosses back and forth without anything having
happened to her. Supply can dip a whisker under 98% for the few ticks her load-following reactors take
to ramp to a new load (256 W of headroom per capital core, 128 W a tick). A shield face's charge can sit
either side of a quarter.

`ShipConditionSystem.current` — what every surface and the alert channel read — now passes each
derivation through `ConditionHysteresis`:

- a WARNING or CRITICAL cause shows the moment it is derived and clears the moment it is not, so damage,
  a breach and a real shortfall are never delayed, and D3's "returns to NOMINAL exactly when every input
  is clear" still holds for them;
- a CAUTION cause shows only once it has been derived without a break for 60 ticks (3 s); one that comes
  and goes faster never reaches a surface;
- a CAUTION cause that has shown stays until 100 ticks (5 s) after it was last derived, so one that
  flickers after it has held reads as the steady caution it is.

The level is still the worst cause shown, so a surface and its cause list agree. `derive` stays the raw
derivation, for diagnostics and tests. Nothing about the flapping could be reproduced in-process on the
current build. `CoscoSteadyStateTest` runs a RUNNING Cosco for 2,000 idle ticks with no condition
transition and no POWER_SUPPLY_LOW toggle. It then walks a player to three airlocks' boarding pads and
away (each lock cycles, and its chamber is the one room below 95 kPa while it is out to him), again with
no transition. `ConditionHysteresisTest` holds the policy.

### D9. A block state is written on a lasting change, and an idle ship writes none (Issue #279 amendment)

The owner also saw the Cosco's blocks flicker. Each block-state write re-meshes a chunk section for every
client that can see it, and a capital hull's sections are full. Voidcraft writes three block-state
properties from simulation state, and each is a projection written only when what it shows changes:

- **A console's alert light** (`BridgeStationBlock.ALERT_LEVEL`) shows the ship level of her bridge alert
  view: the worse of D8's steady condition and her worst bridge alert entry. It is the same level on every
  console of hers. `ConsoleAlertLight` decides when it is written. A level it can read is shown the tick it
  changes. A tick in which the console could read nothing, because its binding or its status came back
  empty, used to put the light out, and the next tick lit it again: two writes a console for nothing that
  happened to her. The light now goes out only once nothing has been readable for 40 ticks. A console bound
  to a ship whose Helm or Engineering reading does not exist yet shows the ship's level rather than going
  dark. Before writing, the console also checks that its block does not already show that level.
- **A breaker's lever** (`PowerBreakerBlock.OPEN`) follows its committed breaker, re-derived every 8 ticks
  once shown (ADR-0089).
- **A door's leaf** (`AtmosphereDoorBlock.OPEN`) follows its committed door through
  `AtmosphereDoorStateProjection`, which skips a door whose block already shows it.

`CoscoSteadyStateTest` counts, tick by tick for 2,000 idle ticks of a RUNNING Cosco, what each of the three
would write: her 14 consoles' light, her 3,212 doors and breakers. It asserts none. The counter does see a
real change: a crew member who then steps into one of her doorways has it opened for him (ADR-0049 D8), and
that door is counted.
`ConsoleAlertLightTest` holds the light's rule. What this cannot see is a live client re-meshing a section for
some other reason, a block entity's own data packet or Valkyrien Skies moving the hull for example. Nothing
here claims those are gone.

## What was not verified

- **Not in a live client.** No real client, and no dedicated server with a player standing at the
  consoles, has been run against this change. The in-process integration test projects every surface
  through its production projector and codec, and the client decisions are unit-tested. The drawn
  consoles, including the Shields card's compact rows and the Damage Control console's taller panel,
  have not been photographed.
- **Condition reads can lag by up to four ticks.** Two surfaces read at different ticks can differ for
  up to one cadence interval (four ticks) after the condition changes. Surfaces read in the same tick
  agree by construction.
- **Not reviewed independently.** No independent review by a separate agent context has been done on
  this change.
