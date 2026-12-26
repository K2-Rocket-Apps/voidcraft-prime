# Planet transfer persistence (Issue #39)

> **Current decision:** [ADR-0163](decisions/0163-planet-orbit-and-surface-transitions.md) records what Issue #39 built and accepted. This file is the October 2026 record recovered from PR #706; where they differ, ADR-0163 wins (it does not adopt the seamless handoff, normal-flight approach controller or per-system checkpoint participants, which are #41's or not needed).

This is Task 3 of the [approved plan](superpowers/plans/2026-10-15-planet-transitions.md).
These stores do not enable travel. The coordinator, engine integration, containment and live
crash matrix follow in later tasks. A durable Voidcraft journal is not an atomic transaction
with Minecraft, Valkyrien Skies or the component and power stores.

## Files and immutable data

The bootstrap supplies `world/voidcraft/planets/bindings.dat` and `journal.dat`. Both use schema 1,
separate magic values, explicit payload lengths and SHA-256 checksums. Newer schemas, corrupt
data, oversized files and read failures block admission; they are never replaced with empty data.
An unreadable journal has no callable `snapshot()`. Missing files are a separate, valid initial
state. The codec validates lengths, counts, finite coordinates and enum values before admitting
data. The complete encoded active bundle is limited to 1 MiB, and the file to 2 MiB.

`PlanetBindingStore` freezes the first explicitly created mapping. Later spawn/look changes
return the saved map without writing. A changed revision/dimension requires a migration. Every
new map must fit the configured border and have its own surface dimension, preventing overlap
between planets; the prototype store admits at most 64 bindings. Existing maps are checked
against the current border when used by `create`. Binding creation is blocking initialization
or administrative work, never a per-transfer checkpoint.

`PlanetTransfer` records the journal UUID and increasing request sequence, stable ship and epoch,
opaque adapter binding, both named poses and kinematics, body mapping/revision, the explicit
relative-velocity policy, sampled body tick, hull census/fingerprint, fenced identity, passenger
UUIDs/local placements/seats, and typed participant checkpoints with generations and provenance.
Checkpoint bytes are copied on entry and exit; lists are immutable. Passenger inventories and
cargo are not copied into this journal. The complete manifest is checked against a canonical
request fingerprint, so a changed payload cannot impersonate a retry.

The journal admits one active record, at most 4,096 hull blocks, 16 occupied columns, 64 passengers (16 of
them players) and 32 checkpoint participants. The prototype's first limits were 512, four and sixteen;
[ADR-0170](decisions/0170-production-planet-handoff.md) raised them. A terminal gameplay stage does not discharge
its independent engine-save obligation: `storagePending` and the active record remain until
storage evidence proves completion. The journal refuses to remove an unresolved record or change
an intent's manifest. The later coordinator must supply that evidence; a boolean alone is not
evidence that Minecraft or VS saved anything.

## Durable acknowledgements and replay

`AsyncPlanetJournal` publishes only its last acknowledged snapshot on its authoritative owner
thread. Submission captures an immutable candidate, expected generation and write token. A single
worker encodes/writes it, then returns a completion through `drain`. At most two jobs may be
outstanding, including completed jobs that have not been drained. Drain is bounded to two results.
Failed predecessors poison queued successors. A timeout invalidates the instance, including late
successful writes; a late completion cannot authorize an engine operation or reopen admission.
Shutdown waits at most ten seconds. The runtime must enforce the separate monotonic job deadline.

An allocation becomes a usable request ID only after its write is durably acknowledged. Gaps are
safe. The counter is independent of retained records, survives restart, never decreases and refuses
exhaustion. At most 4,096 terminal receipts are retained for at most seven days; a backward wall
clock cannot move the retained high-water time backward. Compaction expires an ordered prefix:
first persist the expired-sequence watermark while keeping receipts, acknowledge it, then prune
in a second generation. A queued watermark is insufficient. A failed or interrupted compaction
keeps enough evidence to refuse expired requests. Unresolved records and their receipts are never
expired to make capacity. They block a new allocation instead.

`replay` distinguishes a retained matching result, an active obligation, changed payload, expired
identity and unknown identity. An unknown identity is not permission to call the engine. The
coordinator must never treat a terminal stage or a write acknowledgement as proof of native hull
ownership, nor automatically re-execute an unrecorded request.

## Storage boundary

`DurablePlanetFile` writes a sibling `.pending` file, forces it, atomically replaces the destination,
then forces its directory. Creating a missing directory also requires forcing its parent. No
failed force/replace/directory-sync operation is ignored. The writer reports
`DURABILITY_UNAVAILABLE` and disables further admission. A rename may already have succeeded
when directory sync fails, so the old in-memory snapshot cannot authorize further work.

Every replacement holds an OS file lock and compares the destination's exact bytes with the
predecessor this store read. This prevents an old or delayed writer from overwriting a newer
opener's acknowledged state. Lock contention or a changed predecessor fails the write. No stale
writer is silently rebased. `.pending` and `.lock` files are implementation bookkeeping, not
additional authoritative journals. Read-only startup inspection does not create them.

The production implementation requires a filesystem/platform that supports this complete
durability boundary. Unit tests inject failure points and a test-only directory sync; they are
not live durability qualification. In particular, Windows directory forcing must fail explicitly
where Java cannot provide it. The final live recovery run must use and record a verified filesystem.

## Executed checks

`PlanetJournalTest` and `PlanetBindingStoreTest` cover missing/unreadable files, version/checksum/
length/count validation, complete manifest round trips at every stage, byte/list ownership, encoded
bundle bounds, queue capacity, owner-thread publication, force/rename/directory failures, failed
successors, late completion after timeout, all receipt limits, backward clocks, interrupted
compaction, stale file writers, unchanged frozen mappings, separate surfaces, and unresolved
terminal storage obligations. The acknowledgement-consumer test keeps its engine-call counter
at zero on failure. Task 4 adds the actual coordinator's independent engine/storage failure matrix.
