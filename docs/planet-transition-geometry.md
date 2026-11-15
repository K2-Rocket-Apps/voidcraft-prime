# Planet coordinate contract (Issue #39)

> **Current decision:** [ADR-0163](decisions/0163-planet-orbit-and-surface-transitions.md) records what Issue #39 built and accepted. This file is the October 2026 record recovered from PR #706; where they differ, ADR-0163 wins (it does not adopt the seamless handoff, normal-flight approach controller or per-system checkpoint participants, which are #41's or not needed).

This implements Task 2 of the [approved plan](superpowers/plans/2026-10-15-planet-transitions.md).
It is an engine-neutral contract, not an enabled route to the Overworld. Binding persistence,
authoritative transfer, recovery and client presentation are later tasks. The final ADR and PR
will link the complete implementation and its live evidence.

## Frozen atlas

`PlanetBinding` names the celestial key, mapping revision, surface dimension, radius in world
metres, atmosphere height and frozen home chart centre. `atSpawn` floors both spawn coordinates
to multiples of 16, including negative coordinates. Call it only when first creating the binding.
Loading an existing binding must use its saved centre, regardless of the current spawn or look.

The chart order is `+X, -X, +Y` then `-Y, +Z, -Z`. +Y is home. Adjacent chart centres are separated
by `2R + 64`; each closed chart includes both endpoints `[-R, R]`. Thus a physical edge can have
two face-specific addresses without an Overworld coordinate belonging to two charts. The 64 m
gutter has no address. `requireWithinBorder` checks every chart against the configured border
and the world envelope. Lookup requires the surface dimension; it never starts ground travel.

## Pose and velocity

For body-relative position `b`, let `m = max(abs(b.x), abs(b.y), abs(b.z))`. The canonical face
uses the dominant axis, with ties ordered X, Y, Z. Height is `h = m - R`, and the radial projection
is `q = R b / m`. Surface coordinates are `u = q · U`, `v = q · V`; their world point is the chart
centre plus `(u, h, v)`, with the centre at Y = 64. The body centre is a singularity and is refused.
The inverse is `b = (1 + h/R) (R n + u U + v V)`.

The proper bases `(U,n,V)` are defined in `CubeFace`. Orientation uses their proper rotations,
never the projection Jacobian or texture mirroring. The ship's original model anchor survives
every conversion, and its scale must be exactly one. Thus a seven-metre hull stays seven metres.

`toSurface` subtracts body translation and `omega × offset`, rotates to body axes, and applies the
projection derivative. In particular, `dh = db · n` and
`du = (R/m) (db · U - (b · U/m) dh)`, with the corresponding formula for `dv`. `toSpace` inverts
that derivative and adds current orbital/spin carry. Angular velocity subtracts/adds body spin;
it is rotated, never projected. All velocities use seconds. A return uses the supplied current
`BodyFrame`, not a stored departure tick. Orbit velocity is analytic, using the registry's phase,
inclination, node and scale plus parent velocity; rounded registry positions are never differentiated.
Spin follows the existing renderer: tilt +Y toward +Z, then turn about the body's own Y axis.

Assistance is a distinct policy. `captureAssisted` chooses incoming pilot velocity as relative
velocity using only the proper basis rotation. `carryAssisted` adds orbital/spin carry once to
that immutable relative state at the current tick. Re-evaluating it cannot accumulate carry.
`releaseAssisted` drops the carry and rotates the pilot's relative speed into current space axes.
`SurfaceMotion.policy` distinguishes that chosen pilot velocity from a mathematical derivative;
passing either to the other's inverse is refused. Persist this tag with the motion. The approach
state must authorize capture; a repeated capture is refused.

## Approach decisions

`PlanetApproach` requests capture, release, region changes and cancellation of old preparation.
It does no world work. Its prototype tuning is the approved Earth tuning: capture at 46,400 m,
low orbit at 23,200 m, surface at 512 m and outward hysteresis of 128 m. Atmosphere height comes
from the binding; an airless binding skips that stage. A nonzero atmosphere outside these ordered
bands is explicitly unsupported by this prototype controller, rather than silently reordered.
This restriction does not restrict the coordinate mapping or a second body's separate surface.

Each call samples the body's pose at the named tick. The segment between consecutive body-local
positions is intersected with all band planes, so one tick crossing several bands, or entering
and leaving a moving planet's bands, yields all transitions. Work is bounded to at most 50 cuts.
This is a sweep of sampled relative motion, not an integrator of the body's continuous curved
trajectory between ticks. The runtime must sample every simulation tick.

Preparation holds its selected face until another face dominates by at least one metre. The
canonical address still uses the actual dominant face and never extends past its chart. Changing
the held face cancels the old preparation. Identical same-tick retries emit no events; conflicting
or older samples are refused. Revocation releases assistance and cancels preparation. Surface-world
positions do not enter the space approach controller.

## Verification

`PlanetTransformsTest` and `PlanetApproachTest` cover all six proper bases, all twelve shared edges
and eight corners, closed atlas endpoints, gutters, negative spawn snapping, border refusal,
nonfinite/singular inputs, revision/dimension checks, inverse pose and derivative at 1e-6 tolerance,
quaternion sign equivalence, a point at x/z = ±29,999,000, current-time return, analytic sub-metre
orbital velocity, explicit assistance, repeated carry, swept bands, all 128 m boundaries, face
hysteresis, cancellation and stale/repeated samples. These pure tests make no rendering or live
flight claim.
