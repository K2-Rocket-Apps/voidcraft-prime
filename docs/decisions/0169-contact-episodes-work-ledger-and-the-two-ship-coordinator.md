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
with an older ship epoch than the episode has bound is stale; a late fact of a closed pair is held off by the pair's
floor. Same frame twice, out of order, after a restart or with a stale epoch therefore changes nothing (tested by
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

### D6. Durability: per-ship shards, saved more often than the world, reconciled through the damage side

Each live episode is stored in its participant A's shard, `<world>/voidcraft/collision/ship-<key>.episodes`
(`ContactEpisodeCodec`: magic, schema version, CRC32, at most 64 episodes and 256 KiB, doubles written bit for bit),
written atomically at most once a second and at shutdown, deleted when empty. At boot every episode still holding a
`RESERVED` slice is reconciled through a `CommitProbe`: what the damage side durably recorded under that slice's
cause. A receipt settles it; no receipt returns it to pending. Because the ledger is written at least once a second
and Minecraft's chunks less often, the window that remains after a crash is the safe one: the ledger may say
*consumed* for damage the world lost (less damage, never more). Until a damage consumer exists the probe is
`NOTHING_COMMITS`, which is true in this build. A corrupt, truncated, oversized or misnamed shard is renamed
`.unreadable` and skipped; a newer schema is left byte for byte and its ship **fenced** for the boot (no episode
involving it is opened or written). Neither blocks any other ship. An unreadable `generation` leaves the server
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
pose output is proportional to open contacts, not to every body; A2 caps it at 4,096 poses a report. Nothing is
keyed by a touching block, so a Tempest's 243,709 blocks cost what their 8 anchors cost.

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

### D10. The Nullstar ledger's shape is followed, not shared (register D-16)

`NullstarLedger` (ADR-0165) is the in-repo precedent: an exact, move-only ledger (`pool + inFlight + buckets ==
budget`) with named sinks. `WorkLedger` keeps that shape (`pending`, `reserved`, `released` by reason) and does not
reuse the class, because the units differ (Nullstar counts EU; this ledger counts joules, and A7 forbids any type or
variable shared between the two), a Nullstar ledger lives for one detonation in memory while an episode survives
restart, and a slice settles two targets at once. D-16's answer ("share infra, own geometry") is B2 #649's crush front;
nothing here is crush geometry.

## Consequences

- No gameplay changes: every damage gate is off, so every pulse's work is released `GATE_OFF`, and nothing in this
  build reserves or commits. The book observes, accounts and persists only.
- B4 #651, C1 #668, C2 #669, C9 #676 and B5 #663 consume this API (`reserve`, `acknowledge`, `CommitProbe`, the
  `SLIDE` entry type) rather than inventing another contact cache. A9 #662's inspector reads `Snapshot`.
- `/voidcraftdev collision episodes [trace]` prints the book; it prints no block, cell or component of either hull.
- Live crash recovery with `kill -KILL` at named fault points is F2 #687's (the transporter's precedent, ADR-0153).
