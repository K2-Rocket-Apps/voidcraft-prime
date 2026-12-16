# ADR-0180 • Measured response and progressive hull loads

Proposed for #643, #651 and #669. Applies to the server implementation in this branch.
See the [measured failure](../design/collision-impact-investigation.md), ADR-0169, ADR-0177 and ADR-0178.

## Decision

An occupied sweep locates the first contact. Its finite depth cannot establish where a structure
will stop failing after its exterior has been removed. Keep the contact identity through separation
and carry the load into adjacent material after a committed change. Do not add impulses in the damage
driver. The physics backend has already changed both velocities.

### Energy

The book preserves the solver's ideal normal admission, episode cap and authorization for audit.
The driver computes a second ceiling. Use the response sample directly before the velocity change
and the sample directly after it. In the centre-of-mass frame use reduced mass times relative
speed squared divided by two, plus the spin energy of each moving body using its local inertia
tensor. For terrain use the ship in the world frame. Reject a mass or inertia discontinuity.
The relative velocity delta less the measured reaction delta gives the known external linear
delta. Its dot product with mean relative velocity times reduced mass is the external linear work.

Subtract the post-response kinetic energy from pre-response energy plus that work. Clamp negative
or invalid loss to zero. For connected pairs in one observed callback, sum signed reaction work
and spin losses on unique bodies before clamping. A neighbour's gain offsets the donor's loss.
Each pair receives at most the smaller of its loss and the group loss, divided by the number
of pairs. Repeated witnesses do not add shares. Inconsistent body samples receive zero.
This conservative bound only applies within one callback. External angular work is unavailable on the current witness.

Reserve at most the measured loss for friction, itself limited by pressure, slip and tangential
kinetic loss. The remaining loss bounds the first normal pulse. Never spend a later pulse's credit.
A quarter-block drop at standard gravity sets the proposed unassisted settling threshold
(about 2.21 m/s normal). D-08 still requires a separate gear rating. Structural shock, where
enabled, comes out of the same normal allowance. The existing energy conversion and material
tables are unchanged. Report excess ideal energy as RESPONSE_LIMIT and exhausted paths as
RESISTED. A policy veto is REFUSED. None of those is a debit from a shield bank.

### Propagation and authority

P7 measures and splits the opening load as before. P8 receipts advance the corresponding front.
A removed cell can load face neighbours within a local one-to-one spread from the original
footprint, up to the existing 64 m depth bound. A surviving cell or remnant must be paid for
before transmission. Empty space cannot transfer load. The planner checks current resident
material, component occupants, support and protection. Only server plans can commit.

A page contains at most 16 candidates per side with a survey of at most 48 candidates per read
plus bounded revalidation, planning and commit work. Survey the projected bearing area of the
whole layer before pricing a page. Hold pressure fixed across that layer. The next wave
can draw only the unused allowance. Force is estimated from effective mass, closing speed and
the existing response interval. Pressure decreases with the square root of the remaining
energy fraction and inversely with projected area. Use the largest bearing box whose face
meets a loaded boundary. This approximates partial blocks without exact face intersection.
This approximates an advancing stress front. It does not integrate plastic deformation in VS.
All collision cues follow commits. A quarter-second history per hull and episode sets severity.
A wall does not add a landing thud. Helm counts consecutive fractures up to its wire limit.

### Recovery and limits

Episode schema 3 appends the new release buckets and optional pending front under the existing
CRC. Readers retain schemas 1 and 2. The saved coordinates are hull-local. The checkpoint stores
the original binding, load and ordered outstanding candidates. It carries no independent credit.
Resolve the old reservations using the existing receipt probe before sampling again. A fresh
resident view supplies the next plan. The queue limit is 32,768 entries per participant. At seven
bytes per candidate including the face mask, two queues across 64 episodes require 28 MiB before metadata. The
shard ceiling is 32 MiB. Older readers must leave newer shards alone.

Journal schema 2 embeds the episode reservation and progress at each side commit. Recovery
can restore a newer journal even before the first shard exists. Keep schema 1 readable.
An ambiguous side receipt forfeits its reserved share. Prune the journal only after the
shard write. Dormancy pauses expiry. Unit tests inject missing and uncertain receipts on
disk. Process kills still need the #687 cut-point matrix. Only queued cells are persisted. Unloaded or newly edited geometry can change the next quote.
The prototype leaves separate local field absorption, terrain edits and disconnected-section
persistence to their respective transactions. Keep the existing operator gates and do not
enable destructive terrain writes on the strength of this decision.

### Burst handling

The 95.7 m/s mountain recording saw 47 physics callbacks between drains. Allow 64 slots for
the handoff, up to 32 frames per drain. This preserves the existing maximum pose count and
geometric budget. Preserve ordering over wraparound and keep the 1.5 s age fence. If the
queue really overflows, discard the uncertain batch. A larger handoff cannot repair a slow tick.
Check checkpoint capacity before reservation. If the worst-case successors will not fit, record
BACKPRESSURE before touching either ship. This explicit bound still needs fleet-scale qualification.
