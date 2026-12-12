# ADR-0179 — Mass changes during a collision

Issue #666, 2026-12-12. This extends ADR-0005 for VS 2.4.11 on KRUNCH_CLASSIC.

## Observations

The [twelve range measurements](../../verification/collision-mass-feedback/table.md) distinguish the position
of one surviving block from the position of the body's origin. The original range reported the latter.
In the initial Strake run that made a 5,000-cell cut look like a 7.59 m jump. The model point serving as
the origin had changed. Following the same solid cell instead, the largest one-step prediction error in
the matrix was 0.016 mm. The prediction includes angular velocity about the old origin.

Both coasting ships kept 5 m/s through the mass update. On the loaded Endeavour the last cut changed
mass from 14,915,200 to 2,415,200 kg and momentum magnitude from 74,576,000 to 12,076,000 kg m/s.
The remaining body kept its velocity. Momentum of that body alone was not conserved. There was no
measurable coasting spin. Do not extrapolate this result to spinning ships or other backends.

On the ground the largest transient was the loaded Endeavour. Three steps after its side load came off,
the ship was moving down at 0.436 m/s with 0.0118 rad/s spin. The load had been supporting a tilted
hull. The motion developed after the cut, with no corresponding position jump at the update. The
recording does not isolate the solver's contact forces from flight assistance.

## Decision

Leave the solver's velocities alone. Apply committed local edits through the existing P8 transaction.
The measured change needs no counter-impulse. The allocator takes mass, lever arms and inertia from
the next bound Ship API observation. Between callbacks the previous actuator frame can still be held
as in ADR-0006 D7 and ADR-0167. The next binding is tested with an unchanged pair of thrusters and
a shifted centre of mass. Neither the range nor gameplay infers the mass of missing blocks.

The first pulse keeps its admitted joules. A later mass sample never reprices it. The local crush cursor
advances only against the committed revision. A new episode identity after separation does not by
itself authorize a fresh pulse. See ContactEpisodeBook and MassFeedbackLedgerTest for the separation
and closing-speed rule. The bedrock range forces small slices and checks actual commits against that
first budget.

The rotating-box sweep bounds closing speed along the current separating axis. For an offset r and
angular displacement w, the rotational contribution along n is (n × w) · r. Maximise it over the box
and add the bound on change over the remaining arc. This prevents a distant cell's vertical movement
from consuming all 48 advances on an adjacent floor seam. The iteration limit and rejection of
unresolved sweeps remain unchanged.
