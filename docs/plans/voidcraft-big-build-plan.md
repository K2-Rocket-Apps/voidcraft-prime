# Voidcraft bridge build plan

## Assessment

**Decision requested on [PR #1064](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/1064)** — approve the scope and sequence below. After approval, finish the game logic first. Make Tactical the first playable screen and pause for a hands-on review before changing any other screen.

This compares the Dec 28 bridge reference `1798499076-0906` with game source at `6a0638a03` and the separate sensor work at `30f8067c0`. The comparison uses the current reference sources, a browser spot check of Tactical, Science and Engineering, and the game’s screens, projections, handlers and tests. Minecraft visual parity is still untested. Keep the reference files private.

**The biggest gaps are in what the player can know.** The reference already shows six shield faces, crew, power made, weak spots and a cut control. Its figures come from a simulation. The game needs to show what was measured, when, and why the next action is available. A destroyed reactor that nobody has rescanned is still an old reading. The same rule must survive changing seats, receiving an order, watching a replay and opening the projector.

[Integration](#integration-and-ownership) · [Logic](#build-order-after-plan-approval) · [Tactical](#tactical-first-playable-review) · [Shaders](#shader-files) · [Remaining screens](#after-tactical-acceptance) · [Decisions](#decisions-dependencies-and-verification) · [Build failures](#baseline-evidence-before-integrating-phase-6)

### Screen comparison

Each row gives the reference pages and the work they need. **A** covers missing detail to add in game. **B** locates existing game functions to preserve in that layout. **C** identifies demo assumptions to discard or replace. The last section lists the choices worth reviewing.

| Station and reference | A · Add or finish | B · Where existing game controls go | C · Replace or omit |
|---|---|---|---|
| Tactical · Tac, Guns, Her, Aim, Tags | TARGET needs exact frequency when earned, age per region, pending rescans, health and reason on every key, bearing count, next face, scan request, confirmed aim and hit count. MAP uses the shared plot. Add the fleet plan to FLEET. | `TacticalHoloScreen` and classic `TacticalConsoleScreen` supply the Battlespace plot, Target solution, bank holds and launcher readiness under GUNS, shield colour, power and point defense under SHIELDS. Keep TRACK CAM, zoom, refusals and reticle in CAMERA. Keep the classic route. | Drop invented shield codes, global health, instant kills and accelerated fire. HER, THE HIT, BEHIND YOU and YOUR BRIDGE reconstruct knowledge. Preserve physical camera access separately. |
| Science · Sci, Sense, Space, Eyes | SCAN needs six age/depth rows, region focus, decoy evidence and MARK. Add a complete SURVEY list, forecast and SET AS NAV TARGET alongside MAP and SENSORS. | `ScienceConsoleScreen` and `ScienceTargetCard` retain array selector, mode, contact rows, analysis, marks, solution and environmental warnings. Put operating controls in SENSORS, target details in SCAN. | Remove preset discoveries, predetermined decoys and timer-only scans. No WARP page here. Keep the optional “Your sensors” layout separate from real array controls pending a choice. |
| Helm · Helm, FleetHelm | FLIGHT needs nine maneuvers, throttle, autopilot and a deep card for range, bearing, motion, matching speed, fly, follow, hold and chase view. FLEET adds spacing and approach plans. | `HelmConsoleScreen` retains attitude, axis, allocator faults, stop, impact and read-only power factors. NAV opens `HelmNavigationMapScreen` with charts, orbital/surface levels, contact markers, course legs, confirmation and warnings. Preserve current warp access. | Remove the superseded editable POWER page. Keep space for CHASE without exposing a dead control. No invented speed, turn or travel time. |
| Engineering · Eng | REACTORS adds letters, gates, NEXT NETWORK, P power view, filter by core/network and SHOW ALL. SPLIT owns distribution. DEMAND and RULES explain starvation. A remote network can become a HIT HER NETWORK request. | Keep `EngineeringConsoleScreen` output modes, margins, heat, alarms and network selection in REACTORS, emergency power, environment, dampers and transporter detail in DEMAND. Fold #1065’s battery and breaker controls into the network card when available. | Remove the demo’s nearest-consumer allocation. Show shared supply explicitly when the graph cannot attribute individual watts. Never operate an enemy breaker. |
| Tractor · Ops | From the map, show mass/size when known, shield obstruction, range and tow eligibility. The next click opens Fly there, Get in position, Line up to dock, Hold, Pull, Push, Tow and Dock. | `OperationsConsoleScreen` target and current ship stay in BEAM, emitter status and selection in EMITTERS, constraints and actual refusal in RULES. Route maneuvers through Helm. | Drop scripted reach and guaranteed docking. Validate alignment, lease and physical limits each time. |
| Transporter · Trans, Inside | Show the beam path, obstructing face and known crew before choosing a landing point. Preserve the station’s own visual treatment. | `TransporterConsoleScreen` keeps SHIPS, PADS, CREW, LIFE SIGNS, INHIBITORS, STATIONS, BEACONS and RULES. Keep cutaways, room markers, deployment, involuntary transfer safeguards, sequence and physical projector. | Use real passenger limits, lock thresholds, shielding and consent checks. Never reveal rooms through an unearned cutaway. |
| Damage Control · Dmg | REPAIR shows real holes and FIX picks, GOALS shows priorities, focus/spread and readiness, DRONES shows paths to and from real bays. Enemy damage is a dated analysis. | Combine `DamageControlConsoleScreen` section/tasks and `DroneConsoleScreen` unit, route, pending state, stock, work, bay and feedback in drill-down cards. Keep inhibitor and other current actions. | Replace animated success timers with `RepairDroneSystem` jobs and actual material consumption. No speculative skill game. |
| Comms · Crew | Add HAIL and LOG with identity, channel, pending response and surrender status where a real participant can answer. | Keep `CommunicatorScreen` pairing and transporter reach rules intact. Use a separate authenticated hail exchange and log. | No invented surrender odds, NPC replies, voice channels or future cinematic hail screen. |
| Defense · Defense, Pol | HULL FIELD shows six charge/refill sections, breach coverage, power and impacts. STEALTH shows off, camouflage and cloak. INHIBITORS shows coverage. | Keep `DefenseConsoleScreen` section state, containment, field, inhibitor, stealth phase and refusal detail under the corresponding pages. Leave point defense at Tactical. | Exclude simulator switches. Show enemy polarization only at disclosed fidelity. Never expose cloaked positions. |
| Main Viewer · Viewer | VIEWS offers six faces plus chase, V cycles, zoom 1/2/4/8, TRACK shows the arc and reason for failure. CAMERAS identifies which one can see the pick. | Keep `ViewscreenConsoleScreen` selection and `ViewscreenFullscreenScreen` signal, static, degraded lines, target and refusal. Put availability limits in RULES. | No remote free camera. Respect real mount orientation, the tracking limit and signal loss. |
| Hangar · Hangar | BAYS shows doors, construction, charging, depart and return. SHUTTLE tracks launch through recovery. Deep view checks fit. | Keep `HangarScreen` selection, status and enabled actions. Surface clearance, stock, bay occupancy and blocked recovery in RULES and the affected row. | Replace timed success with real bay, drone and shuttle transitions. Unknown dimensions cannot guarantee fit. |
| Computer · Comp | STATUS shows cores and availability, ASK uses Lumen, ALERTS sorts by severity, CONSOLES shows handover, LOG records outcomes. Deep view needs evidence of remote cores. | Keep `ComputerStationScreen` and `LumenOverlayScreen` session state, tool refusals and take/return controls in those panels. | No scripted answers or authority borrowed from another station. |
| Automation · Auto | SYSTEMS, RULES, EDITOR and LOG need a shared pick with a clear own-ship-only explanation. | Keep `AutomationConsoleScreen` Return Fire, Course Keeper, Engage All, point defense, custom rules, WHEN, IF ALL/ANY, THEN, cooldowns, run, stop, runaway protection and history. | Never execute a remote rule or let automation outrank a crew lease. |
| Holo table · Table, Pop | Y raises the current selection over the console, drag turns it, X closes. Q sends to TABLE. SENT records station, sender and age. | Extend `ProjectorTables` and the existing transporter projection without changing landing controls. Filter every viewer separately. | Replace the demo’s globally visible model with a revocable reference. No hidden data via a nearby player. |
| Simulator · Simu, WarSim | Top-level test surface for choosing real ships, fittings and per-ship polarization. War simulation belongs to a developer scenario. | Preserve `ScenarioPickerScreen`, `ScenarioCastScreen`, launch checks and match results. Reuse existing scenario setup and scoring. | Omit player switches, fake console damage, speed cheats, AI captains and movie controls. |
| Captain · Capt | No redesign. Use existing consent mechanisms or an external invitation surface. | Freeze `CaptainConsoleScreen`, its crew, viewer, command, drone and systems display paths. Capture before and after. | No new chrome, shortcuts or global shader changes on this screen. |

### Shared systems and apps

| Reference | A · Build | B · Retain or connect | C · Drop |
|---|---|---|---|
| Deck, Scope, Plot, Orders, Cstate | Shared map, personal seat views, authenticated tasks, one-seat bar, power boot and directional damage | Existing bridge readout, knowledge projections, station leases, alerts and rejection feedback | Global picks, fake player selector and demo fault switches |
| Tablet, Apps, Keys, Guide | J opens Home, settings, ship strip and resumable guided setup. One guide also serves `/voidcraftdev guide`. | Reuse game key mappings, menu preferences, actual command outcomes and scenario tools. Keep existing menu and crew invitations accessible. | Clock, phone battery, dummy signal and advancing a lesson on an unrelated click |
| Wiki, Lab | HOME, BLOCKS, CONSOLES, SYSTEMS, LEARN and SHIP LAB. Search, filters, class stats, animated examples, lessons, walkthroughs and reference text. | Use registered blocks, models, recipes, tooltips and real ship templates. Share Lab with tablet. Supply a responsive template for the existing website. | Stand-in films, fabricated stats and a separate website |
| Lab, Livery | SHIP, EDIT, TEST, COST, PAINT, SAVED, SHARE and PLACE with a single project format | Reuse power and damage rules, existing appearance tools, component costs and blueprint validation. Keep assembly and orientation screens available. | Auto-building at the ghost, fabricated stock, and a second combat simulator |
| Yard, YardFx, YardFilm | ORDER, BUILD BAY, HANGAR and a skippable departure sequence | Follow [the shipyard design](../design/survival-shipyards-fabrication-and-hangars.md) and #812. Keep physical bays distinct from shipboard Hangar Control. | MOVIE as a player tab, fake prices, fast build and free materials |
| Replay | SAVE REPLAY, locked library, playback table, speed, scrub, hit and kill markers, fog beyond reach | Record observer projections on the server. Keep diagnostics and match results separate. | Omniscient recordings, fixed demo range and UNLOCK NOW |
| Wrist, Body | Z projects a clickable white 3D display above a raised wrist, visible nearby. Show pairing, link age, status, hits, orders and repair requests. | Use real player skins, ship computer availability, crew permissions and radio checks. Hide hands only while using the relevant seated controls. | Flat HUD substitute, fake outage keys, box-people camera, firing, remote piloting and summoning |
| Fleet, FleetTac, FleetHelm, FleetMap, War | Consent, formations, battle zone, assignments, group orders, sides, objectives and end conditions | Use ally disclosure, station commands and match rules. Keep existing fleet battle and results. | Re-sharing allied reports, forced membership, new NPC logic and simulated drive effects |

**Design gaps to review.** The live reference shows labels such as Shift+10 through Shift+15 and can crowd the ship name with TABLET and ORDERS. Bind Shift+1–9 only, with cycling and full-name selection for the rest. At small sizes give the title its own row and collapse the station list. The reference has no definitive state for a revoked order, an evicted map, a locked replay after restart or a stalled rail. Fit each reason in its card and event line. If additional reference art is wanted, those four failure states and the proposed SENSORS subpage are the useful additions. No other mock-up is needed to start.


## Integration and ownership

Use a single branch, `claude/beautiful-pasteur-arb4p9`, and retain the [revision 8 test plan](../superpowers/plans/2026-12-26-targeting-scanning-and-sensors.md). No release, deployment, history rewrite or merge to develop belongs to this review.

| Verified source | What it means here |
|---|---|
| `develop` at `b675377b6` | Already an ancestor of #1064. Its warp orders coexist with the survey attachments. Preserve the closing brace of `inspectSurvey` and the gateway’s exception translation. |
| #1064 at `6a0638a03` | 69 commits ahead at assessment time. Contains the silhouette ORBIT fix, aim and disclosure work, codec v4, keys, Lumen and survey work. The four handoff notes describe earlier states. |
| `claude/phase7-survey-log-handoff` at `a23b5b18d` | Already reachable. Keep ADR-0184 and run the suites affected by moving the class tables into model. |
| `claude/phase6-new-sensors-handoff` at `30f8067c0` | 29 commits outside #1064. Integrate by merge after approval, retaining authors and red/green history. A trial merge found seven conflicting paths. |
| [#1065](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/1065) at `b688be091` | Owns Resolution variants, plant upgrades, batteries, reserve, breaker fixes, wiring and dorsal shields. A trial merge had no textual conflict. Consume its contracts once available. Keep an integration test against this branch isolated from the PR. |
| [#1066](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/1066), [#1067](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/1067) | #1067 merged. #1066 remains open at `54fd3cf4f` with a separate tip. The trial merge conflicts in `WarpWindows.java`. Check input and visibility before touching seat bindings. Keep drive code, Boreshot and the chase separate. |
| [#1068](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/1068) | Plasma, engine audio and world lighting. Isolate UI programs and verify state restoration under combat load. Do not replace world shield effects. |
| #996, #1050, #1060–62, #1054, #1056, #1063 | Collision and engine branches overlap decision numbers or adapter boundaries. LOD and environment work touch rendering and exposure. Recheck before each affected commit. Keep unrelated branches out. |

### First merge and build

1. Refresh refs, verify ancestry again, capture existing screens and preserve local work. Run the unchanged baseline first. Repeat the same checks after merging the sensor branch.
2. Resolve `ConsoleTools.java` and `docs/lumen.md` with MARK, survey and fire-control entries. Preserve both groups in `TacticalButtonIdTest.java`. Verify Tactical aim 1–15 and fire control 52–54, and Science 122–123 in their own namespaces.
3. In `SensorTypes.java` keep long range, fire control and structural descriptors, tuning and registration. In `SensorDiscoveryRules.java` give each its own complete graded registration. In `ProductionMaterialCatalog.java` include each grade exactly once in both pricing lists. Preserve all families in `ComponentClassAssetsTest.java`. Expect 130 + 8 = 138 nonstandard variants on this base, then check the actual registry and generated assets.
4. Test auto-merged code too. Check both command handlers in production, scenario and `CascadeCombat`. Exercise passive long range, Tactical-only mode, Science exclusion, survey persistence and power discovery together. Verify the structural and fire-control grade tables. Check diffs for unintended beam or phaser texture churn.
5. Fix the failures in the [baseline](#baseline-evidence-before-integrating-phase-6) and run `./gradlew build` to completion. Keep portability changes separate. Renumber Phase 2 and Phase 6 decisions provisionally to 0191 and 0192 after another all-refs check. 0182 conflicts with destructive contact ownership and 0183 with ship engine ownership. Update references including `TargetAimStrip` and `TacticalAimButtons`.

## Build order after plan approval

Each behavior gets a failing test and a recorded red run before its implementation and green run. Commit each pair on #1064. Include real-world harness tests from the start. Use [the architecture contract](../ARCHITECTURE_PLAN.md), [the pinned stack](../TECHNOLOGY.md) and existing adapters. Keep the server authoritative and the UI unchanged throughout the logic stages.

### 1. Finish aim and guidance

**First protect existing saves.** The persistence suite caught a real schema change. `CrewWork.StationOrder` can contain `CommandPayload.TargetSelectionPayload`. Version 3 writes a contact token and `OptionalInt` subsystem index. The PR replaced that record component with `AimSpec`. The legacy Java constructor helps callers, but `CrewCodec` reads fields in declared order without tags. The old bytes need their own reader.

Before changing the pin, record old fixtures from develop for centre and indexed aim, with a following task to detect misalignment. Prove the current reader fails, then introduce a new snapshot version with a v1–v3 path consuming the original optional index and mapping it through `AimSpec.fromLegacy`. Preserve the earlier Helm and tractor migrations, the independent identity format, and byte-for-byte protection for unknown versions. Exercise the new mark payload and all aim variants. Prove retired or stale orders cannot resume a live designation after reload. If station orders are filtered before save, test that boundary explicitly as well.

- Preserve `AimSpec` centre, area, subsystem, class, Science mark and legacy index semantics. Resolve mount and weakness picks through disclosed entries. Refuse invalid, guessed, stale and revoked indices uniformly with `SUBSYSTEM_UNAVAILABLE`. Re-resolve a Science mark against the receiving seat. Clear on retirement, session loss and new target.
- Carry the solved target-local point through `LauncherSystem.requestLaunch` into the round. Use the believed transform in `ProjectileSystem.believedGuidancePoint`. Test a rotating hull with an offset target, a moving decoy, centre fallback, lock loss and reacquisition. A server-only pose must never improve guidance. Keep weapon, armor and damage settings intact.
- SCAN TARGET borrows one available survey array for the designated contact, focuses it and returns it on release, revocation, target loss, power loss or destruction. Do not overwrite a later Science order. Test empty Science, concurrent operators and an unavailable array. Keep fire-control arrays under Tactical.
- Add server readouts for health band, known count, disabled count, bearing mounts, region, scan age, crossing face, charge, actual laid point, confirmed hit count and refusal. Expose the same system actions to command seats and Halcyon through their own input paths, leaving Captain’s screen alone.

### 2. Regional scans and topology

1. Compare longest box dimensions. Above 3× the observing ship, divide length into bow, middle and stern, upper and lower as in ADR-0155. Scan the best exposed region first unless Science selects `voidcraft:sensor.set_scan_focus`. Retain whole analysis for smaller targets. Test the threshold, rotated and off-centre hulls and a change of focus.
2. Maintain `SubsystemSurveyIndex` from component commit events. Prioritize weapons and launchers, shields, generation and storage, propulsion, sensors, EWAR, point defense, life support, doors and finally conduit. Break ties by stable server key. Bound ordinary sweeps at 64 reads. Prove split, merge, edits and unload invalidate the correct entries.
3. Append `POWER_PLANT` and `POWER_STORAGE` in `SubsystemCatalog`. Ordinary POWER aims skip conduit. Read `POWER_TOPOLOGY` from the last committed graph and assign observer-local network indices. Preserve the label of cut pieces, version topology changes, and discard invalid picks. A queued network pick waits for an actual result. A stale empty network never authorizes fire.
4. Admit `SUBSYSTEM_MAP` at DEEP for authorized Science and Weapons seats. Cap total entries at 65,536 per observer, evict the oldest target with a diagnostic, and report age and estimated coverage from the scan. Version deltas, detect missing chunks, require a new base on mismatch and clear on downgrade. Never send raw component IDs, true poses, hidden graph edges or a live component count.
5. For `voidcraft:subsystem_map` send small changes up to 2 KiB once a second. Stream snapshots at most one chunk per observer per tick, below the 16 KiB ceiling including headers and other traffic. Skip Science ticks. Budget bursts and sustained traffic separately, and exercise simultaneous seats, incomplete streams and repeated eviction.
6. Finish the structural scanner with two bounded batches per sweep and class-driven interior depths of 6/10/16 blocks under ADR-0155. Check that a nearer scanner cannot disclose hidden rooms outside its earned coverage. Add `/voidcraftdev inspect scan <ship> <contact>`.

### 3. Sets, fire and pursuit

`voidcraft:targeting.set_target_set` replaces a designation atomically under WEAPONS. Allow 64 explicit entries plus four class, area or network rules. One bad member rejects the request without changing the old aim. Re-evaluate ALL at every press and include later discoveries. Never persist active sets. Recheck match, claim, ally, protection and lease at execution.

| Selection | Disable ends when | Destroy ends when |
|---|---|---|
| Part | Gone or below working health | Block gone |
| System | Every known member is out of action | Every known member gone |
| Network | No working generation or storage | All known cells gone, including conduit |
| Ship | No working weapons, engines or power | Hull gone |

Require fresh evidence after firing, distinguish unknown regions from cleared ones, and separate lost contact from success. Default FOCUS holds one entry until the goal or ten ineffective volleys. SPREAD assigns bearing mounts across visible entries. Cap candidates at eight per press within the existing 96 traces. Leave a mount with no bearing available for other tracked targets.

Whole-ship orders prioritize reactors, weapons, remaining networks, then engines. Within a network take generation, storage, then nearest conduit for destruction. DESTROY SHIP needs a second confirmation tied to the same target and then rotates through hull regions. Keep the Nullstar confirmation independent. Explicit ship orders can continue past `MISSION_KILLED`. Plain pursuit and ENGAGE ALL stop there. Report disabled, hull gone and lost after `PURSUIT_LOST_TICKS` separately. Exercise `targeting.destroy_ship`, `/voidcraftdev engage <ship> on disable-<id>|destroy-<id>` and `inspect targetset <ship>`.

ENGAGE ALL uses its own Tactical seat. Prefer hostile or guiding weapons, escaping propulsion, power and then area. Move to a new region after ten volleys without a cut. Turn briefly to bring an unknown contact into a survey cone and restore weapon aspect. Keep simultaneous engagement, silhouette circling, plain Return Fire and the pressing seat’s PURSUE aim. Repeat the Cosco duel with the switch off and on. Prior live evidence was five breaches versus one and does not demonstrate improvement. Do not add automatic large-hull area aiming on that evidence.


### 4. Sensors, maps and ships

Test all five grades in order from light through strategic. Use `SurveyInstrumentClasses` and grade tuning as the shared data source for tools, blocks, simulation and Wiki. Verify health 60/100/250/600/1,500, NORMAL service, thermal cutout, damage, jamming, decoys, occlusion and cloak. Measure effective passive reach separately from base range.

| Family | Standard | Acceptance across grades |
|---|---|---|
| Planet scanner | 80 W | 100/200/400/800/1,600 km. Light reports belt and temperature only. Require BODY_SURVEY for sites. Capital resolves partial. Supercapital can earn orbit tracks and heating. Keep hidden charts and surface ships private. |
| Deep planet scanner | 150 W | 1,000 km, 3,000 km, own system, one lane, two lanes. Test boundaries with distant bodies and inaccessible systems. |
| Stellar scanner | 100 W | Forecast 5/10/15/30/60 minutes from the actual schedule. Add STAR_PROFILE, ROUTE_EXPOSURE, system data and one/two-lane reach in order. |
| Space sensor | 80 W | Objects at 5/10/20/50/100 km and anomalies at 0.5/1/2/5/10 km. Progress from kind to position/size, station or wreck signatures, anomaly type and exact edge. Share discoveries with the crew. |
| Long-range array | 200 W | BASIC at 50/200/1,000/3,000/6,000 km for standard emission. Bound the once-per-second query. Top two grades earn one/two-lane counts only with `sensors.cross_system`. Suppress identifying detail. |
| Fire-control array | 90 W | Standard 800 m, 20°, four ticks, BETTER, one target and quarter-width error. Verify each class, each Tactical mode, actual bearing and heat. |
| Structural scanner | 400 W | Standard 400 m, 30°, 40 ticks, DEEP. Test grade-specific coverage, interior budget and incomplete evidence. |

- Keep `SpaceSurveyService` within 64 ships per 20 ticks, 64 nearby objects per ship and 512 log rows per ship, 131,072 globally. Test expiry and restart of `space-survey.dat`. Reconcile unbound vessel handling with ADR-0184 before changing it. Default to leaving vessels on the ship discovery path. Test `sensors.anomaly_detection`, `sensors.survey_from_afar`, cross-system off and `-Dvoidcraft.sensors.space=off`. No corridor observations.
- Supply a single chart model. Own ship is always available, battle uses search/survey, local uses space to 100 km, long range reaches 6,000 km, planet needs close scanning, system uses stellar plus deep planet for individual worlds, galaxy needs the top two stellar grades. Show missing hardware and next-class benefit. Point a sensor, mark, or hand off a nav target without bypassing chart and route confirmation.
- Fit Endeavours 1–5 with standard/capital/standard/supercapital/strategic grades through `EndeavourHull` and `EndeavourRefit`. Five in-scope space instruments draw 610 W at standard. Reserve a sixth bow position and 120 W standard for the separate warp scanner, giving 730 W total when available. Face both planet scanners forward. Test breaker isolation with no bypass loop, all loads on, cooling and recovery, every sensor switch, the five fingerprints and `ScenarioDefaultCastSnapshotTest`. Keep at most 4,096 blocks and 16 shipyard columns. Preserve rooms and record two future core sites per hull after clearance checks.
- On #1065 integration use `ResolutionHull.SENSOR_CELLS`, including its existing search and survey positions. Keep `WARP_CELLS` separate. Verify all five versions, reachability, camera/exhaust clearance and sealed air. Baseline Endeavour 1’s four 450 W usable cores leave insufficient headroom. Record the full-load result with the upgraded plants as a dependency, never count a reserved cell as a working sensor.

### 5. Shared station and fleet logic

- **One picture.** Fuse ship sensor results once. Derive contact membership and allowed fields for each recipient in P9. Review the disclosure change needed for other roles to see common map contacts. Do not grant every role WEAPONS or SENSORS. Preserve age, precision, provenance and the distinction between unknown, stale, denied and absent. Evict by observer, incarnation, version and session. Invalidate cached data on entitlement loss.
- **Two clicks.** First opens the station-specific deep card. Second requests its own action. Store page, camera, zoom, filters and local selection by player, world, ship and station. Restore only still-valid picks. Changing seat never restores an old command or grants control. Test two players trading the same seat, returning, disconnecting and losing permission.
- **Orders.** Bound pending queues, expire requests and identify sender, receiving station, target reference and revision. O opens waiting orders first with DO IT and NOT NOW, then contextual asks. Support approach, hold, positioning, tractor, shields, boarding, hail, repair and network requests. Resolve again for the receiving seat. Reject duplicates, stale or unmanned destinations and ownership changes. No order carries a free grant or raw target key.
- **Distribution.** Amend ADR-0098. The current command is `HELM_SET_POWER_DISTRIBUTION`. Move interactive authority to Engineering, with a tested compatibility transition for existing callers. Keep `PowerDistribution` at 12 pips, 2–8 per family, factor pips/4 and BALANCE 4/4/4. Verify effects on thrust, recharge and refire without changing base damage. Test refusal from a Helm-only lease and parity with Lumen.
- **Station services.** Before the Tactical review, drive each row in the assessment through server commands and test clients. Include real breaker and supply projections, repair selections and resource limits, field and cloak phases, tractor positioning, transporter consent, bay occupancy, hail response, delegated computer control and runaway automation. Use existing handlers where possible. Missing services require their own failing authority and lifecycle tests.
- **Fleet.** Captain consent through an existing invitation surface outside Captain’s console. Mark ALLY_SHARED, obey ADR-0031 D8 and forbid forwarding. Revoke on departure. Send FORM UP, FOCUS TARGET, JUMP TOGETHER, HOLD and BREAK OFF for acceptance. Supply formation spacing, arrival slots, approach path, all-on-one and split fire assignments by drag or pick. Each ship independently validates fire. Group travel ends at an order hook. Test withdrawal during execution, a forged leader and a third ship trying to relay.
- **War.** Declare, join, choose side and objective, end and score by ADR-0120 D4 and ADR-0121. Use real players or the same ship automation. Run a developer-only war scenario including a draw, friendly-fire refusals and participant loss.
- **Shared presentation state.** Model each console block’s actual power, severity, impact direction and damage until repair. Feed table requests, sent history, wrist privileges and replay frames through per-viewer disclosure. Add console-equivalent Lumen reads and actions via `ConsoleActionTool`, with bounded choices, current lease and claims. Personal consent stays personal.

### 6. App data and construction before new screens

1. Back tablet preferences, guide progress and bindings with versioned per-player data. Use one resumable LIGHT/MEDIUM/DEEP/SKIP sequence for first boot and the dev command. Anchor tasks to real controls and require the expected action and result. Include setup, restored power, shields down, every station and ship basics.
2. Build one registry-backed Wiki index and one Lab API. Permit blank or template projects, placement/removal, wiring, rated breakers, real network stress, staged combat outcomes, item counts versus inventory, saved revisions, server sharing and a read-only ghost bill of materials. Keep simulation isolated from live inventory and ship mutation. Validate sizes, paths, authorization and project versions. Livery uses hull, stripe and accent colours, none/single/twin/racing, decal, prefix, name and registry. Validate text and expose identity only when scanned.
3. Replay on the server from the observer’s allowed picture inside game render reach. Start on first shot/hit, close after ten quiet seconds, keep the latest 90 seconds and lock saved playback until seven minutes after the end. Enforce the delay on fetch and after restart. Bound memory, bytes and retention. Test blank intervals, fog, revoked access, lost targets and scrub boundaries.
4. Wrist pairing asks at the ship and enforces owner-only, crew or anyone aboard. Use a replaceable computer-core radio endpoint and freeze the last reading with age on distance, power loss or jam. Require fresh permission for each answer, repair request, unlink and owner policy change. A visible hand effect never grants bystanders private telemetry.
5. Treat [#812](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/812) as a dependency graph. All twelve children were open during review. Build and test the backend sequence below before presenting the yard as playable. Where a prerequisite is still missing, record the dependency and test the refusal. No free transaction or pretend ship.

| Stage | Issues and proof |
|---|---|
| SY1–4 | #814 facility and waypoints, #816 real catalog and confirmation after #381/#399, #819 durable idempotent queue, #822 reserve and notify including full bays. Hide unset prices. Replay payment and restart at each commit boundary. |
| SY5–6 | #825 direct bay construction requires #823 adapter authority, #473 tick budget and reservation. #828 doors, departure path and protection require the safety work. Prove one paid order, one hull, one owner, no duplicate refund. |
| SY7–9 | #829 staged placement drives outline, gantries, arms, welding and audio. #831 gallery and #833 rail follow. Test movement, occupied endpoints, obstruction, unload and crash recovery. Measure parked hull cost with #826. |
| SY10–12 | #834 material-backed blueprints depends on #136. #971 is a deferred facility-size/operation decision tied to #955. #972 capture also requires access control. Test invalid or foreign designs, escrow and no duplication. |

Use forced temporary writes, versioned schemas and atomic replacement where supported. Cover Windows directory-force denial, corrupt input, interrupted writes and untouched newer files. Never save combat aims as preferences.


## Tactical first playable review

After the server and shared data stages, build only the shared client parts Tactical needs and its six pages. Keep other screens on their existing paths until the hands-on review. Build the rest of the client after that review.

### File boundaries

Paths below are relative to `modules/voidcraft-<module>/src/main/java/dev/voidcraft/`. New file names are proposals. Reuse existing classes when they already own the behavior.

| Module and package | Files and responsibility |
|---|---|
| model and contract · `model/sensor`, `contract/sensor` | Extend the disclosure fields, aim and class tables. Define `RegionScanProjection.java`, `SubsystemMapPage.java` and `SurveyLogProjection.java` with bounded shapes and versions. |
| domain · `domain/sensor`, `domain/station` | `SubsystemSurveyIndex.java`, `ScanFocusHandler.java`, `TargetSetHandler.java` and `StationOrderBook.java` own analysis and command state. Keep real supply, damage, launcher and engagement systems authoritative. |
| application, replication and bootstrap | Use existing tick and station paths. Add `SubsystemMapCadence.java` and `SubsystemMapCodec.java` to replication and hook lifecycle, inspectors and service composition in bootstrap. Mirror in the scenario harness. Fabric carries versioned bytes and commands. |
| client · `client/tactical/holo` and `client/schematic/hologram` | `ContactPlotModel.java`, `StationViewState.java`, `DeepViewModel.java`, `HoloSelection.java` and `HoloTagLayout.java` handle immutable presentation, projection, hit testing and label layout. Extend `HologramLook` with an opt-in style. |
| adapter-fabric-client · `adapter/fabric/client/bridge` | `BridgeDeck.java` arranges the screen. `StationPage.java` defines title, pages, overlays, deep info, actions and keys. `BridgeGlass.java`, `BridgeKeys.java`, `BridgeTransitions.java`, `OrderMenu.java`, `SoloStationBar.java` and `ConsoleEffects.java` own reusable widgets. Use the current chrome as the unchanged default. |
| Same bridge package | `SensorPlot.java` and `StationDeepView.java` take a filtered snapshot and a page adapter. `BridgeHologram.java` supplies meshes to `ShipHologram`, `ShipSchematicView` and `HologramRenderer`. `BridgePrograms.java` registers new programs beside `HologramShaders`. `HoloBudget.java` bounds rebuilds and cache use. |
| Tactical integration | Extend `TacticalHoloScreen`, `HoloTargetPage`, `HoloWeaponsPage`, `HoloReticle` and the existing plot and defense paths. Add `HoloFleetPage.java` and `SensorCameraView.java`. Replace the coarse `OwnShipHull` path only for opted-in views. Preserve classic access, localized text and existing control mappings. |

Document a new console in `docs/adding-a-bridge-console.md`. Supply one station page adapter, bind projected fields, declare contextual actions and the matching tool, register keys, then run layout, denial, lease-loss, accessibility and capture tests. No station owns another map or physics model.

### Shader files

All new files live under `modules/voidcraft-adapter-fabric-client/src/main/resources/assets/voidcraft/shaders/core/`. Each row specifies the complete three-file program. Write original GLSL and program descriptors. Retain `hologram_hull`, `hologram_edge`, `hologram_overlay`, transporter programs and warp programs unchanged for existing users.

Shared inputs are position, colour, model-view and projection matrices, viewport, pixel scale, bounded time, intensity, motion and flash factors. Supply normals, UVs or per-vertex data only for passes that use them. CPU geometry and picking use the same projection, depth and cut plane as the shader. No world framebuffer sampling is required.

| Program files | Pass and users | Additional inputs | Reduced motion and fallback |
|---|---|---|---|
| `bridge_glass.json`, `bridge_glass.vsh`, `bridge_glass.fsh` | Cut-corner plates, luminous rims and active keys on all new pages and tablet | UV, bounds, corner mask, accent, press, boot fraction | Static edge, solid gradient and line corners |
| `bridge_table.json`, `bridge_table.vsh`, `bridge_table.fsh` | Grid, dial, sweep and projection cone for map, table, Lab and Replay | Plane coordinates, radius, tick spacing, sweep phase and density | Fixed spokes, CPU rings and grid |
| `bridge_hull.json`, `bridge_hull.vsh`, `bridge_hull.fsh` | Depth-first hull, visible facets, cut edge and construction in every opted-in ship view | Local normal, material band, light vector, view vector, cut height, build height, focus mask | Complete mesh, CPU clip and vanilla shaded faces |
| `bridge_edges.json`, `bridge_edges.vsh`, `bridge_edges.fsh` | Pixel-stable silhouette and exposed block edges, including Wiki and Yard | Segment endpoints, adjacent normals, scale, distance fade | Static projected line list, no fine lines at far LOD |
| `bridge_scan.json`, `bridge_scan.vsh`, `bridge_scan.fsh` | Scan sheet, regional age, revealed interiors and finds on Science, Tactical, Transporter | Local position, plane, earned region mask, age, reveal progress | Fixed hatching and text with clipped disclosed geometry |
| `bridge_parts.json`, `bridge_parts.vsh`, `bridge_parts.fsh` | Lit components, cinders and power paths in Engineering, Tactical, Damage, Lab and deep views | Section-local position, system, power, damage, depth flag, network hue, path distance | Static bands, lettered paths and explicit state marks |
| `bridge_lock.json`, `bridge_lock.vsh`, `bridge_lock.fsh` | Pick brackets, join stroke, confirmation ring and shot tick in TARGET, CAMERA and command HUD | Corner ID, screen anchor, bow fraction, event age, selected count | Immediate corners, fixed leader and caption |
| `bridge_shield.json`, `bridge_shield.vsh`, `bridge_shield.fsh` | Fitted bubble, face charge and local impact ripple on Tactical, Defense, Viewer and Replay | Hull extents, normal, six charge bands, known faces, hit point and age | Fixed face outlines, charge labels and hit marker |
| `bridge_polar.json`, `bridge_polar.vsh`, `bridge_polar.fsh` | Hull-following hex lattice and breached sections on Defense, Tactical and Simulator | Local surface coordinates, face, field, refill, hole mask | Stationary hex outline and section meter |
| `bridge_signal.json`, `bridge_signal.vsh`, `bridge_signal.fsh` | Sensor reconstruction, pixelation, blind sectors, dimming and damaged glass | Local UV, visibility tier, noise seed, impact side, supply, fracture and age | No flicker or displacement. Use masked geometry, low-light palette and status text |
| `bridge_projection.json`, `bridge_projection.vsh`, `bridge_projection.fsh` | World-space wrist, bridge pop-out, table, ghost and fabrication beams | Local anchor, camera-relative transform, falloff, colour, clip bounds and progress | Static wire mesh, lit base, ordinary depth-tested lines |

Register through the existing Fabric reload path, validate declared vertex formats and uniforms, release old buffers on reload and fall back independently per failed program. Test vanilla, Sodium, Iris with pack off and on, missing programs and resource reload during fire. Restore depth, masks, viewport, scissor, blend, culling and framebuffer even on exceptions. Draw text last. Reduced motion disables spin, camera swing, shake and sweeps. Reduced flash caps changes and removes flicker. Every colour cue has a shape, label or symbol.

### Layout and motion acceptance

- PC first, integer scaling from a 640 × 360 logical target. Header 22 units, table about 62% wide, key rail 224–290 units, shortcut footer and context/trouble line where height permits. Preserve the full ring at rest. Test 1920 × 1080, 1280 × 720, a small window, high GUI scale and long translations. Reflow into scrollable groups before cropping or shrinking text. Drag rotates, right-drag pans and wheel zooms every 3D view. Separate box drag from orbit with an explicit selection mode.
- Dark cut glass, lit corners, block type and a soft light ceiling of `1 − exp(−1.3 × light)`. Tactical hull `#3C8FB4`, Science `#7868E0`. Consistent system colours across views. Letter and colour for networks. Use exact part positions, dim occluded points, and enlarge the hit area independently of geometry. Respect held input, keyboard navigation and focus. Silent keys respond inside 100 ms. Pages and sliding controls settle in 250 ms.
- Build from the table in 1.5 s with a roughly 2 s camera approach. Close the shield around all extremities. Scan reveals only available geometry. Trace one known network in about 0.6 s. A pick prioritizes the next valid trace. Show one reactor’s actual feed or mark shared supply. Preserve holes on fresh observations. Depowered parts dim. Confirmed destruction cools to cinders over 1.4 s. Show an offline banner for 2.6 s.
- TARGET offers system, power, block, area and ship. Show eight categories including thrust, defense and support with the five primary system shortcuts. Keep the five wire ordinals stable. Resolve the three additional filters through disclosed set rules and distinguish engine from thruster only where the scan identifies the subtype. Hidden facts stay unknown. Show DISABLE/DESTROY and FOCUS/SPREAD after selection. A hull click resolves its region, double-click confirms the area. The cut slider reveals only known interiors. Lock corners snap in 340 ms, tag letters in 20 ms each, next-part stroke in 350 ms. Stagger bow to stern over 320 ms, settle each mark from 2.8× in 280 ms, then fade to violet. Thin out marks above 30/90/260. Dim during fire and remove only on confirmed loss.
- Score 16 directions at two elevations once per changed selection. Preserve context at 1.1–1.9× on small hulls and up to 4.2× on capitals. Stop auto motion on input. Cluster up to six tags in side gutters with drill-in and back. No aiming tags or auto framing on Science. A whole or area pick restores the full view. Test one click for a block and two including FIRE for power or whole Disable.
- Cache only disclosed meshes, rebuild dirty sections, use three LODs and five exterior material classes through `voidcraft:hull_appearance`. Limit updates to 16 sections per tick and eight hulls. Keep interiors behind ADR-0155. Follow actual rotation only at locked DEEP after [#507](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/507) handles decoys. Measure focused p95 at or below 2 ms, cache below 96 MiB and zoom map at 2 ms on recorded hardware. Test Cosco against Cosco, cold loads, repeated cuts, downgrade and eviction.
- Bind J tablet, O orders, Z wrist, Y pop-out, Q table, V next view, T next target, R release, Space action, G torpedo, C camera and E engagement by context. Preserve H classic and propose Shift+H for help where free. Resolve numeric page 6 versus aim 6 and brackets for region versus seat in the key editor. Keep vanilla controls outside consoles. A solo station bar docks to four sides with contextual cycling, saved placement and a large full-name grid on narrow screens.

### Playtest gate

Add a reproducible development scenario with an Endeavour, a maneuvering enemy, a capital hull, a friendly ship and a decoy in appropriate ranges. Provide a powered Tactical seat, scan arrays, guided ammunition and known shield and power variations. Supply a command sheet with scenario reset, sensors, survey, scan, target set and engagement inspectors. Exercise the actions from the actual screen, including insufficient scan, loss of lease, wrong target, lost lock, late discovery and interrupted power. Make non-Tactical logic observable through permission-gated scenarios and inspectors.

Launch the real client on that scenario, leave it open and request hands-on feedback. Fix any gameplay or visual differences here. Only after Tactical is accepted should the other screens switch to the shared presentation.


## After Tactical acceptance

1. **Science and shared map.** Ship the violet scan view with deeper interior contrast, reduced on capital ships. Connect focus, actual sensor status, SURVEY and forecast to the same evidence as Lumen. Then migrate Helm, Engineering, Tractor and Transporter in that order. Compare before/after for every action in the assessment. Keep installed warp access and leave chase presentation to the separate track.
2. **Crew stations.** Migrate Damage Control, Comms, Defense, Main Viewer, Hangar, Computer and Automation. Fit a single contextual readout on the projection, action rail on the right, ORDERS count above and event/refusal history below. Boot on seating or restored supply. Dim and slow under low power. On local impact show the hit side and severity. Keep a damaged console visibly cracked until an actual repair. Never imply an unacknowledged command succeeded.
3. **Physical and personal views.** Deliver projection pop-out, table and history, wrist and player animation. Use a compatible player animation library after checking pins and mixin interactions. Animate lean, work, brace and recoil on the normal skin. Verify hand suppression ends on exit, loss of seat, reconnect and dimension change. Test two observers with different permissions.
4. **Tablet and learning.** Draw the name and status strip with a short skippable boot and quick return. Implement accent colour, text size, boot preference and conflict-aware rebinds. Ship the guide, searchable Wiki, shared Lab and replay library. Record the real block, station and ship explainer loops from the built mod with scripted fixed cameras. Include low-resolution compressed clips, still fallbacks and total added jar size. Check the responsive Wiki template on phone and desktop.
5. **Ships and fleet.** Connect paint, blueprint and order flow to the yard when its prerequisites pass. Animate fabrication from real progress and let the player skip the launch camera directly to the bridge without changing ownership. Complete fleet views, formation control, war scenario, personal view restoration and Simulator. Verify the five hull refits and the #1065 integration matrix again.
6. **Audio throughout.** Register meaningful mono Ogg events with subtitles, `sounds.json` and `ClientAssetCompletenessTest`. Place physical sounds through `ShipPoints`. Coalesce volleys and repeated alerts, enforce range and audience, and keep buttons silent. Check low volume and overlap in a real client. Let the listener judge the result.

| Listen here | Trigger |
|---|---|
| Tactical TARGET | Confirm a system lock, switch to another working part and rescan a disabled system. Use distinct lock and offline cues. |
| Tactical versus a second ship | Confirm whole-ship Disable and hear one completion cue. A lost target must sound different or stay silent. |
| Science SURVEY | Discover a new object or anomaly. Refreshing an old row stays quiet. |
| Bridge and outside the hull | Trigger a real alert, then a directional hit and shake. Verify the alert and impact are distinguishable and correctly placed. |
| Hangar and yard | Listen to doors, fabrication and launch at the source and from the gallery. Verify distance and burst limits. |

## Decisions, dependencies and verification

**Already settled.** Reactors come first. Use the current PC demo’s layout with the game’s real rules, design original shaders and keep Captain’s console unchanged. Raise the Tactical mean only. Keep existing damage and armor. Keep the first screen review before any other redesign.

**Picks for the owner to confirm**

- **Science.** What should “Your sensors” do? The options are current returns, blind spots, power boost, spotlight aiming or a building guide. Recommend current returns with the last observation and age per array. Leave that extra function open until selected.
- **Bandwidth.** Propose 12 KiB/s for a settled patrol Tactical observer. That leaves 2,051 B/s over the measured 10,237. Keep the 24 KiB/s capital mean, 16 KiB tick cap, existing p95 values and independent armament guard. Re-measure both tiers after integration. Schedule extra channels inside their budgets.
- **Controls.** Keep numbers 1–6 for pages and use a modifier for the overlapping aim shortcut. Use brackets for region selection while aiming and a modifier for station stepping. Offer conflict resolution for all defaults. Use the ship computer for wrist radio until a dedicated array exists.
- **Incomplete evidence.** Show shared supply instead of attributing a consumer to an arbitrary reactor. Keep vessels on their existing discovery path pending the ADR-0184 decision. Keep #507’s honest fixed-orientation fallback until decoy rotation is safe.
- **External work.** Reserve the sixth scanner slot and drive sites. Leave actual install and all-load certification contingent on hardware and power availability. Keep #971 as an explicit facility decision. No new orbital or player-run economy is assumed.

### Rule and test ledger

| Rules | Required record and negative test |
|---|---|
| R1–2 | Amend ADR-0031 and ADR-0039 D7 for one-way WEAPONS inclusion and named parts. Record codec v4 rejecting v3, deep-contact allowance 1,968 B and patrol refresh window 9 s. Prove no reverse grant, stale index leak or observer key on wire. Amend ADR-0003 for Tactical only. |
| R3 | Record fire-control ownership and borrowed scan. Refuse Science operation of Tactical arrays and prevent a stale release from overwriting new orders. |
| R4–5 | Record explicit goal persistence past mission kill, the destroy switch, bounded region analysis, power indices and priority rules. Test decline, conflicting claims, incomplete scans, overflow and map eviction. |
| R6–9 and R16 | Verify ADR-0184 anomaly, remote surveys and partial charts. Amend for cross-system counts and grade-specific information. Check every switch, range boundary, overheat, cloak and forbidden disclosure. |
| R10–15 | Separate warp work owns destination surveys, factors, shared transit, combat, hazards and recovery. Regression-test isolation without implementing these rules here. |

**Left for the warp job.** Scanner hardware, interception, drive factors, slipstream, group breach, wall rip, invaded ship shake and alert lighting, three viewpoints, drive sound and effects, transit surveys, chase controls, second galaxy and Boreshot. Preserve the current drive implementations. No drive branch merge. The chase layout can be integrated later at Helm.

**Outside this build.** No demo-only controls, films, fabricated evidence, crew pings, voice channels, mission board, new NPC crews, skill-based repairs, black boxes, boarding alarms, station mastery, new alert system, separate hail or docking guide, saucer separation or escape pods. Existing alert cues and basic Comms remain in scope.

### Completion evidence

- Run focused red/green tests and the real server scenarios for each behavior. Exercise the controls from the client, an unauthorized second player and Lumen. Compare sensor snapshots, station results, damage, replay and sound audiences. Include reset, crash/restart, reordered packets and old/new schema cases.
- Run `./gradlew build`, `./gradlew capitalScenarioTest`, `scripts/dedicated-server-smoke.sh` and `scripts/space-content-smoke.sh`. Verify format, source and bytecode boundaries, pins, evidence, assets and inventory. Report platform, command, failures and skipped checks separately. Reserve the Gradle outputs exclusively during live harnesses.
- Fix `DuelTour` framing before collecting evidence with `verification/duel/capture.sh`. Repeat both standoff variants and the upgraded-power duel. Record hits and breaches alongside aim, network cost and tick times. Run two real clients for targeting, orders, Disable, Destroy, fleet sharing, seat swaps and disclosure revocation. Exercise crash faults on disposable worlds.
- Record before/after Captain images, every migrated page, maps, apps, guide, yard, full fleet and a short fight. Compare screen bounds, stable frames, accessibility modes, camera placement and recorded sound. Repeat independent diff review and a fresh-context review after fixes. Keep the mod jar, client recordings and harness evidence separate from the private demo.
- Update Tactical, command experience, Lumen, navigation, space content, dev commands, console authoring, ADRs, AGENTS and the README where behavior changes. Refresh VISION only for merged status. Keep a PR checklist, outstanding dependencies, reproduction commands and real listening locations. Leave a local Minecraft world running with enemies in range, working power, damage, tractor and transport targets after final verification. Never deploy as part of this run.


## Baseline evidence before integrating Phase 6

Windows, Temurin 17.0.20, Gradle 8.12. Ran `.\gradlew.bat build --continue --console=plain` at `6a0638a03`. The build is red. Main, test and client compilation completed. Source and bytecode architecture checks each reported zero violations. All eight selected pins resolved exactly. Live Minecraft verification remains outstanding.

**Final baseline** — 12,719 JUnit cases across root, registry and subprojects. 12,687 passed, 22 failed and 10 were skipped. The root suite accounted for 20 failures in 5,113 cases. The fake adapter and persistence suites each added one failure. Eight more Gradle tasks failed outside JUnit, including the Python weapon-model test task. The numbers below separate the ten cases reported at handoff from the additional findings.

| Reproduced failure | Evidence and next change |
|---|---|
| Cascade engagement, authority, budget and disclosure (4) | The command bus starts without `sensor.mark_subsystem`. Register `ScienceMarkHandler` in `CascadeCombat` and include `FireControlModeHandler` with Phase 6. Prove both commands execute with the correct role. |
| `TacticalConsolePresentationTest` (3) | A focused JUnit Platform run had 3 failures in 24 cases. Basic and partial scans returned NEEDS_SCAN. Full scan without values returned NO_DATA. Update the old NOT_ENTITLED assertions, keep a genuine denial test and correct the stale shared-cell test comment. |
| `ObfuscationInventoryTest` | Regenerate with `./gradlew writeObfuscationInventory` after merging, review every keep rule and check the protected artifact. |
| `TacticalBandwidthBudgetTest` | Patrol measured 10,237 B/s against 8,192. Retain real encoded measurements and independent readiness, burst and engaged-rate checks. See the proposed budget above. |
| `LumenCatalogBoundsTest` | 74 tools, 32,579 characters, 579 above 32,000 before adding the fire-control tool. Shorten redundant descriptions, especially `weapons_designate`. Keep 96 tools maximum and test both available and unavailable catalogs. |

### Additional failures found by the full build

- `SensorArrayPlacementIntegrationTest` in the fake adapter still asserts that Tactical sees an empty DEEP subsystem inventory. Prove equality for eligible Science and Tactical observations under R1 and keep a separate unauthorized observer test. Preserve the lower-tier search-array check.
- `CrewCodecTest` in persistence failed the schema pin. Treat this as a compatibility blocker. Follow the [migration steps](#1-finish-aim-and-guidance) before accepting a new pin.
- Ten additional root failures appeared on Windows. Eight in `CredentialStoresTest`, `MacKeychainStoreTest` and `SecretToolStoreTest` assume Unix paths or platform selection. Use isolated platform fixtures and keep the argument and standard-input assertions. `ArchivesTest.zipModes` counted three files versus two. Exercise the Windows copy fallback separately from actual symlink extraction. The tenth is the symlink privilege case below.

### Checkout and platform checks

- All 47 `checkFormat` findings were CRLF. Scratch regeneration showed only newline differences in four chair manifests, nine computer models and 43 transporter models. The six transporter console JSON differences also normalize to LF and the index matches when hashing LF data. Use a clean LF checkout and deterministic generator newlines. Do not commit bulk re-exports.
- `checkTransporterEffects` needs `sh` on PATH. Both `python3 scripts/render-transporter-noise.py --check` and `python3 scripts/render-transporter-particles.py --check` passed under Git’s shell.
- `checkFiveClassWeapons` and `testFiveClassWeapons` reported stale generated assets. Six PNGs differed after decoding to RGBA. Compare generator results on CI before changing any shipped texture.
- `CollisionConfigHolderTest` could not create the dangling symlink because the Windows account lacks that privilege. Re-run on a symlink-capable host. Keep the refusal assertion intact.
