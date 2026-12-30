# ADR-0192: The fire-control array, the structural scanner, and Tactical's sensor mode (R3)

- Status: Proposed (Phase 6 of the targeting, scanning and sensors plan).
- Date: 2026-12-27.
- Builds on [ADR-0039](0039-physical-sensors-scan-progression-and-subsystem-targeting.md) (the sweep, scan tiers and disclosure),
  [ADR-0054](0054-placed-sensor-arrays-and-directional-sensing.md) (placed arrays and directional sensing),
  [ADR-0087](0087-engage-all-ship-automation.md) (ENGAGE ALL, which found small targets missed),
  [ADR-0155](0155-transporter-personnel-sensing.md) (interior disclosure, D3) and
  [ADR-0174](0174-supercapital-and-strategic-component-classes.md) (five classes). It answers plan rule R3 (section 12) and builds plan
  sections 6.1 to 6.4 (`docs/superpowers/plans/2026-12-26-targeting-scanning-and-sensors.md`).
- Keeps the Ship API boundary (ADR-0002 D1): nothing here names a Valkyrien Skies type outside the adapter.

## Context

ADR-0087 found ENGAGE ALL missing small targets because the search array's position estimate was metres wide. A shot
aimed at the middle of a believed box that is wider than the target misses. The plan (6.3) proposes two optional
instruments: a fire-control array, which earns a tighter estimate of the contact the guns are laid on, and a structural
scanner, which earns depth at close range. Both must stay inside the sweep's rules (6.2): each array earns a tier on its
own through `ScanProgression`, nothing sums signal, confidence stays a function of tier, spoofing, jamming and cloaks
apply as to any array, and nothing new reaches a client.

`sensor.set_mode` is a SENSORS command, Science's. A fire-control array serves the guns, so the plan's rule R3 gives
its mode to Tactical.

## Decision

### D1. Each sensor is one more array type, and its behaviour is its tuning row

`voidcraft:sensor/fire_control_array` and `voidcraft:sensor/structural_scanner` are registered beside the search and
survey arrays, with the one `voidcraft:sensor/array` capability, in all five classes, discovered from their placed
blocks (`voidcraft:fire_control_array`, `voidcraft:structural_scanner` and their `_light`, `_capital`,
`_supercapital`, `_strategic` variants). Each class changes reach, target count and best tier through
`SensorArrayTuning.inClass`, as for every array.

| Standard class | Range | Arc | Best tier | Revisit | Targets | Heat a sweep / cooling a tick / limit | Draw | Estimate |
|---|---|---|---|---|---|---|---|---|
| Fire-control array | 800 m | 20 degrees | BETTER | 4 ticks | 1 | 3 / 4 / 120 | 90 W | 250 permille |
| Structural scanner | 400 m | 30 degrees | DEEP | 40 ticks | 1 | 120 / 6 / 480 | 400 W | 1000 permille |

Every mode of every class sheds the heat it makes between sweeps (`assertSustainable` in both type tests).

### D2. The estimate term: a tighter estimate, never more depth

`SensorArrayTuning` gains one component, `estimatePermille` (1 to 1000, default 1000 for every existing array). The
sweep's position uncertainty for a return is the old one scaled by it:
`max(1, range/100) * (1 + (1000 - confidence)/250) * estimatePermille/1000`. Among the arrays that return a contact in
one sweep, the tier still comes from the deepest array, and the estimate from the tightest. A fire-control array alone
detects only what the search array would. Its gain is a quarter-width box on the contact in its cone.

Because the fire-control array revisits faster than the others but sees less, a coarser look from another array must
not undo its estimate each tick. A tighter estimate at the same tier from the observer's own sensors stands for
`TIGHTER_ESTIMATE_HOLD_TICKS` (10) against coarser looks. A DEEP record (an analysis) keeps its depth and takes the
tighter estimate in place, by rebuilding only its `ESTIMATED_POSITION` and `ESTIMATED_VELOCITY` fields on the new grid
(`TruthReduction.quantised`). It never passes a spoof: a spoofed contact's fields are the overlay's.

### D3. R3: Tactical sets the fire-control array's mode

A new station command, `voidcraft:sensor.set_fire_control_mode`, domain WEAPONS, DESIRED_STATE, is handled by
`FireControlModeHandler`. It resolves only fire-control arrays. `SensorModeHandler` (Science) refuses a fire-control
array with `TARGET_UNAVAILABLE`. Everything else about a sensor's mode, including the structural scanner's, stays
Science's.

The Tactical console sends it from three keys (52 PASSIVE, 53 ACTIVE, 54 FOCUSED, `TacticalFireControlButtons`) in the
holographic console's Weapons page, under point defense. A press sets every fire-control array on the ship. The console
reads how many there are and the mode they share from one Tactical status word, `TAC_IDX_FIRE_CONTROL`
(`FireControlStatusWord`: count in the high bits, mode in the low two, 0 for none or mixed). The keys are drawn unlit
and explain themselves when the ship has none. Science's console lists and primary array exclude fire-control arrays,
so Science never shows a mode it cannot set.

### D4. Lumen

Lumen gets `fire_control_mode` (domain WEAPONS; `mode` required, `array` optional). It submits the same station command
the key does, through `ConsoleActionTool`, so the seat's role, lease and claims decide it. With several arrays and none
named, it submits one command per array as a sequence. With none fitted it refuses by name. The structural scanner
needs no new tool: Science's existing sensor-mode tool sets it.

### D5. The inspector

`/voidcraftdev inspect sensors <ship>` prints one line per array: its type, class, which console sets its mode, the
mode, the heat its last sweep left against its class limit, and the watts served of what it asked, plus its state and
placement. It reads retained state only. The sweep's runtime gets a read-only `SensorArrayRuntime.peek`, so inspecting
seeds no state that the next sweep would see. It is behind the developer flag and permission level 4, like the rest of
the suite, and names no target.

### D6. The structural scanner stops where the plan's Phase 3 starts

The scanner is built as a DEEP instrument: block, component, power, sweep, assets, inspector line and tests. Its two
other effects in plan 6.3 both live in the regional analysis (plan 4.2 to 4.5), which is not on this branch:

- "Its region resolves twice the entries of a survey array" is a term in the regional analysis's resolution rate.
- "Its interior reach extends ADR-0155 D3's depths to the scanner's own grade depths" is read only by the analysis's
  room disclosure, which the hologram draws (plan 4.2, "Exterior and interior"). Today ADR-0155 D3's depth
  (`PersonnelSensing.scanDepth`) is read by the transporter's scan alone.

Writing either now would be a rule with no consumer. When Phase 3 lands, the scanner's grade feeds both through the
same `scanDepth` table and an entries multiplier in the analysis, and this ADR gets an amendment.

### D7. SCAN TARGET borrows one survey array

Tactical key 55 and the Lumen tool `scan_target` submit `voidcraft:sensor.scan_target` under the WEAPONS lease.
The server resolves the seat’s current plotted designation and takes the first available survey array in component
key order. Each seat can hold one array. Another seat must take a different one or receive `COMPONENT_UNAVAILABLE`.
A missing designation or lost contact returns `TARGET_UNAVAILABLE`. No Science operator needs to be seated.

The temporary FOCUSED mode steers from the array to the operator’s believed position. Only the designated contact
can earn returns from that array. Power, damage, heat, revisit, range, occlusion and signal checks still apply.
The saved Science mode remains unchanged. A new Science order, even for that same mode, reclaims the dish.
Releasing or replacing the designation, losing the contact, lease or power, or destroying the dish also ends the
loan. The server forgets all loans on restart. The sensor inspector shows the effective and saved modes while
the dish is borrowed and never prints its target.

### D8. Science chooses regional analysis

The Science console’s six region keys and AUTO submit `voidcraft:sensor.set_scan_focus` under SENSORS. They use
the same target as MARK, resolved in the issuing seat’s own picture. The Lumen tool `sensor_mode` takes
`mode=focus`, the seat’s own `contact_token` and an optional `region` from 0 through 5. Omitting the region
restores automatic selection. The existing `mode=focused` still changes an array's operating mode.

The command reuses the target selection payload. Only an area or centre is accepted. Neither changes the
designation. A newer Science order wins, and only its owner can clear it. Lease loss, observer departure and
contact loss cancel the preference. A separate menu slot shows the issuing observer which region is waiting,
being surveyed, or outside the array’s view. Small hulls still receive a whole-hull survey.

## Consequences

- A ship that fits a fire-control array aims at a smaller box. `FireControlArraySweepTest` measures the estimate at a
  quarter or less of the search array's. `FireControlArrayPlacementIntegrationTest` measures it on placed blocks.
- No new knowledge field and no new disclosure row: both sensors change only how well, and how deep, existing fields
  are earned.
- Science commands refuse fire-control arrays and reclaim a borrowed survey dish on a successful mode order.
- The classic Tactical console (`-Dvoidcraft.tactical.layout=classic`) and the command seat do not draw the
  fire-control keys. The station command, the Lumen tool and the holographic console all carry it.
- `CascadeCombat`'s test harness registers `SensorModeHandler` only. It fits no fire-control array, so it needs no
  change.

## Verification

- `./gradlew :voidcraft-model:test` (`SensorArrayTuningEstimateTest`), `./gradlew :voidcraft-domain:test`
  (`ScanTargetHandlerTest`, `FireControlArrayTypeTest`, `FireControlArraySweepTest`, `FireControlModeHandlerTest`, `StructuralScannerTypeTest`,
  `StructuralScannerSweepTest`), `./gradlew :voidcraft-adapter-fake:test` (both placement integration tests) and the
  root `./gradlew test` (`FireControlArrayConsoleListsTest`, `TacticalFireControlButtonsTest`,
  `FireControlStatusWordTest`, `LumenFireControlToolTest`, `DevSensorsTest`, `ComponentClassAssetsTest`,
  `SensorBlockRegistrationTest`, `ClientAssetCompletenessTest`).
- `python3 scripts/render-five-class-machines.py --check`, `python3 scripts/render-five-class-textures.py --check` and
  `python3 -m unittest discover -s scripts -p 'test_five_class*.py'`.
- No live client run has been made of the new keys or blocks yet.
