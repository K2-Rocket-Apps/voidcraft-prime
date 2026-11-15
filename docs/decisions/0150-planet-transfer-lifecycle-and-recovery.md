# ADR-0150: Planet transfer lifecycle and recovery

- Status: Proposed; implementation in progress, not yet qualified end to end.
- Date: 2026-10-18.
- Owning issue: [#39](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/39).
- Implementing PR: pending, targeting `develop`.
- Amends ADR-0002 D4 for the one recovery transition below. Keeps the Ship API boundary.

## Recovery before activation

The existing engine adapter creates a fresh lifecycle epoch on each server start. A saved transfer
can therefore hold an epoch higher than a newly discovered hull's epoch. Recovery must not briefly
activate that hull to reach a state from which it can be fenced.

Allow `DISCOVERED -> RECONCILING`, in addition to the existing legal transitions. A transfer fence
advances the epoch to at least the saved fence epoch, strictly above the current epoch, and replaces
the entire physics-bridge incarnation atomically. This is one transition, never an epoch-by-epoch loop.
The external request identity still belongs to the durable journal, not to this process-local record.

An explicit transfer owner holds the record in reconciliation. Normal discovery promotion and the
generic reconciliation timeout cannot release it. The transfer coordinator owns its bounded work,
storage deadlines, recovery and containment. Only an explicit resume, for the same request, current
fenced handle and proved dimension, may use the index-publication gate to return it to ACTIVE.

An unexpected dimension change also invalidates the active incarnation and enters reconciliation
with `DIMENSION_CHANGED`. Merely assigning a new dimension never keeps an old ACTIVE handle valid.
An engine change during an owned transfer retains that transfer's fence, so its outstanding durable
operation can reconcile the result. This does not prove the changed dimension was the intended one.

## Durable evidence

The coordinator's contract is described in
[`planet-transfer-coordinator.md`](../planet-transfer-coordinator.md). Engine state, world storage,
component/power checkpoints and entity ownership are separate facts. The engine adapter must not
fabricate the other participants' evidence. The platform composes those facts before recovery may
resume a ship, and enforces a fatal-world outcome when quarantine cannot block all affected access.

## Scoped checkpoint writers

Component and power persistence provide a transfer-owned fence on their existing serial writer.
Holding it immediately excludes that ship from ordinary captures and deletes, discards a partial
component capture, and returns a barrier after older jobs. The game thread polls completion; it
never waits for disk. Only one checkpoint write may follow the barrier. A failed job retains the
fence until an explicit resolved-ownership decision releases it, and caller-visible completion
stages cannot complete or cancel the writer's internal acknowledgement. Shutdown flushes honor
the same exclusion. Other ships retain their ordinary persistence path.

The component catalog is shared by every ship. A scoped checkpoint can predate another ship's
ordinary save, so its writer preserves the greater of the stored and captured component mint
counters. Replaying a smaller counter would permit component identity reuse after restart. The
integration regression reproduces that ordering and checks the actual store before shutdown.
The catalog is also shared failure evidence: once a transfer-owned write fails, subsequent component
writes are refused until resolved-owner release. Otherwise another ship's ordinary or shutdown
save could overwrite an unreadable catalog. A real-file regression preserves its corrupt bytes.

The component participant captures immutable key-ordered pages at P10, at most 128 records across
all calls in one server tick. It includes clean records as well as dirty ones. A process-local live
version, separate from persistence dirty acknowledgements, rejects changes between pages, including
drop/restore without gameplay events; it keeps entries only for nonempty ships. The existing writer
encodes the pages, retains all component records and the shared mint floor, and returns their payload
only after its scoped write completes. Recovery decodes and writes the journal's original payload,
preserving its generation and bytes while separately raising the writer's mint floor. Capture limits
derive from the 1 MiB bundle and the component schema's minimum record size, not from a second hull cap.
Storage work has a ten-second monotonic deadline; late completion cannot revive a refused capture.
This participant is tested independently; complete production composition remains pending.

Identity uses a shared whole-file store, so its wrapper retains only the transfer-owned mapping
while ordinary and shutdown writes still carry other ships' current records. Its scoped checkpoint
merges into the latest stored catalog on the same writer, preserving the greater mint counter and
rejecting a conflicting native-ID binding. Captured state crosses to the writer as immutable values.
An unreadable checkpoint or a failed write while held blocks further shared identity writes until
explicit resolved-owner release; otherwise a later normal save could erase the failed-file evidence.
The real-file regression reproduces that overwrite and verifies the corrupt bytes remain unchanged.
The wrapper is installed in the adapter's ordinary/shutdown paths. `ShipCheckpointPort.capture`
requires the operation's actual fenced lifecycle handle and runs at P10. It captures one immutable
identity payload, polls the older-writer barrier and then the checkpoint write, and returns no usable
payload until both complete. Each job has a ten-second monotonic deadline that starts before submission.
The worker's completion timestamp distinguishes late storage from a late game-thread poll; a timed-out
barrier never starts a write, and a late write cannot revive its result. Recovery retains the journal's
original payload and generation; its
writer separately preserves the greater live identity mint floor so that replay cannot reuse newer
identities. Release at P8 requires independently resolved lifecycle ownership. Bootstrap's complete
checkpoint participant orchestration remains pending.

The scoped identity payload is limited to 4 KiB before it is copied or decoded on the game thread.
Its schema-1 header must name exactly one mapping. Canonical re-encoding must match all retained
bytes, so a checksum-valid suffix the ordinary catalog decoder ignores cannot become recovery
evidence. Live dimension text is length-checked before UTF encoding, and its actual encoded size
must also fit. These limits apply to the one transfer identity; ordinary multi-ship catalogs retain
their existing storage format and policy.

Power allocation is a separate participant from the power graph: it retains stored watt-ticks and
consumer priorities. Its ordinary writer is synchronous, so earlier writes have already returned
before the game thread takes its transfer fence. Later ordinary captures and retirement deletes
skip that ship, including shutdown's ordinary save path; skipped state is never acknowledged.
The checkpoint uses an explicitly supplied storage executor and accepts one immutable allocation
snapshot. A failed checkpoint keeps that exclusion and is never retried by an ordinary save.
The production composition must supply its bounded worker; the single-argument persister retains
its existing calling-thread behavior for ordinary use and tests.

Power graph and allocation capture now have owner-thread cursors that open without a full copy.
Each page contains at most 128 immutable values in total: nodes and edges share an allowance,
as do stored energy and priorities. The participant must also enforce its aggregate per-tick cap.
Graph replacement, topology/mint changes and lifecycle incarnation changes invalidate the cursor.
Allocation changes have a separate live generation, unaffected by persistence acknowledgements;
charging, priority edits, removal, ownership transfer and drop/restore all invalidate old captures.
Only immutable pages may cross to a worker. Power persisters aggregate those pages on their existing
serialized writers, encode the existing file schemas as retained payloads, and return them only
after the scoped save finishes. Recovery retains the original payload and generation while the
stored graph preserves greater live/stored node and edge mint floors. Neither checkpoint write
acknowledges ordinary dirty state. Ordinary and shutdown saves select allowed ships before copying
graphs, so a held graph never enters their snapshot path.

The P10 power participant shares a single 128-value allowance across graph and allocation pages,
including repeated smaller calls in one tick. It checks both captures for staleness until completion,
counts the actual combined encoded size before starting either write, and has at most two outstanding
storage jobs. Each job has a ten-second monotonic deadline measured from submission, and late
completion never revives a refused result. Both acknowledged payloads must be ready together;
partial pairs, wrong provenance and superseded captures cannot become usable checkpoint evidence.
Only the surrounding coordinator's independently resolved ownership permits releasing these fences.
Complete identity/component/power orchestration and live recovery qualification remain pending.

Transfer reads of existing power files are separately bounded to 1 MiB. They validate record counts
against actual byte lengths before allocation, reject trailing or repeated allocation entries,
validate graph mint floors and named ownership, and refuse unreadable files without overwriting
them. A tiny checksum-valid file declaring an impossible graph count previously reached an array
allocation error; the regression now proves bounded refusal and byte-for-byte file preservation.
Normal capital-ship persistence keeps its existing size policy; this limit belongs to the small
transfer prototype, not to ordinary large-ship saves.

These barriers prove ordering, not disk durability or a complete retained checkpoint. The journal
must still retain each participant's owned state, generation and provenance and acknowledge its
durable write. Bootstrap composition, the remaining participant admission checks and live recovery
qualification remain pending.

Shield banks exist even on a hull with no shield equipment. They therefore need retained state,
not an empty-state exemption. The shield persister now has the same request-owned exclusion for
ordinary saves, retries, retirement and shutdown. Its worker retains the existing shield schema,
including all six regions' charge, heat, overcharge, collapse/recovery, frequency, reinforcement,
emitter identities, geometry and colour. Recovery reuses the original payload and generation.
The bank already owns immutable region and emitter collections; the worker never reads a live map.
Selected shield-file reads cap the existing schema at 197,132 bytes and validate its encoded owner.
An unreadable, foreign or newer-schema file is refused without overwriting it. The P10 shield
participant retains one already-immutable bank in constant work, counts it once against the shared
allowance, and polls the writer without blocking. A changed bank reference, even an equal-valued
replacement, invalidates its capture. Its ten-second deadline includes submission time and a late
write never revives a refusal. Missing state is unknown, not an invented empty bank; an unsupported
stored schema has a named refusal. Only independently resolved ownership permits releasing a
finished writer. Complete participant orchestration and live recovery remain pending.

Combat history similarly retains latched capabilities, peak hull and generator counts, and bounded
equipment-loss provenance through the existing schema. Its selected-file read is capped at 16 KiB
(the largest legal schema-1 record is 11,032 bytes); oversized type text is refused before encoding.
The persister excludes ordinary save acknowledgements, retirement and staged installs while held.
Pending or unreadable startup records must settle before it acquires a writer. Recovery restores
the journal's original history and generation, with no fresh-record fallback or ordinary retry.
Its P10 participant retains one immutable record, validates that reference until acknowledgement,
and includes submission time in its ten-second storage deadline. Admission uses constant-work
checks for pending derivation, structural recount/rebaseline, power grace, unsolved topology and
unretained strike/removal provenance. These refuse the combat-status participant before a native
move; a clean ordinary save is not proof that those live obligations are empty. Changing those
facts invalidates even an otherwise unchanged record. Original-state installation and complete
participant orchestration, including independently proved ownership, still need composition.

Reactor capture opens a constant-work cursor over stocks, breaker stress and unprotected-overload
counters, sharing at most 128 entries per page across all three maps. Only immutable pages can
reach a storage worker. Initialization and staged installs must be settled; accepted flushes and
queued consequences must be checked before fencing, because the ordinary lifecycle fence cancels
those queues. Commands, simulation, component removal/migration, adoption, drop and epoch changes
invalidate the cursor independently of ordinary save acknowledgements. The reactor writer excludes
ordinary captures before they copy held state, and also excludes their acknowledgements, retirement
and boot installation. Its worker flattens owned pages only after checking their combined byte bound,
rejects duplicate keys, and retains the existing schema and original recovery generation. Selected
file reads are capped at the 1 MiB bundle limit; malformed, foreign, duplicate and newer-schema bytes
are left untouched. These are storage-ordering facts, not proof of complete transfer durability.
The P10 reactor participant shares 128 entries across all three maps and repeated calls within a
tick, checks the actual encoded byte budget before submitting a write, and revalidates the live
generation even after acknowledgement. It holds one writer, never retries automatically, includes
submission time in its ten-second deadline and cannot revive a timed-out result on late completion.
Recovery retains the original payload and generation without installing over live state. Whole-transfer
composition remains pending. In particular, unprotected counters name session-stable power-network
IDs: recovery must prove their restored mapping or refuse that state by name rather
than silently applying a counter to a different rebuilt network.

## Read-only retained-bundle validation

Before restoring any participant, the worker validates an owned bundle of all seven supported names:
identity, components, power, power-alloc, shields, combat-status and reactor. Unknown, duplicate or
missing names, future generations, foreign owners, malformed bytes and a combined payload over 1 MiB
are refused by participant. The actual journal encoder still enforces its complete encoded-size cap.
Component records must also name a registered type, carry required extensions and use a supported grade;
successful byte decoding alone does not prove they can be installed. Nonempty reactor overload counters
are refused by name because retained power graphs do not preserve their session-stable network IDs.

The Ship API supplies read-only identity validation on a worker, using the manifest's opaque binding and
retained payload only. It never reads live identity or mint state, opens storage, claims a writer or proves
current ownership. Actual lifecycle ownership remains a separate game-thread check. Component codecs
capture a frozen registered schema set at construction, so worker encoding and decoding cannot consult
the mutable game-thread catalog. Built-in extension codecs hold immutable configuration and no mutable
per-call state; that is also the contract for newly registered extension codecs.

`PlanetCheckpoints` sequences these seven participants behind the actual identity/lifecycle fence. One
shared allowance permits at most 128 examined records per tick, even across repeated calls. Participants
write in order (the power pair has two writes); completed captures are rechecked with zero capture budget
on every subsequent call. The original recovery bundle is validated before any participant write, and the
complete captured bundle is validated before READY. Validation owns immutable inputs, has one outstanding
job and includes submission time in a ten-second monotonic deadline; late completion cannot revive it.

Release checks every participant and validator before dropping any save fence. The identity boundary also
requires independently resolved lifecycle ownership, so an outstanding writer cannot cause partial release.
Integration tests use the actual gameplay participants and file stores, covering shared budgets, mutations,
withdrawn fences, malformed recovery, retained generations, timeouts and release ordering.

This coordinator does not establish that unsupported stores or accepted gameplay intents are empty,
restore live state, or prove native, cargo or passenger ownership. Those admission checks and the complete
world capture/recovery orchestration remain required; READY here alone cannot authorize movement or resumption.

## Early selected-world access guard

The production Fabric pre-launch entry point installs a JDK-only callback before Minecraft can
open a save. Both `LevelStorageSource.validateAndCreateAccess` and `createAccess` directly construct
an access, so a required mixin guards both at their entry, before either creates `session.lock`.
The callback reads the selected world's bounded journal, not a process-working-directory marker.
Missing installation fails closed; later registration cannot replace the guard.

A missing or resolved journal permits access. Corruption, unsupported schemas and quarantine
refuse it. Every active record requires independent recovery evidence, including a terminal stage
or a cleared `storagePending` flag. Until that cold proof and selective containment are composed,
active records also refuse startup; the guard alone is not automatic recovery.

The [live startup witness](../../verification/issue-39-planets/recovery/README.md) exercises both
real access factories and four dedicated-server boots with developer commands disabled. The clear
selected save boots despite invalid journals in other saves and the working directory. Corrupt,
newer-schema and quarantined selected saves refuse, with every selected-save file byte-identical.
This proves startup exclusion, not native storage ownership or recovery of passengers and cargo.

## Read-only native saved identity

`ShipSavedTransferPort` is an immutable I/O boundary for cold ownership inspection. Its VS adapter
reads only the selected world's `data/vs_ship_data.dat`, without native deserialization, physics,
chunk loading or world access. VS 2.4.11 stores a `.VSPipelineDataV5` JSON payload in `vs_pipeline`
inside compressed NBT. The reader returns the named engine identity's saved dimension, anchored
motion and inclusive model-space extent. Native AABB maxima are exclusive and are converted once.

The file is limited to 4 MiB compressed, the pipeline to 8 MiB, and NBT allocation accounting to
16 MiB. JSON limits are 4,096 ships, 262,144 values, depth 32, 256 fields per object, 4,096 entries
per nested array and 4,096 characters per string. Numbers and dimensions are validated, repeated
fields or identities are refused, and the whole bounded document must finish before a result is
returned. One ship record at a time is retained. These are refusal limits for this prototype,
not claims that a larger native save is corrupt or that it can be safely ignored.

Only a complete supported file can prove an identity absent; a missing, unreadable, unsupported
or oversized file remains UNKNOWN. Results carry a digest of the inspected file and never prove
terrain, cargo, passengers or participant generations. The real engine file from the successful
Task 5 witness is retained as a reader regression: identity 6 is in space, identities 4 and 5
remain in the Overworld. Startup composition and region proof are still pending.

## Refusing constrained hulls

The prototype refuses a hull joined to another body or the ground. VS 2.4.11 does not expose its
complete joint registry through `ServerShipWorld`. The pinned implementation holds it in
`shadow.Et.b` (`shadow.Ek`), whose `d` field indexes engine body IDs to sets of joint IDs. Its
constructor rebuilds that index for saved joints; replacement and removal update both ends.

Read this exact field, with its declared generic type checked, inside the VS adapter only. Perform
one map lookup and one emptiness check, without copying or walking the joint set or connected graph.
A missing, inaccessible or different-shaped index reports UNKNOWN and refuses admission. An empty
per-tick creation/update collection is never evidence of no constraints. The pinned-registry test
constructs actual engine joints and verifies startup, both ends, replacement, removal and ground
connections. Live adapter qualification remains a separate requirement.

This is an explicit amendment to ADR-0002's implementation-package ban: `module-rules.txt` permits
exactly `shadow.Et` and `shadow.Ek` in the VS adapter. It separately permits the four joint fixture
types and `RelativeValue`/`RelativeVector3` in that adapter's tests only. Sibling implementation
classes, other modules and public engine signatures remain prohibited, covered by the boundary
rules test. A pin update must requalify the index; no reflective fallback searches for a different field.

## Native motion and bounded admission

`ShipTransferPort` observes the live engine at P8, explicitly separate from the ordinary P1-fixed
`ShipStatePort`. One request owns one incremental census, at most 128 resident cells per tick even
when called repeatedly. It never synchronously loads a chunk. The census counts actual non-air
blocks and occupied columns, hashes named block states, and invalidates on a changed bound, dimension,
identity or block-state generation. System projections also change that generation. Inventory and
block entities belong to the separate checkpoint participant; this hash does not prove their contents.

Live qualification found that the engine's active-column set includes empty residency columns:
a five-occupied-column fixture reported fourteen active columns. Its size is therefore not the
occupied-column count. Admission uses the census for the four-occupied-column limit and separately
refuses more than 64 native columns. Task 6's aggregate source/destination/clearance ticket budget
must also pass; this coarse native bound does not grant tickets or claim those resources are ready.

A current fence, unchanged census, current pose, matching identity and no native constraints are
required before the one native call. The attempted flag is set before entering the engine, including
calls that throw after moving terrain. Recovery cannot authorize a second invocation. Reactivation
requires a separately installed rebuilt-index predicate, which defaults to false.

The command uses fixed decimal absolute arguments. Its `rotateZYX(z,y,x)` conversion is tested
against the pinned engine's parser. JOML 1.10.4's `getEulerAnglesZYX` has a wrong sign in its roll
denominator; the adapter instead derives the sum and difference of the half angles from the
quaternion. This also avoids precision loss near vertical pitch. Round trips compare transformed
basis vectors, including arbitrary axes and both singularities, with nonzero linear/angular velocity.

The rest of Issue #39's adapter, runtime, client handoff, live failure matrix and independent review
remain pending. This record does not claim those gates have passed or that production transfers ship.
