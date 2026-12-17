# ADR-0181. Structural support after committed contact damage

Proposed for #678 and #680. The owner's request to stop disconnected machinery selects
rule (b) in #678. D-11 continues to exclude independent bodies. D-15 keeps the
existing subsystem solves and their topology publication order.

## Decision

The authoritative server observes six-face solid-cell connectivity through the Ship API.
A temporary breach field can seal a room without carrying loads. Exclude it from
both the immediate connectivity check and the budgeted walk, even when the adapter
reports a placed block as solid. An actual structural replacement can restore support.
A committed CONTACT removal that did not prove connectivity during planning schedules
a fresh multi-source walk from its shores. Ordinary edits and later damage invalidate the
walk. The largest touched solid component carries loads. Equal sizes use lexicographic
order of the representative cell. This is a gameplay convention, independent of VS mass.
A closed region can be classified as soon as the sole open component exceeds every
closed region in size. Component membership uses exact cells, even for overlapping boxes.

The P8 walk shares the configured partition visit budget across at most four active jobs.
Each source or face costs a visit. It defers reserved collision participants and retries
unavailable space after twenty ticks. Publication pages through at most 64 equipment
records per job per tick. A page uses normal registry updates. Network recomputation,
atmosphere, propulsion, equipment condition and combat status follow existing subscribers.
A worker stops inconclusive at 262,144 occupied cells, 16,384 seeds or more than 1,024
disconnected regions. An edit permits a new observation. A saturated seed list remains
inconclusive. A pending proof by itself cannot disable a machine.

A severed machine retains its health and extension. Its new operating state counts as
offline. A local repair can mend damage, but restoration of the load path releases this
state. Already destroyed and independently inoperative machines keep those states.
The missing blocks remain the targets for structural repairs. The systems display uses
the existing role-scoped component row to explain lost support. No additional interior
layout is available to Lumen or observers.

## Compatibility and limits

Damage files with cut records use version 8. The existing readers for versions 1 through 7
remain available. The stored episode generation and ordinal identify the latest causal
cut on that hull. Pending work stores seeds and resolved observations store representative
cells, counts and bounds. A reload rebuilds from current blocks. The component state
and cause are appended ordinals, so use a matching client and server. Downgrades with
new state are unsupported.

The walk can take multiple ticks and repeated geometry edits restart it. Machine state can
lag physical damage and publication is incremental. A prior unsupported component keeps
its last proven state during revalidation. Very large cuts can remain inconclusive.
The two stores have independent flushes. This change provides no new cross-store atomicity.
Live multi-client, capital-scale and complete cascade acceptance remain open.
