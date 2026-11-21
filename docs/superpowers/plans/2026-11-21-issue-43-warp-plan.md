# Issue #43: warp drive plan (state machine, transit, abort, arrival, hazards, visuals)

Status: **draft for the owner's approval. Nothing is implemented yet.**
Branch `ccr-5893ff40-3gdeg1`, one pull request into `develop`. Prerequisites #8, #17, #41 and #42 are closed.

Session preferences, to keep in any handoff:
- Do not implement until the owner approves this plan.
- Exactly one Fable subagent, at the end, for code review. Fix what it finds and re-run the checks.
- Ask the owner before any other subagent work.
- The owner also asked for extras beyond the issue: warp seen through the windows and on the viewscreen,
  planet and star targeting, and what happens to a player who falls out of the warp bubble.

## 0. What already exists (survey)

| Need | What is there | Where |
|---|---|---|
| Routes | `RoutePlan` with `WARP` legs (lane, celestial metres, energy estimate, `warpRequired`). `RoutePlanBook.check(ship, digest)` returns CURRENT, STALE, SUPERSEDED or NO_PLAN. `RouteCostModel` is the hook #43 replaces | ADR-0169, `domain/navigation` |
| Where systems are | Sol at sector (0,0,0); Alpha Centauri, Barnard's Star and Vael anchored at sectors (5,0,−5), (−5,0,5) and (−5,0,−5), about 5,000 km out, all in the one `voidcraft:space` dimension (envelope ±6,500 km) | ADR-0025, ADR-0169 D2 |
| Moving a hull | VS teleport through `VsTransferCommand`; `beginDeveloperRelocation`/`settle` fence the ship (RECONCILING, new epoch) and move her. The planet transfer adds a durable journal, recovery and crew placement | `VsShipAdapter`, `PlanetTransferCoordinator`, `ShipCrewCarrier` |
| Moving entities aboard | Roster by UUID with ship-local positions (players, mobs, items, shipyard entities); durable crew record for players who rejoin later | ADR-0170 D4 |
| State that cannot cross | `TransferCompatibility`: KEYED, DERIVED or BLOCKS_WHILE (tractor link, engaged course, transport in flight, appearances) | ADR-0170 D6 |
| Arrival clearance | `ArrivalClearance`: steps 32 m until no other hull is in the box | ADR-0170 D5 |
| Power | `PowerAllocationSystem` (consumers, `reserveTransient`), `ReactorThermalSystem` (heat stock, coolant, cooling damage, scram, targets) | ADR-0016, ADR-0017 |
| Condition | `ShipCondition` (ADR-0068), combat status (ADR-0121) | |
| "Warp core" | Today this is only a `reactor_core` generator. **No warp drive component exists** | `EndeavourHull.WARP_CORE`, #241 |
| Visuals | Space sky, cube bodies, backdrop, sunlight, motes, held frame on dimension change; the viewscreen's hull-camera pass draws the level through the normal level renderer | ADR-0126, ADR-0083 |

Known risk: #241 (a placed warp core declares more than it can shed) is open. Warp charge drives the reactors
hard, so Engineering will see real heat. That is intended, but the numbers must leave stock hulls able to warp.

## 1. The core decision: where the hull is during transit

The issue says "avoid simulating literal intermediate distance each tick" and "do not reuse thruster force". The
hull still has to be somewhere in the world. There are two options.

**Option C, subspace corridor (recommended).** One sector at a corner of the envelope is reserved as the
*subspace corridor*: no space content, no charts, no routes. At ENGAGE the hull is moved once (a same-dimension
native move) to her own slot in the corridor (slots 20 km apart). She is held static there for the transit and
moved once more, to the arrival point, at drop-out.
- Observers at the origin see her flash away, and observers at the destination see her arrive. Nobody else can
  see or touch her in between, because the corridor is beyond every render and interest range.
- Falling out of the bubble has a natural meaning (section 6).
- Cost: two native moves, and the corridor needs guarding.

**Option A, hold in place and hide.** She stays at the departure point, static and hidden from outside clients
with the hull-defense hide path. One native move happens, at arrival. Rejected: other ships would collide with an
invisible static hull, and the hide path is client-side only.

Both are same-dimension moves, so ADR-0163's 512-block cross-dimension limit does not apply. That is believed but
not yet proved: **phase 0 spike** checks that a VS 2.4.11 same-dimension teleport moves an Endeavour, a Strake and
a Tempest in one tick with nothing lost, and measures the tick it costs.

## 2. The warp drive (new hardware)

- **`voidcraft:warp_coil`**, with `_light` and `_capital` variants (ADR-0070 rule). It is a power CONSUMER that
  owns a **field charge** (watt-ticks) and a **coil heat** stock. A ship's coils, fed from her network, are her
  drive. With no intact, powered coils there is no warp (`NO_DRIVE`).
- The warp core stays the existing `reactor_core`: no new generator. The reactor supplies the energy, and its heat
  rises with the load through ADR-0017's own identity, so the reactor side is honest without new code.
- `WarpDriveModel implements RouteCostModel`, built from the ship's coils and hull mass, replaces `standard()` for
  that ship. The Helm map then shows *her* ETA and energy.
  - Field energy = spool + per light-year, scaled by √(mass ÷ reference mass).
  - Speed: light 0.6×, standard 1×, capital 1.4× of 30 s a light-year.
  - The owner will tune these play figures.
- **The owner decided (2026-11-21)** which hulls get coils:
  - all three Endeavours: Endeavour 1 (her own mix), Endeavour 2 (capital coils, as she is refitted to capital
    throughout) and Endeavour 3 (standard coils), in the nacelle grilles;
  - the capital USS Bastion (capital coils);
  - the Strake (standard coils).
  - Not the Tempest, Cosco or Halcyon.
  - Live testing is with a real player warping each of them.
- **Also decided by the owner:** transit uses the subspace corridor (option C), and a player who leaves the bubble
  is dropped in deep space at the lane point (section 6).
- The model, textures and block states (`charge` 0 to 4, emissive glow) come from a render script like
  `render-transporter-blocks.py`, and `checkWarpBlocks` checks them.

## 3. State machine (server authoritative, one per ship)

`WarpStateMachine` is pure, in `domain/warp`. Every transition has a cause, a tick and an id, and goes in the
journal before anything it causes happens.

```
IDLE -> VALIDATING -> CHARGING -> READY (awaiting crew confirmation + alignment) -> ENGAGING -> TRANSIT
     -> ARRIVING -> COOLDOWN -> IDLE
any pre-transit state -> ABORTED (cancel) -> COOLDOWN (partial) or IDLE
TRANSIT -> DROPPING_OUT (abort, interdiction, power or coil failure, hazard) -> ARRIVING (at the lane point)
any -> RECOVERING (boot, with an unresolved journal) -> one of the above, or QUARANTINED
```

- **VALIDATING** (one tick, re-checked every tick until ENGAGE). Guards, each with a named, actionable reason:
  - `NO_ROUTE`, `ROUTE_STALE`, `ROUTE_SUPERSEDED` (from `RoutePlanBook.check`), `NO_WARP_LEG` (the next leg is not
    warp), `NOT_AT_LEG_START` (she is not in the system the warp leg starts from)
  - `NO_DRIVE`, `COIL_DAMAGED`, `COIL_OVERHEATED`
  - `CORE_OFFLINE` (no reactor producing), `CORE_OVERHEATED`, `COOLING_FAILED`, `INSUFFICIENT_POWER` (the network
    cannot feed the coil demand in the charge window)
  - `NAVIGATION_LOST` (her Helm or her computer core is not intact, or her search array is gone)
  - `UNSAFE_CONDITION` (ShipCondition CRITICAL or a hull breach), `DESTROYED` or `MISSION_KILLED` (ADR-0121)
  - `DESTINATION_UNAVAILABLE` (the system has left the registry, the arrival is not clear after the walk, or the
    corridor is full)
  - `BLOCKED_BY` *participant* (`TransferCompatibility`: tractor, transport, kept course, appearances), `MATCH_HOLD`
  - `TOO_FAST` (above 40 m/s), `IN_GRAVITY_WELL` (within a body's arrival radius), `SURFACE_WORLD` (not in
    `voidcraft:space`)
- **CHARGING**. The coils demand their rated watts through the allocator every tick. Charge gained = watts actually
  served (never demanded). Coil heat rises, and coolant from the reactor network cools it. The charge persists.
  If power drops, charge stalls (it is not lost). If a guard fails, charge bleeds off at 5% a second and the reason
  is shown. A route change re-validates; a same-lane change keeps the charge.
- **READY**. She needs a full charge, bow aligned within 3° of the lane vector, speed ≤ 40 m/s, and **crew
  confirmation**:
  - the Engineering-domain leaseholder presses CONFIRM, or the Captain does;
  - a ship with no Engineering console, or a single-seat Conn seat, confirms with the Helm alone.
  - Any change of guard (a lease lost, a reactor scram) drops the confirmation.
  - The Helm's ALIGN asks the existing autopilot for the heading.
- **ENGAGING** (60 ticks of spin-up). The stick is neutralised, the autopilot let go, and the ship held static. The
  roster is taken (section 6), the journal written with INTENT, then the native move to the corridor slot.
- **TRANSIT**. She is static in the corridor and nothing integrates her.
  - Propulsion, weapons, launchers, tractors and transporters refuse with `IN_WARP`.
  - Shields, atmosphere, life support, gravity, repair, consoles, chat and Lumen keep working.
  - The coils draw a sustain load each tick (real power, real heat).
  - Progress = elapsed ticks ÷ transit ticks, computed from the journal's start tick, so a restart gives the same
    fraction.
  - The literal intermediate distance is never simulated. Hazard hooks fire at planned fractions.
- **DROPPING_OUT** can come from an abort (Helm, Captain or Engineering), from sustain power falling below 50% for
  3 s, a coil destroyed or overheated, an interdiction hook, or reactor scram. The arrival point is the **lane point
  at the current fraction**: the world positions of the two system roots, interpolated. It is a real point in deep
  space. She keeps `lane + fraction`, so the Helm can RESUME toward the destination or RETURN to the origin without a
  new route (a new short warp, recharged).
- **ARRIVING**. The arrival point is the system root offset by an arrival standoff along the incoming lane
  direction, outside the star's drawn radius plus 50 km (chart field `warp_arrival_metres`, with a default), then
  walked clear by `ArrivalClearance`. One native move with an **exit velocity** of 120 m/s along the lane heading
  (the drop-out coast). Static is released, the crew are placed and checked, and the RECEIPT is written. Then the
  route plan advances to her next leg (she is now at that leg's start).
- **COOLDOWN**. The coils vent heat. Warp is refused (`COOLDOWN`) until coil heat is below threshold. Its length
  depends on heat, so an Engineering crew with good coolant leaves sooner.

### Exactly-once resources

Energy is charged only as served watts, tick by tick, and the coil's stored charge is persisted. Transit draws
sustain power each tick. ENGAGE spends the field charge once, recorded in the INTENT journal entry with its
watt-tick count. Recovery never re-spends or refunds an INTENT it can see completed. A pre-transit abort keeps
whatever charge remains (it bleeds normally). `WarpLedgerTest` proves that a duplicate press, a replayed command, a
restart and a kill at each stage never spend or refund twice.

## 4. Commands (humans, AI and automation use the same ones)

Station commands in the NAVIGATION and ENGINEERING domains, idempotent by session and sequence, carrying the route
digest and the warp request id:

| Command | Who | Does |
|---|---|---|
| `warp.arm` | Helm leaseholder | validates and starts CHARGING the confirmed route's next warp leg |
| `warp.confirm` | Engineering leaseholder or Captain (Helm on a single-seat ship) | crew confirmation |
| `warp.align` | Helm | autopilot heading to the lane vector |
| `warp.engage` | Helm | READY to ENGAGING |
| `warp.abort` | Helm, Captain, Engineering | cancel before transit, or drop out during transit |
| `warp.resume` / `warp.return` | Helm | after a drop-out, warp on along the lane, or back |

- A press without a lease, from a non-crew player, from a match-hold ship or for another ship is refused by name.
- `/helm warp arm|engage|abort|status` covers the chat line. Lumen gets `warp_status` and `warp_engage`/`warp_abort`
  through its usual computer seat. ENGAGE ALL and the automation console cannot engage warp (no new automation in
  this issue).
- Developer: `/voidcraftdev warp <ship> status|arm|confirm|engage|abort|resume|hazard <id>` (server seat) and
  `/voidcraftdev inspect warp <ship>`, plus `-Dvoidcraft.warp.faultPause=<stage>` for crash tests.
  `/vcadmin warp status` gives operators the journal and the corridor.

## 5. Persistence and recovery

- `<world>/voidcraft/warp/warp.dat` (magic `VCWP`, schema 1) holds every ship's machine state, coil charge and heat,
  and the dropped-out lane point. It is written dirty-only, on a daemon thread with force-and-move, the same
  discipline as `navigation.dat`.
- `<world>/voidcraft/warp/journal/` holds the per-transit journal: REQUESTED, INTENT (roster, energy, corridor
  slot, arrival seed), DEPARTED, ARRIVAL_INTENT, ARRIVED, RECEIPT. This is the transporter or planet journal
  pattern: a native move happens only after its intent is durable.
- A newer schema is never read and never overwritten. An unreadable file is set aside as `.unreadable` with warp
  disabled, and the operator is told.
- **Recovery at boot**: for each unresolved journal, observe where the engine has the hull (origin, corridor slot,
  or arrival) and which roster members are where, then finish forward:
  - in the corridor, resume the transit at the journal's fraction;
  - at the arrival, write the receipt;
  - at the origin before DEPARTED, cancel and keep the charge.
  - Never move her twice, and never re-create a hull or an entity. Ownership that cannot be proved means quarantine
    (ADR-0163 rule).
- Reconnect or late join: a crew member is sent the current state; a player who logged out aboard is placed aboard
  wherever she now is (the ADR-0170 crew record); a non-crew player who joins learns nothing.

## 6. Bubble, roster, and the player who falls out (owner's extra)

- **The bubble** is the hull's ship-local bounding box expanded by 4 m, or the shield field box when she has one,
  whichever is larger. The server judges it in ship-local space from the authoritative pose.
- **At ENGAGE**, everything inside the bubble is carried: crew aboard, EVA crew on her hull, mobs, items, armour
  stands and seats. This is the ADR-0170 roster: by UUID, ship-local position, at most 16 players and 64 others.
  Over the cap, ENGAGE is refused `BUBBLE_FULL` and the roster is named. A non-player riding another is refused, as
  in ADR-0170.
- **Outside the bubble at ENGAGE**: left behind at the origin. They see her depart (flash and streak).
- **Crossing the bubble during transit** (walking out of the airlock, being knocked out, an ender pearl):
  - The entity **falls out of warp**: it is placed at the lane point at the current fraction, in real deep space
    between the stars, at rest. Nothing teleports it back.
  - A suit and oxygen decide whether a player lives (the existing vacuum rules apply). There is no extra damage by
    default; a `warp_shear_damage` config defaults to 0.
  - The crew get a located alert: "MAN OVERBOARD — <name> fell out of warp at 41% on the Sol–Alpha Centauri lane".
    The drop point becomes a **charted marker** on her star map, so she can drop out, come back with
    RETURN/RESUME to that fraction, and pick them up.
  - The player who fell sees the tunnel collapse and is told where they are.
  - Projectiles that leave the bubble are discarded. A tractor beam cannot exist (it is refused at validation).
- **Inside, during transit**: normal life. Gravity generators hold the crew on deck (the hull is static), and doors,
  airlocks, the turbolift and the transporter refuse (`IN_WARP`) for anything that would leave.
- **Death in transit**: respawn at the player's normal spawn point (not aboard). Disconnect: placed aboard on
  rejoin. Dimension change from inside (a portal or command): they leave the bubble, the same as falling out.

## 7. Hazard, interdiction and event hooks (data-driven, bounded)

- `data/voidcraft/warp/hazards.json` (schema 1, strict, plus an operator overlay) maps a lane feature or an id to
  effect kinds:
  - `TURBULENCE`: coil heat spike, plus a crew alert and screen shake
  - `DRAG`: the ETA is extended by a percentage
  - `INTERDICTION`: a forced drop-out at a fraction
  - `DISCLOSE`: reveal a hidden feature on the ship's charts
- At most 8 events per transit. Their fractions are chosen deterministically from the transit id, so a restart
  replays the same plan. Each event fires exactly once (recorded in the journal).
- Hidden features (ADR-0169 D4) fire too: the crew meet them, and the event raises the ship's chart level.
- `WarpHazardHookTest` covers the fixtures. No sophisticated content: one hazard on each shipped lane, to show it.

## 8. Networking

- `voidcraft:warp_state` (crew only, at most 640 bytes): state, reason, progress, ETA ticks, charge %, coil heat %,
  guards checklist, confirmation status and lane names. Sent at 4 Hz while non-IDLE, and on every change.
- `voidcraft:warp_event` (public, at most 96 bytes): DEPART, ARRIVE or DROPOUT, with a world position, the hull's
  bounding radius and a heading. Sent only to observers whose interest range holds the point. It carries no route,
  no destination and no ship name.
- Budgets fit under ADR-0003 D5. `WarpCodecTest` checks the size caps and strict decoding.

## 9. Visual and audio plan (the "super cool" part)

Every effect follows a committed state packet or event. Nothing runs ahead of the server.

| Phase | Inside (through windows, viewscreen, HUD) | Outside (other players) | Sound |
|---|---|---|---|
| CHARGE | Coil blocks glow up through `charge` 0 to 4 with emissive bands that crawl along the nacelles. Interior lights pulse with charge. A faint field shimmer shell grows round the hull (a fresnel bubble shader). The Engineering card fills | The same glow and shimmer on her hull | A rising coil hum loop, pitch following charge |
| READY or ALIGN | An ALIGN reticle and the lane vector arrow on the HUD and the viewscreen. The destination star gets a pulsing target bracket in the sky | | A soft ready chime |
| ENGAGE | Spin-up 3 s: stars ahead blue-shift and begin to stretch, the FOV pulls in, the bubble brightens. Then the **flash**: stars stretch into streaks, a white-blue bloom, a brief camera kick (reduced-motion safe) | Her hull stretches forward along the heading for 6 frames, then a flash, a light line streaking off and a shock ring. A lingering warp wake of motes | A deep bass "thoom" and the field roar |
| TRANSIT | A **warp tunnel** in the sky renderer: thousands of star streaks rushing past from a vanishing point at the bow, two-layer parallax, slow colour drift (blue to violet), the occasional big star sliding past close, the destination star growing ahead. Shown through every window, on the viewscreen (the hull camera draws the same sky) and on Tactical's VIEW. HUD: a WARP strip with the lane, a progress bar, ETA and coil heat. The star map shows her marker gliding along the lane | Nothing (she is in subspace) | A sustained hum loop, filtered inside |
| HAZARD | Turbulence: the streaks jitter and the tunnel flickers red, light shake, alert. Interdiction: the tunnel tears with a red flash | | Shudder and klaxon |
| DROP-OUT or ARRIVE | Streaks collapse back into points, a flash, and the destination system is there, with its star and planets in place. A small warp-wake trail on the hull | An arrival flash, a converging streak, and the hull snaps in at speed and coasts | A "whoomph" and a fading hum |
| EMERGENCY DROP | A red flash, a violent shudder, stars snapping back, sparks from the coils | A red-tinted arrival flash | A klaxon and a coil crackle |
| COOLDOWN | The coils glow down from orange, venting particles | Venting particles | Cooling ticks |

**Targeting planets and stars (owner's extra)**:
- Conformal brackets on celestial bodies, on screen and on the viewscreen, with the same look as the tactical
  overlay (ADR-0216 style): name, kind glyph (star, planet, moon), distance in the right unit (km, AU or ly), and a
  WARP or ROUTE chip. They only cover bodies her charts hold (disclosure is unchanged).
- Seated at the Helm or Conn, look at a body and press **N** to select it as the navigation target. That opens the
  star map's route compare for it; a confirm sets the route.
- The selection is drawn as a lock-style ring with closing brackets. The destination star stays bracketed during
  charge.

**Star map upgrades (owner's extra, 2026-11-21)**. These build on the existing Helm star map (ADR-0169 D7).
- **Ships on the map**: at system and body level, the contacts her own sensors hold (from `CrewSensorPicture`, so
  disclosure is unchanged) are drawn with their IFF colour, a glyph and a heading tick. Her own ship is drawn with a
  heading. Nothing her sensors do not hold is drawn.
- **Press a planet** to open a detail card. Within sensor or survey range it shows full detail: kind, surface
  category, atmosphere, orbit bands, distance, ETA, warp needed, known hazards and security. Out of range it shows
  only what the charts disclose, with "unknown" said as such.
- **A big 3D planet model** in the card: the body's real admitted look (the ADR-0126/ADR-0168 cube-body renderer:
  surface, atmosphere glow, clouds, rings), spinning slowly and lit from its star, with drag to turn it.
- **Smooth zoom**: pressing a body flies the map camera smoothly into it (eased, about 0.6 s), opening its orbit
  level. Close to the planet the card shows its orbit bands and charted surface sites.
- **GO THERE**: plans FASTEST and SAFEST through the existing `nav.set_route`. If a warp leg is needed, it arms warp
  (`warp.arm`) after the route is confirmed.
- **The map is also openable from the Captain's chair and the Conn seat**, view only unless the seat holds the Helm.
- **Live in-view labels and look-to-pick**: the brackets and the N key described above.

**Settings and accessibility** (a client Warp settings page):
- reduced motion (no stretch, no shake, crossfade instead) and reduced flash
- streak density (low, medium or high)
- subtitles for every cue, and a text alternative for the HUD strip
- volume
- `-Dvoidcraft.warp.visuals=off` and `...warp.tunnel=off` for frame-time comparisons
- Under a shader pack: a fallback to the simpler streak pass, as the other ADR-0126 visuals do.

Assets: `scripts/render-warp-sounds.py` makes the cues, from CC0 sources recorded in `docs/audio-sources.md` or
synthesized. The owner judges sound by ear. `scripts/render-warp-blocks.py` makes the coils. Streak and flash
sprites are generated.

Verification of the look: `verification/warp-visuals/capture.sh` is a real client under Xvfb. It takes stills and
films from:
- the bridge window
- the main viewscreen
- Tactical's VIEW
- an outside observer at the origin and one at the destination
- each phase, including the emergency drop and reduced-motion mode

It also logs frame times per phase.

## 10. Tests and live checks (issue section 8)

- **Unit**:
  - `WarpStateMachineTest`: every transition and guard
  - `WarpGuardsTest`: every refusal reason
  - `WarpDriveModelTest`
  - `WarpLedgerTest`: exactly once
  - `WarpBubbleTest`: ship-local membership and falling out
  - `WarpHazardHookTest`
  - `WarpSaveCodecTest` and `WarpJournalTest`: newer schema, corrupt file
  - `WarpCodecTest`
  - `WarpRecoveryTest`: every stage times both sides of every journal write
  - `WarpHandlerTest`: leases, duplicates, unauthorized
- **In-process integration**: `WarpIntegrationTest` on a spawned Endeavour.
  - The happy path from Sol to Alpha Centauri.
  - Power loss, overload, coolant failure, coil damage and core repair, during charge and during transit.
  - A route update and an unavailable destination.
  - Restart at every stage.
- **Soak and benchmarks**: `WarpSoakTest`, 10,000 machine transits with random faults. Every invariant holds, and
  tick cost is measured as p50/p95. Network bytes and save bytes are measured too.
- **Live**:
  - `scripts/warp-smoke.sh`: a dedicated server and **two real clients** (Helm and Engineering), judged by
    `scripts/warp-judge.py`. It covers arm, charge, confirm, align, engage, transit and arrival; lease loss, a
    disconnect and reconnect mid-transit, a late join, an unauthorized engage, an abort and resume, and a player
    walking out of the airlock mid-transit.
  - `scripts/warp-crash-recovery-smoke.sh`: `kill -KILL` at each fault point, then boot and judge.
  - `verification/warp-visuals/capture.sh`.
- **Gates**: `./gradlew build` plus the architecture, format and pins gates; `scripts/gate-failure-experiments.sh`
  with a seeded double-spend defect; `checkWarpBlocks`.

## 11. Documents

- ADR-0171 (warp state machine, corridor, bubble, drive), `docs/warp.md`, and `docs/dev-commands.md`.
- An `AGENTS.md` pointer, the `README.md` counts and table, and `VISION.md` (#43's box, D-007) once merged.
- `docs/component-classes.md` gets a warp coil row.

## 12. Phases (todo order)

0. A spike: same-dimension move of large hulls, cost measured; the corridor sector checked to be free of content.
1. Model, domain and state machine, guards and ledger (pure), with tests.
2. The warp coil component, power and heat wiring, `WarpDriveModel`, and fitting coils to the hulls.
3. Persistence (state file and journal) and recovery.
4. Runtime wiring: tick phases, native moves through the adapter, corridor slots, roster, bubble and falling out,
   arrival clearance, refusing actions with `IN_WARP`.
5. Commands, handlers, the `/helm` line, Lumen tools, dev commands and inspect.
6. Networking: the state and event packets.
7. Consoles: the Helm WARP panel, the Engineering coil card, the MSD line and the star map's lane progress.
8. Visuals and audio: coils and shimmer, stretch and tunnel, flashes, HUD strip, celestial targeting, settings.
9. Hazard hooks and their data.
10. Integration, soak, benchmarks and the live scripts.
11. Documents. Commit, push and open the pull request; run the long tests while CI runs.
12. The one Fable code review; fix what it finds; re-run; report on the pull request.
