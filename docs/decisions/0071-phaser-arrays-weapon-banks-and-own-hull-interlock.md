# ADR-0071: Phaser arrays, weapon banks and the own-hull interlock

- **Status:** **Accepted**
- **Decision date:** 2026-09-28
- **Owning issue:** [Issue #272](https://github.com/CrazyMan28/voidcraft-prime/issues/272); the Banks
  page's usability pass is [Issue #285](https://github.com/CrazyMan28/voidcraft-prime/issues/285).
- **Extends:** [ADR-0050](0050-tactical-console-information-design-and-readiness-channel.md) (the
  readiness channel, now version 2); [ADR-0067](0067-fire-result-channel.md) (the fire-result channel,
  now version 2); [ADR-0070](0070-component-classes-and-capital-armour.md) (the phaser array comes in
  all three classes); [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md)'s
  pipeline (two new command kinds).
- **Relies on:** [ADR-0062](0062-ship-handedness-port-is-plus-x.md) (ship-local `+Z` bow, `+X` port,
  `+Y` dorsal).
- **Reference:** [`docs/tactical-console.md`](../tactical-console.md) ("Weapon banks"),
  [`docs/component-classes.md`](../component-classes.md), [`docs/combat-audio.md`](../combat-audio.md).
- **Verification:** `PhaserArrayTuningTest`, `WeaponBankTest` (model); `WeaponBankPlannerTest`,
  `WeaponBankIndexTest`, `WeaponBankFireHandlerAuthorityTest`, `FireResultLedgerTest`,
  `GradedDiscoveryParityTest` (domain); `PhaserInterlockTest` (adapter-fake, a real hull in the fake
  Valkyrien Skies adapter); `TacticalReadinessCodecTest`, `TacticalReadinessProjectionTest`,
  `FireResultCodecTest` (contract); `TacticalReadinessProjectorTest`, `TacticalReadinessCoordinatorTest`,
  `FireResultCoordinatorTest` (replication); `TacticalButtonIdTest`, `ConsoleSelectionTest`
  (adapter-fabric); `TacticalBanksPresentationTest` (client); `TacticalBanksPanelTest`,
  `ConsoleSelectorLayoutTest`, `TacticalBandwidthBudgetTest`, `FireResultPacketTest`,
  `TacticalConsolePanelTest` (client adapter); `CombatAudioTest`, `ComponentClassAssetsTest`,
  `ClientAssetCompletenessTest`; the unchanged dogfight, ambush and damage-control scenario tests; every
  `./gradlew build`. No Minecraft server or client was run for this change.

## Context

A ship fired one mount per key press. A capital hull with forty arrays needed forty presses to fire a
broadside, and had no way to say "everything that bears". Nothing stopped a mount from firing into
its own hull: a spinal mount built facing a bulkhead cut through it. Engineering and Science could
command only one reactor and one sensor array. Issue #272 asks for a turreted beam weapon in three
classes, for mounts to be grouped into banks and fired together, for an interlock against own-hull
fire, and for the Tactical, Engineering and Science consoles to command all of it.

## Decisions

### D1. The phaser array is a weapon kind, in three classes

`WeaponKind.PHASER_ARRAY` (appended, so every stored ordinal keeps its meaning) is a turreted beam:
its arc is its class's, 30°, 45° and 60° either side of its facing for light, standard and capital
(`WeaponTuning.lightPhaserArray`, `phaserArrayDefaults`, `capitalPhaserArray`). It is the one family
whose aim the server decides from the seat's designation: `SeatAim` resolves the pressing session's
own `TargetDesignationRegistry` entry through `TargetSolutionService` into the firing ship's model
space. A client never sends an aim for it, and one seat cannot use another's designation. With nothing
designated a single array fires along its facing. It draws as `WeaponTracerStyle.PHASER`, sounds as
`CombatCue.PHASER_FIRE` (its own Ogg, subtitle and `sounds.json` entry) and is placed as
`voidcraft:phaser_array{,_light,_capital}`. The beam mount and `CrossHullBeamIntegrationTest` are
unchanged.

### D2. A bank is (family, sector), kept from commit events

`WeaponBank(BankFamily, BankSector)`: the family is PHASER, BEAM, SPINAL or LAUNCHER; the sector is
the dominant axis of the mount's authored forward. **Sectors follow ADR-0062, not the issue text.**
The issue's brief said BOW is `-Z`; this repository's own convention, pinned by ADR-0062 and used by
`ShieldRegion`, is BOW `+Z`, AFT `-Z`, PORT `+X`, STARBOARD `-X`, DORSAL `+Y`, VENTRAL `-Y`, with ties
broken Z, X, Y. A second convention for weapons would have put a bow bank on the stern shield's side,
so the repository's was kept. There are 24 banks (`WeaponBank.COUNT`), each an index 0..23.
`WeaponBankIndex` is a `ComponentListener` and `ShipLifecycleListener`: it is maintained from the
registry's commit events and rebuilt lazily only when its count disagrees, so a bank fire never walks
a hull's components to find its port phasers.

### D3. Bank fire is one command, planned purely, fanned out bounded

`voidcraft:weapon.request_bank_fire` (`WEAPONS`, `OnShip`) carries a `BankSelector` — all bearing, one
family, one bank, or one mount by slot — and an `AimMode`. `WeaponBankFireHandler` refuses a command
that names any ship but the seat's own. `WeaponBankPlanner` is pure. It checks, cheapest first:
operational, then ready (the fire path's own maths), then a target where one is needed, then in arc
(a tube within 45° of its facing), then the 64-mount fan-out cap (`HELD`), then a clear line. It returns
shots and refusals; the handler fires the shots through `WeaponSystem` and `LauncherSystem`, whose own
checks still apply. `AimMode.DESIGNATION_OR_BORESIGHT` is settled once per command, on the server,
from whether the seat's designation resolved, so a console key can mean "at my target if I have one".
A spinal mount under DESIGNATION needs its exact axis, which is what its zero arc means; a gunner who
wants it to fire anyway uses BORESIGHT.

### D4. The own-hull interlock traces the line before firing

`OwnHullLine.trace` walks the firing ship's own blocks along the shot's line, through the ship's own
frame (the one named conversion between world and model space), and answers CLEAR, OWN_HULL or
UNREADABLE. Bank fire always traces (`OwnHullInterlock.VERIFIED`); a single phaser press does too
(`ENFORCED`), and a refused line is `WeaponFaultCode.OWN_HULL_IN_LINE` / `FireRefusal.OWN_HULL_IN_LINE`.
**An unreadable line is refused, not fired.** Other single-mount presses keep their old behaviour, and
a beam still hits its own hull if its builder faced it inward (`HIT OWN HULL`): the interlock is for
the commands that aim for the gunner. **Stated limit:** a launch is traced only along the tube's own
line out of the hull (`LAUNCH_LINE_METRES`). A guided round does not path-plan around its own ship after
it turns, so a torpedo can still be steered back through its own hull by a target behind it. A
flush-mounted array's arc is also limited by the hull beside it: the interlock refuses what the block
beside the emitter would take.

### D5. Answers are counted per bank, on the existing channel

A sixty-mount salvo would push every other answer off a seat's four-result history, so a bank fire is
answered by one `SalvoResult` counted per bank (`FIRED`, `HIT`, and every reason a mount did not fire).
`FireResultLedger` implements `BankFireObserver` and fills it from the planner's and systems' own
answers. `voidcraft:fire_result` version 2 appends it; the widest delivery is 443 bytes.

### D6. The readiness report bears on each seat's own target

`voidcraft:tactical_readiness` version 2 adds, per mount row, its class, sector and whether it bears on
the seat's target (one packed byte), and after the rows whether the seat holds a target and one 9-byte
row per bank (mounts, ready, bearing, ready-and-bearing, class, the most common hold reason, hottest
heat, soonest wait, racked rounds). Bank rows count the whole hull; the mount rows carried are the
bearing ones first. The target is `SeatAim`'s answer for the seat's session — the same answer a bank
fire is planned against — handed to `TacticalReadinessCoordinator` per seat, and projected once per
distinct target, still only for pairs the interval gate admitted. Widest v2 report: 786 bytes, 3,930
B/s at the gated rate, under
[ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md)'s 4,096 B/s half-mean
(`TacticalBandwidthBudgetTest`). Both codecs refuse version 1.

### D7. The console's keys are pinned signed bytes; the Banks page decides nothing

A vanilla container button click carries one signed byte and ids 1..104 were taken, so every bank key
is negative: `-1..-64` weapon slots and `-65..-80` launcher slots (one-mount bank fires), `-81..-104`
the 24 banks, `-105` fire all bearing, `-106` torpedo salvo, `-107`/`-108` point defense auto/off on
every mount (`voidcraft:pointdefense.set_mode_all`, a second new kind). `TacticalButtonIdTest` pins them.
A mount the list shows beyond W64 or L16 is fired with its bank. `TacticalBanksPresentation` decides
the page from the seat's projections; a bank's FIRE key is live exactly when the report says a mount
of it would fire now, and greyed beside the status word that says why.

The main viewer's keys (ADR-0078) are `110..121` on every console and are read before any role's own,
so no Tactical key may be one; `TacticalButtonIdTest` checks that too. `-109..-128` stayed free here;
Issue #276's Tractor page has since taken `-109..-120` ([ADR-0073](0073-tractor-beam-presentation.md)
D6), leaving `-121..-128`.

The Banks page is reached by the view selector, which takes the Plot button's place on the designation
row and steps **Sections → Plot → Banks** and back (`TacticalPage`), naming the page a press shows
next. It is one key rather than one per page, so a new page needs no new place on the panel: the
tractor beams' Tractor view (#276) is one more `TacticalPage` constant after Banks, as ADR-0073 D6
built it.

### D8. Engineering and Science select on the server, and apply to all a few a tick

Each console holds a `ConsoleSelection`: a component key, and whether the next command goes to every
component. Keys `105`/`106`/`107` (previous, next, apply to all; dispatched by role) change only that
selection. Apply to all queues one ordinary command per component, at most 64, and submits 4 a tick —
under the bus's 8-per-session limit — each answered on its own. The synced status reports the
selection (`ENG_IDX_SELECTED/COUNT/APPLY_ALL`, `SCI_IDX_*`); every Engineering reading is the selected
reactor's.

## Consequences

- A broadside is one press, and the server says per bank what fired and why the rest did not.
- A gunner cannot fire an array or a bank through their own ship, and cannot aim at a point of their
  choosing: every aim is the server's, from the seat's own designation.
- The readiness report is per seat, not per hull, whenever a seat holds a target.
- **Live check.** The Banks page was run in a real client on 2026-09-29
  (`verification/tactical-banks/capture.sh`) and passed all 48 checks:
  - a bank fired along its facings;
  - FIRE ALL BEARING fired only the mounts that bore and hit the drone;
  - the torpedo salvo and a single mount fired;
  - point defense switched off and back to auto;
  - an array behind her own front wall answered `OWN_HULL`.

  The run also found stray text: the Sections page's lock row was drawn over the bank rows. The
  console now skips the section boxes under a covering page. The selection keys of Engineering and
  Science were not part of that run.
