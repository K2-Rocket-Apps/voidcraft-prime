# ADR-0177 — Server-planned CONTACT damage

Status — accepted for Issue #663 (B5). Builds on ADR-0020, ADR-0027, the generalized shield boundary in
ADR-0064, the contact episode ledger in ADR-0169, and the mechanical material catalog in ADR-0175.

## Request and authority

`ContactDamageRequest` is a sibling of the weapon `DamageRequest`. It carries B2's immutable
`ContactDamagePlan`, the current damage frame version, the game energy reaching the hull, and a disposition for
each defensive layer. Widening `DamageRequest` would introduce conditional weapon geometry and frequency fields
for a plan that already supplies the exact cells and consequences. The weapon request and hit constructors
refuse `CONTACT` by name.

The server caller admits a slice in P7 and commits the returned plan instance in P8. Each slice is bound to its
target incarnation, the caller's current frame, and the surface index's lifetime and structure revision.
The patch's original witness frame still describes the impact in target-local coordinates. The collision caller
owns slice retries, read-only progress, acknowledgements and restart reconciliation through A4's episode ledger.
Successful damage produces a `DamageCommit` receipt for the caller. Pending P7 plans expire when the next tick
opens or the target goes through a lifecycle fence.

## Validation and commit

P7 and P8 both consult the claim policy and validate the B2 plan in order. A changed cell refuses the whole patch,
with its cell in the fault. Validation compares the physical material sample and shape, mechanical profile, stored
integrity, remnant, and eligible component outcomes. Nonresident reads and mismatched revisions also refuse the
whole patch. The engine stages at most one contact per ship at a time. A pending weapon plan or contact for that
ship defers another contact until it can be planned against committed state. The caller can retry a deferral
using the same episode's residual work.

CONTACT shares the eight-resolve default, scan cap, ship tier, server mutation room and topology reservation.
Each integrity change and each component strike uses one mutation unit. The ADR-0002 first-plan rule still applies
to the per-ship tick budget, within the single-plan ceiling and available server room. The engine refuses an
oversized slice whole and the caller can offer a smaller B2 slice. Partition observation uses the existing bounded
connectivity check for cells becoming air.

The registry validates and stages component changes without publishing. The pipeline reserves the exact topology
obligation and stages sparse integrity before invoking the atomic Ship API block batch as the last fallible write.
An adapter refusal rolls back the unpublished component records and sparse integrity and abandons the staged plan.
A successful write publishes the exact region and the component events. Repair tasks, breach alerts and other observers hear the committed plan. A destroyed reactive plate
queues the ordinary later-tick, one-level secondary with its collision source. CONTACT alone emits no weapon
effect, blast-radius drone damage, or weapon-driven ignition.

## Defensive layers and protection

For each layer the caller explicitly reports `NOT_CONSULTED` or `CONSULTED_UPSTREAM`. Through B5 the live
implementation only reads those dispositions. C5–C7 own the shield and hull-field interactions. The exact
`EnergyAccount` begins at hull ingress, so its incoming, residual and toughness-spend terms equal the caller's
hull EU. The other terms are zero. B2's joules and integrity points remain on their existing ledger. Collision
calibration remains at `MechanicalToGameEnergy`.

Collision provenance comes from the witnessed other ship incarnation or the terrain cell and dimension and is
carried beside the episode slice's cause. `DamageProtectionRuntime` and `DamageClaimRegistry` receive this source
for the initial patch and its derived secondary. They fail closed pending C3. Weapon and environment grants are
independent of collision permission. The application exposes a server entry point and the collision damage gates
remain owned by their respective producer issues.

## Compatibility and disclosure

The committed plan schema is 3. Legacy weapon plan constructors continue to accept their earlier inputs.
In-flight CONTACT requests live only in memory. The damage save codec keeps reading versions 1–6 and writes
version 7 when a queued secondary carries collision provenance. Weapon-only state retains version 6. A queued
weapon request with the CONTACT ordinal is refused. An older save reader refuses version 7 before restoring
queue state.

CONTACT publishes a typed causal record, an inspect trace and an authorized Bug Recorder event. A batch that
includes that event uses wire version 2, which the version-1 receiver drops whole. Ordinary batches and controls
remain on version 1. Neither the fire-result channel nor the ship-status, repair or alert projections serialize
`DamageKind`. Ship status retains its existing cause string and optional source ship, which can express a collision
using the same disclosure rules. CONTACT never enters the weapon result channel, and its reactive secondary
cannot consume an unrelated gunner's pending result.
