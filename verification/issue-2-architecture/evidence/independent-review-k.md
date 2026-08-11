# Independent mutation-testing sweep K - Claude Opus 5, separate context

- Issue: CrazyMan28/voidcraft-prime#2
- Reviewed artifact: ADR-0002, swept at revision 6.1 and re-verified against revision 7
- Mode: read-only; no repository file was created, modified or deleted
- Date: 2026-08-11
- Brief: complete the mutation sweep an earlier run abandoned after logging only
  a raw survivor count, and classify every survivor as genuine or equivalent

Result: 219 tried / 144 caught / 75 survived / 55 genuine / 20 equivalent,
**0 qualifying blockers**. See "Provenance, and a concurrent edit" below: the
tree moved from 339 to 340 checks during the run, and all 75 survivors were
re-applied to the final tree and still survive, so the classification holds for
the accepted revision 7.

# QUALIFYING BLOCKERS: 0

Mutation-testing sweep of the ADR-0002 executable tick specification
(`verification/issue-2-architecture`) for
https://github.com/CrazyMan28/voidcraft-prime/issues/2 - run K, completing the
sweep that an earlier run abandoned after logging a raw survivor count.

## Baseline

    JH=$(ls -d /usr/lib/jvm/*17* | head -1)
    javac -Xlint:all -Werror -d classes $(find tools/src -name '*.java')
    java -cp classes dev.voidcraft.verification.issue2.tick.Main
    -> scenarios: 17 / checks: 339 / RESULT: PASS / exit 0

Everything below was run from a throwaway copy under /tmp. No file in the
repository was created, modified or deleted, and no git write command was run.

### Provenance, and a concurrent edit

The sweep ran against a snapshot taken at the start of the run:

    sha256 over tools/src (snapshot 1, swept) = 555d919e157f46891a8ee04edb22efa4e7217876b3637428dd27c8e50c928cfa
    baseline: 17 scenarios / 339 checks / RESULT: PASS

While the sweep was running, another process edited three files in the working
tree - `CommandPipeline.java` (the fair-admission rule became round based),
`Scenarios.java` (two starvation shapes now drive that rule directly, one of them
new) and `BoundedSweep.java` (a bound for the new `admissionRound` field):

    sha256 over tools/src (snapshot 2, current) = a81fb5e1c90f32b744f7cf406b515c021271c56ce6745a8e836c6ac231e33ef0
    baseline: 17 scenarios / 340 checks / RESULT: PASS

Every one of the 75 survivors was therefore re-applied to snapshot 2 and re-run.
**All 75 still survive**, so the classification below holds for the current tree
as well as for the tree that was swept. The CAUGHT results were not re-run; a
mutation that was killed by 339 checks is not resurrected by adding a 340th.

## Method

Each mutation breaks one invariant **in the model** (never in a `Check` call, an
assertion, or `Scenarios.java`), rebuilds the whole tool, and re-runs the suite.

* CAUGHT   - the run exits non-zero, or prints anything other than `RESULT: PASS`.
* SURVIVED - the run still prints `RESULT: PASS` and exits 0.

Every survivor is then classified, which is the step the interrupted run never
reached:

* GENUINE    - the mutated behaviour is producible, and it breaks a stated
  invariant. Each one below has a throwaway probe under /tmp that was compiled
  and run against both the stock tree and the mutated tree; the real output is
  quoted in "Probe reproductions". Where the only producer is a direct call to a
  public component API, the row says "unexercised guard" - that is the same
  idiom the suite itself uses to verify its other guards (for example
  `check.violates(() -> new TopologyJobs(8, 2, 4), ...)`).
* EQUIVALENT - no observable difference: a dead branch, a guard that another
  *tested* mechanism already dominates, or a change that is semantically inert.
  Each row says why, and for most of them the probe output for stock and mutant
  is byte-identical.

## Verdict: why the qualifying-blocker count is zero

Every one of the 55 genuine survivors has the same shape: the delivered model
behaves correctly, and the scenario suite would not notice if it stopped. Not one
of them reproduces a violation against the **stock** tree - each probe run shows
the stock tree refusing, reclaiming, rejecting or re-solving exactly as ADR-0002
says it should, and only the deliberately mutated tree misbehaving.

Under the maintainer's bar that is "under-exercised but correct", which is
capped at MINOR. The harness README already states this limit in the same terms
(`README.md`, part 2): "each scenario proves only the paths it exercises.
`RESULT: PASS` means the listed checks passed; it is not proof that an
unexercised guard or future mutation cannot violate another invariant." The
sweep confirms that disclosure is accurate rather than contradicting it.

Two observations about the stock tree turned up in passing and are recorded for
completeness; neither is reproducible as a violation of a listed requirement:

* `CommandPipeline.forgetSession` counts one dropped envelope twice, once as
  SUPERSEDED (via the coalescing queue's superseded listener) and once as
  NOT_AUTHENTICATED. `fenceShip` explicitly corrects that double count;
  `forgetSession` does not. Diagnostics accounting only (see F21).
* `TopologyJobs.inFlightSetConsistent()` and the `BoundedSweep` maximum for
  `TopologyJobs.running` are both correct and both capable of catching real
  breaks (F10 and F07 show them reporting), but no scenario evaluates either one
  in a state where it could fail.

## Tally

| | count |
|---|---|
| mutations tried  | 219 |
| CAUGHT           | 144 |
| SURVIVED         | 75 |
| - GENUINE        | 55 |
| - EQUIVALENT     | 20 |
| mutation score (caught / tried) | 65.8% |

Three further edits are excluded from the tally because they were not valid
mutations: A22 and G39 turned out to be behaviour-preserving no-ops as written,
and D20 (open the early command-validation stages to state reads by rewriting the
`withStateReadsClosed` call site) did not compile; its intent is covered by F27
and F28 against `TickEngine`, both CAUGHT.


## Mutation table


### Batch A - PhysicsBridge

| ID | file | mutation | result | class | reasoning / killed by |
|---|---|---|---|---|---|
| A01 | PhysicsBridge | drop EPOCH_MISMATCH check on physics results | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a result frame carrying a foreign epoch is rejected on arrival |
| A02 | PhysicsBridge | OUT_OF_ORDER strict: accept a repeat of the same physTick | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: and the replayed frame is never accepted, so kinematics cannot be rewound by repetition alone |
| A03 | PhysicsBridge | drop OUT_OF_ORDER watermark check entirely | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: and the replayed frame is never accepted, so kinematics cannot be rewound by repetition alone |
| A04 | PhysicsBridge | drop ACTUATOR_GENERATION_STALE check | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a frame produced from a superseded actuator set is refused |
| A05 | PhysicsBridge | drop inbound NON_FINITE_VALUE check | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a frame carrying a non-finite value is refused rather than trusted |
| A06 | PhysicsBridge | drop outbound finiteness check on actuator frames | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the game thread may never hand the backend a force it cannot integrate (no violation was raised) |
| A07 | PhysicsBridge | actuator frame version monotonic -> non-strict (allow repeat) | SURVIVED | GENUINE | Probe P1. The bridge then accepts a second actuator frame carrying the frame version it just published for that ship, so two different frames share one version and the result frame that echoes a version can no longer identify which one it was produced from. No scenario drives the equality boundary; the suite only drives a strictly lower version. |
| A08 | PhysicsBridge | drop actuator frame version monotonicity check | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an actuator frame version that does not increase is refused by the bridge (no violation was raised) |
| A09 | PhysicsBridge | drop SHIP_NOT_ACTIVE check on physics results | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a physics result for a suspended ship is rejected |
| A10 | PhysicsBridge | drop SERVER_QUIESCING check on ingest | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a physics result that arrives during shutdown is rejected, not applied |
| A11 | PhysicsBridge | fence leaves the per-ship physics watermark behind | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: after a reload the watermark restarts with the new incarnation, so a backend that resets its tick index does not starv |
| A12 | PhysicsBridge | fence leaves the outbound actuator command slot in place | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the physics command slot is cleared so the physics thread receives no further work |
| A13 | PhysicsBridge | watermark-reset run tracks max instead of previous index (rev-3 bug) | SURVIVED | GENUINE | Probe P1. Comparing each out-of-order index against the run maximum instead of the immediately previous one is the revision-3 defect the class comment says was fixed. A 10,11,12,11,12,... delivery pattern is read as a renumbering, the watermark is reset, and a stale index is then accepted (kinematics rewind). The suite only drives a two-value alternation, which both trees reject. |
| A14 | PhysicsBridge | watermark reset clears fully instead of clamping below the run | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: resetting the watermark clamps it to 99, so stale index 1 remains rejected (expected 0, got 1) |
| A15 | PhysicsBridge | drop absolute implausible-tick ceiling (keep only negative check) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the exact plausibility ceiling is refused as the first frame of a fresh incarnation, when no prior watermark can provi |
| A16 | PhysicsBridge | ingest hands the domain the OLDEST surviving frame per ship | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the newest physics step wins; older steps are superseded, not replayed (expected 6, got 3) |
| A17 | PhysicsBridge | drop MAX_PHYS_TICK_JUMP forward-jump guard | SURVIVED | GENUINE | Probe P1. With the relative forward-jump guard gone, one frame 1,000,000 ticks ahead of the watermark is accepted and poisons the watermark; the next legitimate frame is then rejected OUT_OF_ORDER. Only the absolute ceiling (MAX_PLAUSIBLE_PHYS_TICK_INDEX) has a scenario. |
| A18 | PhysicsBridge | publish actuator frames even while the server is quiescing | SURVIVED | GENUINE | Unexercised guard. Probe P1 shows the bridge accepts an actuator frame during shutdown once its own guard is removed. Nothing drives it because Sim.p10 skips publication while quiescing and that skip is itself covered (G24 was caught), so the bridge-level guard is a second line with no test of its own. |
| A19 | PhysicsBridge | releaseShip leaves the watermark and streak state behind | SURVIVED | EQUIVALENT | Probe P1 output is byte-identical. Every path to releaseShip passes through a departure from ACTIVE, and the lifecycle fence has already removed lastAcceptedPhysTick, outOfOrderStreaks and lastPublishedFrameVersion; a non-ACTIVE ship can never repopulate them (ingest rejects SHIP_NOT_ACTIVE before the watermark is written). The three removals are redundant cleanup. |
| A20 | PhysicsBridge | result ring capacity 4 -> 4096 | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a bounded result ring drops superseded frames instead of growing |
| A21 | PhysicsBridge | result ring overflow DROP_OLDEST -> REJECT_NEW | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the newest physics step wins; older steps are superseded, not replayed (expected 6, got 4) |

### Batch B - AuthoritativeState

| ID | file | mutation | result | class | reasoning / killed by |
|---|---|---|---|---|---|
| B01 | AuthoritativeState | commit staged plans without re-checking ship is still ACTIVE | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the departing hit is rejected exactly LIFECYCLE_CHANGED (expected 1, got 0) |
| B02 | AuthoritativeState | commit staged plans without re-checking the ship epoch | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an ACTIVE ship with a changed epoch rejects the staged hit exactly EPOCH_CHANGED (expected 1, got 0) |
| B03 | AuthoritativeState | mutation does not bump the aggregate version | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the authoritative hull version captured before damage increases after damage |
| B04 | AuthoritativeState | mutation does not mark the aggregate dirty for this tick | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a subscribed observer receives bounded deltas |
| B05 | AuthoritativeState | mutation does not mark the ship dirty for this tick | SURVIVED | GENUINE | Probe P6. A structural change stops putting its ship in the solver working set: after generatorsOnline moves from 2 to 5 the mutant leaves powerAvailable at 200 instead of 500 and the system aggregate is not touched at all. Derived state is stale until the solve cadence expires. |
| B06 | AuthoritativeState | structural mutation phase freeze removed | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a solver cannot change structure mid-tick (no violation was raised) |
| B07 | AuthoritativeState | system mutation phase rule removed | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: P7 rejects a direct throttle mutation (no violation was raised) |
| B08 | AuthoritativeState | topology invalidation phase guard removed | SURVIVED | GENUINE | Unexercised guard. Probe PG shows topology invalidation is accepted in P5 once the guard is removed. The equivalent guards on mutateStructural and mutateSystem are driven adversarially by scenarios (B06 and B07 were caught); the invalidation guard is not. |
| B09 | AuthoritativeState | requeueDirtyRegion sheds the rebuild obligation instead of returning it | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: refused topology region zone2:ship1 remains exactly dirty |
| B10 | AuthoritativeState | takeDirtyRegions does not clear the dirty set | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a topology result computed from an older region version is rejected, not applied |
| B11 | AuthoritativeState | stagePlan reports acceptance even when the bounded queue refused the plan | SURVIVED | EQUIVALENT | Unreachable by construction. Every Config the model builds sets stagedPlanCapacity 16 while mutationBudget is 8, 4 or 2, P7 admits at most budget-plus-one plans, and the queue is drained every P8, so stagedPlans.offer can never refuse and "offer(plan) // true" equals "offer(plan)". |
| B12 | AuthoritativeState | releaseShip leaves the retired ship aggregates in memory | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a ship whose structure reappears with nothing to rehydrate from is quarantined as MISSING rather than handed to a solv |
| B13 | AuthoritativeState | committedRead phase gate removed | SURVIVED | GENUINE | Unexercised guard. Probe PG: committed state becomes readable in P5. Nothing in the model reads it outside P9 and P10, so only the guard itself distinguishes the trees. |
| B14 | AuthoritativeState | dirty-aggregate publication phase gate removed | SURVIVED | GENUINE | Unexercised guard. Probe PG: the tick dirty-aggregate set becomes readable in P5. |
| B15 | AuthoritativeState | structural/system aggregate class confusion allowed | SURVIVED | GENUINE | Unexercised guard. Probe PG: a system write to the structural aggregate hull:1 is accepted and silently reclassifies it, which would move hull state out of the P2/P8 structure freeze. Call-site discipline is the only thing preventing it in the model, and nothing machine-checks that discipline. |
| B16 | AuthoritativeState | rehydration resets aggregate versions to zero | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the reconstructed server keeps the persisted version rather than restarting at zero (expected 1, got 0) |
| B17 | AuthoritativeState | staged-plan read allowed in P9/P10 (post-commit read of uncommitted state) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: replication cannot read a plan that was never committed (no violation was raised) |
| B18 | AuthoritativeState | plan targeting an undeclared aggregate is skipped instead of refused | SURVIVED | EQUIVALENT | Unreachable by construction. Plan intents only ever name "ship:<id>" and "hull:<id>" of a ship that was ACTIVE when the plan was staged, and P0 quarantines a rediscovered ship whose aggregates do not exist (G31 was caught), so a plan can never target an undeclared aggregate. |
| B19 | AuthoritativeState | markStructureDirty does not advance the region version | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a topology result computed from an older region version is rejected, not applied |
| B20 | AuthoritativeState | releaseShip leaves per-region versions behind | SURVIVED | GENUINE | Probe P6. releaseShip stops reclaiming the per-region version index, so one entry per region per retired ship survives forever. The declared sweep bound (256) is far above the churn any scenario produces, so the sweep cannot see it. |
| B21 | AuthoritativeState | clearTickDirty leaves the tick dirty sets populated | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an idle fleet performs no power or systems solve at all: work scales with changed and active state, not with the numbe |
| B22 | AuthoritativeState | committed plan evidence reports post-commit versions as the before-versions | CAUGHT | - | killed by: Exception in thread "main" java.lang.NullPointerException: Cannot invoke "java.util.Map.get(Object)" because the return value of "dev.voidcraft.verifi |

### Batch C - LifecycleRegistry

| ID | file | mutation | result | class | reasoning / killed by |
|---|---|---|---|---|---|
| C01 | LifecycleRegistry | legal-transition table not enforced | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an undeclared lifecycle transition is refused (no violation was raised) |
| C02 | LifecycleRegistry | leaving ACTIVE no longer runs the lifecycle fence | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: after a reload the watermark restarts with the new incarnation, so a backend that resets its tick index does not starv |
| C03 | LifecycleRegistry | epoch never advances on a state change | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: leaving ACTIVE bumps the epoch |
| C04 | LifecycleRegistry | lifecycle transitions permitted in any phase | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: lifecycle cannot move inside a solver phase (no violation was raised) |
| C05 | LifecycleRegistry | dormant ship still in the loaded set is retired anyway (rev-3 bug) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: and retirement is held while it is still in the loaded set, so its state cannot be released a second time underneath i |
| C06 | LifecycleRegistry | a ship that vanished from the loaded set is not quiesced | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: after a reload the watermark restarts with the new incarnation, so a backend that resets its tick index does not starv |
| C07 | LifecycleRegistry | MISSING ship rediscovered without a rehydration source | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: and retirement is held while it is still in the loaded set, so its state cannot be released a second time underneath i |
| C08 | LifecycleRegistry | index build may publish for a ship in any state | SURVIVED | EQUIVALENT | Redundant guard. Probe PG shows both trees refuse: Sim.p8 only publishes an index build for a DISCOVERED ship, and the LEGAL transition table (tested, C01 was caught) refuses ->ACTIVE from every state except RECONCILING, where it is a declared legal transition. |
| C09 | LifecycleRegistry | RECONCILING deadline never enforced | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a reconciliation that misses its deadline quarantines the ship instead of hanging |
| C10 | LifecycleRegistry | reconcile deadline entry is not cleared when the ship leaves RECONCILING | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: and because its structure is still loaded and its state is still held, the next reconciliation recovers it rather than |
| C11 | LifecycleRegistry | takeRetiredForRelease does not clear its set (state released repeatedly) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: every declared collection bound, including nested totals, still holds after 80 ship cycles and 200 sessions: [Finding[ |
| C12 | LifecycleRegistry | persistence acknowledged for a ship that is not QUIESCING | SURVIVED | EQUIVALENT | Redundant guard. Probe PG shows both trees refuse: the caller only acknowledges persistence for a QUIESCING ship and the LEGAL table refuses ->SUSPENDED from anywhere else. |
| C13 | LifecycleRegistry | DISCOVERED also bumps the epoch | SURVIVED | EQUIVALENT | Probe PR: every epoch shifts by one and nothing else changes. Epoch is used only as an opaque identity token compared for equality (physics frames, topology jobs, staged plans) plus the requirement that it advances; both properties hold in the mutant, and the stale-frame probe still rejects with EPOCH_MISMATCH. |
| C14 | LifecycleRegistry | tombstones are never pruned | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a ship whose structure reappears with nothing to rehydrate from is quarantined as MISSING rather than handed to a solv |
| C15 | LifecycleRegistry | dormant ships are never retired (retention window ignored) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the unloaded ship is eventually retired |
| C16 | LifecycleRegistry | dimension change permitted from any state, not only RECONCILING | SURVIVED | GENUINE | Unexercised guard. Probe PG: a dimension change is accepted for an ACTIVE ship. Requiring RECONCILING is what guarantees the lifecycle fence has already run before identity changes; without it a transfer happens with queued commands, jobs and frames still live. |
| C17 | LifecycleRegistry | dimension change does not advance the epoch | SURVIVED | EQUIVALENT | Probe PR: the epoch after the change is 3 instead of 4 and everything downstream shifts with it. The ACTIVE->RECONCILING transition has already bumped the epoch and run the fence, so no in-flight artifact can carry the pre-change epoch; the second bump is redundant and no equality outcome changes. |
| C18 | LifecycleRegistry | ACTIVE index not updated when a ship leaves ACTIVE | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: illegal ship lifecycle transition QUIESCING -> QUIESCING for ship 1 |
| C19 | LifecycleRegistry | unclassified lifecycle error kinds default to TRANSIENT | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an error with no declared class is refused rather than swallowed (no violation was raised) |
| C20 | LifecycleRegistry | newly loaded ship goes straight to DISCOVERED even when already tracked | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: illegal ship lifecycle transition ACTIVE -> DISCOVERED for ship 1 |
| C21 | LifecycleRegistry | constructor accepts non-positive deadlines and retention windows | SURVIVED | GENUINE | Unexercised guard. Probe PG: a registry with a zero reconcile deadline is constructed. The journal, the queue and the topology pool all have a scenario for their equivalent constructor check (E31, F18, F05 were caught); the lifecycle registry does not. |
| C22 | LifecycleRegistry | retired ship is not queued for state release | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a ship whose structure reappears with nothing to rehydrate from is quarantined as MISSING rather than handed to a solv |

### Batch D - CommandPipeline

| ID | file | mutation | result | class | reasoning / killed by |
|---|---|---|---|---|---|
| D01 | CommandPipeline | submit accepts an envelope whose session/incarnation does not authenticate | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an envelope carrying a superseded incarnation is refused at submission |
| D02 | CommandPipeline | per-session submission rate limit removed | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the per-session submission limit is applied at submit time, before any work is allocated, rather than during validatio |
| D03 | CommandPipeline | submit-time replay watermark check weakened to strictly-less | SURVIVED | GENUINE | Probe P4. The same sequence number resubmitted by the same incarnation reaches the coalescing queue: the replay count stays 0 and the client is told its own replay SUPERSEDED an earlier command. The suite only drives a strictly lower sequence. |
| D04 | CommandPipeline | submit-time replay watermark check removed (coalesce before replay check) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a delayed lower sequence from the same incarnation is refused at submission, against the highest-received watermark, b |
| D05 | CommandPipeline | replay watermark advances even when the queue refused the envelope | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: sequence 2 can be resubmitted after capacity returns because refusal did not advance its watermark |
| D06 | CommandPipeline | rate limit allocated before authentication (rev-4 bug) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the sweep is evaluated at the transient allocation point ? between the forged burst and the tick that would clear a ra |
| D07 | CommandPipeline | ship membership no longer checked at validation | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: membership refusal for a real ship is exactly NOT_AUTHENTICATED (expected NOT_AUTHENTICATED, got NO_CONTROL_LEASE) |
| D08 | CommandPipeline | membership refusal reveals whether the ship exists (existence oracle) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a non-member gets the same reason for a real ship and an invented one, so membership checks cannot be used to discover |
| D09 | CommandPipeline | station control lease not required | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: exactly one command is accepted (expected 1, got 2) |
| D10 | CommandPipeline | lease bound to actor rather than to the session incarnation | SURVIVED | GENUINE | Probe P4. A second connection of the same actor commands through a lease still held by the first connection: the command is accepted and throttle really moves to 7. This is exactly the "a lease belongs to one authenticated connection, not merely to its actor" rule of revision 6, and no scenario drives a second session for the same actor. |
| D11 | CommandPipeline | per-kind permission check removed | CAUGHT | - | killed by: Exception in thread "main" java.lang.ArrayIndexOutOfBoundsException: Index 0 out of bounds for length 0 |
| D12 | CommandPipeline | player command with no station context accepted | CAUGHT | - | killed by: Exception in thread "main" java.lang.ArrayIndexOutOfBoundsException: Index 0 out of bounds for length 0 |
| D13 | CommandPipeline | target lock ignores sensor entitlement (existence-only check) | CAUGHT | - | killed by: Exception in thread "main" java.lang.ArrayIndexOutOfBoundsException: Index 0 out of bounds for length 0 |
| D14 | CommandPipeline | target rejection distinguishes unknown target from unentitled target | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an absent target is indistinguishable from an undiscovered one, so rejection is no oracle (expected TARGET_UNAVAILABLE |
| D15 | CommandPipeline | commands accepted for ships that are not ACTIVE | CAUGHT | - | killed by: Exception in thread "main" java.lang.ArrayIndexOutOfBoundsException: Index 0 out of bounds for length 0 |
| D16 | CommandPipeline | RECONCILING ship reported as not loaded instead of busy | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: commands are rejected with LIFECYCLE_BUSY while identity is being reconciled, ahead of any permission or lease check ( |
| D17 | CommandPipeline | per-session sequence ordering check weakened at validation | SURVIVED | EQUIVALENT | Probe P4 output identical. lastSequenceBySession can never equal an incoming envelope sequence: submit refuses anything at or below highestReceivedSequence, both maps are cleared together on close, and validation drains each session in ascending sequence order, so the equality case is unreachable. |
| D18 | CommandPipeline | envelope shape validation removed | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a five-billion throttle is rejected as MALFORMED (expected MALFORMED, got null) |
| D19 | CommandPipeline | argument value and size bounds removed from shape check | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a five-billion throttle is rejected as MALFORMED (expected MALFORMED, got null) |
| D21 | CommandPipeline | closing a session leaves its replay watermark behind (rev-3 bug) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a client that reconnects and restarts its sequence at 1 is accepted, because closing a session forgets its replay wind |
| D22 | CommandPipeline | closing a session leaves its station leases held | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: closing a session revokes its station lease, so a dead connection cannot keep holding the helm against every live clie |
| D23 | CommandPipeline | a held station lease can be taken by another session | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a second actor cannot take a held control lease |
| D24 | CommandPipeline | fair admission always serves the lowest ready session (starvation) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the fair-session cursor admits the higher-id session within a bounded queued-session rotation |
| D25 | CommandPipeline | cross-queue drain prefers actions over lower-sequence desired state | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: all three commands from the two sessions are accepted: each session's envelopes drain in its own sequence order, and s |
| D26 | CommandPipeline | earliestForSession returns the highest pending sequence | SURVIVED | GENUINE | Probe P4. Draining a session newest-first makes the model reject its own correctly sequenced command: accept #2 then reject #1 REPLAY_OR_SEQUENCE. Ordinary interleaved play produces this whenever a session has two envelopes pending in one queue, which no scenario sets up. |
| D27 | CommandPipeline | the lifecycle fence does not release the ship station leases | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the fence releases the station lease, so a reconciling ship has no controller |
| D28 | CommandPipeline | fenced envelopes are not returned to the caller for acknowledgement | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: both evicted envelopes are acknowledged: an action command is not silently dropped just because its queue does not coa |
| D29 | CommandPipeline | superseded envelopes are dropped without a record or a count | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the burst really did produce several rejections in one tick |
| D30 | CommandPipeline | overflowed supersessions are not even counted | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the other seven supersessions survive as an exact diagnostic count (expected 7, got 0) |
| D31 | CommandPipeline | session incarnation is not unique per connection | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: reconnecting mints a new session incarnation |
| D32 | CommandPipeline | handler coverage assertion never fails | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a command kind with no handler fails the specification, because accepting a command the tick cannot apply would make t |
| D33 | CommandPipeline | missing handler silently ignored at apply time | SURVIVED | GENUINE | Unexercised backstop. Probe PG: applying a command with no registered handler silently does nothing instead of failing. The startup coverage assertion that makes this state unreachable inside a Sim is itself tested (D32 was caught), but the suite builds bare pipelines directly and never drives this path. |
| D34 | CommandPipeline | validation budget ignored (unbounded per-tick validation) | SURVIVED | GENUINE | Probe P4. The declared per-tick validation budget stops being enforced: 24 queued envelopes are all examined in one tick instead of 16. The budget is also a term in the constructor acknowledgement-demand arithmetic, so removing it invalidates that bound as well. |
| D35 | CommandPipeline | request-shape guard on command names disabled | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an outcome-shaped command name is caught by the guard (no violation was raised) |
| D36 | CommandPipeline | submission window counter not cleared each validation phase | SURVIVED | GENUINE | Probe P4. The per-session rate window is never cleared, so a session that reaches its limit once is RATE_LIMITED for the rest of the connection: after two further ticks a legitimate submission is refused. No scenario submits across a window boundary. |
| D37 | CommandPipeline | validated sequence watermark not advanced on acceptance | SURVIVED | EQUIVALENT | Probe P4 output identical. The validation-stage sequence watermark is fully dominated by the submit-time watermark, which is tested (D04 and D05 were caught); no envelope with a non-increasing sequence can reach validation. |
| D38 | CommandPipeline | component availability stage removed | CAUGHT | - | killed by: Exception in thread "main" java.lang.ArrayIndexOutOfBoundsException: Index 0 out of bounds for length 0 |
| D39 | CommandPipeline | resource availability stage removed | CAUGHT | - | killed by: Exception in thread "main" java.lang.ArrayIndexOutOfBoundsException: Index 0 out of bounds for length 0 |
| D40 | CommandPipeline | forgetSession does not drop the previous connection queued envelopes | SURVIVED | GENUINE | Probe P4. A closed connection leaves two envelopes queued; the next tick validates them and emits two acknowledgements addressed to a transport that no longer exists, instead of discarding them with a counter as the class documents. |

### Batch E - ReplicationBuilder + CausalJournal

| ID | file | mutation | result | class | reasoning / killed by |
|---|---|---|---|---|---|
| E01 | ReplicationBuilder | observer cardinality cap removed | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an observer beyond the configured live limit is refused before allocation |
| E02 | ReplicationBuilder | resync baseline allocated for an observer that never subscribed | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a resync baseline is refused for an observer that never subscribed, so the admission cap cannot be walked around by as |
| E03 | ReplicationBuilder | per-observer entitlement gate on serialisation removed | SURVIVED | EQUIVALENT | Probe P5 output identical. emit builds the field map exclusively from observer.entitledFields, so a payload with an unentitled field cannot be constructed on that path; the gate is a backstop and the suite calls assertNoHiddenFields directly (Scenarios line 1519), which still fails in the mutant. |
| E04 | ReplicationBuilder | payload projects every field of the aggregate, not the entitled set | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: payload for observer 100 carries unentitled field 'shieldFore'; per-observer projection is the only permitted serialisation so |
| E05 | ReplicationBuilder | a refused causal event no longer requests a resync | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: causal overflow requires an observer resync |
| E06 | ReplicationBuilder | observer leaves the replaying state before the buffer has drained (rev-4 bug) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the last queued durable delta carries the newest committed value: a delta derived during replay buffers behind the rep |
| E07 | ReplicationBuilder | journal per-tick overflow no longer flags affected observers for resync | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: and the ship's observer is flagged for resync in the same tick, so a causal event lost before P9 cannot leave a client |
| E08 | ReplicationBuilder | resync buffer overflow grows the buffer instead of restarting the baseline | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the resync buffer holds them |
| E09 | ReplicationBuilder | derivation rebuilds every observer payload regardless of change | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an unchanged observer costs a set lookup rather than a rebuilt payload |
| E10 | ReplicationBuilder | replay budget per tick ignored | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: with more buffered deltas than the replay budget the baseline is not yet complete |
| E11 | ReplicationBuilder | disconnect leaves the observer outbound queues allocated | SURVIVED | GENUINE | Probe P5. Forty connect/disconnect cycles leave 40 orphaned queue sets and 240 bounded queues behind with zero observers subscribed. The admission cap still works, so the leak is invisible to it, and the sweep bound is never evaluated after enough churn. |
| E12 | ReplicationBuilder | causal-event stream uses DROP_OLDEST instead of REJECT_NEW | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the third causal payload increments the refusal count exactly once (expected 1, got 0) |
| E13 | ReplicationBuilder | derive phase gate removed | SURVIVED | EQUIVALENT | Probe PD: both trees refuse. Any observer with at least one entitled field makes emit call committedRead, whose own P9/P10 gate fires; the derive gate only changes which message is raised. |
| E14 | ReplicationBuilder | structural aggregate change no longer marks an observer changed | SURVIVED | GENUINE | Probe P5. A change confined to the structural aggregate stops producing any payload at all (payloads:1 -> payloads:0), so hull and topology changes would never reach a client. This is the exact revision-2 defect the code comment says was fixed, in mirror image. |
| E15 | ReplicationBuilder | payload for an unsubscribed observer is enqueued into a fresh queue set | SURVIVED | EQUIVALENT | Probe P5 output identical. enqueue is only ever reached for an observer in the observers map (derive iterates that map, completeSnapshot only runs for a live resync buffer, and disconnect clears both), so the "not subscribed" branch is dead. |
| E16 | ReplicationBuilder | replication capacity validation removed from the constructor | SURVIVED | GENUINE | Unexercised guard. Probe PG: replication is constructed with a zero outbound capacity. The journal and the queue have scenarios for the same class of check; replication does not. |
| E17 | CausalJournal | client-facing classification narrowed to PRESENTATION only | SURVIVED | GENUINE | Probe P5. An entry whose consumers are TASK and ALERT but not PRESENTATION stops counting as client facing: the per-tick append bound drops it, clientFacingTickDrops stays 0 and the ship observers are never flagged for resync. Nothing in Sim emits such an entry, but the journal is a general API and the classification rule covers three consumers. |
| E18 | CausalJournal | per-tick append overflow no longer records the affected ship | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: and the ship's observer is flagged for resync in the same tick, so a causal event lost before P9 cannot leave a client |
| E19 | CausalJournal | global detail retention cap removed | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: retained detail stays inside the global cap across every ship |
| E20 | CausalJournal | per-ship detail ring cap removed | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the detail ring stays inside its per-ship capacity (expected 3, got 5) |
| E21 | CausalJournal | evicted fact dropped silently when the aggregate table is full | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the residual contains exactly rare0 and the first novel event (expected 2, got 1) |
| E22 | CausalJournal | aggregate slot admission off-by-one (insert past the cap) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the global aggregate ceiling holds under pressure from more ships than it has slots: an aggregate is inserted only onc |
| E23 | CausalJournal | lost fact is not counted as dropped | SURVIVED | GENUINE | Probe P5. In a journal whose global aggregate cap is smaller than demand, three facts are genuinely lost while droppedFacts reports 0. Several scenarios assert droppedFacts == 0 as their evidence that nothing was lost, so this mutant makes that assertion vacuous. |
| E24 | CausalJournal | journal append permitted in replication and persistence phases | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the replication phase cannot author causal history (no violation was raised) |
| E25 | CausalJournal | release does not decrement the global retained-detail counter | SURVIVED | GENUINE | Probe P5. Releasing a ship no longer decrements the global retained-detail counter: it reads 2 with no ship tracked. The inflated counter drives enforceRetention to evict live history from other ships early. |
| E26 | CausalJournal | release leaves the per-ship aggregate table allocated | SURVIVED | GENUINE | Probe PR. A released ship keeps its aggregate table and its rows keep consuming the global aggregate cap (afterTables 1, afterTotal 2 with the ship retired). Over ship churn the cap fills with dead ships and new facts get folded or dropped. |
| E27 | CausalJournal | journal sequence numbers restart per ship after release | SURVIVED | GENUINE | Probe P5. The per-ship journal sequence counter survives release, one entry per ship the server has ever tracked; the declared sweep bound (128) is above any churn the scenarios produce. |
| E28 | CausalJournal | weakest-aggregate fold ignores the residual bucket exclusion | SURVIVED | GENUINE | Probe P5. Allowing the residual bucket to be selected as the weakest aggregate turns makeRoom into a livelock: the probe does not terminate within 60 seconds, because folding the residual into itself never reduces totalAggregates and the global while loop never exits. A hang inside P8 is a server stall, not a slow path. |
| E29 | CausalJournal | aggregate fold loses the count instead of preserving it | SURVIVED | GENUINE | Probe PR. Folding an aggregate discards the number of facts it stood for: the residual reports 2 instead of 5 and the table accounts for 10 facts where 13 were aggregated. The documented retention promise is that the key is lost but the count, the span and the worst severity are not. |
| E30 | CausalJournal | entriesForTick returns stale entries from a previous tick | SURVIVED | GENUINE | Probe P5. On a tick with no journal appends the previous tick entries are replayed to P9, so the observer receives a second CAUSAL_EVENT payload carrying the same journal references [1, 2]. Clients would see duplicated combat history. |
| E31 | CausalJournal | journal retention constructor validation removed | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the causal journal cannot be given unbounded retention (expected a violation mentioning 'must be bounded', got 'a per- |
| E32 | CausalJournal | residual-slot requirement for the aggregate table removed | SURVIVED | GENUINE | Unexercised guard. Probe PG: a journal is constructed with a per-ship aggregate table of one, which leaves no residual slot, so evicted facts are dropped instead of folded. |

### Batch F - TopologyJobs + BoundedQueue + TickEngine + Phase + Immutability

| ID | file | mutation | result | class | reasoning / killed by |
|---|---|---|---|---|---|
| F01 | TopologyJobs | topology result published despite a changed ship epoch | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a completed job whose active owner changed epoch is rejected exactly EPOCH_CHANGED (expected 1, got 0) |
| F02 | TopologyJobs | topology result published despite a superseded region version | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a topology result computed from an older region version is rejected, not applied |
| F03 | TopologyJobs | rejected topology result does not return its rebuild obligation | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: returned obligations are counted for the #3 backpressure budget |
| F04 | TopologyJobs | fence does not cancel running topology jobs for the ship | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the cooperatively cancelled job is rejected for exactly CANCELLED (expected 1, got 0) |
| F05 | TopologyJobs | completion capacity arithmetic contradiction allowed at construction | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a completion queue too small to hold everything in flight is refused, because a finished job that cannot be recorded w |
| F06 | TopologyJobs | in-flight region marker not cleared when a job completes | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a topology result computed from an older region version is rejected, not applied |
| F07 | TopologyJobs | worker concurrency ceiling ignored | SURVIVED | GENUINE | Probe P7b. The worker pool runs 5 jobs concurrently against a declared maximum of 2. BoundedSweep does detect it when asked (Finding[TopologyJobs.running, 5 exceeds evaluated maximum 2]); no scenario evaluates the sweep while jobs are still running, so the ceiling is asserted only where it cannot be violated. |
| F08 | TopologyJobs | job publication does not require a still-ACTIVE ship | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a completed job whose owner departed is rejected exactly SHIP_NOT_ACTIVE (expected 1, got 0) |
| F09 | TopologyJobs | completed queue refusal silently ignored instead of failing loudly | SURVIVED | EQUIVALENT | Unreachable by construction. The constructor refuses completedCapacity below queueCapacity plus maxConcurrent and that check is tested (F05 was caught), so everything that can be pending or running fits and completed.offer cannot refuse. |
| F10 | TopologyJobs | fence does not clear the in-flight region markers for the ship | SURVIVED | GENUINE | Probe PR. After a fence evicts a pending job the region stays marked in flight forever, so P4 refuses to reschedule it and the rebuild obligation is never met. The model even has an invariant method for it - inFlightSetConsistent() returns false in the mutant - but no scenario calls it in that state. |
| F11 | TopologyJobs | cancelled job publishes its stale result | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the cooperatively cancelled job is rejected for exactly CANCELLED (expected 1, got 0) |
| F12 | TopologyJobs | topology results published while the server is quiescing | SURVIVED | GENUINE | Probe PR. Completed topology results are published while the server is quiescing (published:1, SERVER_QUIESCING rejections 0). |
| F13 | TopologyJobs | enqueue phase gate removed | SURVIVED | GENUINE | Unexercised guard. Probe PG: a topology job is enqueued from P5. Nothing downstream re-checks the phase, unlike the derive case. |
| F14 | BoundedQueue | bounded queue capacity no longer enforced for REJECT_NEW/DROP_OLDEST | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a bounded result ring drops superseded frames instead of growing |
| F15 | BoundedQueue | coalescing queue capacity no longer enforced | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: topology scheduling refuses work beyond its bounded queue and reports it |
| F16 | BoundedQueue | superseded entry is replaced without telling its owner | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the burst really did produce several rejections in one tick |
| F17 | BoundedQueue | dropped-oldest entry is not reported to the owner | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a presentation-consumer entry really was dropped by the per-tick bound |
| F18 | BoundedQueue | queue constructor accepts a non-positive capacity | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an unbounded queue cannot be constructed (no violation was raised) |
| F19 | BoundedQueue | COALESCE queue accepted without a coalescing key | SURVIVED | GENUINE | Unexercised guard. Probe PG: a COALESCE queue with no coalescing key is constructed and fails later with a NullPointerException instead of a SpecViolation at construction. |
| F20 | BoundedQueue | requeue may exceed the declared capacity | SURVIVED | EQUIVALENT | Unreachable by construction. Both requeue call sites (Sim.p2 and Sim.p7) return entries that were polled or drained from the same queue earlier in the same phase, and nothing else enqueues in between, so occupancy can never exceed capacity. |
| F21 | BoundedQueue | evictMatching does not report evicted entries to the owner | SURVIVED | GENUINE | Probe P4. Evicted entries stop being reported to the owner, which changes the accounting a closed session produces (SUPERSEDED delta 1 -> 0). Worth noting the stock behaviour the probe exposes: forgetSession counts the same dropped envelope once as SUPERSEDED and once as NOT_AUTHENTICATED, while fenceShip explicitly corrects that double count. Diagnostics only, no state effect. |
| F22 | BoundedQueue | drain leaves the coalescing index populated | SURVIVED | EQUIVALENT | Unreachable by construction. drain() is only called on a COALESCE queue in ReplicationBuilder.disconnect, where the whole queue set is discarded in the same statement, so a stale coalescing index can never be consulted. |
| F23 | BoundedQueue | poll leaves the coalescing index pointing at a polled entry | SURVIVED | EQUIVALENT | Unreachable by construction. poll() is only called on a COALESCE queue in TopologyJobs.advanceWorkers, and regionsInFlight forbids a second job for the same ship and region while the first is pending or running, so no later offer can match the stale index entry. |
| F24 | BoundedQueue | view exposes the live deque instead of a copy | SURVIVED | EQUIVALENT | Semantically inert. Both forms return a snapshot copy of the deque; only the mutability of the copy differs and no caller mutates a view. |
| F25 | TickEngine | phase order no longer enforced | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a phase cannot be skipped to reach the commit stage early (no violation was raised) |
| F26 | TickEngine | requirePhase never refuses | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an actuator frame cannot be published before the tick has committed (no violation was raised) |
| F27 | TickEngine | state read barrier no longer refuses reads | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: early validation stages cannot use state reads as an existence oracle (no violation was raised) |
| F28 | TickEngine | withStateReadsClosed does not actually close state reads | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: early validation stages cannot use state reads as an existence oracle (no violation was raised) |
| F29 | TickEngine | a tick may end before its last phase | SURVIVED | GENUINE | Unexercised guard. Probe PG: a tick may be ended at P0. Phase skipping forward is covered (F25 was caught); ending a tick early is not. |
| F30 | TickEngine | a tick may be re-entered without completing | SURVIVED | GENUINE | Unexercised guard. Probe PG: an open tick may be re-entered, which would let two tick pipelines interleave. |
| F31 | TickEngine | phases may be entered outside a tick | SURVIVED | GENUINE | Unexercised guard. Probe PG: a phase may be entered with no tick open. |
| F32 | Phase | structure freeze widened to the solver phases | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a solver cannot change structure mid-tick (no violation was raised) |
| F33 | Phase | system mutation permitted in the interaction phase | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: P7 rejects a direct throttle mutation (no violation was raised) |
| F34 | Phase | lifecycle transitions permitted in the physics ingest phase | SURVIVED | GENUINE | Probe PR. Widening the lifecycle-transition phase set to include P1 is not detected, because the scenario that proves the rule uses a single witness phase. In the mutant a ship can be moved to MISSING in the middle of physics ingest, which is the ordering P0 exists to settle. |
| F35 | Phase | journal append permitted in every phase | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the replication phase cannot author causal history (no violation was raised) |
| F36 | Immutability | cross-thread payload may carry a mutable collection | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a mutable collection cannot cross the physics thread boundary (no violation was raised) |
| F37 | Immutability | cross-thread payload may be an arbitrary non-record object | CAUGHT | - | killed by: Exception in thread "main" java.lang.NullPointerException: Cannot read the array length because "<local4>" is null |
| F38 | Immutability | unmodifiable view over a live collection accepted across the boundary | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an unmodifiable view over a collection the sender still owns is refused, because the sender can still mutate it while  |
| F39 | Immutability | mutable array accepted in a cross-thread payload | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an array cannot cross the physics thread boundary (expected a violation mentioning 'mutable array', got 'cross-thread  |
| F40 | Immutability | nesting depth bound removed | SURVIVED | GENUINE | Unexercised guard. Probe PG: a payload nested twelve deep crosses the boundary. The suite drives the immutability gate directly for four other refusals, so this is a gap in a directly tested API rather than an unreachable path. |

### Batch G - Sim (phases P0-P10)

| ID | file | mutation | result | class | reasoning / killed by |
|---|---|---|---|---|---|
| G01 | Sim | worst-case acknowledgement demand counts one fence phase instead of two (rev-5 bug) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: and the declared worst case counts both fence phases: a channel of 175 is refused, because G4 permits a lifecycle depa |
| G02 | Sim | acknowledgement capacity accounting removed from startup | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an acknowledgement channel too small for the tick's worst-case demand is refused at construction, because C1 promises  |
| G03 | Sim | duplicate acknowledgement key recorded before the queue accepts it (rev-4 bug) | SURVIVED | EQUIVALENT | Probe P6 output identical. The only path where the ordering matters is a refused acknowledgement, and both trees throw the same SpecViolation there; the constructor demand bound makes the refusal itself unreachable. |
| G04 | Sim | duplicate acknowledgement suppression removed | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: duplicate accepted commands produce one acknowledgement queue entry (expected 1, got 2) |
| G05 | Sim | fenced command envelopes are not acknowledged | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: both evicted envelopes are acknowledged: an action command is not silently dropped just because its queue does not coa |
| G06 | Sim | fence does not evict queued interactions for the departing ship | SURVIVED | EQUIVALENT | Probe P6 output identical (hull 100, nothing queued, in both trees). P7 drains pendingInteractions every tick and drops any hit whose ship is not ACTIVE, so a hit cannot survive a departure and land on a later incarnation; the fence eviction is redundant with that drop. |
| G07 | Sim | fence does not evict queued structure events for the departing ship | SURVIVED | GENUINE | Probe P6. Unlike interactions, deferred structure events are requeued rather than dropped, so without the fence eviction an event authored for the departed incarnation is applied to the ship that comes back: hullFore becomes 7 on the new incarnation where the stock model leaves it at 100. |
| G08 | Sim | fence leaves the in-flight index build for the departing ship | SURVIVED | GENUINE | Probe P7b. Leaving lastSolvedTick behind means a returning ship is treated as recently solved: its first ACTIVE tick performs no solve at all (system version delta 0 against 2), and it stays stale for up to the whole solve cadence. The indexBuilds half of the same removal is dead cleanup, since an ACTIVE ship never holds an index build. |
| G09 | Sim | command rejections are not acknowledged in the same tick | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: every submitted command is answered in the same tick: none is silently dropped (expected 2, got 1) |
| G10 | Sim | one journal entry per rejection instead of one bounded summary | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: and they produce exactly one summary journal entry, not one entry each ? a size bound alone would pass with one entry  |
| G11 | Sim | accepted commands are not acknowledged in P8 | SURVIVED | GENUINE | Probe P4. When an acknowledgement is refused as a duplicate, the journal entry is written anyway, so one command produces two "command applied" entries. The suite has the duplicate fixture (G04 was caught on the acknowledgement count) but asserts nothing about the journal. |
| G12 | Sim | accepted command/version evidence count mismatch not detected | SURVIVED | EQUIVALENT | Probe P6 output identical. P6 appends exactly one VersionChange per accepted command and P0 clears the list every tick, so the two counts cannot diverge; this is a self-consistency assertion over code that cannot disagree. |
| G13 | Sim | hit outcome journalled even when its plan was never committed | CAUGHT | - | killed by: Exception in thread "main" java.lang.NullPointerException: Cannot invoke "dev.voidcraft.verification.issue2.tick.AuthoritativeState$CommittedPlan.vers |
| G14 | Sim | per-tick mutation budget removed from interaction resolution | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: work beyond the budget is deferred rather than dropped |
| G15 | Sim | forward-progress guarantee removed: an over-budget hit is deferred forever | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an interaction larger than the whole budget is still admitted first, so backpressure cannot starve it forever |
| G16 | Sim | interaction admission rotation replaced by raw ship id order | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: and the ship behind it is not starved: the admission order rotates over the ship's index in the active set, so ship 6' |
| G17 | Sim | interaction rotation aliases ship ids through a modulus (rev-3 bug) | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: and the ship behind it is not starved: the admission order rotates over the ship's index in the active set, so ship 6' |
| G18 | Sim | interactions for a non-ACTIVE ship are resolved anyway | SURVIVED | GENUINE | Probe P6. A hit whose ship is no longer ACTIVE is staged instead of dropped: it consumes a staged-plan slot and mutation budget that a live ship could have used, is refused at commit (LIFECYCLE_CHANGED 1 against 0) and its INTERACTION_DROPPED diagnostic disappears. |
| G19 | Sim | deferred structure events are not returned to their queue | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the deferred structure event remains queued under the bounded examined-work budget (expected 1, got 0) |
| G20 | Sim | structure-event budget removed | SURVIVED | GENUINE | Probe P6. The declared per-phase structure-event budget stops being enforced: all 12 queued events are applied in one tick instead of 8 with 4 deferred. |
| G21 | Sim | structure events applied to a ship that is not ACTIVE | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a DISCOVERED ship's deferred structure event does not mutate hull (expected 100, got 7) |
| G22 | Sim | dirty region for a non-ACTIVE ship is dropped instead of held | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the exact inactive topology region inactive:ship1 remains dirty |
| G23 | Sim | a region refused by a full topology queue loses its obligation | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: refused topology region zone2:ship1 remains exactly dirty |
| G24 | Sim | actuator frames published for every ship even while quiescing | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: actuator frame for ship 1 published while the server is quiescing |
| G25 | Sim | a ship leaving ACTIVE keeps its actuator generation and physics state | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: and so are its physics structures |
| G26 | Sim | penetrating damage does not advance the actuator generation | SURVIVED | GENUINE | Probe P1. Penetrating damage no longer advances the actuator generation, so a physics result produced from the pre-damage actuator set is accepted instead of being refused ACTUATOR_GENERATION_STALE. The consumer side of that rule is tested (A04 was caught); the producer side is not. |
| G27 | Sim | penetrating damage does not invalidate the region topology | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: combat damage invalidates topology in P8, after P4 has already run (expected P8_COMMIT, got null) |
| G28 | Sim | the tick dirty sets are never cleared | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an idle fleet performs no power or systems solve at all: work scales with changed and active state, not with the numbe |
| G29 | Sim | acknowledgement queue is not drained at the start of the tick | SURVIVED | GENUINE | Probe P6. Acknowledgements accumulate across ticks (1 2 3 4 5) instead of being drained at P0, which both breaks the same-tick acknowledgement semantics and walks the bounded ack channel toward the capacity the constructor sized for one tick. |
| G30 | Sim | index build completes in one tick regardless of the configured steps | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a rehydrated ship is DISCOVERED until its derived indexes are actually built (expected DISCOVERED, got ACTIVE) |
| G31 | Sim | rediscovered ship with no rehydration source is activated anyway | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: aggregate ship:9 was never declared |
| G32 | Sim | persistence failure is treated as an acknowledgement | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: a failed final write quarantines the ship as MISSING instead of losing it quietly (expected MISSING, got SUSPENDED) |
| G33 | Sim | journal is not released after a ship state is durably persisted | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the ship's journal is released once its write is durable |
| G34 | Sim | dirty region name no longer required to name its ship | SURVIVED | GENUINE | Unexercised guard. Probe PG: a dirty region that does not name its ship is accepted and silently attributed to ship 0, so the region is requeued forever and never rebuilt. Region names come from scenario-supplied structure events, so this is reachable input. |
| G35 | Sim | working set ignores ships with pending interactions | SURVIVED | GENUINE | Probe P6. A ship with a queued interaction is no longer solved before the interaction lands (system version delta 1 against 3), so shields and thrust are computed from a stale power solve on exactly the tick that damage arrives. |
| G36 | Sim | working set ignores ships commanded this tick | SURVIVED | GENUINE | Probe P6. A commanded ship is dropped from the P5 power working set (delta 2 against 3). P6 masks most of the effect because applying the command marks the ship dirty, so the residue is a stale power figure on the tick a command lands. |
| G37 | Sim | solve cadence ignored: every active ship is solved every tick | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: an idle fleet performs no power or systems solve at all: work scales with changed and active state, not with the numbe |
| G38 | Sim | thrust computed even with no available power | SURVIVED | GENUINE | Probe P6. Thrust is produced from a ship with zero available power (thrust 20 against 0). This is model arithmetic rather than an architecture rule, but it is the arithmetic the ordering checks are read through. |
| G40 | Sim | client-facing journal overflow no longer triggers observer resync in P9 | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: and the ship's observer is flagged for resync in the same tick, so a causal event lost before P9 cannot leave a client |
| G41 | Sim | persistence records are enqueued without the coalescing ship key | SURVIVED | GENUINE | Probe P6. Changing the persistence record key breaks per-ship coalescing: the queue keeps both the periodic and the final snapshot for one ship instead of one record. The queue stays bounded, so the effect is occupancy and the "one record per ship" property, not a leak. |
| G42 | Sim | snapshot export omits the aggregate versions | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the exported record carries the version it was saved at (expected 1, got 0) |
| G43 | Sim | quiescing ship no longer enqueues a final persistence snapshot | SURVIVED | GENUINE | Probe P6. The final snapshot is never enqueued yet the ship is still marked awaiting persistence and then SUSPENDED: persistence is acknowledged for a write that was never queued, and the queue after suspension holds only the ordinary periodic record. |
| G44 | Sim | interaction resolution runs shield arithmetic against stale running state | CAUGHT | - | killed by: SCENARIO SUITE ABORTED: FAILED: the second hit sees the running intra-phase shield state, not the pre-tick value |

## Probe reproductions

Each probe is a throwaway class compiled into a copy of the tree under /tmp and
run twice: once against the stock sources and once against the mutated sources.
The stock output is printed in full; for each mutant only the lines that differ
are shown, so every quoted pair is a real before/after from the same probe.


### Probe PG - defensive guards, exercised by direct call

```
=== STOCK ===
A18-publish-while-quiescing = REFUSED: actuator frame for ship 1 published while the server is quiescing
B08-invalidate-region-in-P5 = REFUSED: topology invalidation of region late:ship1 attempted in P5_SOLVE_POWER; invalidation accompanies
B13-committed-read-in-P5 = REFUSED: reading committed state is only permitted in P9_DERIVE_REPLICATION, P10_PERSIST_AND_PUBLISH but
B14-dirty-set-read-in-P5 = REFUSED: reading the tick's dirty aggregate set is only permitted in P9_DERIVE_REPLICATION, P10_PERSIST_A
B15-system-write-to-structural-aggregate = REFUSED: aggregate hull:1 is structural state and cannot be mutated through the other class
C08-index-build-published-for-ACTIVE = REFUSED: index build published for ship 1 in state ACTIVE
C12-persistence-ack-for-ACTIVE = REFUSED: persistence acknowledged for ship 1 which is ACTIVE, not QUIESCING
C16-dimension-change-without-RECONCILING = REFUSED: ship 1 must be RECONCILING before a dimension change; was ACTIVE
C21-lifecycle-zero-deadline = REFUSED: lifecycle deadlines and retention must be bounded and positive
D33-apply-with-no-handler = REFUSED: no handler registered for SET_THROTTLE; startup handler coverage was violated
E16-replication-zero-capacity = REFUSED: replication capacities and replay budget must be bounded and positive
E32-journal-aggregate-table-of-one = REFUSED: a per-ship aggregate table needs room for at least one key and the residual bucket, or no fact c
F13-enqueue-topology-job-in-P5 = REFUSED: enqueuing a topology job is only permitted in P4_PUBLISH_TOPOLOGY but was attempted in P5_SOLVE_
F19-coalescing-queue-without-key = REFUSED: queue probe uses COALESCE without a coalescing key
F29-end-tick-before-the-last-phase = REFUSED: tick 1 ended at P0_RECONCILE_LIFECYCLE instead of P10_PERSIST_AND_PUBLISH
F30-re-enter-an-open-tick = REFUSED: tick 1 was never completed; a phase pipeline cannot be re-entered
F31-enter-a-phase-outside-a-tick = REFUSED: phase P0_RECONCILE_LIFECYCLE entered outside a tick
F40-payload-nested-beyond-the-bound = REFUSED: cross-thread payload frame[][][][][][][][][] nests deeper than the approved bound
G34-dirty-region-that-names-no-ship = REFUSED: dirty region 'orphanregion' does not name its ship; every derived work item must carry its owner
=== MUTANT A18 : publish actuator frames even while the server is quiescing ===
  STOCK : A18-publish-while-quiescing = REFUSED: actuator frame for ship 1 published while the server is quiescing
  MUTANT: A18-publish-while-quiescing = ACCEPTED (no violation raised)
=== MUTANT B08 : topology invalidation phase guard removed ===
  STOCK : B08-invalidate-region-in-P5 = REFUSED: topology invalidation of region late:ship1 attempted in P5_SOLVE_POWER; invalidation accompanies
  MUTANT: B08-invalidate-region-in-P5 = ACCEPTED (no violation raised)
=== MUTANT B13 : committedRead phase gate removed ===
  STOCK : B13-committed-read-in-P5 = REFUSED: reading committed state is only permitted in P9_DERIVE_REPLICATION, P10_PERSIST_AND_PUBLISH but
  MUTANT: B13-committed-read-in-P5 = ACCEPTED (no violation raised)
=== MUTANT B14 : dirty-aggregate publication phase gate removed ===
  STOCK : B14-dirty-set-read-in-P5 = REFUSED: reading the tick's dirty aggregate set is only permitted in P9_DERIVE_REPLICATION, P10_PERSIST_A
  MUTANT: B14-dirty-set-read-in-P5 = ACCEPTED (no violation raised)
=== MUTANT B15 : structural/system aggregate class confusion allowed ===
  STOCK : B15-system-write-to-structural-aggregate = REFUSED: aggregate hull:1 is structural state and cannot be mutated through the other class
  MUTANT: B15-system-write-to-structural-aggregate = ACCEPTED (no violation raised)
=== MUTANT C08 : index build may publish for a ship in any state ===
  STOCK : C08-index-build-published-for-ACTIVE = REFUSED: index build published for ship 1 in state ACTIVE
  MUTANT: C08-index-build-published-for-ACTIVE = REFUSED: illegal ship lifecycle transition ACTIVE -> ACTIVE for ship 1
=== MUTANT C12 : persistence acknowledged for a ship that is not QUIESCING ===
  STOCK : C12-persistence-ack-for-ACTIVE = REFUSED: persistence acknowledged for ship 1 which is ACTIVE, not QUIESCING
  MUTANT: C12-persistence-ack-for-ACTIVE = REFUSED: illegal ship lifecycle transition ACTIVE -> SUSPENDED for ship 1
=== MUTANT C16 : dimension change permitted from any state, not only RECONCILING ===
  STOCK : C16-dimension-change-without-RECONCILING = REFUSED: ship 1 must be RECONCILING before a dimension change; was ACTIVE
  MUTANT: C16-dimension-change-without-RECONCILING = ACCEPTED (no violation raised)
=== MUTANT C21 : constructor accepts non-positive deadlines and retention windows ===
  STOCK : C21-lifecycle-zero-deadline = REFUSED: lifecycle deadlines and retention must be bounded and positive
  MUTANT: C21-lifecycle-zero-deadline = ACCEPTED (no violation raised)
=== MUTANT D33 : missing handler silently ignored at apply time ===
  STOCK : D33-apply-with-no-handler = REFUSED: no handler registered for SET_THROTTLE; startup handler coverage was violated
  MUTANT: D33-apply-with-no-handler = ACCEPTED (no violation raised)
=== MUTANT E16 : replication capacity validation removed from the constructor ===
  STOCK : E16-replication-zero-capacity = REFUSED: replication capacities and replay budget must be bounded and positive
  MUTANT: E16-replication-zero-capacity = ACCEPTED (no violation raised)
=== MUTANT E32 : residual-slot requirement for the aggregate table removed ===
  STOCK : E32-journal-aggregate-table-of-one = REFUSED: a per-ship aggregate table needs room for at least one key and the residual bucket, or no fact c
  MUTANT: E32-journal-aggregate-table-of-one = ACCEPTED (no violation raised)
=== MUTANT F13 : enqueue phase gate removed ===
  STOCK : F13-enqueue-topology-job-in-P5 = REFUSED: enqueuing a topology job is only permitted in P4_PUBLISH_TOPOLOGY but was attempted in P5_SOLVE_
  MUTANT: F13-enqueue-topology-job-in-P5 = ACCEPTED (no violation raised)
=== MUTANT F19 : COALESCE queue accepted without a coalescing key ===
  STOCK : F19-coalescing-queue-without-key = REFUSED: queue probe uses COALESCE without a coalescing key
  MUTANT: F19-coalescing-queue-without-key = NullPointerException: Cannot invoke "java.util.function.Function.apply(Object)" because "this.coalescingKey" is null
=== MUTANT F29 : a tick may end before its last phase ===
  STOCK : F29-end-tick-before-the-last-phase = REFUSED: tick 1 ended at P0_RECONCILE_LIFECYCLE instead of P10_PERSIST_AND_PUBLISH
  MUTANT: F29-end-tick-before-the-last-phase = ACCEPTED (no violation raised)
=== MUTANT F30 : a tick may be re-entered without completing ===
  STOCK : F30-re-enter-an-open-tick = REFUSED: tick 1 was never completed; a phase pipeline cannot be re-entered
  MUTANT: F30-re-enter-an-open-tick = ACCEPTED (no violation raised)
=== MUTANT F31 : phases may be entered outside a tick ===
  STOCK : F31-enter-a-phase-outside-a-tick = REFUSED: phase P0_RECONCILE_LIFECYCLE entered outside a tick
  MUTANT: F31-enter-a-phase-outside-a-tick = ACCEPTED (no violation raised)
=== MUTANT F40 : nesting depth bound removed ===
  STOCK : F40-payload-nested-beyond-the-bound = REFUSED: cross-thread payload frame[][][][][][][][][] nests deeper than the approved bound
  MUTANT: F40-payload-nested-beyond-the-bound = ACCEPTED (no violation raised)
=== MUTANT G34 : dirty region name no longer required to name its ship ===
  STOCK : G34-dirty-region-that-names-no-ship = REFUSED: dirty region 'orphanregion' does not name its ship; every derived work item must carry its owner
  MUTANT: G34-dirty-region-that-names-no-ship = ACCEPTED (no violation raised)
```

### Probe P1 - physics bridge staleness, watermark, generation

```
=== STOCK ===
A07-duplicate-frame-version = REFUSED: actuator frame version 3 for ship 1 is not newer than 3; frame versions must increase monotonically per ship
A13-watermark-resets-after-oscillation = 0
A13-stale-index-20-accepted = 0 rejected=1
A17-far-forward-frame = accepted:0 rejected:[ship=1 frameVersion=1 physTick=1000000 reason=IMPLAUSIBLE_TICK_INDEX]
A17-next-legitimate-frame = accepted:1 rejected:[]
A19-physics-maps = atRetire[watermarks=0,streaks=0,publishedVersions=0] afterRelease[watermarks=0,streaks=0,publishedVersions=0]
G26-generation = before:1 after:2
G26-preDamage-frame = accepted:0 rejected:[ship=1 frameVersion=1 physTick=900 reason=ACTUATOR_GENERATION_STALE]
=== MUTANT A07 : actuator frame version monotonic -> non-strict (allow repeat) ===
  STOCK : A07-duplicate-frame-version = REFUSED: actuator frame version 3 for ship 1 is not newer than 3; frame versions must increase monotonically per ship
  MUTANT: A07-duplicate-frame-version = ACCEPTED a second actuator frame carrying frameVersion 3
=== MUTANT A13 : watermark-reset run tracks max instead of previous index (rev-3 bug) ===
  STOCK : A13-watermark-resets-after-oscillation = 0
  MUTANT: A13-watermark-resets-after-oscillation = 1
  STOCK : A13-stale-index-20-accepted = 0 rejected=1
  MUTANT: A13-stale-index-20-accepted = 1 rejected=0
=== MUTANT A17 : drop MAX_PHYS_TICK_JUMP forward-jump guard ===
  STOCK : A17-far-forward-frame = accepted:0 rejected:[ship=1 frameVersion=1 physTick=1000000 reason=IMPLAUSIBLE_TICK_INDEX]
  MUTANT: A17-far-forward-frame = accepted:1 rejected:[]
  STOCK : A17-next-legitimate-frame = accepted:1 rejected:[]
  MUTANT: A17-next-legitimate-frame = accepted:0 rejected:[ship=1 frameVersion=1 physTick=101 reason=OUT_OF_ORDER]
=== MUTANT A19 : releaseShip leaves the watermark and streak state behind ===
  (identical to stock on every probe line)
=== MUTANT G26 : penetrating damage does not advance the actuator generation ===
  STOCK : G26-generation = before:1 after:2
  MUTANT: G26-generation = before:1 after:1
  STOCK : G26-preDamage-frame = accepted:0 rejected:[ship=1 frameVersion=1 physTick=900 reason=ACTUATOR_GENERATION_STALE]
  MUTANT: G26-preDamage-frame = accepted:1 rejected:[]
```

### Probe P4 - command surface: authority, replay, fairness, budgets

```
=== STOCK ===
D03-same-sequence-twice = first:true repeat:false replayRejections:1 supersededAcks:0 throttle:3
D10-lease-holder-still-session-900 = true heldIncarnation:1
D10-other-connection-outcome = accepted:0 rejected:NO_CONTROL_LEASE throttleNow:0
D26-in-session-drain-order = accept#1 accept#2
D34-validation-in-one-tick = queued:24 examined:16 backlogAfter:8
D36-window = usedInFirstTick:16 acceptedAfterTwoTicks:true rateLimited:0
D40-backlog-after-close = 0 supersededCountDelta:1
D40-answers-to-a-dead-connection = acks:0 rejectedThisTick:0
G11-duplicate-command = acks:1 journalCommandEntries:1 duplicatesRefused:1
=== MUTANT D03 : submit-time replay watermark check weakened to strictly-less ===
  STOCK : D03-same-sequence-twice = first:true repeat:false replayRejections:1 supersededAcks:0 throttle:3
  MUTANT: D03-same-sequence-twice = first:true repeat:true replayRejections:0 supersededAcks:1 throttle:3
=== MUTANT D10 : lease bound to actor rather than to the session incarnation ===
  STOCK : D10-other-connection-outcome = accepted:0 rejected:NO_CONTROL_LEASE throttleNow:0
  MUTANT: D10-other-connection-outcome = accepted:1 rejected:none throttleNow:7
=== MUTANT D17 : per-session sequence ordering check weakened at validation ===
  (identical to stock on every probe line)
=== MUTANT D26 : earliestForSession returns the highest pending sequence ===
  STOCK : D26-in-session-drain-order = accept#1 accept#2
  MUTANT: D26-in-session-drain-order = accept#2 reject#1=REPLAY_OR_SEQUENCE
=== MUTANT D34 : validation budget ignored (unbounded per-tick validation) ===
  STOCK : D34-validation-in-one-tick = queued:24 examined:16 backlogAfter:8
  MUTANT: D34-validation-in-one-tick = queued:24 examined:24 backlogAfter:0
=== MUTANT D36 : submission window counter not cleared each validation phase ===
  STOCK : D36-window = usedInFirstTick:16 acceptedAfterTwoTicks:true rateLimited:0
  MUTANT: D36-window = usedInFirstTick:16 acceptedAfterTwoTicks:false rateLimited:1
=== MUTANT D37 : validated sequence watermark not advanced on acceptance ===
  (identical to stock on every probe line)
=== MUTANT D40 : forgetSession does not drop the previous connection queued envelopes ===
  STOCK : D40-backlog-after-close = 0 supersededCountDelta:1
  MUTANT: D40-backlog-after-close = 2 supersededCountDelta:0
  STOCK : D40-answers-to-a-dead-connection = acks:0 rejectedThisTick:0
  MUTANT: D40-answers-to-a-dead-connection = acks:2 rejectedThisTick:2
=== MUTANT F21 : evictMatching does not report evicted entries to the owner ===
  STOCK : D40-backlog-after-close = 0 supersededCountDelta:1
  MUTANT: D40-backlog-after-close = 0 supersededCountDelta:0
=== MUTANT G11 : accepted commands are not acknowledged in P8 ===
  STOCK : G11-duplicate-command = acks:1 journalCommandEntries:1 duplicatesRefused:1
  MUTANT: G11-duplicate-command = acks:1 journalCommandEntries:2 duplicatesRefused:1
```

### Probe P5 - causal journal retention and replication derivation

```
=== STOCK ===
E11-after-40-connect-disconnect = observers:0 queueSets:0 totalQueues:0
E14-structural-only-change = payloads:1 DURABLE_DELTA{hullFore=100, throttle=0}
E17-task-alert-entry-dropped = clientFacingDrops:1 observerNeedsResync:true
E25-27-after-release = state:RETIRED retainedDetail:0 trackedShips:0 aggregateTables:0 totalAggregates:0 sequenceCounters:0
E23-29-tight-journal = droppedFacts:3 residualFolds:3 totalAggregates:2 tables:1:other=3 2:cause0=1
E30-idle-tick = causalAfterHit:1 causalAfterIdleTick:1 refs:[1, 2]
=== MUTANT E03 : per-observer entitlement gate on serialisation removed ===
  STOCK : E14-structural-only-change = payloads:1 DURABLE_DELTA{hullFore=100, throttle=0}
  MUTANT: E14-structural-only-change = payloads:1 DURABLE_DELTA{throttle=0, hullFore=100}
=== MUTANT E11 : disconnect leaves the observer outbound queues allocated ===
  STOCK : E11-after-40-connect-disconnect = observers:0 queueSets:0 totalQueues:0
  MUTANT: E11-after-40-connect-disconnect = observers:0 queueSets:40 totalQueues:240
  STOCK : E14-structural-only-change = payloads:1 DURABLE_DELTA{hullFore=100, throttle=0}
  MUTANT: E14-structural-only-change = payloads:1 DURABLE_DELTA{throttle=0, hullFore=100}
=== MUTANT E14 : structural aggregate change no longer marks an observer changed ===
  STOCK : E14-structural-only-change = payloads:1 DURABLE_DELTA{hullFore=100, throttle=0}
  MUTANT: E14-structural-only-change = payloads:0
=== MUTANT E15 : payload for an unsubscribed observer is enqueued into a fresh queue set ===
  STOCK : E14-structural-only-change = payloads:1 DURABLE_DELTA{hullFore=100, throttle=0}
  MUTANT: E14-structural-only-change = payloads:1 DURABLE_DELTA{throttle=0, hullFore=100}
=== MUTANT E17 : client-facing classification narrowed to PRESENTATION only ===
  STOCK : E17-task-alert-entry-dropped = clientFacingDrops:1 observerNeedsResync:true
  MUTANT: E17-task-alert-entry-dropped = clientFacingDrops:0 observerNeedsResync:false
=== MUTANT E23 : lost fact is not counted as dropped ===
  STOCK : E14-structural-only-change = payloads:1 DURABLE_DELTA{hullFore=100, throttle=0}
  MUTANT: E14-structural-only-change = payloads:1 DURABLE_DELTA{throttle=0, hullFore=100}
  STOCK : E23-29-tight-journal = droppedFacts:3 residualFolds:3 totalAggregates:2 tables:1:other=3 2:cause0=1
  MUTANT: E23-29-tight-journal = droppedFacts:0 residualFolds:3 totalAggregates:2 tables:1:other=3 2:cause0=1
=== MUTANT E25 : release does not decrement the global retained-detail counter ===
  STOCK : E25-27-after-release = state:RETIRED retainedDetail:0 trackedShips:0 aggregateTables:0 totalAggregates:0 sequenceCounters:0
  MUTANT: E25-27-after-release = state:RETIRED retainedDetail:2 trackedShips:0 aggregateTables:0 totalAggregates:0 sequenceCounters:0
=== MUTANT E26 : release leaves the per-ship aggregate table allocated ===
  (identical to stock on every probe line)
=== MUTANT E27 : journal sequence numbers restart per ship after release ===
  STOCK : E25-27-after-release = state:RETIRED retainedDetail:0 trackedShips:0 aggregateTables:0 totalAggregates:0 sequenceCounters:0
  MUTANT: E25-27-after-release = state:RETIRED retainedDetail:0 trackedShips:0 aggregateTables:0 totalAggregates:0 sequenceCounters:1
=== MUTANT E28 : weakest-aggregate fold ignores the residual bucket exclusion ===
  STOCK:
   E11-after-40-connect-disconnect = observers:0 queueSets:0 totalQueues:0
   E14-structural-only-change = payloads:1 DURABLE_DELTA{hullFore=100, throttle=0}
   E17-task-alert-entry-dropped = clientFacingDrops:1 observerNeedsResync:true
   E25-27-after-release = state:RETIRED retainedDetail:0 trackedShips:0 aggregateTables:0 totalAggregates:0 sequenceCounters:0
   E23-29-tight-journal = droppedFacts:3 residualFolds:3 totalAggregates:2 tables:1:other=3 2:cause0=1
   E30-idle-tick = causalAfterHit:1 causalAfterIdleTick:1 refs:[1, 2]
  MUTANT:
   PROBE DID NOT TERMINATE WITHIN 60s (livelock)
=== MUTANT E29 : aggregate fold loses the count instead of preserving it ===
  STOCK : E14-structural-only-change = payloads:1 DURABLE_DELTA{hullFore=100, throttle=0}
  MUTANT: E14-structural-only-change = payloads:1 DURABLE_DELTA{throttle=0, hullFore=100}
=== MUTANT E30 : entriesForTick returns stale entries from a previous tick ===
  STOCK : E14-structural-only-change = payloads:1 DURABLE_DELTA{hullFore=100, throttle=0}
  MUTANT: E14-structural-only-change = payloads:1 DURABLE_DELTA{throttle=0, hullFore=100}
  STOCK : E30-idle-tick = causalAfterHit:1 causalAfterIdleTick:1 refs:[1, 2]
  MUTANT: E30-idle-tick = causalAfterHit:1 causalAfterIdleTick:2 refs:[1, 2] [1, 2]
```

### Probe PR - journal release, topology worker pool, lifecycle epochs

```
=== STOCK ===
E26-aggregate-release = beforeTables:1 beforeTotal:2 state:RETIRED afterTables:0 afterTotal:0
E29-fold = beta=4 gamma=4 other=5| factsHeld:13 aggregatedFacts:12 droppedFacts:0
F07-worker-pool = declaredMax:2 running:0 pending:3 sweepWouldReport:[]
F10-after-fence = inFlightBefore:true inFlightAfter:false pending:0 running:0 consistent:true
F12-shutdown-publication = published:0 quiescingRejections:1
F34-transition-in-P1 = REFUSED: ship lifecycle transition attempted in P1_INGEST_PHYSICS_RESULTS; lifecycle moves only in P0_RECONCILE_LIFECYCLE and P8_COMMIT
C13-C17-epochs = active:2 afterDimensionChange:4 backActive:5 staleFrame:[ship=1 frameVersion=1 physTick=500 reason=EPOCH_MISMATCH]
=== MUTANT E26 : release leaves the per-ship aggregate table allocated ===
  STOCK : E26-aggregate-release = beforeTables:1 beforeTotal:2 state:RETIRED afterTables:0 afterTotal:0
  MUTANT: E26-aggregate-release = beforeTables:1 beforeTotal:2 state:RETIRED afterTables:1 afterTotal:2
=== MUTANT E29 : aggregate fold loses the count instead of preserving it ===
  STOCK : E29-fold = beta=4 gamma=4 other=5| factsHeld:13 aggregatedFacts:12 droppedFacts:0
  MUTANT: E29-fold = beta=4 gamma=4 other=2| factsHeld:10 aggregatedFacts:12 droppedFacts:0
=== MUTANT F07 : worker concurrency ceiling ignored ===
  STOCK : F07-worker-pool = declaredMax:2 running:0 pending:3 sweepWouldReport:[]
  MUTANT: F07-worker-pool = declaredMax:2 running:0 pending:0 sweepWouldReport:[]
=== MUTANT F10 : fence does not clear the in-flight region markers for the ship ===
  STOCK : F10-after-fence = inFlightBefore:true inFlightAfter:false pending:0 running:0 consistent:true
  MUTANT: F10-after-fence = inFlightBefore:true inFlightAfter:true pending:0 running:0 consistent:false
=== MUTANT F12 : topology results published while the server is quiescing ===
  STOCK : F12-shutdown-publication = published:0 quiescingRejections:1
  MUTANT: F12-shutdown-publication = published:1 quiescingRejections:0
=== MUTANT F34 : lifecycle transitions permitted in the physics ingest phase ===
  STOCK : F34-transition-in-P1 = REFUSED: ship lifecycle transition attempted in P1_INGEST_PHYSICS_RESULTS; lifecycle moves only in P0_RECONCILE_LIFECYCLE and P8_COMMIT
  MUTANT: F34-transition-in-P1 = ACCEPTED, ship now MISSING
=== MUTANT C13 : DISCOVERED also bumps the epoch ===
  STOCK : C13-C17-epochs = active:2 afterDimensionChange:4 backActive:5 staleFrame:[ship=1 frameVersion=1 physTick=500 reason=EPOCH_MISMATCH]
  MUTANT: C13-C17-epochs = active:3 afterDimensionChange:5 backActive:6 staleFrame:[ship=1 frameVersion=1 physTick=500 reason=EPOCH_MISMATCH]
=== MUTANT C17 : dimension change does not advance the epoch ===
  STOCK : C13-C17-epochs = active:2 afterDimensionChange:4 backActive:5 staleFrame:[ship=1 frameVersion=1 physTick=500 reason=EPOCH_MISMATCH]
  MUTANT: C13-C17-epochs = active:2 afterDimensionChange:3 backActive:4 staleFrame:[ship=1 frameVersion=1 physTick=500 reason=EPOCH_MISMATCH]
```

### Probe P6 - tick level: working set, fence, budgets, persistence

```
=== STOCK ===
B05-structure-change = systemVersionDelta:2 powerAvailable:500
G35-pending-interaction = systemVersionDelta:3
G36-commanded-ship = systemVersionDelta:3 thrust:20
G38-unpowered = power:0 thrust:0
B20-region-index = before:1 state:RETIRED aggregates:0 afterRelease:0
G07-structure-event-across-the-fence = state:ACTIVE hullFore:100 backlog:0
G06-interaction-across-the-fence = state:ACTIVE hullFore:100 queued:0
G18-inactive-interaction = state:QUIESCING stagedRejections:0 hullFore:100 dropped:1
G08-index-build-across-the-fence = ticksToActiveAfterReturn:2 configuredSteps:6
G20-structure-budget = queued:12 configuredBudget:8 backlogAfterOneTick:4
G29-ack-queue-size-per-tick = 1 1 1 1 1
G41-persistence-queue = [1|t3:structuralVersion=0:systemVersion=2]
G43-quiescing-queue = [1|final:t4:structuralVersion=0] awaiting:true
G43-after-ack = state:SUSPENDED queue:[1|final:t4:structuralVersion=0]
=== MUTANT B05 : mutation does not mark the ship dirty for this tick ===
  STOCK : B05-structure-change = systemVersionDelta:2 powerAvailable:500
  MUTANT: B05-structure-change = systemVersionDelta:0 powerAvailable:200
=== MUTANT B20 : releaseShip leaves per-region versions behind ===
  STOCK : B20-region-index = before:1 state:RETIRED aggregates:0 afterRelease:0
  MUTANT: B20-region-index = before:1 state:RETIRED aggregates:0 afterRelease:1
=== MUTANT G03 : duplicate acknowledgement key recorded before the queue accepts it (rev-4 bug) ===
  (identical to stock on every probe line)
=== MUTANT G06 : fence does not evict queued interactions for the departing ship ===
  (identical to stock on every probe line)
=== MUTANT G07 : fence does not evict queued structure events for the departing ship ===
  STOCK : G07-structure-event-across-the-fence = state:ACTIVE hullFore:100 backlog:0
  MUTANT: G07-structure-event-across-the-fence = state:ACTIVE hullFore:7 backlog:0
=== MUTANT G08 : fence leaves the in-flight index build for the departing ship ===
  (identical to stock on every probe line)
=== MUTANT G12 : accepted command/version evidence count mismatch not detected ===
  (identical to stock on every probe line)
=== MUTANT G18 : interactions for a non-ACTIVE ship are resolved anyway ===
  STOCK : G18-inactive-interaction = state:QUIESCING stagedRejections:0 hullFore:100 dropped:1
  MUTANT: G18-inactive-interaction = state:QUIESCING stagedRejections:1 hullFore:100 dropped:0
=== MUTANT G20 : structure-event budget removed ===
  STOCK : G20-structure-budget = queued:12 configuredBudget:8 backlogAfterOneTick:4
  MUTANT: G20-structure-budget = queued:12 configuredBudget:8 backlogAfterOneTick:0
=== MUTANT G29 : acknowledgement queue is not drained at the start of the tick ===
  STOCK : G29-ack-queue-size-per-tick = 1 1 1 1 1
  MUTANT: G29-ack-queue-size-per-tick = 1 2 3 4 5
=== MUTANT G35 : working set ignores ships with pending interactions ===
  STOCK : G35-pending-interaction = systemVersionDelta:3
  MUTANT: G35-pending-interaction = systemVersionDelta:1
=== MUTANT G36 : working set ignores ships commanded this tick ===
  STOCK : G36-commanded-ship = systemVersionDelta:3 thrust:20
  MUTANT: G36-commanded-ship = systemVersionDelta:2 thrust:20
=== MUTANT G38 : thrust computed even with no available power ===
  STOCK : G38-unpowered = power:0 thrust:0
  MUTANT: G38-unpowered = power:0 thrust:20
=== MUTANT G41 : persistence records are enqueued without the coalescing ship key ===
  STOCK : G41-persistence-queue = [1|t3:structuralVersion=0:systemVersion=2]
  MUTANT: G41-persistence-queue = [1x|t3:structuralVersion=0:systemVersion=2]
  STOCK : G43-quiescing-queue = [1|final:t4:structuralVersion=0] awaiting:true
  MUTANT: G43-quiescing-queue = [1x|t3:structuralVersion=0:systemVersion=2, 1|final:t4:structuralVersion=0] awaiting:true
  STOCK : G43-after-ack = state:SUSPENDED queue:[1|final:t4:structuralVersion=0]
  MUTANT: G43-after-ack = state:SUSPENDED queue:[1x|t3:structuralVersion=0:systemVersion=2, 1|final:t4:structuralVersion=0]
=== MUTANT G43 : quiescing ship no longer enqueues a final persistence snapshot ===
  STOCK : G43-quiescing-queue = [1|final:t4:structuralVersion=0] awaiting:true
  MUTANT: G43-quiescing-queue = [1|t3:structuralVersion=0:systemVersion=2] awaiting:true
  STOCK : G43-after-ack = state:SUSPENDED queue:[1|final:t4:structuralVersion=0]
  MUTANT: G43-after-ack = state:SUSPENDED queue:[1|t3:structuralVersion=0:systemVersion=2]
```

### Probe P7b - follow-ups: solve cadence after a return, live concurrency

```
=== STOCK ===
G08-first-tick-after-return = reactivatedAtTick:5 systemVersionDelta:2 solveCadenceTicks:20
F07-mid-flight = declaredMax:2 running:2 pending:3 sweepFindings:[]
=== MUTANT G08 : fence leaves the in-flight index build for the departing ship ===
  STOCK : G08-first-tick-after-return = reactivatedAtTick:5 systemVersionDelta:2 solveCadenceTicks:20
  MUTANT: G08-first-tick-after-return = reactivatedAtTick:5 systemVersionDelta:0 solveCadenceTicks:20
=== MUTANT F07 : worker concurrency ceiling ignored ===
  STOCK : F07-mid-flight = declaredMax:2 running:2 pending:3 sweepFindings:[]
  MUTANT: F07-mid-flight = declaredMax:2 running:5 pending:0 sweepFindings:[Finding[field=TopologyJobs.running, detail=5 exceeds evaluated maximum 2 (bounded by maxConcurrent)]]
```

### Probe PD - the P9 gate on derive()

```
=== STOCK ===
E13-derive-in-P5 = REFUSED: deriving replication is only permitted in P9_DERIVE_REPLICATION but was attempted in P5_SOLVE_POWER
=== MUTANT E13 : derive phase gate removed ===
  STOCK : E13-derive-in-P5 = REFUSED: deriving replication is only permitted in P9_DERIVE_REPLICATION but was attempted in P5_SOLVE_POWER
  MUTANT: E13-derive-in-P5 = REFUSED: reading committed state is only permitted in P9_DERIVE_REPLICATION, P10_PERSIST_AND_PUBLISH but was attempted in P5_SOLVE_POWER
```

## MINOR findings, ranked

None of these meets the blocker bar. They are the coverage gaps a maintainer
would get the most out of closing, in the order I would close them.

1. **Lifecycle fence completeness (G07, G08, F10).** Three of the fence's own
   cleanup steps have no scenario. Dropping any one of them lets work authored
   for a departed incarnation reach the ship that comes back (a structure event
   really did mutate the new incarnation), leaves a returning ship unsolved for a
   whole solve cadence, or strands a region as permanently in flight so its
   rebuild never happens again. A scenario that unloads and reloads a ship with a
   structure event, a pending topology job and a recent solve outstanding would
   kill all three.
2. **Per-tick and per-phase budgets (D34, G20, F07).** The validation budget, the
   structure-event budget and the worker concurrency ceiling can all be removed
   without any check noticing. `BoundedSweep` already computes the right maximum
   for `TopologyJobs.running`; it is simply never evaluated while jobs run.
3. **Journal retention accounting on release (E25, E26, E27, E23, E29).** Release
   is not asserted to reclaim the aggregate table, the global counters or the
   sequence map, and the fold path is not asserted to preserve the collapsed
   count. Since `droppedFacts == 0` is the suite's evidence that nothing was
   lost, E23 in particular makes that evidence vacuous.
4. **Replication correctness (E14, E30, E11).** A purely structural change
   deriving no payload, a stale tick replaying its journal entries to observers,
   and per-observer queue sets leaking on disconnect are all invisible today.
5. **Command-surface authority and liveness (D10, D26, D36, D03).** A lease
   honoured for a different connection of the same actor is the one I would fix
   first: it is a multiplayer-authority rule the class comment calls out
   explicitly, and the mutant applies a real throttle change through a lease it
   does not hold.
6. **Physics staleness producers (G26, A17, A13, A07).** The consumer side of the
   actuator-generation and watermark rules is well covered; the producer side and
   the exact boundaries (equal frame version, relative forward jump, oscillating
   rejection runs) are not.
7. **One latent hazard worth a guard rather than a test (E28).** Letting the
   residual bucket be chosen as the weakest aggregate turns `makeRoom` into a
   livelock inside P8. The stock code excludes it correctly, but nothing pins
   that exclusion, and the failure mode is a hang rather than a wrong answer.

## Limitations of this sweep

* 219 mutations is a sample, not a saturation. It covers every component named
  in the brief and every phase of the tick, biased toward lines that carry a
  named invariant.
* Mutants were compiled with `-nowarn` so that a mutation could not be "caught"
  by `-Werror` on an unrelated warning. The stock baseline is compiled exactly as
  the harness specifies, with `-Xlint:all -Werror`.
* The model is single threaded by design, so no mutation here says anything
  about the Java memory model or real physics-thread interleaving; ADR-0002 D3
  and Issue #7 own that.
* One incidental non-determinism was observed and is not a finding: the field
  order inside a derived payload follows `Set.of(...)` iteration order, which the
  JDK randomises per run. It shows up as noise on the E14 probe line for
  unrelated mutants.
