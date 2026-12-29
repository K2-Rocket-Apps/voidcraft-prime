# ADR-0185: Warp drives, factors 1 to 9 and the Transwarp and Riptide cores

- Status: Proposed (the owner's 2026-12-28 warp request, PR A of the chase logic plan).
- Date: 2026-12-28.
- Amends [ADR-0171](0171-warp-drive-state-machine-transit-and-hazards.md) (Amendment 10 points here). Builds on
  [ADR-0070](0070-component-classes-and-capital-armour.md)'s classes and
  [ADR-0174](0174-supercapital-and-strategic-component-classes.md)'s five-class ladder. Keeps the Ship API boundary
  (ADR-0002 D1): nothing here names a Valkyrien Skies type outside the adapter.

## Context

#1067 gave the warp drive three ways to go, `Warp.Kind {NORMAL, TRANSWARP, RIPTIDE}`, chosen by the crew with
`/warp normal|transwarp|riptide`. Nothing physical stood behind the choice: any ship could take Transwarp or Riptide,
Transwarp was a flat `transwarp_speed` (3.0) divisor in `warp.properties`, and a ship's speed was the draw-weighted
average of her coils, so one capital coil among light ones made her most of the way capital. The owner's request asks
for drives that need hardware, warp factors the crew set, and speeds that follow the ship's class.

## Decisions

### D1. One drive kind

`Warp.Kind` stays the one drive kind, with `NORMAL` as the plan's "Warp". It is saved by name and sent by ordinal, so
it is not renamed; player text comes from lang keys ("Warp", "Transwarp", "Riptide"). The command words stay `normal`,
`transwarp` and `riptide`. No `warp.set_drive` command is added: choosing is the existing `warp.helm` intent.

### D2. Factors 1 to 9

| Factor | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 |
|---|---|---|---|---|---|---|---|---|---|
| Speed (times a standard coil's) | 0.3 | 0.5 | 0.7 | 0.85 | 1.0 | 1.2 | 1.4 | 1.7 | 2.0 |

- A class's top factor: light 3, standard 5, capital 7, supercapital 8, strategic 9 (`WarpFactors.top`). At her top
  factor a ship flies exactly as fast as her coils did before this record.
- Her coils' top is the top of the **lowest** class among her working coils, not a weighted average.
- A Transwarp or Riptide attempt is also held to its core's class top: the lower of the two wins.
- Sustain scales with `(speed(f) / speed(top))²`, so a slower factor costs less to hold.
- The crew set it with `warp.helm`'s new `WarpFactorPayload(factor)` (`/warp factor <1-9>`, `/helm warp factor`,
  Lumen's `warp_order order=factor`). Before she is armed it is stored; in transit the rest of the trip is rescaled by
  `speed(before) / speed(new)`. Engineering may not set it (`NOT_AUTHORISED`); it is `TOO_LATE` in ENGAGING,
  ARRIVING and DROPPING_OUT, and `FACTOR_TOO_HIGH` above her top. An unset factor (0, every old save) flies at her top.

### D3. What each drive does

| | Warp | Transwarp | Riptide |
|---|---|---|---|
| Needs | coils | coils and a working Transwarp core | coils and a working Riptide core |
| Charge time | x0.5 | x2 (at half the heat a tick) | x1 |
| Transit speed | x1 | x1 up to 3 ly, x1.5 over 3 ly, x2 over 10 ly, read from the whole lane | x1 |
| Sustain | x1 | x1 | x1.5 |
| Wake, read range, hazards | x1 | x1 | wake x0.25, read from x0.5 as far, hazards x0.5 |

`WarpDriveRatings` holds the table. Transwarp's speed is read from the whole lane's length, so a RESUME keeps it. The
star map plans Transwarp at x1 (a conservative ETA). A shaped drive's transit is never shorter than 120 ticks (6 s),
long enough to be seen. Riptide's wake, read-range and hazard figures are in the table for PR B and C to use; nothing
in this record applies them yet.

### D4. The cores

- Ten blocks, `voidcraft:transwarp_core` and `voidcraft:riptide_core` in five classes each, authoring the component
  types `voidcraft:warp/transwarp_core` and `voidcraft:warp/riptide_core`. They carry a `facing` and a `phase`
  (`dormant|selected|charging|engaged|damaged`) block state that the server writes from committed warp state, at most
  32 writes a tick across the server. Like the coils' glow, `phase` is a runtime projection a ship copy never carries.
- A core **works** while it is operational and at full health. The largest working class wins, and between equals the
  lowest key.
- A core is a power load only while its drive's attempt is in hand (VALIDATING to TRANSIT): 60 W light to capital, 240 W
  supercapital, 600 W strategic, reserved by the warp runtime in P3 and served by the allocator at NORMAL priority.
- Choosing a drive without its core is refused `NO_DRIVE_CORE`. Choosing one is `BUSY` from VALIDATING to READY and
  `TOO_LATE` in warp (the field depends on the drive, so a mid-charge switch would corrupt it).
- The core in hand is captured as `coreAtArm` at ARM, RESUME and RETURN. Losing it while she prepares stands the drive
  down (`NO_DRIVE_CORE`); losing it in transit drops her out (`DRIVE_CORE_LOST`). A core that is fitted but not served
  holds her like low power and, in transit, leads to `POWER_LOST`.
- An emergency warp goes by the chosen drive if its core works, else by Warp.

### D5. Saves and the wire

- `warp.dat` schema 4 appends a factor byte and a `coreAtArm` byte (the grade's wire code, or 255 for none). A schema 3
  file reads as factor 0 and no core, so an old Transwarp attempt is never dropped for a core it never recorded. A
  newer schema is set aside byte for byte, as before.
- The crew's warp state, `WarpCodec` version 5, appends factor, top factor and a drives bitmask; version 4 still reads.
- The crew file's command payloads gain `WarpFactorPayload` as a new sealed variant, which its codec writes by name, so
  existing crew files are unchanged.
- `transwarp_speed` and `riptide_speed` are no longer read from `warp.properties`; a file that still sets them says so
  in its origin line.

### D6. Ships

Every Endeavour carries both cores in her coils' class in two nacelle cells that were plating, beside the conduit that
feeds that nacelle's coils: Endeavour 1 light, 2 capital, 3 standard, 4 supercapital, 5 strategic. Every Resolution
carries them in the two cells #1065 reserved, in her refit's class (Resolution 1 light). No hull gains a block or loses
a room. `scenario warp transwarp|riptide` still engages by itself.

## Consequences

- Plain Warp now charges in half the time it did. Transwarp's trips under 3 ly are slower than #1067's flat x3.
- The owner's world: a ship mid-Transwarp in a schema 3 save carries on; her next ARM needs a core.
- Not done here: the warp scanner (ADR-0186), Riptide's wake and read range, and the shared bubble.
- Power, measured by `WarpPowerBudgetTest` in the mod's own allocator: every Endeavour and Resolution charges warp with
  both cores and the scanner's allowance in full, and with every gun bursting too. Endeavour 2 did not at first.
  Refitted to capital throughout, her 16,384 W plant stood on plain conduit rated 7,520 W. Bursting every capital gun
  while her capital coils charged put `power-net#1` at 10,572 W, 10,692 W with the cores. That tripped her one breaker
  and cut off her battery bank: 7,580 of 9,180 W served. Her plant was big enough; her trunk was not. The follow-up
  (`EndeavourTwoHull.DECK_TRUNK`) makes the 35 cells of her deck trunk, the run every branch hangs off, the
  supercapital trunk (ADR-0174 D7, 512 W a cell). That rates the network above her whole plant. No cell, facing or
  room moves, and no other conduit is graded (`EndeavourTwoHullTest`,
  `WarpPowerBudgetTest.endeavourTwoBurstsEveryGunWhileHerCoilsAndCoresCharge`).

## Evidence

In-process tests (`WarpFactorsTest`, `WarpDriveRatingsTest`, `WarpDriveCoreTypesTest`, `WarpDriveModelTest`,
`WarpMachineTest`, `WarpCodecTest`, `WarpStoreTest`, `WarpConfigTest`, `EndeavourWarpCoreFittingTest`,
`ResolutionGeometryTest`, `WarpPowerBudgetTest`, `WarpCoreProjectionTest`, `LumenSystemToolsTest`,
`WarpChatCommandsTest`, `CrewCodecTest`). Not yet run live.
