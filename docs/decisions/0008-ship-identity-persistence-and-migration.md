# ADR-0008: Ship identity persistence — a durable mapping, a versioned byte codec, and the fail-safe policy for what nothing can detect yet

- **Status:** **Proposed** — the identity mapping's persistence, its codec, and its restart behaviour are proved by execution: 41 unit tests in `voidcraft-persistence` on every build (including seeded property/fuzz tests over the codec and the resolution algorithm), and a live dedicated-server restart under [`verification/issue-8-ship-identity`](../../verification/issue-8-ship-identity/README.md). See [Verification](#verification) and [What is still not proven](#what-is-still-not-proven).
- **Decision date:** 2026-08-13
- **Owner:** [Issue #8](https://github.com/CrazyMan28/voidcraft-prime/issues/8)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md) ([Issue #2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)), [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md) ([Issue #3](https://github.com/CrazyMan28/voidcraft-prime/issues/3)), [ADR-0005](0005-vs-runtime-lifecycle-and-backend-support-policy.md) ([Issue #5](https://github.com/CrazyMan28/voidcraft-prime/issues/5)), [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md) ([Issue #6](https://github.com/CrazyMan28/voidcraft-prime/issues/6)), [ADR-0007](0007-ship-api-adapters-bridge-and-conformance.md) ([Issue #7](https://github.com/CrazyMan28/voidcraft-prime/issues/7))
- **Verification harness:** `voidcraft-persistence`'s own tests, run by `./gradlew build`; the live restart run under [`verification/issue-8-ship-identity`](../../verification/issue-8-ship-identity/README.md), re-judged on every build by `checkIdentityPersistenceEvidence`

## Context

ADR-0006 minted `ShipKey` and said explicitly that it is not a Valkyrien Skies
ship id "even though the adapter will almost certainly derive it from one",
and that "Issue #8 owns persisting the mapping". ADR-0007 built the live
adapter on top of an in-memory `Map<Long, VsShipRecord>` seeded from a plain
counter, stated as a named limitation rather than hidden: "a restart mints new
keys by design". ADR-0005 had already done the empirical work this issue
depends on — its Observation O2 found that a Valkyrien Skies ship keeps "one
id and one slug for the whole run: across free fall, a force burst, every
player leaving its range, a client disconnect and reconnect, and a server save
and restart" — and Decision D4.8 concluded Voidcraft may key per-ship state on
that id **behind the adapter**.

That finding is what makes this issue smaller than its acceptance criteria
first suggest. "Stable Voidcraft IDs survive... save/restart" does not require
Voidcraft to solve identity continuity from scratch; it requires persisting a
`Map<engineId, ShipKey>` and trusting Valkyrien Skies to keep handing back the
same `engineId`, which ADR-0005 already measured it does. The interesting
work turned out to be elsewhere: a byte format that fails safely on a version
it does not recognise, a write path that does not block the server tick, and
an honest answer to what this issue's own non-goal asks for — "do not guess
unsupported split/merge ownership" — when the engine gives Voidcraft nothing
to key that guess on in the first place.

## Decision D1 — The persisted form is Voidcraft's own bytes, never Minecraft's NBT

`voidcraft-persistence` is declared an inward, allowlist module in
`module-rules.txt`: it may see `voidcraft-model`, `voidcraft-contract`, and
`voidcraft-domain`, and nothing that names `net.minecraft` or
`org.valkyrienskies`. Its own README calls this "versioned codecs and
migrations over a Voidcraft-owned byte form" — a decision ADR-0002 D1 made
before this issue existed. Building the codec and the store as plain
`java.io`/`java.nio.file` code, with no Minecraft `SavedData` or NBT tag
anywhere in it, was therefore not a choice this issue had freedom over so
much as a consequence already fixed by an accepted boundary.

It turned out to simplify the actual storage mechanism, too. `ShipIdentityStore`
is an interface; `FileShipIdentityStore` is a complete implementation over one
plain file, needing nothing from Minecraft except the *path* to write it
to — which `VsShipAdapter.attachTo` supplies with one call to
`server.getWorldPath(LevelResource.ROOT)`, the only line in the whole feature
that touches a Minecraft type for this purpose. The codec, the migration
chain, the atomic write, and the corruption check are all fully unit-testable
with no game runtime, which is exactly the property ADR-0002 built the
inward/platform split to get.

### Wire format

```
[8 bytes: CRC-32 checksum of everything below]
[4 bytes: schema version]
[8 bytes: reserved P7 admission cursor]
[8 bytes: next ShipKey counter value]
[4 bytes: ship count N]
N * { 8 bytes: ShipKey value, 8 bytes: engine id, UTF: dimension namespace, UTF: dimension path }
```

The checksum covers the version field too, deliberately: a corrupted byte in
the version itself must fail as `CorruptShipIdentityDataException`, not be
misread as `UnsupportedSchemaVersionException` or, worse, as a valid older
version whose migration chain then runs over garbage —
`corruptedVersionFieldIsRejectedByChecksum` pins exactly that.

`ShipIdentityCodecTest.encodedSizeOfOneShipIsMeasuredAndStable` and
`encodedSizeOfFiftyShipsAmortisesTheHeader` measure and pin the actual
encoded size: **70 bytes for one ship**, **1,932 bytes for fifty**
(38.64 bytes/ship in steady state, the fixed 32-byte header — 8 checksum + 4
version + 8 admission cursor + 8 next-key counter + 4 ship count — amortising
away). These are unit-test measurements of the codec directly, not a claim
about the live restart run in this record: that run only ever assembles one
ship, so it could not have produced the fifty-ship figure, and an earlier
draft of this record said otherwise. ADR-0003 D7's smallest compact-state
budget — ship-patrol at 96 KiB — is for
the complete persisted ship state a later issue's component and topology
persistence will add on top of this. Identity alone is roughly 1,400 times
smaller than that budget for one ship, which is the expected shape: this
issue persists a `long`-to-`long` mapping plus a dimension, not hull,
inventory, or crew.

## Decision D2 — A rehydrated ship starts at `DISCOVERED`, not wherever it left off

`ShipIdentityRecord` stores exactly three things: the `ShipKey`, the engine
id, and the dimension. It does not store `ShipLifecycleState`, epoch, or
transition history. A ship whose engine id `recordFor` has not seen this
session — whether because the adapter just started, or because the engine id
was simply never tracked before — always constructs a fresh `VsShipRecord` at
`ShipEpoch.INITIAL` and `ShipLifecycleState.DISCOVERED`, exactly as it did
before this issue, with one difference: the `ShipKey` it is constructed with
comes from `ShipIdentityRegistry.resolve(engineId)`, which returns the
*stored* key for a previously-seen engine id instead of minting a new one.

This is deliberately less than "full lifecycle continuity across a restart",
and the reason is that nothing requires more. `ShipHandle` — "a
lifecycle-safe reference to one incarnation" — cannot survive a JVM exit by
construction: every holder of one was itself destroyed with the process. A
client that resolves the ship again after reconnecting calls `ShipDirectory.resolve`
fresh and gets a handle for whatever epoch the rehydrated record is
actually at; nothing in the Ship API contract promises epoch continuity
across a restart, only that it never repeats or goes backwards *within a
session*. Persisting epoch, state, and transition history across a restart
would be real additional bytes and real additional complexity purchasing a
guarantee no caller can observe the absence of.

## Decision D3 — Persistence writes are enqueued off the game thread, and completion is drained, not awaited

ADR-0003 D7 is explicit: "Persistence is enqueued in P10, never performed
inline (server-tick thread)." `VsShipAdapter` owns a single daemon writer
thread (`persistenceWriter`) and a `ConcurrentLinkedQueue<Runnable>`
(`pendingPersistenceCompletions`). When a ship leaves `ACTIVE` —
`reconcileLifecycle`'s existing `ABSENT_FROM_LOADED_SET` path — the game
thread builds the current `ShipIdentitySnapshot` (cheap: it is a handful of
longs and dimension keys per tracked ship, not a copy of anything large),
hands the byte encode and the file write to the writer thread, and moves on.
`QUIESCING`'s own Javadoc already promised this: "holds its final snapshot
until the persistence write is acknowledged." Before this issue, that
acknowledgement was synchronous and fake — the very next line transitioned
straight to `SUSPENDED` regardless of any real write. Now it is real:
`drainPersistenceCompletions`, called at the top of every `reconcileLifecycle`,
pops whatever the writer thread finished since the last tick and transitions
the matching record to `SUSPENDED` (`PERSISTENCE_ACKNOWLEDGED`) on success or
`MISSING` (`PERSISTENCE_FAILED`) on failure — both reasons ADR-0002 already
named and neither previously reachable by any code path.

**Every write is the whole snapshot, not only the record that changed, and
this is a deliberate simplification stated rather than hidden.** Issue #8's
own "Performance considerations" ask for persistence that "writes only dirty
records." `buildIdentitySnapshot` instead serialises every currently tracked
ship — `SUSPENDED` and `MISSING` ones included, not only the one that just
quiesced — on every enqueued write. The reason is the wire format: one flat
file with no per-record offset table has no way to patch a single record in
place, and building one would be real additional complexity for a workload
this issue's own measurements say does not need it. `FileShipIdentityStoreTest.saveAndLoadTimingIsMeasuredAndSane`
measures a representative fifty-ship snapshot — the whole test, save, load,
and equality assertion together — completing in **12 milliseconds** on the
same host the live run used, for a ~2 KiB file. A genuinely dirty-only write
would save bytes, not meaningful wall-clock time, at this scale. The
consequence worth naming plainly: a server tracking enough ships that a full
snapshot rewrite becomes measurable — hundreds to thousands, well past
ADR-0003's mega tier for a single ship class — would pay a real, currently
unmeasured cost here, and would be the point at which a dirty-only or
per-ship-file format stops being a premature optimisation. Nothing in this
issue's own required tests reaches that scale.

**Idempotence is a state check, not a generation counter.** A completion
callback captures the `ShipKey` it was writing for; when it runs, it looks the
record up by key and checks that it is still `QUIESCING`. If a later write for
the same key already resolved it, or the record was pruned by the retention
sweep in the meantime, the completion is a silent no-op. This is what "recover
idempotently from a duplicate or out-of-order lifecycle operation" means here:
nothing about acting on a stale completion can corrupt a transition, because
`ShipLifecycleTransition`'s own constructor already refuses a non-advancing
epoch, and the state guard means the second of two completions for the same
key never reaches that constructor at all.

**Making the write genuinely asynchronous opens a real, bounded window where
a rediscovered ship refuses commands it would previously have accepted
immediately, and this is stated rather than hidden.** Before this issue,
`QUIESCING → SUSPENDED` happened synchronously in the same reconciliation
pass, so `QUIESCING` was never actually observable across a tick boundary. A
code review pass on this issue found the consequence of making it real:
`promote()` has no `QUIESCING` case — by design, `ShipLifecycleState`'s
already-accepted transition table gives `QUIESCING` exactly two legal
successors, `SUSPENDED` and `MISSING`, with no shortcut back to `ACTIVE` — so
a ship whose engine id reappears in the loaded set while its write is still
in flight stays `QUIESCING`, refusing commands with `SHIP_NOT_LOADED`, until
`drainPersistenceCompletions` on a later tick moves it to `SUSPENDED` and the
ordinary `SUSPENDED → DISCOVERED → ACTIVE` path picks it back up. The window
is bounded by how long the write actually takes: for one ~70-byte snapshot on
local storage that is normally well under a tick, but every ship that
quiesces in the same reconciliation pass enqueues its own full snapshot
rewrite on the same single writer thread, so the window grows with how many
ships quiesce simultaneously — something the qualified Valkyrien Skies
release has not been observed to do (ADR-0005 found no server-side unload
trigger at all on it) but that a future release or a different engine
behavior could. Reopening `ShipLifecycleState`'s transition table to add a
faster path is a bigger, separately-reviewable change than this issue's own
scope; coalescing redundant simultaneous writes into one is a narrower one
that remains open. Neither is implemented here.

## Decision D4 — A graceful shutdown gets one final flush; nothing else does

The enqueue-on-quiesce path only fires for a ship that has already left
`ACTIVE` — which is most ships, most of the time, but not one still `ACTIVE`
at the exact moment an operator runs `/stop`. `ServerLifecycleEvents.SERVER_STOPPING`
fires before the world closes, and `flushForShutdown` uses it to write
**every currently tracked ship's mapping**, `ACTIVE` ones included, and blocks
the server thread until that write finishes — a shutdown can afford to block
briefly on one small file write where a tick cannot.

**That final write is submitted to the same single-threaded
`persistenceWriter`, not performed on the calling thread directly**, and a
code-review pass is what caught why that matters: an ordinary
`enqueuePersistenceWrite` for a ship that quiesced moments before shutdown
could still be running when `SERVER_STOPPING` fires, and
`FileShipIdentityStore.save` writes through one fixed temporary-file path —
two writers racing on it at once could interleave their bytes before either
atomic rename runs. Submitting the shutdown write to the same executor orders
it strictly after anything already queued, which keeps the file's writer
single without an explicit lock. This is the path the live run in this record
actually exercises: the fixture ship was still `ACTIVE` when the scenario
sent `stop`, and it survived the restart because this flush ran, not because
of the async QUIESCING path, which never had a chance to run in a five-minute
scenario with one ship that never left the loaded set.

## Decision D5 — The split/merge fail-safe policy is real; nothing can trigger it yet, and that is stated rather than hidden

Issue #8's own non-goal: "do not guess unsupported split/merge ownership;
fail safely and record the unresolved policy." ADR-0002 already modelled the
mechanism this issue was expected to finish — `RECONCILING`, entered via
`LifecycleReason.IDENTITY_CHANGE_HINT`, with legal successors `ACTIVE`,
`MISSING`, `RETIRED`. What this issue adds is `VsShipAdapter.sweepStaleRecords`:
a record that has sat in `RECONCILING` for `RECONCILIATION_DEADLINE_TICKS`
(200 ticks, ten seconds) is moved to `MISSING` with
`RECONCILIATION_DEADLINE_EXPIRED` — an explicit, bounded, reviewable failure
instead of a ship stuck forever or an ownership guess nobody asked for.

**Nothing in this repository calls `transitionTo(RECONCILING, IDENTITY_CHANGE_HINT, ...)` today**, and that is not an oversight this issue is hiding. ADR-0005's
Observation O5 measured what Valkyrien Skies 2.4.11 actually does when a
ship's blocks are physically separated: "cutting the fixture in half... moves
its mass from the fixture and nothing else... no split or merge event is
emitted by the cut at all," and the engine's own connectivity graph keeps
reporting the ship exactly as it was at assembly. There is no live signal at
the engine-id level to detect a split or merge against — the structures that
would need reconciling do not present themselves as new engine ids on this
release. Voidcraft's own future connectivity/component work (Issues #9, #27,
#28) is what will eventually have enough information to call this
transition. Until then, this issue delivers the policy such a caller can rely
on without inventing the trigger such a caller does not exist to receive yet.
This is the same shape as ADR-0007's own honesty about
`shipManagingChunkAt`'s locator fix landing before a Minecraft block-update
hook existed to call it from P2 — a real capability, wired for a caller that
lands in a later issue.

## Decision D6 — `RETIRED` is genuinely terminal; a `SUSPENDED` ship gets six hours before it is presumed gone

`ShipLifecycleState.legalSuccessors()` already declares `RETIRED` as having
no legal successors — a fact this issue relies on rather than restates. The
retention-window sweep (`sweepStaleRecords`, six hours of continuous server
uptime, `RETENTION_WINDOW_TICKS`) moves a long-`SUSPENDED` record to `RETIRED`
via `RETENTION_WINDOW_EXPIRED` and then **removes it from `byEngineId` and
`byKey`** — the only place in this issue records are ever pruned from the
live maps. The next snapshot written after a prune simply does not carry that
ship any more; its `ShipKey` is never reused, because `nextKeyValue` only
ever increases, but the mapping itself is gone.

The consequence, stated rather than left implicit: if that exact engine id
were ever reused for a genuinely different structure after retirement — which
ADR-0005's evidence gives no reason to expect Valkyrien Skies ever does —
`ShipIdentityRegistry.resolve` would mint it a **new** `ShipKey`, treating it
as a new ship. That is the correct behaviour for a retired identity, not a
gap: `RETIRED` means Voidcraft has closed the account, and a structure
resurrected under the same raw number after that is a new tenant, not the
same one moving back in.

Six hours was chosen, not measured — there is no existing calibration for
"how long is a ship plausibly unvisited but not abandoned" anywhere in the
accepted record, and this issue is the first to need one. It is recorded here
as this issue's initial choice specifically so a later issue with better
data can revise it without archaeology.

## Decision D7 — A corrupt or unreadably-versioned file fails the boot loudly, and is never touched

`loadIdentitySnapshot` catches exactly `CorruptShipIdentityDataException` and
`UnsupportedSchemaVersionException` around the one `identityStore.load()`
call in `attachTo`, logs at `ERROR` with the exception and the file path, and
proceeds with `ShipIdentitySnapshot.EMPTY`. It does not delete, rename, or
overwrite the unreadable file — `load()` never writes, so the file the
operator needs to inspect is exactly the file that was there before the
server started. "Handle... missing/corrupt mappings" does not mean "make the
server unable to boot on one bad file"; every ship the mapping would have
described still exists in Valkyrien Skies' own save data and is rediscovered
under freshly minted keys, which is precisely the behaviour every boot had
before this issue existed. What changes is that the loss is loud rather than
silent.

## Gate-failure experiments

One new experiment, `identity-persistence-evidence`, added to
[`scripts/gate-failure-experiments.sh`](../../scripts/gate-failure-experiments.sh)
(now 15 total):

| Experiment | Seeded defect | Required outcome |
|---|---|---|
| 15 | The committed post-restart `identity-status` record's `ShipKey` edited to a different value | `checkIdentityPersistenceEvidence` fails with `IDENTITY_NOT_STABLE_ACROSS_RESTART` |

## What the live run found

**One real finding, and it is a caution about this record's own evidence
rather than a defect in the adapter.** The restart run resolved `ShipKey(1)`
both before and after the restart — but a single-ship fixture cannot by
itself distinguish "the persisted mapping was read and matched" from "the
in-memory counter reset to 1 and happened to mint the same value it would
have anyway", because both scenarios produce identical evidence when there is
only ever one ship. `ShipIdentityRegistryTest`'s
`resolvesPersistedEngineIdToItsStoredKey` and
`newlyMintedKeyNeverCollidesWithPersisted` are what actually prove the
resolution algorithm reuses a *stored* key and never reuses a counter value
already claimed — with a snapshot seeded at `ShipKey(9)`/counter `10` and an
unrelated engine id, where a coincidental counter reset cannot produce the
right answer. The live run's contribution is different and just as
necessary: that the file `flushForShutdown` writes into a real world save
directory, through a real `ServerLifecycleEvents.SERVER_STOPPING` hook, is
the same file `FileShipIdentityStore.load()` reads back after a real JVM exit
and restart — a construction no unit test can exercise, because none can
kill a process and start a new one against the same on-disk world.

One more thing the live run measured that is worth recording plainly: the
ship was rediscovered and reactivated by **tick 18** of the restarted
server — under a second of wall-clock time after `VsShipAdapter.attachTo`
ran. Valkyrien Skies rehydrating its own persisted ship data (ADR-0005 O2) and
this issue's registry resolving the resulting engine id back to its stored
key both happen well inside the very first reconciliation pass.

## What is still not proven

| Claim | Status |
|---|---|
| Ship identity across a same-session unload while the server keeps running | not run — ADR-0005 found no server-side trigger for this on the qualified release, the same limitation ADR-0007 recorded for the identical reason |
| Split or merge changing which `ShipKey` a structure resolves to | not run, and not runnable on the qualified release — ADR-0005 O5 found Valkyrien Skies 2.4.11 emits no split or merge event at all. See Decision D5 |
| The `RECONCILING`-deadline sweep actually firing | not run by any test, live or unit — nothing in this repository can drive a record into `RECONCILING` yet, so `sweepStaleRecords`'s `RECONCILIATION_DEADLINE_EXPIRED` branch is unexercised. It is reachable production code, not dead code: `ShipLifecycleTransition`'s own construction-time validation is what would catch it being wrong the day something does call `transitionTo(RECONCILING, ...)` |
| The six-hour retention-window sweep retiring a `SUSPENDED` ship | not run — deliberately far longer than any harness here executes |
| A corrupt or future-schema identity file recovered at a real boot | not run live — `FileShipIdentityStoreTest` and `ShipIdentityCodecTest` prove the codec and store refuse correctly in isolation; `VsShipAdapter.loadIdentitySnapshot`'s catch-log-continue path around that refusal has no live-boot proof |
| The reserved P7 admission-cursor field surviving a restart at a non-default value | not run — nothing advances the cursor yet, so every run of this harness carries it through as `0` |
| `lastTransitionReasonOf`'s diagnostic accuracy under contention or across many transitions in one tick | not run beyond what compiles and what the live run's single, uncontended ship exercised |
| A rediscovered `QUIESCING` ship being unavailable until its persistence write drains | not run, and not something the live run's single ship (which never quiesced before shutdown) could have exercised — see Decision D3. `voidcraft-adapter-vs` has no unit test suite (only the live harness proves it, matching every prior issue's adapter code), and nothing here can drive it into `QUIESCING` and rediscover it within one test run |

None of these is a hole in what this record approves. Each is either owned by
a named future issue, needs an engine behaviour the qualified Valkyrien Skies
release does not have, or needs a fixture this scenario deliberately does not
build.

## Rejected options

| Option | Reason rejected |
|---|---|
| Persist through Minecraft's `SavedData`/NBT | `voidcraft-persistence` is an inward module and cannot name `net.minecraft`; the codec would have to move into a platform module and couple to Minecraft's own save-versioning scheme instead of Voidcraft's own, for no benefit the plain-file approach does not already have |
| Write synchronously on the game thread | ADR-0003 D7 forbids it explicitly: "never performed inline (server-tick thread)" |
| Persist full lifecycle state and epoch across a restart | No `ShipHandle` survives a JVM exit regardless, so nothing can observe the absence of epoch continuity across a restart; the extra bytes and complexity would buy a guarantee with no caller |
| Auto-recover a `MISSING` ship when its engine id reappears in the loaded set | Conflates two different problems: identity persistence, and whether a `FATAL_FOR_SHIP`-quarantined incarnation should ever resurrect itself. A `MISSING` record is never evicted from `byEngineId` while Valkyrien Skies keeps reporting the id loaded, so this would resurrect the exact incarnation that was quarantined, with nothing establishing the condition that quarantined it has cleared |
| Detect split/merge from engine-id churn (an id vanishes, a new one appears in the same reconciliation pass) | Unsound as a general trigger: ordinary play constantly produces exactly this pattern (a player builds an unrelated new ship while an old one happens to unload), so the false-positive rate would be the normal case rather than the exception. No Valkyrien Skies event exists to key a real trigger on instead (ADR-0005 O5) |
| A dedicated `ShipDiagnosticsPort` on the formal Ship API | Would require every backend (the fake included) to implement it and would touch `ShipApiSurfaceTest`'s reflective invariant scan over the whole port package, for one adapter-level accessor with no consumer yet beyond this issue's own harness. `lastTransitionReasonOf` on `VsShipAdapter` itself gives the same inspection with none of that blast radius, and a formal port can be added later if a real cross-backend consumer appears |
| Rename an engine id that resurfaces after retirement back onto its old `ShipKey` | `RETIRED` is modelled as terminal with no legal successors; un-retiring one would mean either loosening that invariant (a bigger, unreviewed change) or special-casing identity resolution around a scenario ADR-0005's evidence gives no reason to expect ever occurs |

---

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build                                          # every unit test and every gate, including
                                                           # checkIdentityPersistenceEvidence
bash scripts/gate-failure-experiments.sh                  # 15/15 gates fail on a seeded defect
cd verification/issue-8-ship-identity
bash scripts/run-identity-restart.sh                      # the live restart run, about six minutes
```

| Suite | What it establishes |
|---|---|
| `ShipIdentityRecordTest`, `ShipIdentitySnapshotTest` | the persisted value types and their invariants (no duplicate key or engine id, counter always ahead of every stored key) |
| `ShipIdentityCodecTest` | round-trip encoding, checksum-detected corruption (including inside the version field itself), refusal of a newer schema version, an implausible or negative declared ship count, and the migration-chain mechanism walked against a synthetic older version; and the encoded byte sizes this record cites (70 bytes for one ship, 1,932 for fifty) |
| `FileShipIdentityStoreTest` | atomic writes (no temporary file survives a successful save), missing-file-is-empty, corrupt-file-fails-loudly-and-is-preserved, and the measured save/load time for a representative fifty-ship snapshot |
| `ShipIdentityRegistryTest` | the resolution algorithm: a persisted engine id returns its stored key without consuming the counter; a new one mints from the counter and never collides with a stored key |
| `ShipIdentityCodecFuzzTest` | Issue #8's own required "property/fuzz tests for IDs and schema validation", hand-rolled with a declared seed since no fuzzing framework is on this repository's classpath (adding one is a dependency-policy decision this issue's scope does not cover): 500 random valid snapshots round-trip exactly; 500 randomly-corrupted encodings never decode to a *different* snapshot than the one corrupted, only to the same one or a refusal; 500 entirely random byte arrays never throw anything but the two declared refusal exceptions |
| `ShipIdentityRegistryFuzzTest` | the same requirement for the resolution algorithm: across long random sequences of engine-id resolutions, the mapping is always a consistent bijection (same id → same key, no two ids share a key, the counter never repeats a minted value) whether starting empty or seeded from a random persisted snapshot |
| `IdentityPersistenceEvidenceCheckTest` | every finding the live-evidence gate can report, each made to fire, including the one this whole issue exists to be able to report — `IDENTITY_NOT_STABLE_ACROSS_RESTART`, checked over every qualifying observation in each phase rather than only the last, so a transient flicker mid-phase cannot hide behind a final value that happens to be right — and `EVIDENCE_WRITE_FAILED` if the probe ever lost part of its own evidence |

**The live run:** a real dedicated server, one real client assembling a real
ship via the ship assembler, `ShipKey(1)` before a clean `stop`, `ShipKey(1)`
again after a full restart against the same world save (rediscovered by
server tick 18), and a second client's late join afterward confirming the
identity held with it connected. Zero ticks threw across either boot, and
every `server-stopping` record reports zero evidence write failures. Full
scenario: 4 minutes 51 seconds on one four-vCPU cloud host.

## Inherited work

- **Split/merge detection itself.** This issue owns the fail-safe policy
  (Decision D5); the connectivity/component work that would ever call
  `transitionTo(RECONCILING, IDENTITY_CHANGE_HINT, ...)` belongs to Issues #9,
  #27, and #28.
- **The retention window and reconciliation deadline are unreviewed
  constants.** Six hours and ten seconds respectively (Decisions D5, D6) are
  this issue's own initial choices, stated as such rather than presented as
  calibrated. Revising them needs no architectural change, only a reviewed
  edit to two constants in `VsShipAdapter`.
- **Component and topology persistence.** ADR-0003 D7's compact-state
  budgets (96 KiB–2,560 KiB per ship class) are for the full persisted ship
  state a later issue's component registry and topology work will add
  alongside the ~70-byte identity mapping this issue persists.
- **`voidcraft-diagnostics` remains unpopulated.** Its README still says "code
  arrives with the issue that needs it." This issue's diagnostic surface
  (`lastTransitionReasonOf`) lives on `VsShipAdapter` instead, deliberately
  (see Rejected options); a future issue with a real cross-backend consumer
  may still want a formal port.
- **`ControlVersion`'s save-schema association**, which ADR-0006 assigned
  here alongside Issue #49's replication, is not wired into this schema:
  nothing in the accepted record requires it to move until stage 8's
  freshness check is enabled, and enabling that check needs Issue #49's wire
  contract to exist first, which ADR-0006 already said explicitly.

## Primary sources

- [ADR-0002: boundaries, authority, tick phases, thread ownership](0002-boundaries-authority-tick-thread-model.md)
- [ADR-0003: scale tiers, budgets, fixtures, replication contract, profiling policy](0003-scale-tiers-budgets-fixtures-replication-profiling.md)
- [ADR-0005: Valkyrien Skies runtime lifecycle and backend policy](0005-vs-runtime-lifecycle-and-backend-support-policy.md)
- [ADR-0006: the Voidcraft Ship API](0006-ship-api-coordinate-lifecycle-and-error-model.md)
- [ADR-0007: the Ship API's adapters](0007-ship-api-adapters-bridge-and-conformance.md)
- [Agent working agreement](../../AGENTS.md)
