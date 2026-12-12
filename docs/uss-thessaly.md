# USS Thessaly (NCC-2210)

- **Status:** **Proposed**, 2026-11-28, for the owner's review in the pull request that implements ADR-0174.
- **Class:** Supercapital line-breaker battlecruiser. Every graded component aboard is SUPERCAPITAL.
- **Generator:** `ThessalyHull` (with the shared kit `ShipworksBuild`, `ShipworksFit` and `OriginalHulls`).
- **Spawn:** `/voidcraftdev ship spawn thessaly`, and the sandbox scenario picker.
- **Tests:** `OriginalHullTest`, `CapitalHullInventoryTest`, `ShipSpawnServiceTest`; live: `scripts/five-class-dedicated-smoke.py`.

## Role and silhouette

The fleet's line-breaker. She leads an attack into a defended formation, takes the first volley on her heavy forward
shield faces, and opens a hole for lighter ships with axial siege fire.

She is a split twin hull, which no other ship in the game is. Two armoured prow blades run either side of an open
spinal channel and taper to chisel prows; aft they join into one engineering block, chamfered top and bottom at the
stern. A raised command keel spans the channel amidships and carries her bridge, and a dorsal radiator fin crowns the
stern.

| | |
|---|---|
| Length / beam / height | 240 m / 64 m / 42 m |
| Decks | 5 (floors at y 4, 9, 14, 19, 24; deckhead 29) |
| Blocks | 234,646 |
| Bound | 64 × 42 × 240 = 645,120 cells |
| Size class | Capital (ADR-0082) by workload: 234,646 blocks against the 150,000-block cut, a quarter clear of it |
| Shell | Four layers: supercapital hull plate, two courses of supercapital armour, a spall liner |

## Fit

Measured from the built blueprint and pinned by `OriginalHullTest.herManifestIsTheOneHerDocRecords`.

| System | Count |
|---|---|
| Spinal mounts | 2, one down each blade |
| Nullstar launchers | 4, on the blades' spines |
| Beam turrets | 8 |
| Phaser arrays | 18, nine down each outer flank |
| Siege torpedo tubes | 6, three in each prow |
| Magazines | 12, in the forward torpedo rooms (loaded once the tubes are discovered, as the Bastion's are) |
| Point defense | 12 |
| Flak cannons | 8 |
| Shield emitters | 18, weighted forward: 6 forward, 6 flank, 3 aft, 2 dorsal, 1 ventral |
| Hull field emitters | 10 |
| Cloaking device | 1 |
| Tractor emitters | 2 |
| Transporter room | 1 core, 4 pads with 4 emitters, 2 pattern buffers, a holographic projector table, 1 inhibitor |
| Reactor cores | 9, in three plants of three |
| Power storage | 9 banks, three with each plant |
| Main engines | 21 (a 7 × 3 grid on the stern) |
| Lift engines | 64 |
| Manoeuvring thrusters | 40 |
| Warp coils | 4 |
| Search / survey arrays | 2 / 2 |
| Jammers / decoy launchers | 2 / 2 |
| Gravity generators | 4 |
| Life-support units | 8 |
| Computer core | 1 |
| Hull cameras | 4 |
| Airlocks | 2, port and starboard amidships on deck 1 |
| Supercapital power conduit | 6,736 cells |

Plus the 12 bridge stations (Helm, Tactical, Captain, Viewscreen, Operations and the side consoles), an Engineering
console in each plant and the Transporter Operations console.

## Interior

The bridge sits on deck 5 in the command keel, over the channel, with its viewscreen forward. Each blade carries a
forward torpedo room (deck 1), a shield generator room (deck 2), a weapons deck (deck 3) and crew quarters on decks 2
to 4. The engineering block holds the three reactor plants, the mess and wardroom, the medbay, the hangar, the
transporter room, the engineering spine and a maintenance access deck. A corridor runs down each blade and two cross
corridors join them, one through the engineering block and one under the command keel, with stairs between every pair
of decks on both sides and down the engineering spine. Room doorways open off the corridors at their pitch; the only
pressure doors are the two airlocks' inner and outer pairs.

## Engineering

All numbers are from `OriginalHullTest`, from the shipped tuning and the five-class mass table.

| | |
|---|---|
| Coolable output | 132,768 W (nine cores at 90% of 16,384 W) |
| Essential load | 46,336 W: shields recharging, hull fields holding and restoring, every engine and thruster at full, life support, gravity, sensors |
| Whole combat load | 109,256 W: the essential load plus every weapon charging at once |
| Plant loss | Losing any one plant leaves 88,512 W against the 46,336 W essential load |
| Trunk | Supercapital conduit (512 W a cell) laid as mains either side of every corridor with risers at the stairs. The router reaches every fitting and then stitches every fragment into one network: `OriginalHullTest` checks it is one, and the engine in `SpawnOriginalCapitalTest` serves all 178 loads (56.9 kW) on one network. The stitches are single runs, so the trunk is not yet proof against a single cut (#844) |
| Mass | 537,445 t |
| Lift / weight | 1.94 |
| Mains acceleration | 6.3 m/s² |

The scenario's engineer caps every core at its coolable line (`CombatSteps.capReactors`), so she never runs a core
in its sprint band unless a player does.

## Live verification

First, before the grid fix, while nearly all her loads were shed: `scripts/five-class-dedicated-smoke.py` on a
client-free dedicated server (2026-11-28, this container; the report is
[`verification/adr-0174-five-class/dedicated-server-smoke.txt`](../verification/adr-0174-five-class/dedicated-server-smoke.txt)):
she was built and registered with 6,553 components in 7.5 s of wall-clock time, listed by `ship list`, despawned, and the server
saved and shut down cleanly. Voidcraft's whole tick over the 30 s she stood: p50 18.1 ms, p95 42.5 ms, max 89.2 ms, 16 ticks over 50 ms (idle baseline in the same JVM:
p50 2.1 ms, p95 7.8 ms). These are numbers from a shared cloud container, not the R710; F5 #690's harness owns the
gate.

After the grid fix (#847) she is powered, and the same smoke was run again
([`dedicated-server-smoke-after-grid-fix.txt`](../verification/adr-0174-five-class/dedicated-server-smoke-after-grid-fix.txt)):
built and registered with 7,032 components in 7.0 s; whole tick while she stood p50 18.5 ms, p95 49.8 ms, max 255 ms,
30 of 608 ticks over 50 ms. Powered, her p95 sits at the 50 ms budget on this shared container; the R710 measurement
(F5 #690) is the gate, and her tick cost is the first thing to look at if it fails there.

In a real client (Xvfb, software rendering) the Issue #494 hull witness found server and client agree exactly:
234,695 blocks, 104 active columns, the same SHA-256 over every block's state, and photographed her
([`verification/adr-0174-five-class/real-client/`](../verification/adr-0174-five-class/real-client/README.md)).

## Deviations from the plan

- **Size.** The plan proposed about 180 m, below the capital cut. A hull of that size falls in the gap that
  `CapitalHullInventoryTest` keeps clear between small and capital hulls, so she was built larger and is a capital
  hull with room, as the Bastion is.
- **Power buses.** The plan proposed two buses with breaker cross-ties; she has one ring trunk per deck, which the
  router proves reaches everything. A trunk-cut test is follow-up work.
- **Not fitted:** a drone bay (drones are out of ADR-0174's scope) and escape pods. The hangar is a room with no
  shuttle registered.
