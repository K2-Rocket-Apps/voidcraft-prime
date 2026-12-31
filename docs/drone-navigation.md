# Repair drone navigation and qualification

Implementation issue: [#803](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/803).
Architecture: [ADR-0172](decisions/0172-repair-drone-system.md), decision D8.

## Runtime contract

The navigator begins with a bounded local search, expands to swept eight-block coarse
edges around the carrier's complete reported hull extent, then refines the approach.
Providers without a reported extent use bounded expanding margins. Coarse edges become
ordinary face-adjacent flight waypoints. They never permit a body to skip a collision.
The planner tries all six work faces. The restored target is treated as solid during
approach planning and during a separately planned return after an away retask.

Collision comes from `ShipDroneAirspace`, independently of hull exterior exposure.
The map reads loaded sections and the actual `ShipBlockPort.collisionShape` boxes;
closed doors, slabs, thin shapes and neighboring shape changes keep their physical
meaning. Class envelopes use `DroneAirframeBounds`, including the larger downward
extent of a damaged drone. `DroneWorldGeometry` is the bootstrap boundary for terrain,
neighboring hulls, actors and other ships' drone projections. The domain imports no
Minecraft or Valkyrien Skies classes. Unknown data never authorizes motion.

Own-carrier translation and rotation are checked before each airborne actor moves.
When a carrier-induced sweep is obstructed or unavailable, the drone retains its
previous world position expressed in the new model frame and replans. A confirmed
intersection with the carrier itself disables flight rather than flying through it.
The mechanically controlled bay shaft and powered retrieval retain their existing
movement ownership. Current neighboring hull snapshots are checked; arbitrary
between-tick motion of a different carrier still needs dedicated live qualification.

## Progress, failures and recovery

| Result | Mission behavior |
| --- | --- |
| Planning budget or capacity pending | Retain the assignment and loaded cargo; yield planning time |
| Collision data unavailable | Hold position and retry refreshed data |
| Geometry changed or next segment obstructed | Cancel the affected request and replan the same job |
| Another drone occupies the corridor | Reserve swept body space; one fixed order says who goes on, the other makes room or flies round ([Right of way](#right-of-way)) |
| Search limit reached | Report a planning limit; pace bounded retries; do not claim no route was proved |
| No work position / blocked departure / proved no route | Report the specific cause and cool down that drone/task pair |
| No progress for 600 simulation ticks | Cancel safely in the cradle or return with unused cargo |
| Return reserve reached | Interrupt through the real repair system, refund escrow and recall |

Automatic pending orders occupy one candidate each, allowing other bays to plan
different tasks. Candidate choice respects task priority and grade, then charged
capacity and distance, with rotation for ties. A failed route from one bay does not
blacklist the task for every other bay. Each drone owns its search cancellation token.
Pause, recall, Fleet Battle, lifecycle loss and restored fleet installation cancel the
affected planning lifetime. No navigation operation repairs a block or spends escrow.

Loaded missions are checked again before bay release. Energy admission includes
outbound and verified return flight, work, holding, the actual mechanical recovery
stroke and a read-only forecast of the pressure cycle. Positive gas transfer toward
the real interlock target counts as bay progress; elapsed time, available power and
an outstanding command alone do not. Known return costs remain a mission high-water
mark; unavailable pressure data retains a recent validated estimate only through
the bounded topology grace, then requests a conservative recall.

The forecast receives all fitted bays, at most eight, and groups their distinct
chambers by the current authoritative cabin identity. Its gas-conservation bounds
price both the highest and lowest cabin pressure that their transfers can expose;
opposite transfer signs are not netted together. The bound accounts for neighboring
gas transfers before launch.
Unknown measured gas stays unavailable, while a clean absent peer or a peer on
another cabin does not block a healthy bay. This read-only estimate never changes
the real pump rate, cabin reserve, pressure interlocks or battery reserve.

Ordinary return requests carry the actual physical mouth position, including the
half-cell offset of an even-width shaft. Checked departure selection, the search
and its final connector use that same position. A cell-centre route cannot stand
in for a different physical connector. Flight continuously checks the swept body
from its actual pose to the next waypoint. A repair, door edit, actor or new hull
obstruction can therefore stop a previously validated route before movement. A
return is successful only after the physical bay controller completes recovery
and clamping.

## Right of way

Every step of an airborne drone reserves the space its whole body sweeps and a tenth of a block around it. A step
into another drone's reservation is refused. One order says who goes on, and it is the same from both sides, so two
drones can never swap places:

1. a drone with proof that it has no way out: every candidate place was checked against loaded collision data and
   none was left open for want of budget;
2. a drone on its way home before one on its way out;
3. the lower slot.

A drone that makes room acts for the one it makes room for, so a third drone makes room for both.
In a narrow passage it checks the priority drone's entire movement even if another drone blocks the path first.
An unknown or deferred escape stays unresolved when the fallback search also fails.

| Meeting | What the lower drone does |
| --- | --- |
| Its next step enters the next eight blocks of a higher drone's route | Wait outside. One that is already inside may go on and leave |
| The two hold each other up, or it has stood in the way for 20 ticks | Fly to the nearest checked place clear of the whole route of every higher drone and of every bay in use; if there is none, clear of this one's route; in a passage without a side, back out along the route to the first place with one |
| It has arrived at that place | Plan again at once; the claimed eight blocks keep it out until the other one has gone by |
| A drone stands and will not make room: paused, out of power, holding, at work, at its bay, or a higher one without a route | After 20 ticks plan round it |
| No way round | Keep the hold; search again when a bay opens or closes or one of those drones moves or is destroyed, else every 100 ticks. The ordinary 600-tick limit still ends the wait |

A way round leaves out the bays in use, every standing drone that will not make room and what those have claimed, at
most 16 reserved spaces in all, to the exact fraction of a block (`ReservedSpace`). It goes through the same budgeted
search as every other route. A drone that stepped out of a bay's way plans round that bay on its way out as well as on
its way home. In `PREFLIGHT` and `DOCKING` a drone owns its shaft whatever this order says.

Nothing here moves a drone that is paused, dead or on a tow line, gives charge back, or lets a body through a wall,
a bay in use or another body.

## Bounded work and observations

`DroneNavigator` admits at most 64 active requests. Request work is shared in bounded
256-unit rounds within the 2,000 per-ship and 8,000 server tick caps. Expanded nodes and
new geometry reads both consume work. Searches cap individual expansion, retained
nodes, region boxes, waypoints, cached paths and idle lifetimes. Dependency refresh and
final route validation preserve cursors across ticks so maintenance cannot consume an
entire quantum indefinitely.

The geometry adapter separately bounds section/shape reads, cached boxes and shape
parts. Local changes invalidate affected collision data, including neighboring cells
whose shape depends on the edited block. Cache eviction is not a geometry edit.
Unloaded or exhausted data returns an unavailable answer rather than an empty cell.

The attended Damage Control and Captain consoles show navigation reason, waiting
duration, replans and estimated return time. The Route page displays top and side
projections of the next waypoints, class body clearance and the rejected segment.
This is a bounded route preview, not a full hull map. Report protocol V2 uses a new
channel; old readers cannot interpret the extended packet as the old layout.
The existing operator-only `/voidcraftdev drones <ship>` observation also includes
the bounded navigation reason, counters, rejected segment and next waypoints.

## Repeatable verification

Run the domain/model tests through the repository's normal Java 17 Gradle build. The
navigation suites include `DroneNavigationRegressionTest`, `DroneNavigatorTest`,
`ShipDroneAirspaceTest`, `DroneCollisionTest` and `DroneNavigationLifecycleTest`.
`DroneBayTrafficTest` holds the bays' own traffic rules. `DroneRightOfWayTest` flies the
Bastion's fleet from 200 seeded starts, 405 random meetings and a small scene for each kind
of meeting; it fails when a drone comes back to the same blocker a third time.
Keep subsystem composition tests: a planner passing against a synthetic open map
does not prove that it progresses against the production map's bounded caches.

The witnessed gameplay harness is documented in
[`verification/repair-drone-live/bastion/README.md`](../verification/repair-drone-live/bastion/README.md).
Its judge regressions run with:

```sh
python3 -m unittest discover -s verification/repair-drone-live/bastion -p 'test_*.py' -v
```

The harness requires the exact selected carrier and commissioned roster, observed
damage and restoration of each declared cell, matching real escrow consumption, and
fresh healthy recovery evidence. A timeout, missing observations, another ship's
repairs, destroyed drone or incomplete redocking fails. Gate tests and witness
compilation are not live acceptance evidence.

## Live acceptance remains a separate gate

| Preset | Installed workload |
| --- | --- |
| Endeavour | One STANDARD drone |
| Endeavour 2 | One CAPITAL drone |
| Endeavour 3 | One STANDARD drone |
| Strake | Two STANDARD drones, both bays |
| Bastion | Six CAPITAL drones simultaneously |

For every preset, use censused targets on the bow, stern, both flanks, underside and
behind a real superstructure obstacle, including a target far from the bay. Exercise
each condition on the exact built PR commit and preserve raw evidence:

- Stationary hull, actual launch, repair material consumption and physical redocking.
- Moving and rotating hull, including simultaneous traffic and damaged/limping return.
- Door closing, newly placed blocks, unrelated remote edits and repaired geometry.
- Temporary unavailable chunks, unload/reload, task cancellation and reserve exhaustion.
- Two observing clients on LAN and dedicated server, with state/route agreement.
- Six-drone Bastion server tick, allocation and observer network measurements beside
  the same baseline workload; no performance claim from a short domain fixture.

Do not mark epic [#784](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/784)
complete from unit tests. The separate Strake prelaunch pressure/interlock investigation
[#800](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/800) is not resolved merely
by changing free-flight navigation. Keep unavailable live cases explicitly unverified.
