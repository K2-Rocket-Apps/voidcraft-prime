# Independent review C — Claude Opus 5 (1M), separate context

- **Issue:** [CrazyMan28/voidcraft-prime#2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)
- **Reviewed artifact:** ADR-0002 revision 1 and the Issue #2 verification harness, before remediation
- **Model family:** Anthropic Claude (same family as the author, independent context and brief)
- **Mode:** read-only; the reviewer modified no repository file
- **Date:** 2026-08-10
- **Brief:** acceptance-criteria audit against the issue text, architectural soundness, honesty of
  evidence, and gaps inherited by later issues

Line and section references below point at **revision 1** of the ADR and harness, which this review
caused to be rewritten. Disposition of every finding is recorded in
[`review-disposition.md`](review-disposition.md).

---

# Independent architecture review — Issue #2 / ADR-0002

Reviewer: Claude Opus 5 (1M), read-only, no repository changes.
Environment: VM `kizek-claude`, Ubuntu 24.04.4, OpenJDK 17.0.19. Harness rebuilt and rerun from source (`javac -Xlint:all -Werror` + `dev.voidcraft.verification.issue2.tick.Main`) → **11 scenarios, 122 checks, RESULT: PASS**; boundary checker rerun on both fixtures → compliant `violations: 0`, violating `EXPECTATION MATCH: 17`; `sha256sum -c evidence/linux-x86_64-jdk17/verification-inputs.sha256` → all inputs match. Seven additional probes were written to `/tmp` on the VM (never into the repo) to test invariants the suite does not.

## 1. VERDICT: BLOCKERS

The ADR is genuinely strong work — the tick phases are well argued, the dependency rule engine is real and does what it claims, and the containment-instead-of-guessing posture toward ADR-0001's gaps is exactly right. But three things block acceptance: an acceptance criterion is claimed as met against evidence files that do not exist; the approved deferred-mutation model silently reverts committed state; and a rejected topology job permanently strands derived topology. Each is reproducible.

## 2. Acceptance-criteria audit

| # | Criterion | Met? | Evidence cited | Note |
|---|---|---|---|---|
| AC1 | ADR + diagrams define module dependencies and forbid VS imports outside approved adapter modules | **Met** | ADR D1 table + mermaid (lines 63–128); `rules/module-rules.txt:98–109`; `BoundaryRuleCheck` rerun: compliant 0 violations, violating 17/17 exact | Stricter than asked (one adapter module, not "modules"). See F-04/F-05 for what the graph cannot express. |
| AC2 | Tick phases, ordering guarantees, command rejection semantics, one-tick causal expectations documented | **Partially met** | ADR D2 (lines 207–332); `Phase.java`; `command`/`weapon-hit` traces | Documented in full. But 10 of 15 rejection reasons are never asserted by any scenario. C1 is contradicted in the model (F-06). |
| AC3 | Thread handoff uses immutable/versioned snapshots, stale-result rejection, unload/shutdown behaviour, bounded queues | **Partially met** | ADR D3 (336–420); `PhysicsBridge.java:149–174`; `Immutability.java`; `race-unload-during-physics` trace | R1/R2/R3/R4/R6 exercised. **R5 `ACTUATOR_GENERATION_STALE` is never exercised by any scenario.** `physTickIndex` reset semantics across an epoch are undefined and starve a reloaded ship (F-03). One approved queue on the resync path is unbounded (F-07). |
| AC4 | Lifecycle covers loaded/unloaded/missing/split/merge/cross-dimension and recoverable errors | **Partially met** | ADR D4 (422–497); `LifecycleRegistry.java`; `save-reload`, `race-split-*` traces | `MISSING`, `RETIRED`, `DISCOVERED`-as-a-durable-state, `changeDimension`, merge (as distinct from split), and all three `ErrorClass` values are **never exercised**. Cross-dimension is named in the criterion and has code, but zero evidence. |
| AC5 | Causal journal identifies source, ship/region/system, state versions, presentation/task consumers, within a retention budget | **Partially met** | ADR D6 (529–568); `CausalJournal.Entry` schema; `weapon-hit` parent-chain checks | Schema and parent chain are sound and genuinely tested. The retention mechanism does **not** do what the ADR says: on heterogeneous overflow the fact is destroyed, not coalesced, and the counter the suite asserts on still increments (F-02). |
| AC6 | Responsibility matrix assigns **every major vision subsystem** to VS / server / client / contract | **Partially met** | ADR D7 (571–621), ~45 rows | Two first-class VISION concerns are absent: **player/entity movement, riding, and collision on moving ships** (pillar 1, "the ship is a place"), and **block-protection / grief / salvage authority hooks** (AGENTS.md "protection hooks"; VISION open question 6). |
| AC7 | At least two independent architecture reviews resolve material disagreements in the ADR | **NOT MET** | ADR lines 786–802 assert two completed reviews and link three archived files | **All three files are absent** from the working tree and the index. `gh api .../issues/2` shows the issue open, `review:cross-model` labelled, **zero comments**, no PR. |

### Required tests / experiments

| # | Requirement | Met? | Evidence |
|---|---|---|---|
| T1 | Walk through command, flight, weapon-hit, topology-change, save/reload, disconnect against the tick phases | **Met** | Six scenarios, one full phase trace each. Genuinely good. |
| T2 | Race analysis for unload/split during physics and topology jobs | **Partially met** | Three `race-*` scenarios. Merge, cross-dimension-during-job, and reconnect-during-unload are not analysed; the split race is driven by hand-injected `transition()` calls rather than a modelled connectivity hint. |
| T3 | Dependency-rule prototype / build-tool feasibility check | **Met** | `boundary/` + fixtures + scale run. Best artifact in the change set. Gaps in F-11. |
| T4 | Adversarial review for hidden client authority, unbounded queues, mutable cross-thread state | **Partially met** | `adversarial-invariants` scenario. It is a self-adversarial pass by the author; the *independent* adversarial review required by AC7 is missing, and the pass's own central claim about unbounded queues is false inside the model (F-07). |

### Definition of done

| # | Item | Met? | Note |
|---|---|---|---|
| 1 | ADR accepted and linked from `docs/ARCHITECTURE_PLAN.md` | **Met** | Authoritative-precedence note plus six per-decision cross-links. |
| 2 | All AC and required tests pass with exact commands and evidence | **Not met** | AC7 unmet; ADR lines 192–193 quote scan timings that its own archived `boundary-scale.txt` contradicts. |
| 3 | Architecture/technology docs updated if a contract changed | **Met** | ARCHITECTURE_PLAN, NETWORKING_PLAN, PERFORMANCE_TARGETS, TECHNOLOGY, README all updated coherently. |
| 4 | No unrelated rewrite, placeholder, dynamic dependency, or silently reduced criterion | **Partially met** | No unrelated work, no new dependency. But `Scenarios.java:561` is a literal `check.that(true, …)` counted as a passing check, and three ADR claims are stronger than the code behind them (F-02, F-09, F-10). |
| 5 | Independently reviewed; cross-model review completed when labelled | **Not met** | Same as AC7. |
| 6 | `VISION.md` updated only if merged work changes a milestone/decision/status | **Not met as sequenced** | `VISION.md:221` already checks `#2` complete and D-012 is recorded `Accepted`, while AC7 is unmet, nothing is committed, and the issue is open. |

## 3. Findings

| ID | Sev | Area | Location | Finding |
|---|---|---|---|---|
| F-01 | **BLOCKER** | Evidence honesty | ADR-0002 §Review, lines 786–802 | The ADR states two cross-model reviews "were commissioned" and links three archived reports that do not exist anywhere in the tree or index. |
| F-02 | **BLOCKER** | Causal journal | `CausalJournal.java:94–113`; ADR line 552; `Scenarios.java:736–738` | On overflow, an entry whose successor has a different `(causeKind, system, region)` is **deleted outright** while `coalescedEntries++` still fires. |
| F-03 | **BLOCKER** | Topology / derived state | `TopologyJobs.java:175–177`; `Sim.java:186–200` | Job staleness is keyed on a **single global `structureVersion`**, and a rejected *result* never re-marks its region dirty. |
| F-04 | **BLOCKER** | Commit / mutation budget | `AuthoritativeState.java:22, 123–146`; ADR line 665 | Staged intents carry **absolute values with no expected-version or staleness key**; a budget-deferred intent silently reverts a completed repair. |
| F-05 | **MAJOR** | Physics bridge | `PhysicsBridge.java:162–165`; ADR R4 | `lastAcceptedPhysTick` is never reset on epoch bump, unload, or reload. |
| F-06 | **MAJOR** | Command surface | `CommandPipeline.java:103–104, 156–158`; ADR C1/C6 | The inbound queue's `COALESCE` policy discards superseded commands with `submit()` returning `true`, no rejection record and no acknowledgement. |
| F-07 | **MAJOR** | Replication / resync | `ReplicationBuilder.java:44, 132–135`; ADR line 705 | `buffered` is a plain unbounded `ArrayList` on the reconnect path. |
| F-08 | **MAJOR** | Replication | `ReplicationBuilder.java:55–56` | The outbound coalescing key ignores `StreamClass`, so a `CAUSAL_EVENT` coalesces into the next tick's `DURABLE_DELTA`. |
| F-09 | **MAJOR** | Tick phase order | `CommandPipeline.evaluate` in P1; `reconcileLoadedSet` in P2 | P1 validates lifecycle, target existence, resources and component state **before** P2 updates any of them. |
| F-10 | **MAJOR** | Module split | `rules/module-rules.txt:72–80` | The declared composition root has **no `allow` edge to `voidcraft-client`**, so it cannot wire the presentation module at all. |
| F-11 | **MAJOR** | Module split | ADR D1 module table; ADR-0001 lines 219, 280–283 | There is **no client-side VS adapter module and no client/server source-set split**. |
| F-12 | **MAJOR** | Scale | ADR D2 rows P4/P5; `Sim.java:203–231` | P4/P5 are specified as an unconditional per-ship solve every tick with no incremental/dirty-subgraph or cadence rule. |
| F-13 | **MAJOR** | Fabric integration | ADR D2 line 210 | The ADR does not fix **where the pipeline sits inside `MinecraftServer.tickServer`**, which changes the derived-state latency table it publishes. |
| F-14 | MINOR | Evidence integrity | ADR lines 192–193 vs archived `boundary-scale.txt` | Quoted scan timings do not match the archived evidence. |
| F-15 | MINOR | Command surface | `CommandPipeline.java:87–89` | "Enforced structurally" is an 11-entry substring denylist; `INFLICT_DAMAGE`, `REMOVE_BLOCK`, `SET_THRUST`, `BREACH_COMPARTMENT` all pass. |
| F-16 | MINOR | Command surface | `CommandPipeline.java:208–210` | Stage 1 checks authentication only, so an authenticated actor can distinguish `SHIP_NOT_LOADED` from `NO_PERMISSION` for an arbitrary `shipId`. |
| F-17 | MINOR | Harness honesty | `Scenarios.java:560–561` | A literal hard-coded `check.that(true, …)` counted in the 122. |
| F-18 | MINOR | Harness honesty | `Scenarios.java:126–132` | Frame-version echo and monotonicity are properties of the test's own copy; no rule enforces them. |
| F-19 | MINOR | Harness honesty | `Scenarios.java:276–279, 307–308, 369–371, 380, 401` | Five checks cannot fail as written. |
| F-20 | MINOR | Harness honesty | `ReplicationBuilder.derive` → `assertNoHiddenFields` | On the production path `fields` is built *from* `entitledFields`, so the gate is a tautology there. |
| F-21 | MINOR | Boundary engine | `SourceUnit.QUALIFIED` | A fully-qualified **Kotlin top-level or extension function** written without an import is invisible; VS's public API is Kotlin. |
| F-22 | MINOR | Boundary engine | `BoundaryRuleCheck.collectSources` | Only `.java`/`.kt` are scanned; `fabric.mod.json`, mixin configs, and Gradle files are not. |
| F-23 | MINOR | Boundary engine | `module-rules.txt:37–39` | The three `open` modules have no undeclared-external protection. |
| F-24 | MINOR | Internal consistency | compliant fixture `ShipPhysicsPort` vs `Immutability.java` | The approved-layout fixture passes a raw `double[]` across a port the immutability gate exists to refuse. |
| F-25 | MINOR | ADR accuracy | ADR lines 700–710 | "Refused by the model, not by a test assertion" — the last two items are ordinary assertions. |
| F-26 | NIT | Scale | `LifecycleRegistry.reconcileLoadedSet:122` | `known` snapshots **all** records including tombstones every tick. |
| F-27 | NIT | Scale | `AuthoritativeState.committedView` | Deep-copies every aggregate twice per tick; `entriesForTick` scans every ring. |
| F-28 | NIT | Issue §10 | ADR-0002 | Client prediction limits and interest-set membership are left entirely to the unchanged `NETWORKING_PLAN.md`. |

## 4. Blockers and majors — failure scenarios and fixes

### F-01 — Cross-model review evidence does not exist

**Failure.** AC7 and DoD#5 read as satisfied. A future agent following AGENTS.md will treat D1–D3 as twice-reviewed and will not re-open them, while D8 makes cross-model review *mandatory* for any change to D1–D3 — so the missing baseline also breaks the change-control rule that depends on it.

**Fix.** Either commission and archive the two reviews plus the disposition file, or delete the §Review section, mark AC7 unmet, revert `VISION.md:221` to unchecked and D-012 to `Proposed`, and state the blocker per AGENTS.md's closing rule.

### F-02 — Journal "coalescing" destroys facts and reports it as coalescing

**Failure.** Reproduced (`/tmp` probe, capacity 3): append `reactor-scram/power/deck1`, `conduit-severed/power/deck2`, `breach/atmosphere/deck3`, `fire/hazard/deck4`, `emitter-failure/shields/deck5`. Result: `retained=3`, surviving entries are `breach`, `fire`, `emitter-failure`, each with `coalescedCount=1`, and `coalescedEntries()=2`. The reactor scram and the severed conduit are gone entirely — no aggregate entry, no count. In a real cascade these are precisely the *root causes*; `explain()` on any downstream entry will now truncate silently. Yet `Scenarios.java:736` asserts `coalescedEntries() > 0` as proof that "journal overflow coalesces detail while keeping the fact and its count", and it passes.

**Fix.** In `trimRing`, when the successor's key does not match, do not remove the entry: fold it into a per-`(causeKind, system, region)` aggregate slot that is exempt from the ring. Increment `coalescedEntries` only when an aggregate actually absorbs the entry, and add a separate `droppedEntries` counter. Change the ADR sentence to match, and make the check assert `droppedEntries == 0`.

### F-03 — Global staleness key + no re-dirty on rejection strands derived topology forever

**Failure.** Reproduced. Two ships active. Ship 1 loses a conduit → P2 dirties `power:ship1`, P3 enqueues a job at `inputStructureVersion = V`. The worker completes it. Before P3 of the next tick, **ship 2** loses an unrelated conduit; P2 bumps the same global `structureVersion` to `V+1`. P3 then rejects ship 1's result with `INPUT_SUPERSEDED`. Probe output: `INPUT_SUPERSEDED=1, published=0, dirtyRegionCount=0`, and after ten further quiet ticks `ship1 power topology ever republished: false`. Ship 1's power graph is stale for the rest of the session, with no dirty region, no retry, and no diagnostic. At mega-scale the invalidation rate is proportional to *world-wide* structural mutations, so essentially no job ever publishes.

**Fix.** (a) Make the staleness key **per region** so an edit on ship 2 cannot supersede ship 1's job; (b) make `publishCompleted` return the region to the dirty set for every reject reason except retirement, with a trace and a check asserting `dirtyRegionCount` recovers after each reject reason.

### F-04 — Deferred intents carry absolute values and revert newer state

**Failure.** Reproduced. `mutationBudget = 1`. Tick 2: a 90-energy hit on a 50-charge fore shield stages `shieldFore=0` and `hullFore=60`; the budget commits only the shield, deferring the hull intent. Tick 3: a repair arrives as a P2 structure event setting `hullFore=100`. P7 of tick 3 then commits the tick-2 intent. Final state: `hullFore=60`. The repair was silently undone, one tick after it completed, with no rejection, no journal entry, and a causal journal that still says the repair succeeded. The symmetric case is worse: an intent computed before a second hit lands will *heal* damage the second hit did.

**Fix.** Give `Intent` an `expectedAggregateVersion`. In `commitStaged`, refuse an intent whose target aggregate has moved since staging, record a named `INTENT_SUPERSEDED` rejection, and re-derive rather than replay. Add a scenario asserting exactly the repair-then-deferred-damage sequence.

### F-05 — `physTickIndex` monotonicity has no reset rule

**Failure.** Reproduced. Ship runs to `physTick=5003`, is unloaded, reloaded, and the backend restarts its counter at 1. Probe: `accepted after reload = 0`, `OUT_OF_ORDER = 3`, never recovering. The ship is `ACTIVE`, accepts commands, publishes actuator frames, and receives no kinematics for the rest of the server's life.

**Fix.** Scope R4's watermark to `(shipId, shipEpoch)` and clear it on every epoch bump; R3 already covers the cross-epoch case. Add it to what Issue #11 must confirm.

### F-06 — Coalesced commands are neither applied, rejected, nor acknowledged

**Failure.** Reproduced. Five `SET_THROTTLE` commands from one actor: `submit()` returns `true` five times, `accepted=1, rejected=0, acked=1, coalesced=4`. Four sequence ids received no effect, no rejection and no acknowledgement, contradicting C1 and C6. A client with at-least-once retransmit will retransmit forever and then hit `REPLAY_OR_SEQUENCE`.

**Fix.** Acknowledge a coalesced command as `SUPERSEDED` in the same P8, or narrow C1 explicitly. Silence is not an option for a sequenced protocol.

### F-07 — Unbounded buffer on the resync path

**Failure.** Reproduced. One observer, `beginSnapshot`, 5000 ticks, then `completeSnapshot` → `5000` payloads replayed from a plain `ArrayList` with no capacity, no overflow policy, no drop counter, no metric. The outbound queue is bounded at 8; the buffer feeding it is not. `Sim.persistenceQueue` shows the same shape. This falsifies the ADR's "an unbounded queue cannot be constructed" inside the model meant to prove it.

**Fix.** Make `buffered` a `BoundedQueue` with a declared capacity and a `RESYNC_BUFFER_OVERFLOW` → abandon-and-restart path. Add a reflective sweep asserting no reachable unbounded collection.

### F-08 — Causal events coalesce into state deltas

**Failure.** Every payload for an observer shares the key `ship:1:helm` regardless of `StreamClass`. A `CAUSAL_EVENT` carrying a hull-penetration journal reference on tick T is replaced by tick T+1's `DURABLE_DELTA` whenever the queue is not drained within one tick. The client never learns the breach happened: no alarm, no fire, no console warning — while the server's journal says it did.

**Fix.** Coalesce on `(streamClass, stream)` and forbid `COALESCE` for `CAUSAL_EVENT` and `LIFECYCLE_SNAPSHOT`.

### F-09 — P1 validates against state P2 is about to change

**Failure.** Reproduced. A `SET_THROTTLE` is validated and accepted in P1 of tick T. In P2 of the same tick, VS drops the ship from its loaded set and the reconciliation moves it to `SUSPENDED`. P5 then applies `throttle=7` to that ship anyway, and the tick commits. D4's table says `SUSPENDED` → commands rejected; the tick did the opposite.

**Fix.** Move structure-event application ahead of command ingestion, or make P5/P6 re-check lifecycle before acting. Whichever is chosen, add it to the ADR's "Rejected options" table, because right now the order looks accidental.

### F-10 — The composition root cannot see the client module

**Failure.** Verified by running the approved rule engine on a probe fixture: `DISALLOWED_MODULE_DEPENDENCY module=voidcraft-adapter-fabric ref=dev.voidcraft.client.ShieldImpactPresenter`. No module can both register a Fabric client packet receiver and hand the payload to a presenter — except `voidcraft-client` itself, which would become a second, undeclared composition root.

**Fix.** Either add the edge and split client/server source sets, or split off a `voidcraft-adapter-fabric-client` module allowed `voidcraft-client` + `voidcraft-contract` + `net.*` and forbidden every server-side module.

### F-11 — No client-side VS surface and no client/server source-set split

**Failure.** ADR-0001 records client-only VS load/unload events and a client-only `getShipWorld` overload compiled in a separate client source set. ADR-0002 has one VS module with no client role, and `voidcraft-client` is forbidden `org.valkyrienskies`. Issue #7 will put client VS calls into `voidcraft-adapter-vs`, that module is loaded by the dedicated server, and the first `ShipObjectClient` reference classloads a client-only type on a dedicated server.

**Fix.** Add a `voidcraft-adapter-vs-client` module permitted the approved VS surfaces plus `net.minecraft.client`, forbidden `net.minecraft.server` and every server-side Voidcraft module.

### F-12 — P4/P5 are specified as an unconditional full solve every tick

**Failure.** `Sim.p4`/`p5` iterate every loaded ship and re-solve unconditionally, and D2 says nothing about incrementality. At the mega-scale target a full power/atmosphere/shield/sensor re-solve for every loaded ship every tick is whole-ship work every tick — the thing AGENTS.md's prohibited shortcuts and pillar 6 forbid. The ADR correctly forbids per-tick *block* scans but never forbids per-tick *whole-graph* solves.

**Fix.** State in D2 that P4 and P5 operate on a changed/active working set with per-ship cadence and an explicit idle policy, the way the ADR did for budgets.

### F-13 — The pipeline's position inside the Minecraft server tick is unspecified

**Failure.** If the hook is `END_SERVER_TICK`, P7's `setBlock` calls fire after all entity/block-entity ticking, deferring neighbour updates to T+1 — which changes the published derived-state latency table. If `START_SERVER_TICK`, P2 processes *last* tick's block changes and P6 resolves hits against *last* tick's projectile positions. If per-level rather than per-server, G1 is violated for multi-dimension ships.

**Fix.** Fix the hook point in D2, state the resulting neighbour-update semantics, and add the row to the latency table.

## 5. What I checked and found sound

- **The phase order itself is defensible.** P0-before-any-solver, P4→P5→P6, staging-then-commit, and P8 reading only committed state are the right decomposition, and the "commit damage after the solvers" argument is correct — it makes the tick's own physics self-consistent rather than retroactively wrong. The accepted consequence that the force envelope changes at T+1 costs 50 ms and does not break any pillar: the *presentation* of the hit is still same-tick under C2.
- **"Structure frozen between P3 and P6" is genuinely enforced, not just documented.** `Phase.allowsStructuralMutation()` gates every write, and the adversarial probe at P5 confirms a `SpecViolation`.
- **The intra-phase running shield buffer is a real, tested behaviour.** `absorbed=30 leak=0` then `absorbed=20 leak=20` is arithmetic that could only come from a running buffer, and the deterministic sort key is real, not hash order.
- **The dependency-rule engine is the strongest artifact here.** Comment/string/char/text-block stripping is a hand-written state machine that works; the 17-violation negative fixture with a hand-authored expectation file genuinely proves detection; longest-prefix-wins with a strictness tie-break is careful; the acyclicity check is the right thing to enforce at parse time; and the reflection/string-literal detection closes the obvious bypass. I reran both fixtures and reproduced the archived results exactly.
- **`voidcraft-application`, `-persistence` and `-replication` being Minecraft-free is achievable.** Command validation stage 7 ("proximity") is the one that will need a real port rather than a Minecraft position — worth naming in #6.
- **`voidcraft-adapter-fabric` being VS-forbidden is both enforceable and achievable.** VS 2.4 ship attachments and force inducers are registered through the adapter, not the mod initializer.
- **The merged `TARGET_UNAVAILABLE` reason is right** and its check is real, not a tautology.
- **The quiesce protocol's refusal to join T-Phys is correct** and correctly justified from ADR-0001.
- **Loaded-set reconciliation is O(ships), not O(blocks)** — the only caveat is F-26.
- **The archived evidence is internally consistent and tamper-evident.** `sha256sum -c` passes, the compile is `-Werror` clean, the harness has zero third-party dependencies, and the script refuses a non-JDK-17 toolchain. The one number that does not match is F-14.
- **The doc updates are honest about precedence,** and the "Accepted risk" paragraph stating that this is validated against a deterministic model and not a running server is the right kind of honesty and should survive any revision.

## 6. Claims I could not verify

- **That two independent cross-model reviews happened at all.** The three linked files do not exist and the issue has no comments.
- **Anything about real Valkyrien Skies behaviour.** Physics tick cadence, whether `physTickIndex` is per-ship or per-world and whether it resets, real unload timing, and whether `SplitEvent`/`MergeEvent` fire before or after the loaded set changes. F-05's fix depends on one of these.
- **Loaded-set reconciliation cost at real scale.** The ADR infers it is affordable; there is no measurement, and the ADR says so.
- **The 5,000-file / 1.1 s scan as a proxy for the real mod's build cost.** The synthetic tree is generated by the checker itself with a fixed template; the reference density is plausible but not derived from any real Fabric mod.
- **Whether the 122 checks are all that ran.** `Main` aborts the whole suite on the first `SpecViolation`, so 122 is a floor for a passing run.
- **Whether `voidcraft-client` can render VS-attached ships at all without naming a VS package.** This depends on what `voidcraft-contract` can carry, which is Issue #6's decision.
