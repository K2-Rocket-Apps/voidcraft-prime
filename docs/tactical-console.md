# The Tactical console

Issue #162 built this console, and [ADR-0050](decisions/0050-tactical-console-information-design-and-readiness-channel.md)
records its decisions. A Tactical operator uses it to fight the ship. It answers, in this order:
what am I shooting at, can I hit it, what can I shoot with, what is protecting me, and what is going
wrong.

## Layout

The panel is 470×240 scaled pixels. At the GUI scale a 1080p display picks automatically, that fits
on one screen with no scrolling.

```
┌ Tactical console   Condition: WARNING ─────────────────────────────────────────────┐
│ Forward: overcharge stress   Port: collapsed   +1 more                  (alert band) │
│ TARGET                                  │ WEAPONS                          [Fire W1] │
│  Contact C-7   Scan classified, 45%...  │  W1 beam READY  Cap 100% Heat 0% Pwr idle  │
│  Size band 7/16  IFF band 4/4  Motion   │  W2 spinal CYCLING 3s ...                  │
│  Range band 6/16  Bearing 90°–113°      │ ORDNANCE                        [Launch L1]│
│  Conf 90%, 1s old  Plot close           │  L1 torpedo READY  Mag 3/4, next 10s ...   │
│  Solution 62% on whole hull             │ POINT DEFENSE             [off][auto][man] │
│ LOCK                                    │  Array auto: 2 auto, 0 man, 0 off          │
│  (shared lock indicator: ring, meter,   │  Engaging 1 of 2   State nominal           │
│   state, quality, reason)               │ OWN SHIELDS                                │
│ TARGET SHIELDS                          │  Forward 100%  Pwr fed   OC 100%     [N][B]│
│  Shields raised  Strength band 10/16    │  Aft     OFFLINE ...                 [N][B]│
│  Weakest face UNKNOWN (not Tactical's)  │  ...six regions...                         │
│ EWAR                                    │                                            │
│  Interference severe  Locks jammed 1/1  │                                            │
│ [Next target] [Release]                 │                                            │
└─────────────────────────────────────────┴────────────────────────────────────────────┘
```

Every section has a fixed box. A section with more rows than its box shows `+N more`. Each command
button sits beside the section it acts on. Every button submits a command that was already merged
before this issue, through ADR-0018's pipeline. No new command kind was added.

## Where every value comes from

The console reads three per-observer projections, and nothing else:

- **SR**: `voidcraft:science_report`, the `ScienceProjection` type.
- **BR**: `voidcraft:bridge_readout`, the `BridgeReadoutProjection` type.
- **TR**: `voidcraft:tactical_readiness`, the `TacticalReadinessProjection` type.

It never reads server state directly, even on an integrated server.

| Section | Value shown | Projection field |
|---|---|---|
| Target | Contact | SR `solution.contact` (the seat's own designation) |
| Target | Contacts held (no designation) | SR `knowledge.contacts` joined with `progress` (`ScienceHudPresentation.rowsOf`) |
| Target | Scan tier and progress to next | SR `knowledge.contacts[token].tier`, `progress[token].progressPermille`, `deepestReachable` |
| Target | Size / IFF / Motion | SR contact field `SIZE_BAND` / `IFF_RELATION` / `MOTION_STATE` (buckets) |
| Target | Range / Bearing | SR contact field `RANGE_BAND` / `BEARING`; the bearing is shown as that bucket's sector |
| Target | Confidence and age | SR contact `confidence`, `ageTicks` |
| Target | Plot uncertainty | SR `progress[token].uncertaintyBand` / `uncertaintyBandCount` |
| Target | Solution | SR `solution.qualityPermille`, `subsystemClass`, `staleSubsystem` |
| Lock | State, progress, quality, reason | SR `locks[contact == target]` (`state`, `progressPermille`, `deliveredQualityPermille`, `cause`, `interference`), via the shared `LockTracker` |
| Lock | Other locks | SR `locks` count |
| Target shields | Shields | SR contact field `SHIELD_PRESENCE` |
| Target shields | Strength | SR contact field `SHIELD_STRENGTH_BAND` |
| Target shields | Weakest face | SR contact field `SHIELD_REGION_CHARGE` (gated to `SENSORS`, so always UNKNOWN for Tactical) |
| Target shields | Freq | SR contact field `SHIELD_FREQUENCY_EXACT` (gated to `SENSORS`, so always UNKNOWN for Tactical) |
| Weapons | Status (READY / CYCLING / CHARGING / NO POWER / OVERHEATED / OFFLINE) | TR `weapons[i].blocking`, `cooldownSeconds`, `power` |
| Weapons | Cap / Heat / Pwr | TR `weapons[i].capacitorPermille`, `heatPermille` + `alarm`, `power` |
| Ordnance | Status (READY / CYCLING / OVERHEATED / MAG EMPTY / NO MAGAZINE / OFFLINE / MAG OFFLINE) | TR `launchers[i].blocking`, `cooldownSeconds`, `magazine.operational` |
| Ordnance | Mag | TR `launchers[i].magazine` (`rounds`, `capacity`, `reloadSeconds`) |
| Ordnance | Heat | TR `launchers[i].heatPermille` + `alarm` |
| Point defense | Array mode and counts | SR `pointDefense` (`off`, `auto`, `manual`) |
| Point defense | Engaging | TR `pointDefense[i].engaging` |
| Point defense | State (offline / short of power / running hot) | TR `pointDefense[i].operational`, `power`, `alarm` |
| Own shields | Charge, collapsed, offline | BR `tactical.regions[r].chargePermille`, `collapsed`, `enabled` |
| Own shields | Pwr | BR `tactical.regions[r].feed`, `feedPermille` |
| Own shields | OC | BR `tactical.regions[r].overchargeTargetPermille` |
| EWAR | Interference | SR `interference` |
| EWAR | Locks jammed | SR `locks[*].cause` / `interference`, via `LockIndicatorPresentation.CauseKind.JAMMED` |
| Alerts | Condition | BR `alerts.shipLevel` |
| Alerts | Each entry | BR `alerts.entries[*]` (`region` or `source`, `causeKey`, `level`) |
| (chrome) | Bound / border alert | `TacticalConsoleMenu` status slots `IDX_PRESENT`, `TAC_IDX_SHIP_ALERT` |

## UNKNOWN

When the seat has not earned a value, the console shows `UNKNOWN (reason)`. It never leaves the
value blank and never shows zero. The reasons are:

- `no report`: nothing has arrived for that section yet.
- `scan deeper`: the seat's tier does not disclose the field.
- `not Tactical's`: the field is gated to a domain Tactical does not hold.
- `no data`: the field is disclosed at this tier, but the report carried no value for it.

The disclosure matrix decides which reason applies. `TacticalConsolePresentationTest` covers the
negative case for every section.

## Declared absent

| Control or value | Why | Follow-up |
|---|---|---|
| Launching a guided round at the designated target | The console's Launch sends no target, so every shipped munition is refused with `NO_TARGET_FOR_GUIDED_ROUND` | #211 |
| Firing or setting any mount other than slot 1 | Only primary-mount commands are wired | #211 |
| Numeric shield allocation weights | These are `POWER`-domain detail and belong on Engineering (ADR-0047 D3); Tactical is shown whether each region is fed | — |
| An engaged seat inside ADR-0003 p95 at the widest | The Science report re-sends its whole knowledge set on each structural change | #210 |

## Accessibility

- **`textAlternatives`** (on by default): every non-normal value is prefixed with its state's cue
  (`!`, `!!`, `~`, `#`, and so on), so no state is carried by colour alone.
- **`colorSafePalette`**: switches every state colour through `ConsolePalette.stateArgb`.
- **`flashReduced` and `motionReduced`**: reach the panel border and the embedded lock indicator
  through their existing paths.
- The small overcharge buttons (`N`, `B`) have tooltips that name the region and the preset.
