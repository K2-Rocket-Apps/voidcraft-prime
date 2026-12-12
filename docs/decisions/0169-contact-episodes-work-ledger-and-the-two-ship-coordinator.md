# ADR-0169: Contact episodes, the joule work ledger, and the two-ship coordinator's contract

- **Status:** **Accepted**, 2026-11-21.
- **Owning request:** [Issue #647](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/647) (A4) of epic
  [#643](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/643). Depends on
  [#644](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/644) ([ADR-0166](0166-engine-contact-feasibility.md)),
  [#645](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/645) (A2's witness) and
  [#646](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/646) (A3's contact mathematics).
- **Implements:** [ADR-0161](0161-collision-epic-owner-decisions.md) D7 (register D-05, the owner's "Coordinator"):
  this record designs the coordinator's contract; C1
  [#668](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/668) builds it.
- **Plan:** [`docs/design/collision-destruction-master-plan.md`](../design/collision-destruction-master-plan.md)
  sections 5, 14 to 16 and Appendix B.1 (the state names, used verbatim).
- **Reference:** [`docs/collisions.md`](../collisions.md) ("Contact episodes and the work ledger").
- **Verification:** `ContactEpisodeBookTest`, `ContactEpisodeRestartTest`, `ContactEpisodeBookCostTest` (domain),
  `WorkLedgerTest` (model), `FileContactEpisodeStoreTest` (persistence),
  `CollisionWitnessTrackerTest.theContactEpisodeBookReadsTheTrackersWitnessAndPoses` (adapter-fake), all on every build;
  `scripts/collision-range-smoke.sh a4-ground a4-ships` on a dedicated server with the real backend.

## Context

The engine may report one sustained contact on every 60 Hz physics step while Voidcraft's game loop runs at 20 Hz.
A2 (#645) turns physics steps into witnesses and A3 (#646) turns one witness into authorized joules; neither knows
whether a witness is a new crash or the same contact seen again. Without an identity for the contact and one ledger
for its work, a ship resting against a wall can be "rammed" twenty times a second, a restart can replay a crash, and a
deferred commit can recharge work it already spent. `DamageEngine`'s per-ship request sequence and P7/P8 budgets make
one ship's commit atomic; they do not make cross-ship crash energy once-only.

## Decisions

### D1. An episode is one pair's continuous contact; a pulse is one admission of new closing work

`ContactEpisodeBook` (domain) keeps, per ordered pair (A has the smaller ship key; terrain is always B), at most one
*live* episode. A2's validated witness for a pair with no live episode opens one and admits **one impact pulse**.
Every later witness or touching contact of the pair while it has not separated continues the episode and mints
nothing: it is counted (`continuing`), never credited. Resting contact, solver correction, gravity support, sleep and
wake, a backend that repeats a contact every step, and a timescale that skips ticks therefore cannot create work. A
ship can be in several episodes at once (another ship and the ground), each with its own identity and ledger.

### D2. Separation needs positive evidence

A pair separates only when the poses A2 reports for the watched ships put every stored contact anchor more than
`SEPARATION_METRES` (0.10 m) apart along the first contact's normal on `SEPARATION_STEPS` (3) **consecutive** dimension
steps. A step with no pose (an overrun ring, a skipped tick, an unloaded body, an older epoch) neither separates nor
touches, and breaks the run. The absence of a report is never read as separation, because A2 reports nothing for a
body that is not moving. A separated pair's next validated witness opens a **new** episode with a new identity: a
genuine second crash is never deduplicated. Within an episode there is no second impact pulse; incremental work of a
contact that does not separate (pushing harder, sliding) is C9 #676's `SLIDE` entry and B8 #666's re-contact, for
which the ledger's entry type is already in the schema.

### D3. Identity is server-generated and survives restart; marks are generation-scoped

`EpisodeId` = dimension, ordered participant keys, the book's **boot generation**, that generation's episode ordinal,
the first fact's physics callback, and A's ship-local anchor cell. The generation is persisted in
`<world>/voidcraft/collision/generation` and incremented (to storage) before anything uses it, so identities never
collide across boots and a physics callback number that restarts at a new boot cannot be mistaken for an earlier one.
Every fact and pose is applied only if its `Mark(generation, callback)` is later than the episode's watermark; a fact
with an older ship epoch than the episode has bound is stale, compared only within the generation that bound it
(Voidcraft's ship epochs restart at `INITIAL` every boot, so an episode read back from an earlier boot binds this
boot's epochs at its first fact or pose); a late fact of a closed pair is held off by the pair's floor. Same frame twice, out of order, after a restart or with a stale epoch therefore changes nothing (tested by
replay and by 200 shuffled, duplicated streams that must end in identical state).

### D4. One integer joule ledger per episode, with an exact identity

`WorkLedger` holds `generated`, `pending`, `reserved`, `consumed` and `released` (by named reason) as `long` joules;
the constructor refuses any value for which `generated != pending + reserved + consumed + released`, and every
operation uses checked arithmetic and refuses rather than overflows. Work enters only through admission, at the
amount A3 authorized (floored to whole joules, toward less damage), and is **never recalculated**: not after a
deferred commit, not after rehydration. Simultaneous patches of one step are one pulse whose amount is the largest
patch's, never their sum (A3's caution; C4 #671 divides it). Release reasons: `GATE_OFF` (the target's collision gate
is off: in this build, everything), `EPISODE_CAP` (above `caps.max_joules_per_episode`), `BACKPRESSURE`
(`caps.max_pending_per_ship` or `..._server` full: refused, not queued), `REFUSED` (a protection refused the commit),
`CANCELLED`, `EXPIRED` (no planner within 1,200 ticks), `DORMANT_EXPIRED` (nonresident beyond 72,000 ticks). Each
slice records the EU it was granted and the `calibration.version` that converted it (A7 #660), so a new calibration
never rewrites a stored conversion.

### D5. P7 reserves, P8 acknowledges, nothing is assumed

`reserve(episode, toA, toB)` moves pending work into a numbered **slice** that covers both participants;
`acknowledge(Receipt)` settles that slice once with one of `COMMITTED` (with what each side consumed), `ROLLED_BACK`
(all of it back to pending) or `REFUSED` (released by name). A repeated receipt is `DUPLICATE`, one that exceeds its
reservation or names a slice never reserved is `REJECTED`, both with no change. Work is marked consumed **only** by a
receipt. A slice's cause string, `collision:<episode>:<slice>`, is what a damage request will carry as its `causeRef`.
A receipt for an episode that ended is `DUPLICATE` only while the book still remembers it (the last 64 ended) and
only for a slice it had reserved; otherwise it is `REJECTED`. Either way nothing changes. An episode whose first
witness A3 refuses stays `OBSERVED` and disarmed: it admits no pulse until the pair separates and meets again.

### D6. Durability: per-ship shards, saved more often than the world, reconciled through the damage side

Each live episode is stored in its participant A's shard, `<world>/voidcraft/collision/ship-<key>.episodes`
(`ContactEpisodeCodec`: magic, schema version, CRC32, at most 64 episodes and 256 KiB, doubles written bit for bit),
written atomically (temporary file, atomic move, then the directory forced where the platform allows) every 20
simulation ticks (once a second at full speed; slower under `timescale`) and at shutdown, and deleted when empty.
Every change to the ledger, a slice, a deferral, a separation or a state marks the shard for the next write.

At boot the book reconciles through a `CommitProbe`, which answers from the damage side's own durable cause log.
Every `RESERVED` slice the ledger saved is asked about: a receipt settles it, no receipt returns its work to pending,
and a receipt that does not fit its reservation is not believed (rolled back, `RECONCILE_REJECTED`). The probe is also
asked for every cause of the episode at or above the saved `nextSlice` (`unseen`): a slice reserved and committed
between two shard writes never reached the ledger's file, and is credited from the damage side once and its sequence
never reused. **The remaining window is the damage side's**: a commit whose cause the damage side had not made
durable when the server died, while its blocks did survive (a chunk saved on unload), would be pending again. A damage
consumer must therefore record the slice's cause durably no later than its blocks can be saved (B5 #663 and C1 #668
inherit this requirement). The other direction, a ledger that says consumed for damage the world lost, deals less,
never more. Until a damage consumer exists the probe is `NOTHING_COMMITS`, which is true in this build. A corrupt, truncated, oversized or misnamed shard is renamed
`.unreadable` and skipped; a newer schema is left byte for byte and its ship **fenced** for the boot (no episode
involving it is opened or written); an episode in another ship's shard that names a fenced ship, or comes from a
later generation than this boot's, is kept and written back unchanged with that shard (`REHYDRATE_SKIPPED`), never
dropped. Neither blocks any other ship. An unreadable `generation` leaves the server
without a contact book for the run rather than risk reusing identities.

### D7. Cancellation, residency and the match lifecycle

A participant that retires (despawn, `ship copy`'s source when deleted, a hangar recovery, a match reset) ends every
episode it is in `CANCELLED`, its pending work released `CANCELLED`; a slice already reserved stays until its receipt
or reconciliation, and is released if it did not commit. The match crash sweep's ships (the arena ledger's keys) are
`forget`-ed at boot. A nonresident participant puts the episode in `DEFERRED` (`NONRESIDENT`) with its work held,
resumed when the ship is active again (separation restarts from fresh poses); after the dormant horizon it is
cancelled with accounting. A participant seen in another dimension cancels the episode (`DIMENSION_CHANGED`).

### D8. Bounds and backpressure fail closed

At most 1,024 live episodes on the server and 16 per ship; 8 anchors, 8 entries, 16 slices (4 outstanding) and 16
transitions per episode; 4,096 pair floors; 256 trace events. A new episode beyond a cap is refused by name and no
work is created for it (the trace keeps the refusal). The book watches only participants of live episodes, so A2's
pose output is proportional to open contacts, not to every body. A2's cap of 4,096 poses a report is every body (128)
of every step (32) a drain can hold, so it never truncates a watched ship. Nothing is keyed by a touching block, so a
Tempest's 243,709 blocks cost what their 8 anchors cost.

A settled episode of a pair that never separates (a ship parked on the ground) stays live while the ship is loaded:
closing it on a timer would let the next jolt of the resting pair open a new episode and mint a pulse, which is the
failure this record exists to prevent. Such episodes cost their share of the measured per-tick time and count toward
the caps; a server with more than 1,024 ships simultaneously resting in contact refuses new episodes by name
(`REFUSED_SERVER_CAP`), dealing no damage rather than double damage. Unloading the ship (the dormant horizon) or
retiring it ends them. If a server needs more, the cap is the number to raise, with a measurement.

A failure inside the book on the server thread turns the book off for the rest of the run, logged, as an unopenable
store does; it never deals damage.

### D9. The two-ship coordinator (D-05): one coordinator, one slice, both sides or neither

The owner chose a coordinator over a saga (ADR-0161 D7). The contract this book gives C1 #668, and its proof
boundary:

1. **One reservation for both ships.** C1 reserves one slice with `toA` and `toB`. The ledger already guarantees the
   same joule cannot go to both ships (A3's `ContactWorkBudget`) and cannot be spent twice (D4, D5).
2. **Preflight both, then commit both, under one coordinator in one P8.** C1 builds both ships' damage plans (each a
   `DamageEngine` plan with its shield, power and field transactions), preflights both against their revisions, then
   commits A and B in ship-key order inside one coordinator call. Today `DamageEngine.commitResolvedPlans` already
   rolls back one ship's shield and hull-field transactions when that ship's block commit fails
   (`rollbackShieldTransactions`, `rollbackFieldTransaction`); C1 extends the same pattern across the pair: B's
   shield and field transactions are applied but not published until B's blocks commit, and A's block commit is
   undone, or B's preflight is made unable to fail after A commits, before either is published. C1 must prove which
   with a test that fails B's commit after A's. If either side fails, the coordinator acknowledges `ROLLED_BACK`; only
   when both committed does it acknowledge `COMMITTED` with both sides' consumption.
3. **What is atomic and what is not.** Atomicity is within one server thread and one P8: no other thread mutates
   either ship in between (ADR-0002's tick model), and the in-memory rollback restores both. It is **not** atomic
   against a crash between the two commits: Minecraft persists chunks independently. The recovery is D6's: at boot
   the probe asks each ship's damage side for the slice's cause and reconciles. A slice found committed on one ship
   and not the other is the one inconsistent case; C1 must record the pair's cause in each ship's damage log so the
   probe can answer per side, and settle the uncommitted side's share as `REFUSED` (released by name) rather than
   re-run it, so a restart never charges either ship twice. That is a recorded, explicit, toward-less-damage
   remainder, not a silent drop.
4. **What the coordinator may not do.** It may not submit "A, then B" as two independent requests, may not apply a
   physical impulse (Valkyrien Skies owns impulses; plan section 5.4), and may not settle a slice it did not reserve.

#### D9 as built (Issue #668, C1)

**The guarantee, in one sentence** (`ContactSliceCoordinator.GUARANTEE`, quoted verbatim by
`ContactSliceCoordinatorTest.theGuaranteeIsTheAdrSentence`):

> Every side of a collision slice is debited at most once, by the side's own committed damage, and a slice no side
> committed returns its whole share to the episode; whatever fails and whenever the server stops, a restart settles
> each journalled slice from what committed and never commits it again.

`ContactSliceCoordinator` is the one path: `reserve` (P7) reserves the slice once for both sides and writes the
journal's intent before anything is staged (a journal that cannot be written reserves nothing); `settle` (P8)
preflights every side in ship-key order through `DamageEngine.preflightContact`, which runs every check
`commitContact` would make and mutates nothing, then commits the sides that passed in ship-key order. This is point
2's second option: **B's preflight is made unable to fail after A commits**, because preflight and commit run on the
same thread in the same P8 with nothing between them. `aSecondSideThatFailsAfterTheFirstCommittedIsRefusedNotRetried`
is the required test that fails B's commit after A's: B's share is refused by name and never retried, because A's
cannot be uncommitted.

What each answer does:

| Preflight or commit | Slice |
|---|---|
| a side answers a transient fault (budget, region, sequence, topology) | whole slice `ROLLED_BACK`, every staged plan abandoned, nothing committed |
| a side is protected, cross-owner, nonresident, gone, or absent | that side's share `REFUSED` by name; the other side commits **its own share only** |
| the first side's commit fails | whole slice `ROLLED_BACK` |
| the second side's commit fails after the first committed | the second side's share `REFUSED` |

**The journal** (`FileContactSliceJournal`, `<world>/voidcraft/collision/slices/slice-<generation>-<ordinal>-<n>.journal`)
records each side's stage: `RESERVED`, `COMMITTING` (written durably *before* its commit runs), `COMMITTED` (with
what it consumed) or `REFUSED`. At boot it answers the book's `CommitProbe`: a `COMMITTED` side keeps its consumption;
a `COMMITTING` side (its commit may have run, unrecorded) or a `REFUSED` one is refused; a side still `RESERVED`
never started, so its share goes back to pending and is planned again. That last rule is what makes a crash between
the two commits converge to the uninterrupted run instead of losing B's share. An unreadable journal file is set aside
as `.unreadable` and its episode's reserved slices are refused in full. Entries are deleted once the book's saved
ledger holds their settlement. `-Dvoidcraft.collision.faultPause=after-reserve|between-commits|before-acknowledge|
before-publish` (developer flag only) blocks the server thread there for a `kill -KILL` harness.

This also closes the B4 restart gap: the ground-crash driver (#651) commits through the same coordinator, so a
ground-crash slice committed before a crash is settled from its journal, not rolled back and re-run.

Evidence, in process: every fault point at slices 0, 1 and 2, with the sides handed in A-first and B-first, converges
to the same per-ship damage and ledger as the uninterrupted run; 1,000 seeded random interleavings of dropped,
reordered and duplicated deliveries and crashes at random points end with the ships' damage equal to the ledger's
consumption and the ledger conserved. Journal cost is reported by `collision stats` (`journalBytes`, `journalFiles`,
`journalMeanMs`): one file of about 200 bytes per slice, written with `SYNC` two to four times per slice. The live
`kill -KILL` run at each fault point needs C2's two-sided crush and lands with F2 #687.

### D10. The Nullstar ledger's shape is followed, not shared (register D-16)

`NullstarLedger` (ADR-0165) is the in-repo precedent: an exact, move-only ledger (`pool + inFlight + buckets ==
budget`) with named sinks. `WorkLedger` keeps that shape (`pending`, `reserved`, `released` by reason) and does not
reuse the class, because the units differ (Nullstar counts EU; this ledger counts joules, and A7 forbids any type or
variable shared between the two), a Nullstar ledger lives for one detonation in memory while an episode survives
restart, and a slice settles two targets at once. D-16's answer ("share infra, own geometry") is B2 #649's crush front;
nothing here is crush geometry.

## Review

An independent review (a separate agent context, same model family) found one blocker and several should-fix
defects in the first version, all fixed and re-verified by tests before merge: ship epochs restart every boot, so a
rehydrated episode treated every new fact as stale and could never separate (D3); changes that moved no state
(a second slice, an expiry, a separation with work outstanding) were not written (D6); slices committed between two
writes were invisible to reconciliation (D6, `unseen`); an episode naming a fenced ship was dropped from its shard
(D6); a reconciliation receipt that did not fit left a reservation outstanding; and the snapshot was not published
safely across threads. The regression tests are in `ContactEpisodeRestartTest`.

## Consequences

- No gameplay changes: every damage gate is off, so every pulse's work is released `GATE_OFF`, and nothing in this
  build reserves or commits. The book observes, accounts and persists only.
- B4 #651, C1 #668, C2 #669, C9 #676 and B5 #663 consume this API (`reserve`, `acknowledge`, `CommitProbe`, the
  `SLIDE` entry type) rather than inventing another contact cache. A9 #662's inspector reads `Snapshot`.
- `/voidcraftdev collision episodes [trace]` prints the book; it prints no block, cell or component of either hull.
- Live crash recovery with `kill -KILL` at named fault points is F2 #687's (the transporter's precedent, ADR-0153).
