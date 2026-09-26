# The Tactical console

Issue #162 built this console, and [ADR-0050](decisions/0050-tactical-console-information-design-and-readiness-channel.md)
records its decisions. A Tactical operator uses it to fight the ship. It answers, in this order:
what am I shooting at, can I hit it, what can I shoot with, what is protecting me, and what is going
wrong.

## Layout

The panel is 476×266 scaled pixels. At the GUI scale a 1080p display picks automatically, that fits
on one screen with no scrolling.

```
┌ Tactical console   Condition !! CRITICAL ──────────────────────────────────────────────────┐
│ Port !! collapsed   Fore ! overcharge stress   +2 more                          (alert band) │
│ TARGET                                     │ WEAPONS                    Cap        Heat      │
│  Tgt 7   Scan classified 99%               │  W1 spin  ~ CYCLE 3s       ! 100% low  !! 200%   │
│  Sol 100% shield emitter stale             │  W2 spin  !! OVERHEAT      ! 100% low  !! 200%   │
│  Rng 16/16   Brg 338°–360°                 │  W3 beam  !! NO PWR        !! 15% cut  ! 65%     │
│  Size 16/16   IFF 4/4                      │ ORDNANCE                   Mag        Heat      │
│  Mot moving   Conf ~ 30% 60s               │  L1 torp  ~ CYCLE 5s       3/4 +10s   !! 200%   │
│  Plot vague                                │  L2 msl   ! MAG EMPTY      ! 0/12 +3s  !! 100%   │
│ LOCK                          +1 other     │ POINT DEFENSE                                   │
│  (shared lock indicator: ring, meter,      │  Array ! mixed 2/3/1                            │
│   state, quality, reason, jamming)         │  Engaging ! 1 of 2   State !! 1 offline         │
│ TARGET SHIELDS                             │ OWN SHIELDS          Pwr        OC              │
│  Shields ! raised                          │  Fore   100%   ! low 95%  > 130%       [N][B]  │
│  Str 16/16                                 │  Aft    !! DOWN  fed      100%         [N][B]  │
│  Faces ~ UNKNOWN (role)                    │  ...one row per region...              [N][B]  │
│  Freq ~ UNKNOWN (role)                     │                                                │
│ EWAR                                       │                                                │
│  Intf !! severe   Jammed ! 1 of 2          │                                                │
│ [Next target] [Release]                    │ [Fire W1][Launch L1][off][auto][man]           │
└────────────────────────────────────────────┴────────────────────────────────────────────────┘
```

**Tables.** Weapons, ordnance and own shields are tables, with one row per mount or region and
column headings on the section's heading row.

**No wrapping.** No line ever wraps. Text that does not fit its place is cut short with an ellipsis,
so a row is always where its box puts it. Each own-shield row is level with its own overcharge
buttons.

**Overflow.** A list with more lines than its box shows `+N more`.

**Commands.** Every button submits a command that was already merged before this issue, through
ADR-0018's pipeline. No new command kind was added.

## Where every value comes from

The console reads three per-observer projections, and nothing else:

- **SR**: `voidcraft:science_report`, the `ScienceProjection` type.
- **BR**: `voidcraft:bridge_readout`, the `BridgeReadoutProjection` type.
- **TR**: `voidcraft:tactical_readiness`, the `TacticalReadinessProjection` type.

It never reads server state directly, even on an integrated server.

| Section | Value shown | Projection field |
|---|---|---|
| Target | Tgt | SR `solution.contact` (the seat's own designation; the same number the lock indicator shows) |
| Target | Contacts held (no designation) | SR `knowledge.contacts` joined with `progress` (`ScienceHudPresentation.rowsOf`) |
| Target | Scan tier and progress to next | SR `knowledge.contacts[token].tier`, `progress[token].progressPermille`, `deepestReachable` |
| Target | Size / IFF / Motion | SR contact field `SIZE_BAND` / `IFF_RELATION` / `MOTION_STATE` (buckets) |
| Target | Range / Bearing | SR contact field `RANGE_BAND` / `BEARING`; the bearing is shown as that bucket's sector |
| Target | Confidence and age | SR contact `confidence`, `ageTicks` |
| Target | Plot uncertainty | SR `progress[token].uncertaintyBand` / `uncertaintyBandCount` |
| Target | Solution | SR `solution.qualityPermille`, `subsystemClass`, `staleSubsystem` |
| Lock | State, progress, quality, reason | SR `locks[contact == target]` (`state`, `progressPermille`, `deliveredQualityPermille`, `cause`, `interference`), via the shared `LockTracker` |
| Lock | +N other (heading row) | SR `locks`: live locks (every state except `RELEASED`) other than the target's |
| Target shields | Shields | SR contact field `SHIELD_PRESENCE` |
| Target shields | Strength | SR contact field `SHIELD_STRENGTH_BAND` |
| Target shields | Faces (weakest, as a percentage) | SR contact field `SHIELD_REGION_CHARGE` (gated to `SENSORS`, so always UNKNOWN for Tactical) |
| Target shields | Freq | SR contact field `SHIELD_FREQUENCY_EXACT` (gated to `SENSORS`, so always UNKNOWN for Tactical) |
| Weapons | Status (READY / CYCLE / CHARGE / NO PWR / OVERHEAT / OFFLINE) | TR `weapons[i].blocking`, `cooldownSeconds`, `power` |
| Weapons | Cap (charge and feed) / Heat | TR `weapons[i].capacitorPermille` + `power`, `heatPermille` + `alarm` |
| Ordnance | Status (ARMED / CYCLE / OVERHEAT / MAG EMPTY / NO MAG / OFFLINE / MAG OFF) | TR `launchers[i].blocking`, `cooldownSeconds`, `magazine.operational` |
| Ordnance | Mag | TR `launchers[i].magazine` (`rounds`, `capacity`, `reloadSeconds`) |
| Ordnance | Heat | TR `launchers[i].heatPermille` + `alarm` |
| Point defense | Array mode and counts | SR `pointDefense` (`off`, `auto`, `manual`) |
| Point defense | Engaging | TR `pointDefense[i].engaging` |
| Point defense | State (offline / short of power / running hot) | TR `pointDefense[i].operational`, `power`, `alarm` |
| Own shields | Charge, collapsed, offline | BR `tactical.regions[r].chargePermille`, `collapsed`, `enabled` |
| Own shields | Pwr | BR `tactical.regions[r].feed`, `feedPermille` |
| Own shields | OC | BR `tactical.regions[r].overchargeTargetPermille` |
| EWAR | Interference | SR `interference` |
| EWAR | Jammed | SR `locks[*].cause` grouped as `LockIndicatorPresentation.CauseKind.JAMMED`, out of the live locks |
| Alerts | Condition | BR `alerts.shipLevel` |
| Alerts | Each entry | BR `alerts.entries[*]` (`region` or `source`, `causeKey`, `level`) |
| (chrome) | Bound / border alert | `TacticalConsoleMenu` status slots `IDX_PRESENT`, `TAC_IDX_SHIP_ALERT` |

## UNKNOWN

When the seat has not earned a value, the console shows `UNKNOWN (reason)`. It never leaves the
value blank and never shows zero. The reasons are:

- `no report`: nothing has arrived for that section yet.
- `scan`: the seat's tier does not disclose the field; a deeper scan would.
- `role`: the field is gated to a domain Tactical does not hold; no scan would help.
- `none`: the field is disclosed at this tier, but the report carried no value for it.

The disclosure matrix decides which reason applies. `TacticalConsolePresentationTest` covers the
negative case for every section.

## Fire and Launch

**Fire W1** and **Launch L1** aim their mount along the axis it was built facing, and **Launch**
names the ship behind the seat's current designation as the round's target (Issue #235,
`TacticalFirePresets`). Designate with **Next target** first: a launch with nothing designated, or
with a designation whose contact the seat has lost, is refused on the console as `NO_DESIGNATION`
and nothing is sent. Whether the round then steers well is the lock's business, not the button's:
guidance quality comes from the best lock the ship's crew holds on that target. A launcher with
nothing blocking it still reads **ARMED** rather than READY, because that word describes the tube,
and the tube cannot know whether this seat has designated anything.

## Declared absent

| Control or value | Why | Follow-up |
|---|---|---|
| Firing or setting any mount other than slot 1 | Only primary-mount commands are wired | #211 |
| Numeric shield allocation weights | These are `POWER`-domain detail and belong on Engineering (ADR-0047 D3); Tactical is shown whether each region is fed | — |
| An engaged seat inside ADR-0003 p95 at the widest | The Science report re-sends its whole knowledge set on each structural change | #210 |

## Accessibility

- **`textAlternatives`** (on by default): every non-normal value is prefixed with its state's cue
  (`!`, `!!`, `~`, `#`, and so on), so no state is carried by colour alone.
- **`colorSafePalette`**: switches every state colour through `ConsolePalette.stateArgb`.
- **`flashReduced` and `motionReduced`**: reach the panel border and the embedded lock indicator
  through their existing paths.
- Every button has a tooltip. The small overcharge buttons (`N`, `B`) name the region and the
  preset in theirs.
