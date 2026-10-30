# Engineering console: reactor readings

The Engineering console shows one reactor at a time, the one its seat has selected
(ADR-0071). Every figure is the server's own authoritative value for that reactor; the client
estimates nothing.

## Why "Stored Heat 0%" is not "idle"

A reactor makes heat and cools it in the same tick (`ReactorMath.tick`). A healthy light or capital
core can deliver every watt it declares, make hundreds or thousands of heat a tick, and remove all of
it at once, so the heat it *keeps* is zero. With the shipped tuning:

| Class | Declared | Heat made / tick | Cooling capacity / tick | Stored heat at full output |
|---|---|---|---|---|
| LIGHT | 384 W | 194 | 240 | 0 |
| CAPITAL | 4,096 W | 2,056 | 2,400 | 0 |
| STANDARD | 1,024 W | 772 | 400 | rises every tick (Issue #241, unchanged) |

So the console reads stored heat beside what is drawn, made and removed, rather than alone.

## What is shown

| Reading | Meaning | Source |
|---|---|---|
| Output | watts the allocation actually drew from this reactor | `ReactorStatus.utilizedWatts` |
| Ceiling | the most it may deliver now (ramped, not the draw) | `ReactorState.ceilingWatts` |
| Target | commanded output, or Auto | `ReactorState.targetWatts` |
| Rated | declared capacity | `ReactorStatus.declaredCapacityWatts` |
| Stored Heat ring | stored heat against this reactor's own damage threshold | `ReactorStatus.heatPermille` |
| Coolant ring | coolant against this reactor's own loop size | `ReactorStatus.coolantPermille` |
| Heat `+made  Cooled -removed /t` | heat generated and removed this tick | `heatIn`, `heatRemoved` |
| Cooling `/t  Margin` | what cooling *could* remove (coolant and damage applied) less heat made | `coolingCapacity`, `coolingHeadroom()` |
| Alarm | level and the dominant cause | `alarmLevel`, `alarmCause` |

Heat removed is capped by the heat present; cooling capacity is not. They are different measurements.

The heat ring bands at this reactor's own warning and critical lines, which the server sends, because
they sit at different fractions of the damage threshold for different classes in general.
Hover the heat or coolant ring, the heat lines, or the power rows for an explanation.

## Which profile

`ReactorThermalSystem.profileOf` selects a profile from declared capacity **and** component class
(`ReactorTuning.profileFor(int, ComponentGrade)`). `ReactorStatus` carries that profile, and
`heatPermille`, `coolantPermille` and the threshold permilles are derived from it in one place. The
station projector, the ship-wide `ReactorProjector`, the Captain's `ShipSystemsProjector` and the
console words all use them. A capacity-only `profileFor(int)` lookup picks the wrong profile for a
light or capital core and must not be used to read a reactor.

## Status words

`BridgeStationBlockEntity.ENG_IDX_*`. Words `0..12` are unchanged and in place (the physical
monitor publishes exactly those thirteen, ADR-0117, `BridgeMonitorWords.engineering`). Words
`13..21` append the readings above. Each is one menu slot, which vanilla carries as a signed short on
a dedicated server, so each is clamped to `0..32767` at the source. The bridge readout packet and
`ReactorNodeProjection` are unchanged on the wire.

## Checking it

`/voidcraftdev inspect reactor here` prints the same values per reactor
(`ReactorInspector`): mode, ceiling, requested, utilized, stored heat `(+made/-removed/-flushed)`,
coolant, cooling damage, alarm and cause.

Tests: `ReactorTelemetryTest` (model), `ReactorClassTelemetryTest` (domain),
`ReactorTelemetryPathwaysTest` (replication), `EngineeringStatusWordsTest` (bootstrap),
`EngineeringReactorReadoutTest` (client).
