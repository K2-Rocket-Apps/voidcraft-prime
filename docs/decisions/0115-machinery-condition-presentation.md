# ADR-0115: Persistent machinery appearance from committed availability

Status: Implemented for [Issue #426](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/426)
in [PR #459](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/459).

The machinery kit needs operational, offline and damaged world models. Most machinery previously
carried only its facing, or no blockstate at all. Client effects such as plumes and weapon flashes
describe events and cannot honestly supply persistent physical condition.

## Decision

Registered machinery carries `condition=offline|active|damaged`. The default is offline. This is
presentation, never a force, power, damage, discovery, sealing or command input. Existing IDs,
full-cell shapes, mass, facing, reactor heat, conduit load and breaker open state are preserved.
Other classed content does not inherit the property merely because it has a tooltip.

Damage means the committed component integrity is below its maximum, including zero, and takes
precedence over availability. Otherwise an operational component is active only when its committed
power/readiness inputs permit it. A powered idle engine is active without publishing thrust.
Charging weapons remain active; muzzle flashes and firing animation remain separate event effects.

Attached loads read their actual P5 allocation share, including the existing zero-demand readiness
rule. Power consumers read their node share. Conducting power machinery reads actual network
generation/discharge; storage can also be available with stored energy. Dirty topology, invalid
ownership, a mismatched topology generation, missing views, or a refused current-tick solve fail
offline. A reactor also requires its own committed thermal/output status; absent status or a zero
output ceiling remains offline even on a network powered elsewhere.
Disabled/heat-locked engines, OFF point defense, standby EWAR and thermally tripped weapon/launcher
mounts remain offline. Sensors and EWAR also require a present read-only live runtime view below
their own class's thermal limit; reading appearance never seeds or remodes those stores. Sensor
cadence countdowns remain activity rather than offline state. A shield emitter additionally requires its associated committed shield
region to be enabled and not collapsed. A magazine is passive: it requires loaded rounds and a
live operational associated launcher, without inventing a power demand. These are availability
indications, not a promise that a particular target, arc or station command will be admitted.

Transient weapon, launcher, point-defense and shield loads reserve no watts while idle. An absent
attached share therefore uses the current solver's cached placement-to-network index and immutable
per-solve supply summary: committed positive generation/discharge or remaining storage energy.
This readiness read creates no demand or topology. An explicit attached share always wins; a shed
load cannot fall back to idle readiness. Unknown, dirty, ownership-invalid, superseded or unmatched
views fail offline. The summary visits the flows and storage already produced by the solve, rather
than scanning ship components during bounded presentation. Retirement removes it with the index.

P10 reconciles bounded immutable registry pages after component/control/damage commits. Each
admitted ship examines at most 32 records, with at most 128 records and possible writes globally
per tick. Admission rotates across ships, and component identity cursors rotate within each ship.
Snapshots are not retained for a later tick; the current revision is checked immediately before
the world lookup. A bounded Ship API sample must match discovery's physical block/cell/ship
provenance before a condition write, so a different machinery block cannot borrow an old record
while its discovery edit remains queued. Missing provenance fails closed. Unloaded chunks and replaced cells advance the cursor; failed
writes are revisited on the next rotation. Retirement discards the ship cursor. Appearance updates
use the existing `runProjectedStateMutation` suppression boundary and `UPDATE_CLIENTS`, so no
property-only write becomes a component discovery or topology edit. There is no per-tick ship
block scan, full component snapshot, flood fill, custom client authority, or new packet.

The client draws vanilla chunk-replicated state. Active/offline/damaged blockstate variants combine
with existing facing, heat, load and open keys. Saved old blocks without the property resolve its
offline default and reconcile once their ship and committed subsystem views become available.

## Verification and limits

`MachineryConditionTest`, `MachineryPowerReadinessTest`, `MachineryProjectionBudgetTest`,
`MachineryAvailabilityTest` and `MachineryBlockContractTest` exercise precedence, idle readiness,
unknown/stale views, bounded rotating ship admission, actuator disable, and directional inheritance.
`MachineryRuntimeReadoutTest` checks read-only thermal snapshots and sensor heat-limit refusal.
Real Fabric client evidence must additionally check default/property values, unchanged selection
and collision, every facing and condition, and the powered Endeavour screenshots required by #426.
The machinery family remains static rendering; animated activity is #431 and moving gimbal
mechanics are #440. No cell-center weapon/launcher/PD origin or 0.55 m plume origin changes here.
