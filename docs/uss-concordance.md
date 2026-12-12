# USS Concordance (NCC-2401)

- **Status:** **Proposed**, 2026-11-28, for the owner's review in the pull request that implements ADR-0174.
- **Class:** Strategic fleet flagship. Every graded component aboard is STRATEGIC.
- **Generator:** `ConcordanceHull` (with the shared kit `ShipworksBuild`, `ShipworksFit` and `OriginalHulls`).
- **Spawn:** `/voidcraftdev ship spawn concordance`, and the sandbox scenario picker.
- **Tests:** `OriginalHullTest`, `CapitalHullInventoryTest`, `ShipSpawnServiceTest`; live: `scripts/five-class-dedicated-smoke.py`.

## Role and silhouette

A mobile fleet command, not a breakthrough ship: the heaviest shields in the game on every face, transporter and
tractor reach, the fleet's sensor picture, and Nullstars round the whole ring so nothing approaches her from an
unguarded bearing. Where the Thessaly breaks a line, the Concordance holds one.

She is a wheel, which no other hull in the game is. A full ring hull runs round a vertical command spindle that rises
through its centre; four spokes join the two. Six propulsion pods sit just outside the ring's rim, every sixty
degrees, and a sensor mast rises from the spindle's crown.

| | |
|---|---|
| Ring | 140 m centreline diameter, 23 m wide, 163 m across its outer face |
| Across the pods / height | 200 m / 84 m to the mast head (the spindle's crown is at 40 m) |
| Decks | 6 (floors at y 6, 11, 16, 21, 26, 31; deckhead 36) |
| Blocks | 147,283 |
| Bound | 200 × 84 × 200 = 3,360,000 cells |
| Size class | Capital (ADR-0082) by bound: 3.36 million cells against the 2-million-cell cutoff |
| Shell | Two layers: strategic hull plate over strategic armour |

## Fit

Measured from the built blueprint and pinned by `OriginalHullTest.herManifestIsTheOneHerDocRecords`.

| System | Count |
|---|---|
| Nullstar launchers | 6, round the ring |
| Spinal mount | 1 |
| Beam turrets | 12 |
| Phaser arrays | 24 |
| Strategic torpedo tubes | 6 |
| Magazines | 12 (loaded once the tubes are discovered) |
| Point defense | 24 |
| Flak cannons | 12 |
| Shield emitters | 30, five to a face |
| Hull field emitters | 16 |
| Cloaking devices | 2 |
| Tractor emitters | 4 |
| Transporter rooms | 2, each with a core, 4 pads with 4 emitters, 2 pattern buffers, a projector table and an inhibitor |
| Reactor cores | 12, in four plants of three, one at each quadrant of the ring |
| Power storage | 12 banks, three with each plant |
| Main engines | 18, three in each pod |
| Lift engines | 12, round the ring |
| Manoeuvring thrusters | 68 |
| Warp coils | 6, one in each pod |
| Search / survey arrays | 4 (one on the mast) / 3 |
| Jammers / decoy launchers | 2 / 2 |
| Gravity generators | 8 |
| Life-support units | 12 |
| Computer cores | 2 |
| Hull cameras | 6 |
| Airlocks | 2 |
| Strategic power conduit | 9,263 cells |

Plus two bridges' stations (the flag bridge on deck 5 and the battle bridge on deck 4, both in the spindle), an
Engineering console in each plant and a Transporter Operations console in each transporter room.

## Interior

The spindle holds the flag bridge, the battle bridge under it and the fleet operations centre (Science and Tactical)
under that. Spokes carry corridors from the spindle out to a ring corridor on every
deck. Round the ring stand the four reactor plants, the arboretum and mess, the medbay, the brig, the armoury, port
and starboard hangars, the maintenance ring, the two transporter rooms and the crew quarters, with stairs between
every pair of decks.

## Engineering

All numbers are from `OriginalHullTest`, from the shipped tuning and the five-class mass table.

| | |
|---|---|
| Coolable output | 629,664 W (twelve cores at 80% of 65,536 W) |
| Essential load | 167,712 W |
| Whole combat load | 350,292 W |
| Plant loss | Losing any one plant leaves 472,248 W against the 167,712 W essential load |
| Pod loss | A pod carries three of her 18 mains and one of six coils; her lift engines are on the ring, so a pod's loss costs none of her lift |
| Trunk | Strategic conduit (2,048 W a cell) laid round the ring on every deck, with risers at every stair. The router reaches every fitting and stitches every fragment into one network: `OriginalHullTest` checks it is one, and the engine in `SpawnOriginalCapitalTest` serves all 189 loads (185.7 kW). The stitches are single runs, so the trunk is not yet proof against a single cut (#844) |
| Mass | 470,895 t |
| Lift / weight | 1.66 |
| Mains acceleration | 24.5 m/s² |

## Live verification

First, before the grid fix, while nearly all her loads were shed: `scripts/five-class-dedicated-smoke.py` on a
client-free dedicated server (2026-11-28, this container; the report is
[`verification/adr-0174-five-class/dedicated-server-smoke.txt`](../verification/adr-0174-five-class/dedicated-server-smoke.txt)):
she was built and registered with 5,947 components in 8.5 s of wall-clock time, listed by `ship list`, despawned, and the server
saved and shut down cleanly. Voidcraft's whole tick over the 30 s she stood: p50 12.9 ms, p95 27.7 ms, max 429.4 ms, 11 ticks over 50 ms (idle baseline in the same JVM:
p50 2.1 ms, p95 7.8 ms). These are numbers from a shared cloud container, not the R710; F5 #690's harness owns the
gate.

After the grid fix (#847) she is powered, and the same smoke was run again
([`dedicated-server-smoke-after-grid-fix.txt`](../verification/adr-0174-five-class/dedicated-server-smoke-after-grid-fix.txt)):
built and registered with 9,615 components in 7.0 s; whole tick while she stood p50 13.3 ms, p95 40.9 ms, max 194 ms,
18 of 631 ticks over 50 ms.

In a real client (Xvfb, software rendering) the Issue #494 hull witness found server and client agree exactly:
147,277 blocks, 148 active columns, the same SHA-256 over every block's state, and photographed her (that run predates
the grid fix below, which laid six more conduit cells; the witness now expects 147,283)
([`verification/adr-0174-five-class/real-client/`](../verification/adr-0174-five-class/real-client/README.md)).

## Deviations from the plan

- **Size.** The plan proposed about 220 m across the ring and a bound below the capital cut. She is 200 m across the
  pods and a capital hull by bound; the sensor mast takes her two-thirds above the cutoff, out of the gap
  `CapitalHullInventoryTest` keeps between small and capital hulls. Final sizing against the R710's measured cost is
  F5 #690's.
- **Sensors.** The plan proposed masts above and below the spindle; she has one mast above it.
- **Power buses.** The plan proposed four buses in a ring with cross-ties; she has one ring trunk per deck plus the
  ring itself.
- **Not fitted:** drone bays (drones are out of ADR-0174's scope). The hangars are rooms with no shuttle registered.
