# ADR-0003: Scale tiers, tick/memory/network/save budgets, benchmark fixtures, the replication contract, and profiling policy

- **Status:** **Accepted (revision 3)** — accepted on the strength of
  [review D](../../verification/issue-3-scale-and-budgets/evidence/independent-review-d.md),
  an independent re-review of *this* revision against the frozen shipping tree,
  which returned APPROVED with zero qualifying blockers
- **Amended 2026-10-06 (D1, and two figures that follow from it):** `ref-server` is registered — the
  Dell R710 VM the repository owner will run the first public server on — and its profile row now
  states that machine's measured properties rather than the 2026-08 assumption. No tier budget
  changed; D7's declared save throughput and D5's uplink allowance follow the measured machine. Made by
  [Issue #37](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/37) at the owner's direction.
- **Decision date:** 2026-08-11
- **Owner:** [Issue #3](https://github.com/CrazyMan28/voidcraft-prime/issues/3)
- **Prerequisites:** [ADR-0001](0001-toolchain-vs-physics-baseline.md)
  ([Issue #1](https://github.com/CrazyMan28/voidcraft-prime/issues/1)),
  [ADR-0002](0002-boundaries-authority-tick-thread-model.md)
  ([Issue #2](https://github.com/CrazyMan28/voidcraft-prime/issues/2))
- **Verification harness:** [`verification/issue-3-scale-and-budgets`](../../verification/issue-3-scale-and-budgets/README.md)
- **Machine-readable form:** [`spec/voidcraft-budgets.txt`](../../verification/issue-3-scale-and-budgets/spec/voidcraft-budgets.txt)

> **Read this first.** Every number in this record is an **allocation to be
> tested**, not a measurement of Voidcraft. There is no Voidcraft
> implementation: Issue #4 creates the module layout. Nothing here has run
> against Minecraft, Valkyrien Skies, or the reference server, and this record
> does not claim it has.
>
> What Issue #3 can honestly deliver, and what it does deliver, is the
> **contract**: which fixtures exist and how they are reproduced, which budget
> each number attaches to, what counts as overload, what a profiling report must
> contain, what counts as a regression, where a budget may be asserted and where
> it may only be compared, and how the six replication streams differ. Those are
> decisions, and they are enforceable now. The numbers themselves will move when
> Issues #5, #11, #14, #24, #27, #48, and #49 measure the real thing; the format,
> the invariants, and the thresholds are what must survive.
>
> ADR-0002 was accepted after six rejected revisions, in every case because an
> independent reviewer found defects the author had not. That record's warning
> applies here without change: **treat a change to these numbers as a change that
> needs review, not as a correction that closes one.**
>
> **Revision 2** answers two concurrent independent reviews of revision 1. One
> approved it with zero qualifying blockers; the other found three, and the
> pattern ADR-0002 warned about held: the defects were in the places the author
> had *not* built a check for. A histogram that counted out-of-range samples had
> two assertions guarding it that were vacuously true, because nothing ever fed
> one. A resync buffer sized at exactly its baseline's tick count would have
> restarted for ever. A `p50` target the acceptance criterion names existed
> nowhere. And the archived evidence described a harness revision that no longer
> existed. Every one of those is now a rule, a witness, or both.
>
> **Revision 3** answers review C, a focused re-review of those fixes — and the
> pattern held a second time. Review C confirmed six of the seven fixes by
> mutation, and found that the seventh had reintroduced the very defect class it
> was closing: the absolute-budget check extended to cover eleven more fields was
> correct code that **no scenario exercised**, so deleting all eleven left the
> suite passing. That is the same shape as the histogram blocker it was written
> alongside. Revision 3 gives every one of the fourteen budgets its own witness,
> plus an at-budget case proving the check is a ceiling rather than an assertion
> that always fails. **Three rounds, three times a reviewer found what the author
> did not.** Do not read that as a finished process; read it as the reason the
> process exists.

## Context

ADR-0002 fixed where budgets attach and the vocabulary they use, and named the
work it left to this issue explicitly: every phase has a budget id and a declared
over-budget policy, every queue a capacity and an overflow policy, every
asynchronous job a size and wall bound, every collection a machine-checkable
maximum. It set none of the numbers.

`docs/PERFORMANCE_TARGETS.md` carried provisional tiers and a draft tick
allocation. Those were useful as a starting point and are superseded here. Two of
them were also wrong in ways worth recording: the tier table had a missing cell,
so the capital tier's concurrent-ship count was silently absent, and the tick
allocation was expressed against work classes rather than against ADR-0002's
phase ids, so no later issue could have asserted against it.

"Mega-scale" is not actionable until ship sizes, active-system workloads,
reference hardware, tick headroom, bandwidth, save behaviour, and regression
thresholds are measurable. This record makes them measurable.

Like ADR-0001 and ADR-0002, this record labels **facts**, **measurements**,
**inferences**, and **policies**.

| Kind | What it means here |
|---|---|
| **Fact** | Established by ADR-0001 or ADR-0002, or by a published upstream constraint |
| **Measurement** | Produced by the archived harness run on the named host |
| **Inference** | Derived arithmetic over facts and measurements |
| **Policy** | A decision this record makes, which evidence may later overturn |

## Scope

**Approved here:** reference hardware profiles and what may be asserted on each;
the S/L/M/Fleet tiers and their component, compartment, entity, observer and
active-system counts; per-phase and per-tier tick budgets; allocation, retained
heap and GC budgets; queue capacities and journal retention; per-observer network
budgets, late-join snapshot size and time, and resync behaviour; the six-class
replication contract; save, load, migration and soak budgets; the canonical
fixtures and their workload scripts; the benchmark result format; the correctness
checksum rule; regression thresholds; artifact retention; and the CI and manual
cadence.

**Deliberately not approved here:** gameplay, network packet formats, topology
algorithms, module build files, or any claim that Voidcraft meets a budget. Also
not approved: absolute results on any host other than `ref-server`, because none
have been produced.

---

## Decision D1 — Reference hardware, and what may be asserted on it

**Policy.** Five hardware profiles are declared. **Exactly one may assert that a
tier budget was met.**

| Profile | Role | Key properties | May assert an absolute budget |
|---|---|---|---|
| `ref-server` | reference dedicated server: the R710 VM `Voidcraft` (registered 2026-10-06) | 8 vCPU, Xeon X5690 at 3.47 GHz base, 32 GiB RAM, 12 GiB heap, virtual spinning disk at 28 MiB/s sustained durable write (23–35 ms per synchronous 4 KiB write), 1,000 Mbit/s uplink, Ubuntu 24.04 LTS, OpenJDK 17, view distance 10, simulation distance 8, `sync-chunk-writes=false` | **yes** |
| `ref-client` | reference client | 6 cores, 16 GiB RAM, 8 GiB VRAM, 4 GiB heap, 25/5 Mbit/s, 60 ms RTT, render distance 12 | no |
| `constrained-client` | the client the network budgets must not exclude | 4 cores, 8 GiB RAM, 5/1 Mbit/s, 150 ms RTT, render distance 8 | no |
| `ci-shared` | the Phase 0 self-hosted runner pool | 6 vCPU, 40 GiB, **shared with other repositories** | no |
| `harness-host-a` | the machine this record's harness ran on | 4 vCPU KVM guest, 31 GiB | no |

**This is enforced, not requested.** The specification checker refuses a CI
schedule that claims an absolute tier result on a host whose profile says
otherwise (`CADENCE_ABSOLUTE_ON_NON_REFERENCE`), and the report validator refuses
a benchmark report that does the same. A run on `ci-shared` or `harness-host-a`
may detect a **change against its own recorded baseline** and nothing else.

**Why a shared runner cannot assert a budget.** `docs/RUNNERS.md` records that
both Voidcraft listeners share one 6-vCPU Proxmox guest with other repositories,
under a single concurrency group. Contention on that host is real and
unmeasured. A tier budget asserted there would be a coin toss reported as a gate.

**`ref-server` is registered (2026-10-06).** The repository owner chose the Dell R710 they will run
the first public server on until the project can afford better hardware, so the reference is the
machine players will actually meet rather than an aspirational one. Measured on it, host otherwise
idle ([`host-measurements.txt`](../../verification/issue-37-space-architecture/live/r710-run8/host-measurements.txt)): `lscpu` reports 8 vCPU of a Xeon X5690 at 3.47 GHz; `dd` writes 2 GiB at 29.3 MB/s with
`conv=fdatasync`, reads it back at 208 MB/s, and a synchronous 4 KiB write (`oflag=dsync`) takes
23–35 ms; the LAN moved at least 459 Mbit/s each way through ssh. The 1,000 Mbit/s uplink is the
owner's stated symmetric plan, not a measurement. Three properties differ from the 2026-08 assumption
and are stated rather than rounded away:

- **The disk is a spinning one, about eighteen times slower to write than the NVMe assumed.** That is
  why `sync-chunk-writes=false` is part of the profile: with Minecraft's default, building a ship froze
  the server 20–38 s whenever players were online
  ([evidence](../../verification/issue-37-space-architecture/live/r710-build-stall.md)). D7's
  declared save throughput is lowered from 100 MiB/s to the 28 MiB/s measured here, and every tier's
  state still fits its write window at it (the tightest, S's 384 KiB in 250 ms, needs 1.5 MiB/s);
  the save budgets themselves are not yet measured on this host.
- **The uplink is four times the 250 Mbit/s assumed**, so D5's aggregate-egress check has more room,
  not less.
- **The host is shared** with the project's CI runner VMs (`docs/RUNNERS.md`). A run that asserts an
  absolute budget must be taken with the runners idle, and the report must say so; a run under CI load
  is not a reference measurement.

First measurements on it are in
[`verification/issue-37-space-architecture/`](../../verification/issue-37-space-architecture/README.md#live-run-on-the-r710-reference-server).
No scheduled `ref-server` job exists yet, so the phase-gate and release rows are runnable but not
running (#234).

**JVM flags** for `ref-server` runs are part of the report, not part of this
record's numbers: the report schema requires the exact flag string, so a budget
comparison across different flags is visible rather than assumed away.

---

## Decision D2 — Scale tiers

**Policy.** Four tiers. Ship classes are declared once and composed into tiers,
so a fleet is a real mix rather than a separate invented ship.

| Ship class | Authored blocks | Components | Compartments | Entities | Active system instances |
|---|---:|---:|---:|---:|---:|
| `ship-patrol` | 25,000 | 150 | 30 | 8 | 24 |
| `ship-capital` | 250,000 | 1,500 | 300 | 40 | 120 |
| `ship-mega` | 1,000,000 | 6,000 | 1,200 | 120 | 400 |

<!-- generated:tier-totals -->
| Tier | Ship mix | Active ships | Observers | Total components | Total compartments | Total entities | Total blocks | Total active systems |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| `tier-s-patrol` | 4 × patrol | 4 | 8 | 600 | 120 | 32 | 100,000 | 96 |
| `tier-l-capital` | 2 × capital, 4 × patrol | 6 | 32 | 3,600 | 720 | 112 | 600,000 | 336 |
| `tier-m-mega` | 1 × mega, 2 × capital, 4 × patrol | 7 | 48 | 9,600 | 1,920 | 232 | 1,600,000 | 736 |
| `tier-fleet` | 4 × capital, 12 × patrol | 16 | 64 | 7,800 | 1,560 | 256 | 1,300,000 | 768 |
<!-- /generated:tier-totals -->

**Entities carry no budget in this record, and that is deliberate rather than an
oversight.** They are declared because the Issue #3 scope names entity counts and
because Issue #30 (decompression forces on entities and items) and Issue #45 (NPC
task planning and moving-ship pathfinding) need a number to size their budgets
against. Those issues own the budgets; this record owns the count.

The totals above are derived from the ship mix, and every one of them is checked
against the machine-readable specification by the `doc-consistency` scenario.
That rule exists because the first draft of this table restated the capital and
mega tiers' block counts by hand as 604,000 and 1,604,000 when the mix gives
600,000 and 1,600,000. The fixture was right and only the prose was wrong, which
is exactly how a budget record rots.

**"Active system instances" is a defined count, not a vibe.** It is the number of
subsystem aggregates a solve phase may visit for a ship in one tick, and each
ship class declares the breakdown: power networks, shield quadrants, thruster
groups, weapon mounts, life-support units, sensor arrays, reactors, coolant
loops, and bulkhead controllers. The checker requires the breakdown to sum to the
declared total, so the headline number cannot drift away from what it is made of.

**Purpose of each tier.**

- **S — Patrol** is the development and per-pull-request tier. It must stay cheap
  enough to run on every change.
- **L — Capital** is the **primary multiplayer gate**. A capital engagement with
  a supporting patrol screen is the target experience, and the budgets are sized
  for it.
- **M — Mega** is a stress and architecture-validation tier. It is explicitly
  **not** a promise that a mega ship runs on arbitrary hardware. It exists to
  prove that nothing in the design is proportional to the wrong quantity.
- **Fleet** is the interest-management, AI, and network-scaling tier: many ships
  and many observers rather than one enormous ship.

**Blocks are listed and budgeted against nothing.** No budget below is
proportional to the authored block count. That is the point of listing it
separately, and the harness measures it rather than asserting it: the same
fixture at sixteen times the block count produces identical measured work,
identical solver work, and identical replication work.

---

## Decision D3 — Tick budgets

**Fact (ADR-0002 D2).** Eleven phases, in order, once per server tick, each with
a budget id and a declared over-budget policy.

**Policy.** Voidcraft's total server-thread p95 budget **may never exceed half of
the nominal 50 ms tick**, at any tier. The remaining half is Minecraft,
Valkyrien Skies, other mods, I/O, and operating-system variance. This is the
executable form of the issue's non-goal, and the checker enforces it
(`TIER_SHARE_EXCEEDED`), along with a minimum absolute reserve of 25 ms
(`TIER_RESERVE_TOO_SMALL`).

<!-- generated:phase-budgets -->
| Budget id | Phase | Policy | S | L | M | Fleet |
|---|---|---|---:|---:|---:|---:|
| `voidcraft.tick.p0` | `RECONCILE_LIFECYCLE` | DEFER | 0.20 | 0.50 | 0.80 | 0.80 |
| `voidcraft.tick.p1` | `INGEST_PHYSICS_RESULTS` | BOUNDED_INPUT | 0.15 | 0.40 | 0.60 | 0.70 |
| `voidcraft.tick.p2` | `APPLY_STRUCTURE_EVENTS` | DEFER | 0.30 | 0.90 | 1.30 | 1.10 |
| `voidcraft.tick.p3` | `INGEST_COMMANDS` | DEFER, then SHED | 0.30 | 0.90 | 1.20 | 1.40 |
| `voidcraft.tick.p4` | `PUBLISH_TOPOLOGY` | DEFER | 0.50 | 1.80 | 2.60 | 2.20 |
| `voidcraft.tick.p5` | `SOLVE_POWER` | DEGRADE | 0.80 | 2.60 | 3.60 | 3.00 |
| `voidcraft.tick.p6` | `SOLVE_SYSTEMS` | DEGRADE | 1.20 | 3.60 | 5.20 | 4.20 |
| `voidcraft.tick.p7` | `RESOLVE_INTERACTIONS` | DEFER | 0.70 | 2.00 | 2.60 | 2.40 |
| `voidcraft.tick.p8` | `COMMIT` | DEFER | 0.70 | 2.00 | 2.80 | 2.20 |
| `voidcraft.tick.p9` | `DERIVE_REPLICATION` | DEGRADE | 0.85 | 2.60 | 3.40 | 3.00 |
| `voidcraft.tick.p10` | `PERSIST_AND_PUBLISH` | DEFER | 0.30 | 0.70 | 0.90 | 1.00 |
| Voidcraft total, p50 | | | 3.00 | 9.00 | 12.50 | 11.00 |
| **Voidcraft total, p95** | | | **6.00** | **18.00** | **25.00** | **22.00** |
| Voidcraft total, p99 | | | 12.00 | 30.00 | 40.00 | 35.00 |
| Share of the 50 ms tick | | | 12% | 36% | **50%** | 44% |
<!-- /generated:phase-budgets -->

Whole-server tick targets, every tier: **p50 ≤ 40 ms, p95 ≤ 50 ms, p99 ≤ 75 ms**
(the S tier's own server p50 target is tighter still, at 30 ms, and the fleet
tier's is 38 ms).

**A p50 target is not decoration.** A tier whose median already sits close to its
p95 has no headroom left for the ordinary variance a real server has, and the
acceptance criterion names p50 alongside p95 and p99. The checker enforces
p50 < p95 < p99 on both the Voidcraft and whole-server figures and refuses a
Voidcraft percentile above its server counterpart, and `tick-p50` carries its own
regression threshold.

All figures are milliseconds. The per-phase budgets sum exactly to the declared
total, which the checker verifies (`TIER_SUM_MISMATCH`) and a scenario recomputes
independently rather than trusting the checker.

**`BOUNDED_INPUT` is not a fourth over-budget policy.** ADR-0002's D2 table
declares P1's bound as the result ring's capacity rather than one of
DEFER/SHED/DEGRADE. This record names that existing declared value so the table
can be machine-checked. P1 cannot exceed its budget by construction, because its
only input is the bounded ring; its number is a ceiling check.

**The mega tier sits exactly on the ceiling.** 25.00 ms is 50% of the tick, the
maximum this record permits. That is deliberate: the mega tier is where the
architecture is stressed, and it has no headroom left to give. If measurement
shows the mega tier needs more, the answer is a smaller mega tier or a faster
implementation, not a larger share.

**Inference — the reserve is an assumption, and it is the largest one here.**
Nobody has measured what Minecraft 1.20.1 plus Valkyrien Skies 2.4.11 costs per
tick at these ship sizes. The 25 ms minimum reserve is a policy chosen to leave
room, not a measurement. **Issue #5 owns measuring it**, and if the reserve turns
out to be insufficient every number in this table shrinks.

### Atomic mutation plans

**Policy.** Per tier, a per-tick commit budget in mutation units and a maximum
single plan:

<!-- generated:tier-budgets -->
| Tier | Commit units per tick | Maximum single plan |
|---|---:|---:|
| S-Patrol | 64 | 96 |
| L-Capital | 192 | 384 |
| M-Mega | 320 | 640 |
| Fleet | 256 | 512 |
<!-- /generated:tier-budgets -->

The maximum plan is deliberately **larger** than a tick's budget. ADR-0002's
forward-progress guarantee admits the first plan of a tick even when it alone
exceeds the budget; a specification in which no plan could ever exceed the budget
would make that guarantee unreachable and untestable. The checker refuses the
inverted ordering (`MUTATION_BUDGET_ORDER`).

### Idle cost

**Policy.** An idle ship — loaded, unchanged, with no queued commands, no pending
interactions and no changed observers — costs at most **15 µs per tick** (20 µs
at the mega tier), performs **zero** solves, and produces **zero** replication
payloads. A bounded cadence refresh runs every **100 ticks**.

The checker requires the declared idle cost of a full fleet to fit inside that
tier's P0 lifecycle budget (`IDLE_COST_EXCEEDS_PHASE_BUDGET`); at the fleet tier
that is 0.240 ms against 0.800 ms. A scenario runs an idle fleet for a thousand
ticks and asserts zero solves outside the cadence refresh, zero payloads, and
every observer skipped by a set lookup.

---

## Decision D4 — Memory, queues, and journal retention

**Policy — allocation and heap.**

<!-- generated:tier-budgets -->
| Tier | Allocation per tick | Allocation rate | Retained Voidcraft heap | GC p99 pause | GC max pause | GC overhead |
|---|---:|---:|---:|---:|---:|---:|
| S-Patrol | 400 KiB | 8,000 KiB/s | 64 MiB | 25 ms | 150 ms | 5% |
| L-Capital | 2,048 KiB | 40,960 KiB/s | 384 MiB | 25 ms | 150 ms | 5% |
| M-Mega | 4,800 KiB | 96,000 KiB/s | 1,280 MiB | 35 ms | 200 ms | 5% |
| Fleet | 4,000 KiB | 80,000 KiB/s | 1,024 MiB | 35 ms | 200 ms | 5% |
<!-- /generated:tier-budgets -->

The rate must equal the per-tick figure times 20 (`ALLOC_RATE_INCONSISTENT`), and
retained heap may not exceed 25% of the reference server's 12 GiB heap
(`RETAINED_HEAP_EXCEEDS_SHARE`). At the mega tier, 1,280 MiB across 9,600
components is roughly 136 KiB per component including its share of every derived
index, graph, journal and projection.

**Policy — queues.** Eighteen queues, each with a scope, an ADR-0002 overflow
policy, and a per-tier capacity. Three of them are not free numbers:

- the **acknowledgement channel** is sized by ADR-0002's C1 formula,
  `desired + validationBudget + 2 × (desired + action)`, and the checker
  recomputes it (`ACK_CAPACITY_FORMULA`): 120 / 184 / 248 / 312 by tier;
- the **topology completion queue** must hold every pending and running job, so
  it is `pending + workers` by construction (`COMPLETION_CAPACITY_TOO_SMALL`):
  65 / 258 / 771 / 515;
- the **resync buffer** must equal the declared policy value of 256
  (`RESYNC_BUFFER_CAPACITY_MISMATCH`).

**Policy — asynchronous topology jobs.**

| Tier | Workers | Job wall bound | Max input | Max output | Dirty regions examined per tick |
|---|---:|---:|---:|---:|---:|
| S | 1 | 4 ms | 8,192 | 4,096 | 32 |
| L | 2 | 8 ms | 65,536 | 16,384 | 96 |
| M | 3 | 12 ms | 262,144 | 65,536 | 192 |
| Fleet | 3 | 8 ms | 65,536 | 16,384 | 160 |

Worker concurrency may not exceed the reference server's cores minus four
reserved (`WORKER_CONCURRENCY_EXCEEDS_HARDWARE`), and no job may declare a wall
bound above 250 ms (`JOB_WALL_EXCEEDS_CEILING`).

**Policy — journal retention.** ADR-0002 D6's five bounds, per tier:

| Tier | Per-ship detail ring | Per-ship aggregate table | Global detail cap | Global aggregate cap | Per-tick append |
|---|---:|---:|---:|---:|---:|
| S | 256 | 128 | 768 | 384 | 128 |
| L | 512 | 256 | 2,048 | 1,024 | 384 |
| M | 1,024 | 512 | 4,096 | 2,048 | 768 |
| Fleet | 512 | 256 | 4,096 | 2,048 | 512 |

**A global cap that a per-ship sum can never reach is not a cap**, so the checker
requires the global caps to be strictly below the per-ship bound times the tier's
ship count (`JOURNAL_GLOBAL_CAP_NOT_BINDING`). ADR-0002 added the global caps
precisely because a per-ship table multiplied by ship count is not a bound;
declaring them large enough to never bind would have quietly undone that.

---

## Decision D5 — Network budgets, late join, and resync

**Policy — per observer, Voidcraft traffic only.** Vanilla Minecraft and
Valkyrien Skies traffic is additional and is not budgeted here.

<!-- generated:tier-budgets -->
| Tier | Mean | p95 | Burst multiple | Hard per-tick ceiling | Interest-set maximum |
|---|---:|---:|---:|---:|---:|
| S-Patrol | 8 KiB/s | 24 KiB/s | 3 | 16 KiB | 256 |
| L-Capital | 24 KiB/s | 64 KiB/s | 3 | 16 KiB | 1,024 |
| M-Mega | 40 KiB/s | 96 KiB/s | 3 | 20 KiB | 2,048 |
| Fleet | 48 KiB/s | 128 KiB/s | 3 | 24 KiB | 2,048 |
<!-- /generated:tier-budgets -->

Three arithmetic checks make these more than aspirations. A tier's burst rate may
not exceed its own hard per-tick ceiling times 20
(`BURST_EXCEEDS_TICK_CEILING`). Aggregate egress — observers times p95 — may not
exceed half the reference server's uplink
(`AGGREGATE_EGRESS_EXCEEDS_UPLINK`); at the fleet tier that is 8,192 KiB/s
against an allowance of 61,035 KiB/s at the registered R710's 1,000 Mbit/s (it
was 15,258 KiB/s at the 250 Mbit/s assumed before D1's amendment).

**Policy — late join and resync.** A baseline transfer is chunked at **8 KiB per
chunk, one chunk per observer per tick**, with at most **four concurrent
transfers**.

<!-- generated:tier-budgets -->
| Tier | Baseline size | Declared completion |
|---|---:|---:|
| S-Patrol | 128 KiB | 2 s |
| L-Capital | 768 KiB | 6 s |
| M-Mega | 2,048 KiB | 15 s |
| Fleet | 1,536 KiB | 10 s |
<!-- /generated:tier-budgets -->

At 8 KiB per tick those baselines actually need 0.80 s, 4.80 s, 12.80 s and
9.60 s. The checker recomputes the feasibility (`SNAPSHOT_TIME_INFEASIBLE`) and,
more importantly, checks the transfer against the **constrained client**, not the
reference one: baseline plus steady traffic may not exceed half of a 5 Mbit/s
downlink (`SNAPSHOT_RATE_EXCEEDS_LINK`). A late join that only works on a fast
connection is a late join that excludes players.

**A burst is not guaranteed on the constrained profile.** The fleet tier's burst
allowance alone — 3 × 128 KiB/s — exceeds that client's half-link budget. Steady
traffic and late join are budgeted to fit it; a sustained combat burst is not,
and a constrained client may see presentation-class traffic dropped during one.
That is what the `high-rate-presentation` class's `DROP_OLDEST` policy is for,
and it is stated here rather than discovered later.

**Policy — resync.** The delta buffer holds **512** entries and refuses rather
than grows; an overflow **abandons and restarts the baseline**. Replay is bounded
at 64 deltas per tick, and the observer stays in the replaying state until its
buffer has fully drained, so an older buffered delta can never overwrite a newer
live one. A baseline may not be restarted for the same observer more often than
once per **10 seconds**. In a soak, more than **two resyncs per observer per
hour** is a defect, not a tuning knob.

**The buffer must outlast the baseline it is buffering behind, and that is a
rule.** The mega tier's baseline is 2,048 KiB ÷ 8 KiB per tick = **256 ticks**. A
256-entry buffer would overflow at exactly the completion boundary and restart
for ever — a livelock wearing backpressure's name, which is why the capacity is
512 and the checker requires `capacity ≥ baselineTicks × 1.5`
(`RESYNC_BUFFER_MARGIN_TOO_SMALL`). At the approved capacities the harness
measures zero restarts on the longest baseline; with the buffer deliberately
shrunk to 8, it measures the restart path running and being rate limited by the
10-second minimum.

**A delta derived while an observer is waiting out a restart interval is
dropped, not buffered, and that is deliberate.** After an abandoned baseline
there is nothing for a delta to be buffered *behind*: the replacement baseline
has not started, and when it does it supersedes everything older than itself.
Buffering during the wait would fill the buffer and trigger another restart on
the next tick, which is the thrash the interval exists to stop. This is not the
failure ADR-0002 D6 forbids — the observer is already flagged for resync and is
receiving a complete new baseline, which is precisely the remedy D6 prescribes
for an undeliverable causal event. What D6 forbids is an observer left believing
nothing happened, and a resyncing observer believes nothing of the sort.

**That argument rests on a requirement, so the requirement is stated rather than
assumed: the replacement baseline must be captured no earlier than the moment the
abandoned transfer was given up.** A baseline snapshotted before the dropped
deltas were derived would not supersede them, and dropping them would then be
real state loss wearing this paragraph's reasoning as cover. This instrument
cannot test that — it models transfer timing, not snapshot capture — so it is an
obligation on the implementation, and **Issue #49 owns proving it** alongside the
transfer timeout it already inherits.

**A transfer slot is not held for ever.** Four concurrent baseline transfers is a
hard cap, so four stalled or malicious clients holding slots would deny every
later late join. A transfer that makes no progress within
**`snapshot-transfer-timeout-s` = 60 s** releases its slot, and the checker
requires that window to be long enough that a healthy transfer of the largest
baseline cannot be killed by it (`SNAPSHOT_TIMEOUT_TOO_SHORT`). Enforcing the
timeout against a real client belongs to Issue #49; this record fixes the number
and the constraint it must satisfy.

---

## Decision D6 — The replication contract

**Policy.** Six stream classes, matching ADR-0002 D6's six per-observer queues.
Each declares reliability, ordering, an overflow policy, its share of the
per-observer byte budget, and where its entitlement comes from.

| Class | Reliability | Ordering | Overflow | Byte share | Entitlement |
|---|---|---|---|---:|---|
| `lifecycle-snapshot` | reliable | versioned, chunked | **REJECT_NEW** | 10% | membership + spatial |
| `durable-delta` | reliable | per aggregate | COALESCE | 30% | role + membership |
| `high-rate-presentation` | unreliable | timestamped | DROP_OLDEST | 35% | spatial |
| `causal-event` | reliable | scoped sequence | **REJECT_NEW** | 10% | membership + spatial + severity |
| `topology-summary` | reliable | per aggregate | COALESCE | 10% | role |
| `sensor-knowledge` | reliable | per observer | COALESCE | 5% | **per-observer projection** |

The shares sum to 100 (`STREAM_SHARE_SUM_MISMATCH`). The class set must be
exactly these six (`STREAM_CLASS_SET_MISMATCH`). Each class's per-observer queue
must carry the same overflow policy as the class itself
(`STREAM_QUEUE_POLICY_MISMATCH`) — a table that says "reliable" beside a queue
that drops is worse than no table.

**Two classes may neither coalesce nor drop.** A lifecycle snapshot and a causal
event that cannot be delivered flag the observer for **resync** rather than
leaving it believing nothing happened (`STREAM_LOSSLESS_POLICY_VIOLATION`). This
is ADR-0002 D6's rule; ADR-0003 gives it a capacity and a byte share.

**Sensor knowledge is entitlement-bound at the specification level.** Its
entitlement is declared as `observer-projection` and the checker refuses any
other value (`SENSOR_ENTITLEMENT_NOT_PROJECTION`). Serialisation consumes the
projection, never the truth object; Issue #34 owns the projection itself.

**UI query and response is not a stream class.** It is a request/response channel
with its own bounded queue, kept out of the six so that "six classes" means six.

The slow-client scenario drives all three policies separately by producing the
classes at their different natural rates — transforms whenever the ship is
active, durable deltas when a command applied or a plan committed, causal events
only on commit, topology summaries only on republication, sensor knowledge on its
scan cadence, lifecycle snapshots only on subscription — and asserts that a
degraded client changes **no authoritative outcome anywhere in the run**,
compared by a digest over every authoritative counter.

---

## Decision D7 — Save, load, migration, and soak

**Policy — save.** Compact domain state per ship class, and per-tier enqueue and
write budgets. Persistence is enqueued in P10 and never performed inline.

| Ship class | Compact state | Index build (`DISCOVERED` → `ACTIVE`) |
|---|---:|---:|
| `ship-patrol` | 96 KiB | 40 ms |
| `ship-capital` | 768 KiB | 250 ms |
| `ship-mega` | 2,560 KiB | 900 ms |

| Tier | Total state | Enqueue p95 (server thread) | Asynchronous write | Migration |
|---|---:|---:|---:|---:|
| S | 384 KiB | 0.3 ms | 250 ms | ≤ 2× load |
| L | 1,920 KiB | 0.5 ms | 1,500 ms | ≤ 2× load |
| M | 4,480 KiB | 0.7 ms | 5,000 ms | ≤ 2× load |
| Fleet | 4,224 KiB | 0.6 ms | 4,000 ms | ≤ 2× load |

The checker verifies each tier's total state is writable inside its declared
window at the declared 28 MiB/s effective throughput — `ref-server`'s measured durable write rate
since 2026-10-06, 100 MiB/s before — (`SAVE_WRITE_INFEASIBLE`),
and that a ship class with more components does not declare a smaller state or a
faster index build than a smaller one (`INDEX_BUILD_NOT_MONOTONIC`).

**Policy — soak.**

| Tier | CI soak | Phase-gate soak | Release soak | Retained-heap drift | p99 drift | Resyncs per observer-hour |
|---|---:|---:|---:|---:|---:|---:|
| S | 2 min | 1 h | 4 h | ≤ 3% | ≤ 10% | ≤ 2 |
| L | 20 min | 4 h | 24 h | ≤ 3% | ≤ 10% | ≤ 2 |
| M | — | 4 h | 12 h | ≤ 3% | ≤ 12% | ≤ 2 |
| Fleet | — | 4 h | 24 h | ≤ 3% | ≤ 12% | ≤ 2 |

Drift is measured between the first and last hour of the run. A soak also
requires `droppedFacts` to be zero throughout and every queue high-water mark to
be stable, not merely bounded.

---

## Decision D8 — Fixtures and workloads

**Policy.** A fixture is generated deterministically from the specification
digest, the fixture revision, the tier, the workload, and a declared seed. All
five are recorded in the fixture body and in every profiling report. Fixture
format revision **1.0.0**.

A fixture describes **active state**: components with ship-local positions,
kinds and compartments; compartments with volume, doors, seal edges and
neighbour counts; a conduit graph with capacities and bounded alternate routes;
observers with roles, positions and interest sizes; per-system-kind solve
cadences; and the six pathological features the issue's scope names — long
conduit loops, bridge-heavy graphs, checkerboard seal patches, split/merge
candidates, dense component clusters, and door clusters.

**A fixture does not enumerate blocks.** Enumerating 1.6 million of them would
make fixture generation itself proportional to block count — the exact shape of
work this record exists to forbid — and no budget is proportional to it.

**Policy — canonical workloads.** Rates are per thousand ticks per active ship,
except the command rate, which is per observer per second. The final column is a
claim this record makes and the harness checks.

| Workload | Declared length | Damage | Commands | Structure edits | Observer churn | Budgets absorb it |
|---|---:|---:|---:|---:|---:|---|
| `normal-operation` | 24,000 ticks | 0 | 2.0 | 20 | 0 | yes |
| `combat` | 24,000 ticks | 400 | 8.0 | 200 | 0 | yes |
| `damage-burst` | 2,000 ticks | 2,000 | 4.0 | 4,000 | 0 | **no — stress fixture** |
| `pathological-topology` | 6,000 ticks | 100 | 1.0 | 2,000 | 0 | **no — stress fixture** |
| `late-join` | 4,000 ticks | 200 | 4.0 | 200 | 100 | yes |
| `soak` | 288,000 ticks | 200 | 3.0 | 400 | 20 | yes |

**Which fixtures a budget is meant to absorb is a decision, so it is written
down.** For an absorbed fixture the harness asserts zero returned topology
obligations, zero refused structure events and zero refused interactions at
**every** tier. For a stress fixture it asserts the opposite: that backpressure
really occurs, and that it is bounded and reported.

**Expected correctness output.** Every fixture carries a SHA-256 digest over its
canonical body, and every benchmark run carries a correctness checksum over its
authoritative counters. Both are archived. A regression comparison against a
different fixture digest is refused rather than reported as a percentage.

---

## Decision D9 — Profiling reports, regressions, cadence, and retention

**Policy — the report schema.** A profiling report carries **53 required
fields**: host profile, OS, kernel, JDK, JVM flags, Minecraft/Fabric/VS/Voidcraft
versions, commit SHA, tier, workload, fixture id, revision, checksum and seed,
warm-up and measured tick counts, profiler, raw and baseline artifacts, the five
tick statistics, allocation and its named source, retained heap, three GC
figures, queue high-water/coalesced/dropped/rejected, deferred work, returned
obligations, degradation events, physics rejections, dropped journal facts,
per-observer bandwidth and packets, snapshot size and time, resync count, save
size and enqueue time, load time, the correctness checksum, and the assertion
mode. A report missing or blanking any of them is **refused**, and the harness
proves each is individually load-bearing by removing every one in turn.

`assertion-mode` is `absolute`, `relative`, or `instrument`. `unmeasured` is a
reserved value: a report claiming `absolute` or `relative` may not carry it
anywhere, an `absolute` report must name the reference host, and a `relative`
report must name the baseline it is relative to.

**Policy — regression thresholds.**

| Metric | Threshold | On breach |
|---|---:|---|
| tick p95 | 8% | fail the gate |
| tick p99 | 12% | fail the gate |
| allocation per tick | 10% | fail the gate |
| retained heap | 10% | fail the gate |
| per-observer mean bandwidth | 10% | fail the gate |
| save bytes | 10% | fail the gate |
| snapshot bytes | 10% | fail the gate |
| **correctness checksum** | **0%** | **fail as a correctness change** |
| approved absolute budget | 0% | fail the gate |

For the timing metrics the effective threshold is the larger of the approved
percentage and the baseline's own measured run-to-run variation times **2.0**,
over at least **3** repeat runs. A noisy host cannot manufacture a regression;
a quiet one still catches a small real drift.

**Any change to the correctness checksum fails, however favourable the
timings.** The specification checker refuses a non-zero tolerance on it
(`CORRECTNESS_THRESHOLD_NONZERO`), and the gate scenario proves a run that is 30%
faster but changes authoritative outcomes is rejected as a correctness change
rather than celebrated.

**Policy — cadence and retention.**

| Trigger | Tier | Warm-up | Measured | Host | Asserts | Artifacts kept |
|---|---|---:|---:|---|---|---|
| pull request | S | 400 | 2,000 | `ci-shared` | relative only | 14 days |
| nightly | L | 600 | 24,000 | `ci-shared` | relative only | 90 days |
| phase gate | L | 600 | 24,000 | `ref-server` | absolute | permanent |
| phase gate | M | 1,200 | 24,000 | `ref-server` | absolute | permanent |
| phase gate | Fleet | 1,200 | 24,000 | `ref-server` | absolute | permanent |
| release | Fleet | 1,200 | 1,728,000 | `ref-server` | absolute | permanent |

Self-hosted rows inherit `docs/RUNNERS.md`'s `voidcraft-prime-shared-runner`
concurrency group.

**Policy — sample retention is bounded.** A 24-hour release soak is 1,728,000
ticks. A run keeps at most **200,000 raw samples**, a **4,096-bucket log-spaced
histogram** from 1 µs to 2 s that answers percentiles at any run length within
**1%**, and a **65,536-sample reservoir** that is the archived raw artifact and
is reproducible from the same stream and seed. A truncated raw buffer **refuses**
to answer an exact percentile rather than answering it wrongly.

**Percentiles are nearest rank.** `ceil(p/100 × n)`, so every answer is a value
some tick actually took, p0 is the minimum and p100 is the maximum. Budgets are
written against that definition, and the harness checks it against hand-computed
answers including ties and single-sample cases.

---

## Making these budgets consumable by later issues

A later issue does not cite this prose. It cites a record in
[`spec/voidcraft-budgets.txt`](../../verification/issue-3-scale-and-budgets/spec/voidcraft-budgets.txt):

1. **A phase budget** is `phase-budget <budget-id> <tier-id> <ms>`. Issue #14's
   power-topology benchmark asserts against `voidcraft.tick.p5`, not against a
   sentence.
2. **A queue capacity** is `queue-cap <queue-id> <tier-id> <n>`, with its
   overflow policy on the `queue` record. Issue #24's mutation budget is
   `mutation <tier-id>`.
3. **A fixture** is `<tier-id>/<workload-id>` at fixture revision 1.0.0 with the
   archived digest. Regenerating it is one command; comparing against a different
   digest is refused.
4. **A profiling report** is the `report-field` set. A pull request that reports a
   performance improvement without them is incomplete by definition, not by
   opinion.
5. **A regression** is a `regression` record plus the variance rule. "It looked
   slower on my machine" is not one; neither is "it was faster" when the
   correctness checksum moved.
6. **A replication class** is a `stream-class` record. Issues #34 and #49 inherit
   the entitlement source and the delivery policy, not just the name.

A later issue that needs a number this record does not have must **add it here
with a rule and a negative fixture**, not invent it locally.

---

## Verification

### Commands

```bash
cd verification/issue-3-scale-and-budgets
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
  ./scripts/run-scale-budget-verification.sh linux-x86_64-jdk17
```

The script passes both documents to the scenario runner with `--document`, which
is required: the runner refuses to start without the documents whose tables it
has to check.

### Result

**Measurement.** **16 scenarios, 1,047 checks, `RESULT: PASS`**, exit status 0, and
**74 specification rules with 75 negative fixtures covering 74/74 rule codes and
zero findings on the approved file**. Ubuntu 24.04.4, Linux 6.8.0-136, x86-64 KVM
guest, 4 vCPU, 31 GiB RAM, OpenJDK 17.0.19. The harness compiles with
`-Xlint:all -Werror`, depends on the JDK alone, downloads nothing, and installs
nothing. It runs in roughly two minutes.

| Scenario | What it establishes |
|---|---|
| `spec-consistency` | the approved file reports zero findings, and the tier sums, share and reserve are recomputed independently of the checker |
| `budget-attachment` | every phase id, name and over-budget policy, every queue overflow policy, every stream class, the acknowledgement formula, the completion arithmetic and the plan-size ordering match accepted ADR-0002 |
| `doc-consistency` | every budget and derived total printed in this record and in `PERFORMANCE_TARGETS.md` equals the specification's value — 80 checked cells per document — and a positive control proves a single wrong digit is caught |
| `spec-mutation-sweep` | 70 seeded defects each produce exactly the rule codes they declare, in both directions, and every declared code is fired |
| `fixture-determinism` | every tier regenerates byte-for-byte; a changed seed, workload or specification changes the digest; the seed, revision and specification digest are in the body |
| `fixture-shape` | generated ships, components, compartments, blocks, active systems, observers and interest sizes equal the declared tier, and every pathological feature is present |
| `percentile-correctness` | nearest rank against hand-computed answers, ties, single samples, p0/p100, refusal of an empty set and of an out-of-range percentile, the histogram within 1% of exact on a heavy-tailed distribution, and a range witness proving a sample outside the histogram's floor or ceiling increments a counter instead of being clamped into an edge bucket |
| `sample-bounding` | past the raw cap the buffer refuses an exact percentile, the histogram stays within tolerance, and the reservoir is bounded and reproducible |
| `harness-feasibility` | ordered p50/p95/p99/max, a named allocation source, a timing-independent correctness checksum stable across runs and warm-up lengths and different across workloads, every queue inside capacity, zero completion refusals, and exact obligation conservation |
| `block-independence` | sixteen times the blocks, from the identical random stream, produces identical measured, solver and replication work. **What this proves is that the instrument's cost model has no block-count term** — it cannot fail for any input, because the probe never reads the block count. That a real implementation is block-count-independent is Issue #4 onward's job to prove against real code |
| `idle-cost` | an idle fleet performs no solve outside the bounded cadence refresh, produces no payload, and its declared cost fits the P0 budget |
| `topology-burst` | all six canonical workloads at all four tiers behave as declared; under burst, obligations return rather than drop, interactions defer rather than vanish, an over-budget plan is still admitted, rotation keeps every ship committing, the completion queue never refuses, the topology queue reaches its capacity exactly, and every counter appears in the report |
| `slow-client` | coalescing, dropping and lossless refusal each fire; **every** refusal flags a resync, proved against more degraded observers than there are transfer slots; no live delta overtakes a buffered one; outbound queues stay bounded; and the authoritative digest is **identical** to the healthy run |
| `late-join-and-resync` | every tier's baseline is transferable in its declared time and inside the constrained client's link budget; the transfer completes, replays, and drains before going live; the longest baseline never restarts at the approved buffer capacity; and with the buffer deliberately shrunk to 8 entries the abandon-and-restart path runs and is rate limited by the approved minimum interval |
| `report-schema` | each of the 53 required fields is individually load-bearing; blank is refused like missing; absolute on a CI host, absolute with unmeasured fields, relative with no baseline, and an invented mode are all refused |
| `regression-gate` | identical passes; 3% passes; 20% fails; a noisy baseline widens the threshold; a 30%-faster run with a changed checksum fails as a correctness change; different fixture, revision or host refuse to compare; an absolute run over budget fails |

### What the harness cannot do

- It cannot tell you whether Voidcraft meets any of these budgets. There is no
  Voidcraft.
- It has never run Minecraft, Fabric, or Valkyrien Skies. Every report it emits
  carries `assertion-mode instrument` and `unmeasured` for those versions.
- Its host declares `absolute-budgets no`. Its timings describe the instrument.
- Its queue and stream models are a **budget-format model**, not an
  implementation: enough to drive the declared capacities and policies and
  produce the required counters, and deliberately no more.

---

## Rejected options

| Option | Reason rejected |
|---|---|
| Keep `PERFORMANCE_TARGETS.md`'s work-class tick allocation | It is not addressable: no later issue can assert against "AI/task/path requests"; ADR-0002 gave every phase a budget id and the budgets belong on those |
| Let Voidcraft claim more than half the tick at the mega tier | The issue's own non-goal; and the reserve for Minecraft, VS, other mods, and I/O is the least measured number here, so it is the last one to shrink |
| Give the mega tier its own relaxed whole-server tick target | Then "mega-scale works" would mean something different from "the server runs at 20 TPS", which is the promise players actually experience |
| One flat set of budgets for all tiers | A per-pull-request tier that carries mega-tier budgets catches nothing |
| Define tiers by block count alone | Blocks are authored content; the work is proportional to components, compartments, active systems and observers, and conflating them is how a design ends up scanning blocks |
| Enumerate every block in a fixture | Fixture generation would itself become proportional to block count, and no budget uses it |
| Let the fixture generator draw from an unseeded source and record the seed afterwards | A seed recorded after the fact does not reproduce a fixture; generation is deterministic from declared inputs instead |
| Include the block scale in the fixture seed | A scaled fixture would draw a different random stream, and the block-independence measurement would be comparing two different ships |
| Draw mutation-plan sizes uniformly up to the maximum | The average interaction becomes larger than a whole tick's commit budget, every canonical workload sits permanently in backpressure, and the budget arithmetic stops meaning anything |
| Assert absolute tier budgets on the self-hosted CI runner | It is a shared 6-vCPU guest under one concurrency group; a budget asserted there is a coin toss reported as a gate |
| Let any host assert an absolute budget as long as the report says which | A report field nobody checks is a comment; exactly one profile may, and the checker enforces it |
| Keep raw per-tick samples for the whole run | A 24-hour soak is 1.7 million samples; unbounded artifact growth is the same mistake the budgets exist to prevent |
| Answer percentiles from a truncated raw buffer | It would answer confidently and wrongly; refusing and falling back to the bounded histogram is the honest behaviour |
| Interpolated percentiles | They report a tick time that no tick took, against a budget written in real tick times |
| A single global regression threshold | Timing needs a variance allowance on a shared host; allocation, bandwidth and save size do not, and a correctness checksum needs none at all |
| Allow a tolerance on the correctness checksum | A change that improves speed but changes authoritative outcomes is a correctness change; a tolerance is how it gets merged as an optimisation |
| Compare runs across fixture revisions and report the percentage | The percentage would be meaningless, and it is exactly how a regression gets explained away as a fixture change |
| Declare a per-observer bandwidth budget against the reference client only | It would exclude the constrained client from late join entirely; the baseline transfer is checked against 5 Mbit/s |
| Treat UI query/response as a seventh replication stream class | ADR-0002 D6 declares six per-observer queues; a request/response channel with its own bound is not a stream |
| Let a causal event coalesce with a durable delta to save bandwidth | ADR-0002 rejected this already: a hull breach vanishes from the client while the server's journal says it happened |
| Size the global journal caps above the per-ship sum | Then they never bind, and ADR-0002 added them precisely because a per-ship table times ship count is not a bound |
| Leave "which fixtures the budget absorbs" implicit | Then every backpressure observation is arguable after the fact; it is a declared column the harness checks per tier |
| Justify a budget with prose in this document alone | ADR-0002's review history is explicit that an unevaluated justification is a comment; every number here is a record in a checked file |

---

## Consequences and inherited work

- **Issue #4** wires the specification checker and the fixture generator into the
  build, adds the per-pull-request tier-S cadence on the shared runner as a
  **relative** gate, and records the JVM flag set the reference profile uses.
- **Issue #5** owns the single largest assumption in this record: what Minecraft
  1.20.1 plus Valkyrien Skies 2.4.11 actually costs per tick at these ship sizes.
  If the 25 ms reserve is not there, every phase budget in D3 shrinks. It also
  owns the first real measurement of loaded-set reconciliation cost, which is
  what the P0 budget and the idle-cost number are guesses about.
- **Issue #6** must express the Ship API in terms that let a benchmark count
  components, compartments and active systems without a block scan, and inherits
  the `interest-set-max` bound.
- **Issue #8** owns save-schema versioning and must confirm the D7 compact-state
  sizes against a real codec; it also carries ADR-0002's P7 admission cursor, so
  a restart resumes the same rotation phase the fairness measurement depends on.
- **Issues #10, #14, #15, #27, #28** assert against `voidcraft.tick.p4`, `p5` and
  `p6` and against the topology job bounds in D4. A topology algorithm that
  cannot state its input bound and staleness key does not satisfy ADR-0002 and
  cannot be budgeted here.
- **Issues #23 and #24** inherit the mutation-plan budgets in D3 and the
  `damage-burst` fixture, including its declared status as a stress fixture whose
  backpressure is expected rather than a failure.
- **Issue #34** owns the sensor-knowledge projection whose entitlement this record
  fixes as `observer-projection`.
- **Issues #48 and #49** inherit the tiers, the regression thresholds, the soak
  criteria, and the rule that a phase-gate assertion requires `ref-server`.
  Neither may raise a budget without a superseding decision record.
- **A reference server is registered; its gates are not yet scheduled.** Every `absolute` cadence
  row names `ref-server`, and since 2026-10-06 that is the R710 (D1). The phase-gate and release gates
  can now run there, but no scheduled job runs them (#234), so they are still not asserting anything.
- **Accepted risk.** These budgets are allocations validated for internal
  consistency and for attachment to ADR-0002, not for achievability. The harness
  proves the specification is checkable, the fixtures reproducible, the
  instrument correct, and the backpressure vocabulary sufficient. It proves
  nothing about Voidcraft's cost, because Voidcraft does not exist yet. A
  superseding record is required if Issue #5 contradicts the reserve, or if
  Issues #48 or #49 find a tier unreachable on the reference server.

---

## Review

Two independent reviews, from different model families than the author, ran
concurrently against revision 1. Both are archived in full beside this record.

| Review | Reviewer | Revision reviewed | Brief | Verdict |
|---|---|---|---|---|
| [A](../../verification/issue-3-scale-and-budgets/evidence/independent-review-a.md) | Claude Sonnet 5, separate context | 1 | Adversarial acceptance audit: reproduce, mutation-test the Java, audit every acceptance criterion and Definition-of-Done item, check every table against the specification | **APPROVED — 0 qualifying blockers** (2 major, 2 minor) |
| [B](../../verification/issue-3-scale-and-budgets/evidence/independent-review-b.md) | Claude Fable 5, separate context | 1 | Scalability, performance realism, networking, reproducibility; recompute every table independently; mutation-test the invariants | **BLOCKERS (3 blocking, 6 major, 6 minor)** |
| [C](../../verification/issue-3-scale-and-budgets/evidence/independent-review-c.md) | Claude Sonnet 5, separate context | **2** | Focused re-review: verify each blocker fix and hunt for defects the remediation introduced | **BLOCKERS (1 blocking, 1 minor)** |
| [D](../../verification/issue-3-scale-and-budgets/evidence/independent-review-d.md) | Claude Sonnet 5, separate context | **3** | Focused re-review of review C's blocker: re-run its surviving mutation, mutate each budget family individually, check the boundary case | **APPROVED ΓÇö 0 qualifying blockers** |

Every finding's disposition — changed, rejected with a reason, or handed to a
later issue — is recorded in
[`review-disposition.md`](../../verification/issue-3-scale-and-budgets/evidence/review-disposition.md).

**What revision 2 changed, and why each change was needed.**

- **The archived evidence did not match the tree** (B1). The record quoted a run
  of a harness revision that no longer existed, and its printed reproduce command
  no longer worked. The evidence is re-archived from the shipped tree and the
  command carries its `--document` arguments.
- **The histogram could silently clamp an out-of-range sample** (B2). The two
  assertions guarding it were vacuously true because no scenario ever fed one, and
  a reviewer reproduced a clamping mutation that left the whole suite passing. A
  range witness now records a sample below the floor and one above the ceiling and
  asserts both counters move and the true maximum survives.
- **No p50 target existed** (B3), although the acceptance criterion names p50
  beside p95 and p99. Per-tier Voidcraft and whole-server p50 budgets are approved,
  ordered by rule, and carry a regression threshold. Reporting a number with no
  approved target is, by this record's own standard, a comment.
- **The resync buffer had zero margin at the mega tier** (B major 1). Its baseline
  is exactly 256 ticks and the buffer held exactly 256 entries, so it would have
  overflowed at the completion boundary and restarted for ever. The capacity is
  512, a margin rule enforces it at every tier, and the restart path is now
  exercised under deliberate fault injection so it is not code nothing runs.
- **A refused causal event could go unflagged** (B major 2). When every baseline
  transfer slot was busy, the flag was silently skipped — the exact failure
  ADR-0002 D6 forbids. The flag is now unconditional and the slot is taken when
  one frees; the scenario degrades more observers than there are slots so the path
  is actually contended.
- **`resync-min-interval-s` was consumed by nothing** (B major 3). It is now
  enforced against restarts and asserted.
- **The absolute gate checked only tick percentiles** (B major 4). It now checks
  every per-tier budget the specification declares.
- **A transfer slot could be held for ever** (B major 5). A timeout policy is
  declared with a rule constraining it; enforcing it against a real client is
  Issue #49's.
- **Entities were declared and never explained** (B minor 1) and **the document
  checker covered only two tables** (B minor 2). Both are addressed: entities have
  a derived total and a stated owner, and the checker now covers the mutation,
  memory, network and snapshot tables too.
- **`block-independence` was described as more than it is** (A major 1). It proves
  the instrument's cost model has no block-count term; it cannot prove anything
  about an implementation that does not exist. Both descriptions now say so.
- **One rule code covered two unrelated conditions** (A minor 1), so the second
  had no fixture. It is split into `JOB_BOUND_NON_POSITIVE` with its own fixture.

Both reviewers noted that the tree was being edited during their sessions, which
makes a review less reliable than one against a frozen commit. That is a fair
criticism and it is why review C ran against the frozen shipping tree.

**Not changed, with reasons.** B minor 4 (a fleet-tier burst is not deliverable
to the constrained client) is now stated in D5 rather than fixed: the burst
allowance is a server-side ceiling, and a constrained client's presentation
traffic dropping during one is what `DROP_OLDEST` is for. B minor 5 (the
histogram estimate is the bucket's lower edge, so its error is one-sided) is
recorded in D9 rather than changed; the bias is under a third of the approved
tolerance. B major 3's second half — measuring the soak resync rate — needs a
soak, which needs a reference server, and is inherited by Issue #49.

---

## Primary sources

- [ADR-0001: toolchain, dependency, public API, and native baseline](0001-toolchain-vs-physics-baseline.md)
- [ADR-0002: boundaries, authority, tick phases, thread ownership, command and event flow](0002-boundaries-authority-tick-thread-model.md)
- [Performance Targets and Measurement Plan](../PERFORMANCE_TARGETS.md)
- [Multiplayer and Networking Plan](../NETWORKING_PLAN.md)
- [Architecture Plan](../ARCHITECTURE_PLAN.md)
- [Self-hosted runner operations](../RUNNERS.md)
- [Agent working agreement](../../AGENTS.md)

## Tactical amendment

The patrol Tactical mean is 12 KiB/s. All tick and p95 ceilings remain in force.
See [ADR-0191](0191-tactical-analysis-and-aim.md) for the wire contract and tests.
