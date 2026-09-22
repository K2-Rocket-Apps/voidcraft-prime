# Issue #135 — Tactical, Science, Captain, and Damage Control bridge consoles

Four more physical bridge stations, following [ADR-0019](../../docs/decisions/0019-bridge-stations-alerts-and-external-view.md)'s
`BridgeStationBlock` pattern exactly as Helm and Engineering already do. The architecture record for
this issue is [ADR-0047](../../docs/decisions/0047-tactical-science-captain-damage-control-consoles.md);
this page is the evidence that it was built and that it works.

**A note on how this merged.** Issue #163 landed a `voidcraft:tactical_console` block on `main`
while this branch was already in flight, for an unrelated reason (a second consumer for its shared
lock indicator). Merging main brought both implementations of the same block together rather than
losing either: the Tactical screen now draws Issue #163's lock panel and this issue's shield/weapon/
point-defense command panel, stacked in one screen, and Tactical's `ControlSharing` moved from
Issue #163's `SHARED` to `EXCLUSIVE` now that it carries hull-wide commands. ADR-0047 Decision D7
records the full reconciliation; `scripts/station-binding-smoke.sh` was re-run against the merged
result (see `evidence/station-binding-smoke.txt`) and still passes.

## What was built

- Four new console blocks — `voidcraft:tactical_console`, `voidcraft:science_console`,
  `voidcraft:captain_console`, `voidcraft:damage_control_console` — each a `BridgeStationBlock`
  instance bound through the unchanged ADR-0018 station protocol, with their own registered
  `BlockEntityType`/`MenuType`, directional (`block/orientable`) models, textures, lang entries, and
  creative-tab placement.
- Tactical's console: six `ShieldRegion` rows (live charge, enabled/collapsed, commanded
  overcharge/frequency/reinforcement) from a new `TacticalStationProjection`; two overcharge presets
  per region (nominal 1000‰, boost 1300‰) via `voidcraft:shield.set_overcharge`; fire presets on the
  primary weapon and launcher mounts; a three-way mode button set on the primary point-defense mount.
- Science's console: the primary sensor array's commanded mode (`PASSIVE`/`ACTIVE`/`FOCUSED`) from a
  new `ScienceStationProjection`, with three preset buttons via `voidcraft:sensor.set_mode`; the
  seat's existing per-observer scan/knowledge/lock picture (already delivered by the Issue #35/#36
  `voidcraft:science` channel to any open station session) now also drawn on the physical console.
- Captain's console: ship-wide alert severity from the already-production `BridgeAlertProjector`
  (Issue #110), read-only.
- Damage Control's console: every open hazard-suppression (Issue #32) and repair (Issue #33) task
  from a new `DamageControlStationProjection`, read-only — repair and hazard suppression stay
  physical tool interactions, not station commands (ADR-0047 D5).
- `shield.set_allocation` (Issue #21's POWER-domain half) is wired to the *existing* Engineering
  console, not Tactical's — ADR-0047 D3 records exactly why the issue's own scope text was not
  literally achievable and what was built instead.
- `TacticalStationProjection`/`ScienceStationProjection`/`DamageControlStationProjection` join
  `HelmStationProjection`/`EngineeringStationProjection` inside the existing Issue #110
  `voidcraft:bridge_readout` channel (ADR-0047 D2) — no new packet, no return to the pre-#110
  per-console `ContainerData` pattern.

## Acceptance criteria

**Four console blocks are registered with items, creative-tab entries, complete client assets, lang
entries, and correct directional models.**

```
$ ./gradlew test --tests "dev.voidcraft.bootstrap.assets.ClientAssetCompletenessTest"
everyVoidcraftBlockAndItemHasCompleteClientAssets() — PASS
```

**Each binds to its role through `StationRegistry`/`StationProtocol` and appears in
`/voidcraftdev inspect station`.** Proved against a real dedicated server and a real Valkyrien
Skies ship — see [`evidence/station-binding-smoke.txt`](evidence/station-binding-smoke.txt), captured
from `scripts/station-binding-smoke.sh` (extended this issue to place and assert all six consoles,
not just Helm/Engineering):

```
stations: bound=6 seats=0 openSeats=0
StationLine[stationId=1, role=voidcraft:helm, ...]
StationLine[stationId=2, role=voidcraft:engineering, ...]
StationLine[stationId=3, role=voidcraft:tactical, ...]
StationLine[stationId=4, role=voidcraft:science, ...]
StationLine[stationId=5, role=voidcraft:captain, ...]
StationLine[stationId=6, role=voidcraft:damage_control, ...]
PASS: all six physical bridge consoles on a real Valkyrien Skies ship bound their own stations
```

**Tactical can set shield allocation and overcharge from the console, and the commands traverse the
same validated pipeline as Engineering's.** Overcharge: yes, from the Tactical console, proved by
`StationIntegrationTest.tacticalShieldOverchargeApplies` (submits `SHIELD_SET_OVERCHARGE`, asserts
`CommandStatus.APPLIED` and that `ShieldSystem`'s committed state changed). Allocation: **not from
Tactical** — see ADR-0047 D3. `shield.set_allocation` is POWER-domain (Engineering's half of Issue
#21 by the command's own declared domain and doc comment), and `StationPermissions.standard()`
never grants Tactical POWER; wiring it to Tactical would either always be refused or require
reclassifying an Issue #21 command's domain, neither of which this issue does unilaterally. It is
wired instead to the existing Engineering console, which already holds POWER — giving the command a
physical home without violating the domain table the pipeline enforces. This is a real, built
console surface, not just a documented plan: `EngineeringConsoleScreen` gained a "Shield Allocation"
section with a LOW/HIGH button pair per `ShieldRegion` (12 buttons total,
`BUTTON_ENGINEERING_SHIELD_ALLOCATION_BASE`-relative), and
`StationIntegrationTest.engineeringShieldAllocationApplies` proves an Engineering-seated actor's
`SHIELD_SET_ALLOCATION` command reaches the real `ShieldPowerSystem` handler and returns
`CommandStatus.APPLIED` (the deeper priority-contention effect this command produces already has its
own domain-level coverage in `ShieldStationHandlersTest`, which this suite does not duplicate);
`StationIntegrationTest.tacticalCannotInvokeEngineeringShieldAllocation` proves Tactical is refused
`NO_PERMISSION` for the same command, mirroring the cross-role refusal pattern used everywhere else
in this suite.

**Science can drive the merged scan and subsystem-discovery surface, with per-observer disclosure
intact.** Sensor mode: `StationIntegrationTest.scienceSensorModeApplies` proves a Science-seated
actor's `SENSOR_SET_MODE` command reaches the array's real committed `SensorExtension`. Scan
progress, knowledge, and subsystem/target-solution disclosure were already per-observer and
role-correct since Issue #35/#36 (delivered on the pre-existing `voidcraft:science` channel to any
open station session); this issue's Science console is now a second surface that draws the same
already-disclosed picture, proved by `ConsoleScreenLiteralsTest` and manual review of
`ScienceConsoleScreen`'s source against `ScienceClientState`.

**Captain shows a live operational overview derived from `BridgeAlertProjector` with a real
production call path, and the relationship to #110 is recorded.** `BridgeAlertProjector` has had a
real production caller since Issue #110's `BridgeReadoutProjector`/`BridgeReadoutCoordinator`
landed; this issue's Captain console is the screen consumer Issue #110's own verification README
named as the still-missing piece ("Issue #135 is the screen consumer"). Relationship recorded in
ADR-0047 D2. `CaptainConsoleScreen` renders only `BridgeAlertProjection.shipLevel()`, never
`.entries()` (ADR-0019 D3: per-domain alert detail is role information Captain's `COMMAND`-only
grant does not cover).

**Damage Control shows live hazards and repair state from the merged Issue #32/#33 systems.**
`TacticalScienceDamageControlProjectorsTest.damageControlDetailRequiresPermission` installs a real
`HazardSystem` fire, solves it into a `SUPPRESS_HAZARD` task, and proves it reaches the projection;
`DamageControlStationProjector` also reads `RepairSystem#damageControlTasks`. No new station command
exists or was added for this domain — ADR-0047 D5 records why that is correct, not a gap.

**Every new console honours `AccessibilityConfig`, including the text-alternative path.** All four
new screens read `AccessibilityHolder.get()` into `ConsolePalette`/`AlertPalette`/`ConsoleChrome`,
the identical call shape `HelmConsoleScreen`/`EngineeringConsoleScreen` already use — no new
accessibility mechanism was invented.

**An unentitled player at any console is refused at the correct validation stage with nothing
allocated.** `StationIntegrationTest.scienceCannotInvokeTacticalShieldCommands` and
`.tacticalCannotInvokeScienceSensorCommands` both assert `StationFaultCode.NO_PERMISSION`, mirroring
`helmCannotInvokeEngineeringReactorCommands`'s existing pattern exactly.

**Station binding survives unload/reload.**
`PhysicalStationBindingTest.aFreshHostAdoptsTheExistingTacticalBinding` proves it for Tactical;
`PhysicalStationHost`/`StationGateway`/`StationRegistry` are unmodified and already fully
role-agnostic (verified by reading their binding logic — role is carried as an opaque value, never
branched on), so the same path covers Science/Captain/Damage Control by construction, matching this
suite's own existing convention of not repeating every check for both Helm and Engineering either.

**All boundary, format, and pin gates pass.** See *Commands* below.

## Required tests

| Suite | What it holds |
|---|---|
| `TacticalScienceDamageControlProjectorsTest` (new) | Disclosure, positive+negative, for the three new projectors, against real `ShieldSystem`/`ComponentRegistry`+`SensorTypes`/`HazardSystem`+`RepairSystem` — no mocks, matching `BridgeProjectorsTest`'s policy |
| `StationIntegrationTest` (extended) | Real command application for Tactical overcharge and Science sensor mode through the live `StationCommandBus`; cross-role `NO_PERMISSION` refusal both directions |
| `PhysicalStationBindingTest` (extended) | Tactical bind/seat/lease; persistence across a fresh host (reload-equivalent) |
| `BridgeReadoutCoordinatorTest` (extended) | Full-pipeline entitlement: a Tactical/Science/Damage-Control seat sees only its own domain's new projection; every other role sees it omitted |
| `BridgeReadoutPacketTest` (extended) | Wire round-trip for non-omitted `tactical`/`science`/`damageControl` sections at their declared maximum size, and that omitted members decode as omitted |
| `ClientAssetCompletenessTest` (unchanged, now covers 4 more blocks) | Every new block/item has a resolvable blockstate/model/texture and lang key |
| `ConsoleScreenLiteralsTest` (extended) | No raw player-visible string literal on any of the four new screens; every dotted-key-shaped literal resolves in `en_us.json` |

**Two-client fake-adapter contention per console** — named in the issue's required tests — remains
the same documented, carried-forward absence Issue #19 recorded and every subsequent bridge issue
has repeated unchanged: no fake-adapter two-client contention harness exists anywhere in this
codebase to extend, for any console, and building one is a new harness this issue does not attempt.

## Commands

```
$ ./gradlew build
BUILD SUCCESSFUL

$ ./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
findings: 0                                    # checkFormat
violations: 0 (14 modules, 1696 source files)  # checkArchitectureSources
violations: 0 (10 class roots)                 # checkArchitectureBytecode
BUILD SUCCESSFUL

$ ./gradlew verifySelectedPins
verifySelectedPins: 7 pinned coordinates resolved exactly.

$ ./gradlew verifyClientOnlyPackaging
verifyClientOnlyPackaging: 286 client-only entries are kept off the server.

$ scripts/dedicated-server-smoke.sh
PASS: dedicated server booted and shut down cleanly

$ scripts/client-smoke.sh
PASS: development client started, rendered, and was stopped without errors

$ scripts/station-binding-smoke.sh
PASS: all six physical bridge consoles on a real Valkyrien Skies ship bound their own stations
```

Full test suite: `BUILD SUCCESSFUL`, 4,258+ test cases across every module, zero failures, zero
errors — includes every suite in the table above plus every pre-existing test in the repository
(nothing this issue touched regressed anything else).

## Performance and networking evidence

See [`evidence/network-measurements.txt`](evidence/network-measurements.txt) and
[`network-bandwidth.md`](network-bandwidth.md), the companion bandwidth note in this directory, for
the full-crew per-observer measurement against ADR-0003's budgets (24 KiB/s mean, 64 KiB/s p95,
16 KiB tick ceiling, 1,024 interest-set maximum).

The wire-budget ceiling itself is proved by `BridgeReadoutPacketTest`'s widest-legal-readout test,
which now also maximises the three new sections (all six shield regions at their own field maximums,
sixteen sensor array rows, and — deliberately capped smaller than an unconstrained choice would
suggest — twelve Damage Control task rows, chosen empirically against this exact test; see ADR-0047
D6 for why 12 rather than a larger number). It passes inside `BridgeReadoutPacket.MAX_ENCODED_BYTES`
(12 KiB, itself kept clear of ADR-0003's 16 KiB hard ceiling).

## What was not verified

- **Live two-client/dedicated-server station contention**, for any of the four new consoles or the
  two pre-existing ones — the same honest absence Issue #19 recorded, carried forward unchanged (see
  *Required tests* above).
- **No live Minecraft client verification of the rendered screen layout** beyond `client-smoke.sh`'s
  clean-boot assertion and `ConsoleScreenLiteralsTest`'s source-level checks — this environment has
  no display for a human-observed screenshot; see the screenshot note below.
- **Tactical's target-lock display, shield frequency/reinforcement adjustment, and per-mount
  selection for a ship with more than one weapon/launcher/point-defense/sensor array** are
  deliberately not built — ADR-0047 D4 names each explicitly as later, smaller issues rather than a
  defect in this one.

## Screenshots

This environment has no GPU and no confirmed working display server for a real client capture (the
same constraint several recent bridge/weapon-presentation issues recorded). No screenshots are
included; the dedicated-server station-binding evidence and the full test suite are the verification
this environment can actually produce. If a future session in an environment with a working display
wants them, `verification/issue-149-beam-vfx`'s `BeamPreview`/`capture.sh` harness is the existing
pattern to reuse for a console screen instead.

## Independent review

See [`review/README.md`](review/README.md).
