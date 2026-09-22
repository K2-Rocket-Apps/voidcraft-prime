# ADR-0047: Tactical, Science, Captain, and Damage Control bridge consoles

- **Status:** **Proposed** — four new physical console blocks bound through the existing
  ADR-0018 station protocol, following ADR-0019's `BridgeStationBlock`/`BridgeStationBlockEntity`
  pattern with its role dispatch generalized from two roles to six; three new role-scoped station
  projections extending ADR-0045's `voidcraft:bridge_readout` channel; console buttons wired
  directly to already-merged station commands (Issue #21 shield overcharge, the already-merged
  weapon/launcher/point-defense/sensor-mode commands); no new `StationCommandKind`. Proved by unit,
  integration, and projector tests on every `./gradlew build`.
- **Decision date:** 2026-09-22
- **Owner:** [Issue #135](https://github.com/CrazyMan28/voidcraft-prime/issues/135)
- **Prerequisites:** [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md),
  [ADR-0019](0019-bridge-stations-alerts-and-external-view.md),
  [ADR-0021](0021-shield-power-overcharge-collapse.md),
  [ADR-0039](0039-physical-sensors-scan-progression-and-subsystem-targeting.md),
  [ADR-0045](0045-bridge-readout-channel-and-role-scoped-console-disclosure.md)

## Context

Issue #19 built two of the bridge's six stations as physical blocks: Helm and Engineering. The
other four roles — Tactical, Science, Captain, Damage Control — have existed in the station
protocol and permission table since Issue #18, and several of their commands have existed on the
validated pipeline since Issues #21, #26, and #35, but at the time this issue's branch started, none
of the four had a block a crew member could stand at. Issue #163 merged a Tactical console block
first, while this branch was already in flight, for an unrelated reason (Issue #163's own lock
indicator needed a second consumer); Decision D7 records how the two were reconciled. Issue #110
separately found that the role-scoped station projections Issue #19 built had no production caller
and gave them one, `BridgeReadoutProjector`/`BridgeReadoutCoordinator` publishing a
`voidcraft:bridge_readout` packet — but named explicitly that no screen consumed it yet, and named
Issue #135's Captain console as the intended first consumer.

This issue's scope is deliberately narrow: it gives already-merged capabilities a physical home.
It invents no new station command, no new role, and no change to the ten-stage validated pipeline.

## Decision D1 — The four new consoles are four more instances of `BridgeStationBlock`

`BridgeStationBlock`/`BridgeStationBlockEntity` already carry no game rule specific to Helm or
Engineering beyond a same-class role dispatch; that dispatch is widened from a two-way branch to a
six-way one (`BridgeRegistrations.stationBlockEntityTypeFor(StationRole)` is now the single
dispatch point `BridgeStationBlock#newBlockEntity` calls, so a seventh role changes one place).
Each of the four new blocks gets its own registered `BlockEntityType` and `MenuType`, for the same
reason Helm and Engineering do: a block entity is reconstructed from saved NBT with no reference to
which physical block is present, and one shared type would silently reassign a console's role on
reload. `ControlSharing` per role follows the existing rationale each is named for in the enum's
own javadoc: Tactical and Captain are `EXCLUSIVE` (a single weapons officer and a single point of
command, matching Helm's single pilot); Science and Damage Control are `SHARED` (`ControlSharing`'s
own javadoc names two damage-control operators working the same deck as its canonical example).

## Decision D2 — Live detail rides the readout channel; it does not reinvent per-console `ContainerData`

Issue #19's Helm and Engineering consoles predate Issue #110 and still sync their status through
vanilla `ContainerData`, duplicating what their own station projections already compute. Issue #110
gave those projections — plus the crew roster and the alert list — a real production caller without
touching either console's `ContainerData` path, and named the still-open gap explicitly: no screen
draws the readout yet. Building four more consoles on the pre-#110 `ContainerData` pattern would
re-duplicate exactly the disclosure logic #110 exists to stop duplicating. Instead:

- `TacticalStationProjection`, `ScienceStationProjection`, and `DamageControlStationProjection`
  (`dev.voidcraft.contract.bridge`) join `HelmStationProjection`/`EngineeringStationProjection` as
  role-gated members of `BridgeReadoutProjection`, each with its own `TacticalStationProjector`/
  `ScienceStationProjector`/`DamageControlStationProjector` (`dev.voidcraft.replication.bridge`)
  mirroring `EngineeringStationProjector`'s shape exactly: a plain read of already-committed state,
  gated on a caller-supplied permission boolean, never stepping anything.
- `BridgeReadoutCoordinator.Observer` gains `shieldsPermitted`, `weaponsPermitted`,
  `sensorsPermitted` alongside the existing `flightPermitted`/`powerPermitted`/
  `damageControlPermitted`, computed by `BridgeReadoutEntitlements` from the same
  `StationPermissions` table the command pipeline already enforces — a seat's read entitlement and
  its command entitlement are the same table, not two.
- The four new consoles therefore carry no per-role `ContainerData` status array at all; their
  screens read `BridgeReadoutClientState` (already networked, already change-only and
  interval-gated by the coordinator) the way Issue #110's own README said Issue #135 should. Their
  one remaining `ContainerData` use is the button-click command surface every console shares, and
  the console's alert-light `ALERT_LEVEL` block-state property, which is ordinary block-state
  replication to every nearby player and reads a new generic `BridgeStatusSource#shipAlertLevel`
  rather than decoding a per-role status array just for one number.
- Captain's console needed no new projection at all: `BridgeAlertProjection.shipLevel()` is already
  crew-wide (ADR-0019 Decision D3), so it already reaches a Captain-seated observer with no
  additional plumbing. This is the concrete answer to the issue's own question about #110: **#110 is
  already closed and already gave `BridgeAlertProjector` its production caller; this issue's Captain
  console is the screen consumer #110's own verification README named as still missing, not a second
  fix to #110's finding.**

## Decision D3 — `shield.set_allocation` goes to Engineering's console, not Tactical's

The issue's own scope text says "Tactical — shield allocation and overcharge
(`shield.set_allocation`, `shield.set_overcharge`)". That is not achievable as literally written:
`StationCommandKinds.SHIELD_SET_ALLOCATION` is declared `CommandDomain.POWER` with the comment
"Engineering's half of Issue #21: a power-allocation question", and `StationPermissions.standard()`
grants Tactical only `{SHIELDS, WEAPONS}` — never `POWER`. A Tactical seat submitting it would be
refused `NO_PERMISSION` by the same validated pipeline every other cross-role attempt is refused by;
routing around that by reclassifying the command's domain is not this issue's call to make
unilaterally, and ADR-0021 gives no reason to reopen it. `shield.set_overcharge` **is** declared
`SHIELDS` ("Tactical's half of Issue #21") and is wired to the new Tactical console exactly as
written. `shield.set_allocation` is wired instead to the existing Engineering console — a small,
minimal addition to an already-shipped block using a domain it already holds, following the same
`CommandEnvelope`/`gateway.submit` idiom its reactor buttons already use — which gives the command a
physical home (this issue's stated purpose) without touching ADR-0021's domain assignment. This is
recorded here rather than silently reinterpreted, per AGENTS.md's rule against silently shrinking or
reinterpreting an acceptance criterion.

## Decision D4 — Tactical and Science control one preset surface per ship, not an analog or per-mount one

Mirroring Engineering's own "one reactor, not a multi-reactor selector" simplification
(`BridgeStatusSource#primaryReactorComponentKey`), the four new consoles add four more `primary*`
lookups (`primaryWeaponMountComponentKey`, `primaryLauncherMountComponentKey`,
`primaryPointDefenseMountComponentKey`, `primarySensorArrayComponentKey`), each the first component
`ComponentRegistry#byCapability` returns for the relevant capability. Tactical's console offers, per
`ShieldRegion`, two fixed overcharge presets (nominal 1000‰, boost 1300‰) rather than continuous
adjustment — the same discrete-lever choice `HelmManeuvers` already made over an analog stick — plus
a fire preset on the primary weapon mount and the primary launcher mount, both aimed straight ahead
(`ModelVector(0, 0, 1)`), and a three-way mode button set on the primary point-defense mount.
Science's console offers three mode presets (`PASSIVE`/`ACTIVE`/`FOCUSED`) on the primary sensor
array. **Explicitly not built, and named rather than silently dropped:** shield frequency and
reinforcement adjustment (Issue #22 commands, on the pipeline, no console button yet); a contact
picker for `targeting.select_target`/`.release_target` (the command exists per Issue #35/#36; a
fixed-button instrument panel cannot express "pick one of N currently-tracked contacts" without a
scrollable list widget, which is new UI work this issue does not attempt); per-mount selection for a
ship with more than one weapon, launcher, point-defense, or sensor array. Each is a smaller, later
issue, not a defect in this one — see VISION.md's updated bridge feature-map lines.

## Decision D5 — Damage Control's console is read-only; no new `StationCommandKind`

Issue #32's hazard-suppression and Issue #33's repair work are physical hand-tool interactions
(`RepairInteractionBridge`, already checked by `BridgeStationBlock#use` before console-open logic
runs) — not station commands. The only `CommandDomain.DAMAGE_CONTROL` kind that exists,
`atmosphere.request_door` (Issue #30), is unrelated to repair/hazard and out of this issue's named
scope, so it is not wired to this console either. `DamageControlStationProjector` therefore reads
two already-committed lists — `HazardSystem#last(ship).tasks()` and
`RepairSystem#damageControlTasks(ship)` — and maps each through the identical
`DamageControlTaskProjection` construction `DecompressionProjector` already uses, rather than a
second shape for the same `DamageControlTask` model. The explicit non-goal this satisfies: "if a
station has no command for something its role implies, that is a later issue — say so in the PR
rather than inventing a command." Captain's console is read-only for the matching reason:
`CommandDomain.COMMAND` has no registered kind, and giving Captain fleet-command gameplay is this
issue's own named non-goal.

## Decision D6 — The wire budget is sized against Damage Control's own worst case

`DamageControlTaskProjection` carries several free-text fields at up to 32 characters each — the
most expensive row `BridgeReadoutPacket` now carries per entry. `DamageControlStationProjection`
bounds its list at 12 rows (not the 32 an unconstrained choice would suggest) specifically because
`BridgeReadoutPacketTest`'s own worst-case round-trip test measures the true combined ceiling: Helm,
Engineering, alerts, crew, and control at their own historical maximums, plus Tactical's fixed
six-region shield table, Science's sixteen-array table, and Damage Control's task list, must all
still fit under `BridgeReadoutPacket#MAX_ENCODED_BYTES` (12 KiB, itself kept clear of ADR-0003's 16
KiB hard per-observer tick ceiling). Twelve rows was chosen empirically against that test rather than
declared first and hoped to fit, consistent with the codec's own stated design principle that its
byte budget is an arithmetic consequence of the caps, not a hope.

## Performance and networking evidence

No new packet channel. Four more role-scoped members travel inside the existing
`voidcraft:bridge_readout` packet, already revision-coalesced and interval-gated by
`BridgeReadoutCoordinator` — the same "did this change" comparison that already keeps Helm and
Engineering's detail off the wire when nothing changed now also covers Tactical/Science/Damage
Control. `BridgeReadoutPacketTest`'s widest-legal-readout test is the direct evidence this stays
under budget; see Decision D6.

## Decision D7 — Reconciling with Issue #163's Tactical console

Issue #163 merged `voidcraft:tactical_console` into `main` — the same block this issue also builds
— while this branch was already in flight, for its own reason: giving the shared lock indicator a
second consumer beside the corner HUD. The two implementations disagreed on two points once merged,
both resolved by combining rather than by discarding either side's work:

- **The screen.** Issue #163's `TacticalConsoleScreen` draws only this seat's target locks, through
  `TacticalConsolePanel`/`TacticalConsoleSurface`. This issue's own screen drew only the shield/
  weapon/point-defense command surface. Neither is a subset of the other, so the merged screen draws
  both: the lock panel unchanged at the top (still the only caller of `LockIndicator.render` and
  `ScienceClientState.locks()`, per `LockIndicatorConsumersTest`), and this issue's command panel
  below it, each in its own bordered `ConsoleChrome.panel`. `TacticalConsoleMenu` keeps both the
  `status(int)` accessor Issue #163's panel reads (the ship alert level, still populated by
  `BridgeStatusSourceImpl#tacticalStatus` exactly as Issue #163 built it) and this issue's
  `clickMenuButton` command dispatch.
- **`ControlSharing`.** Issue #163 shipped `SHARED`, correctly, because at the time nothing Tactical
  did held a lease — a lock and its designation are per observer (Issue #36), not per hull, so two
  operators at two consoles never contended. This issue changes that premise: shield overcharge,
  weapon/launcher fire, and point-defense mode are all hull-wide effects submitted through the same
  console, which is exactly the kind of single contested lease `ControlSharing#EXCLUSIVE` exists
  for — the same reason Helm's one pilot does not share the stick. Tactical is `EXCLUSIVE` as of
  this issue; `scripts/station-binding-smoke.sh` asserts it against a real dedicated server.

Everything else Issue #163 built — `TacticalConsolePanel`, `TacticalConsoleSurface`,
`LockIndicatorConsumersTest`, `TacticalConsolePanelTest`, the block/item registration this issue's
own `BridgeRegistrations`/`BridgeIds`/`BridgeStationBlock` changes already generalized to six roles
— is unmodified by this issue beyond the two points above.

## What this does not decide

- No change to the station protocol, roles, sessions, leases, or the ten validation stages.
- No new `StationCommandKind`, on any domain, for any of the four new consoles.
- No analog Helm-style continuous control anywhere on Tactical or Science.
- Live two-client/dedicated-server station contention remains the same honest, documented absence
  Issue #19 recorded and every subsequent bridge issue has carried forward unchanged.
