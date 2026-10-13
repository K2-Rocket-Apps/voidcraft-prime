# ADR-0122: The USS Strake, redesigned: a lofted spear hull, power that is routed and proved, and the lift to leave her pad

- **Status:** **Proposed** (owner review of the pull request)
- **Decision date:** 2026-10-13
- **Owning work:** the USS Strake redesign (owner request of 2026-10-12), replacing the hull of #469 and the repair of
  #470 and keeping their class, ids, seats and commands.
- **Amends:** nothing. [ADR-0016](0016-power-generation-storage-allocation.md) (face-adjacent attachment) and
  [ADR-0083](0083-massive-main-viewscreens-and-a-bounded-hull-camera-pass.md) (the viewscreen) are used as written.

## Context

The Strake of #469 was a 9,154-block box: a 17-wide, 9-high slab with a flat deck, a 27-wide sponson skirt and two
square stern pods, plated in one grey. Her bridge was a 5-by-4 room inside it. Her power was a stack of eight
"stitch" passes in `StrakeHull.blueprint()`, each assuming the previous had not been undone, and #470 needed a
pruning pass at the end to delete the conduits the others had stranded. Her tests (`StrakeHullTest`) proved the
final blueprint had a face-adjacent node beside each load; they did not prove the loads were on a *generating*
network, which is the only thing that makes a load work, and they did not look at what she looked like.

Her flight was also never exercised. Twenty lift engines carry 4.6 m/s^2 of a 10,782-tonne hull against Minecraft's
ten, so she could not lift off her pad; her four retro forces were two 250 kN thrusters (0.2 m/s^2), so a speed her
engines gave her in ten seconds took minutes to shed.

## Decision

**D1. Her shape is generated from a few numbers, not drawn cell by cell.** `StrakeShape` is pure geometry:
a primary hull lofted from a width/top/bottom table with a superellipse cross-section (a rounded lozenge, not a
box), a sculpted command blister over the bridge, two swept delta wings, two blade nacelles at the wingtips, and a
dorsal fin. `StrakeVolume` rasterises it once and measures how deep every hull cell lies under her skin; her
interior is the cells behind one layer of plating aft of the bridge and two layers within it, between the
engineering aft wall and the main viewscreen. Everything else deep is solid core. No part of her pressure hull is an
air pocket that is not a room somebody can walk into.

**D2. Her livery is three ordinary hull materials, with one damage profile or heavier.** `hull_marking_light` (flat
off-white paint, the same `hull_plate` profile) on her upper surfaces, `hull_plating` grey on her flanks and
nacelles, `belt_armor` on her belly, leading edges and nose, `hull_marking` near-black for trim and her name. The
armour belts sit where the old armour rows did; she is not a Cosco-class hull and carries no `capital_*` block. Her
corridor lamps and nacelle strips are vanilla `sea_lantern`, as the Endeavour's collectors are vanilla blocks.

**D3. Her power is routed by one class that either feeds a load or says why it cannot.** After every component is
placed, `StrakePower` floods the generating network from her reactors, finds each load with no face-adjacent powered
node, and lays the cheapest unbroken run of conduit through *hidden* structure (hull liner, wing and nacelle core,
nose core) to the nearest powered node, never through interior air, never onto an outer skin cell (bar one row of keel-corner cells under a wing root, which only see the open space below), never over a cell
held for equipment. If no such run exists it throws, naming the load: a load can no longer be silently dark. The
`Builder.verify()` pass then fails the build of the blueprint if any equipment cell was overwritten.

**D4. The main bus has a breaker in series.** The breaker sits in the keel conduit between engineering and the rest
of her, so opening it is a real isolation: the forward ship is a second network with no generation.

**D5. She can leave her pad, and stop.** The lift bank is fifty engines in the keel, centred on her block-weighed
centre of mass (a test holds the centroid to the centre of mass and the bank's force to 1.1 times her weight at
1,000 kg a block and ten metres a second squared). Her drive is four main engines on each nacelle, and four more,
facing forward, on her wing edges push her aft: the same STANDARD main engine, no new class, and a speed her
nacelles give her is lost in tens of seconds. Her fit is sixteen maneuvering thrusters, twelve lateral on the flanks
and nacelles, four dorsal.

**D6. Her interior is one sealed pressure hull and a lock.** `StrakeHullTest` floods the blueprint's air: two rooms,
the hull and the lock, each with a life-support unit against it, and no air that reaches outside. The starboard lock
is a housing on her flank with a pressure door at each end and her controller beside it, fed by its own deckhead run.
The bridge, main hall and engineering are joined by open three-wide doorways; splitting them into door-separated
compartments is future work (it needs the automatic-door crew step Cosco's sandbox uses).

## Consequences

- `StrakeHull.blueprint()` is about 10.8k blocks; she is slightly heavier than the old hull and flies slower than
  the Endeavour, as a 10.8-million-kilo escort should.
- `FleetScenario.strakeAim`, the sandbox pad, `SandboxScenario.Zone.strake` and the tour harness were re-derived from
  her new bounds (x +-20, z -47..52).
- Equipment counts: 8 main engines on her nacelles, 4 retro, 50 lift, 16 maneuvering (was 6, 0, 20, 12), 4 life
  support (was 3), the rest unchanged. `StrakeHull.fitted()` names them.

## Verification

- `StrakeHullTest` (power reaches every load and no conduit is an island, the breaker is in series, every mount
  looks out into open space, the interior is sealed, every station and the lock can be walked to, the viewscreen
  sightline is clear, she is not a box and fits her arena).
- `StrakeReadinessIntegrationTest` and `StrakeSystemsIntegrationTest` (production discovery: a fresh Strake is fed,
  shielded, NOMINAL; she lifts off, holds a hover, flies, stops, turns and strafes under gravity; her beam hits a drone, her torpedo tube launches;
  every shield face absorbs an injected impact and an overload collapses one; the breaker splits the network).
- `verification/strake-tour/capture.sh`: real-client photographs and a film (`docs/uss-strake.md`).
