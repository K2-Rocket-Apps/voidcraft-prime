# Independent review A — GPT-5.6-Sol (Codex), maximum reasoning effort

- **Issue:** [CrazyMan28/voidcraft-prime#2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)
- **Reviewed artifact:** ADR-0002 revision 1 and the Issue #2 verification harness, before remediation
- **Model family:** OpenAI GPT-5.6 (cross-model with respect to the Claude Opus 5 author)
- **Mode:** read-only; the reviewer modified no repository file
- **Date:** 2026-08-10
- **Brief:** adversarial hunt for hidden client authority, unbounded work, unsafe cross-thread state,
  ordering and causality defects, lifecycle gaps, overclaiming, violations of `AGENTS.md`, and
  evadability of the dependency rule

Line and section references below point at **revision 1** of the ADR and harness, which this review
caused to be rewritten. Disposition of every finding is recorded in
[`review-disposition.md`](review-disposition.md).

---

VERDICT: BLOCKERS

| ID | Severity | Area | File:line or section | Finding |
|---|---|---|---|---|
| I2-01 | BLOCKER | A, H | `ADR-0002:63-75`; `module-rules.txt:72-80` | The allowed `adapter-fabric → domain` edge lets a network handler mutate authoritative domain state without passing through the application command pipeline. |
| I2-02 | BLOCKER | D, E, F | `ADR-0002:204-218,394-408,452-475`; `Scenarios.java:413-439` | P0/P1 run before P2 unload/split detection, so the first tick after a lifecycle change can accept an obsolete physics frame and command; the race scenario waits until after suspension and misses this window. |
| I2-03 | BLOCKER | D, F | `ADR-0002:278-295,655-656`; `AuthoritativeState.java:119-149`; `Sim.java:233-310` | C2 promises same-tick committed hit outcomes, but mutation-budget deferral permits partial commits while P7 journals and P8 presents the entire uncommitted result. |
| I2-04 | BLOCKER | B, F | `README.md:64-81`; `Sim.java:46-50,94-99,233-275,322-330`; `ReplicationBuilder.java:42-45,75-94` | Despite claiming that every queue is bounded, the model uses unbounded lists for structure events, hits, staged intents, persistence, and snapshot deltas, with several phases draining all available work. |
| I2-05 | BLOCKER | C, F | `PhysicsBridge.java:52-54,64-145`; `BoundedQueue.java:32-33,63-110`; `Immutability.java:72-82` | The supposed cross-thread mailboxes use unsynchronized `TreeMap`/`ArrayDeque` state, and the immutability gate accepts aliased `Collections.unmodifiable*` wrappers. |
| I2-06 | BLOCKER | A, F | `CommandPipeline.java:66-75,122-145,206-280`; `Sim.java:213-229` | The executable command path trusts payload-supplied actor identity/kind, permits negative or future observed versions, and lacks typed semantic argument validation. |
| I2-07 | BLOCKER | H, F | `SourceUnit.java:33-41,90-153`; `BoundaryRuleCheck.java:139-152` | The regex source checker cannot enforce the claimed boundary against inferred raw return types, permitted-type forbidden members, constructed reflection names, mixin/service resources, generated code, or Kotlin lowercase fully qualified calls. |
| I2-08 | BLOCKER | B, F | `ADR-0002:535-541`; `CausalJournal.java:53-63,94-112,168-173`; `Scenarios.java:731-734` | The journal has no global cap and silently drops differently keyed facts while incrementing a counter named "coalesced," contradicting the retention decision. |
| I2-09 | BLOCKER | D, F | `ADR-0002:261-276`; `AuthoritativeState.java:152-176`; `TopologyJobs.java:137-178`; `Sim.java:186-200` | An unrelated structural edit can invalidate a topology job through the global version and permanently lose the original dirty-region obligation. |
| I2-10 | MAJOR | D, F, G | `CommandPipeline.java:102-105,166-198`; `Sim.java:213-220,283-291`; `Scenarios.java:639-644,678-700` | Action commands are coalesced by only actor and kind, same-tick resources are not reserved, and every accepted kind is acknowledged as applied although only `SET_THROTTLE` has a handler. |
| I2-11 | MAJOR | B, E, F | `LifecycleRegistry.java:120-139`; `ADR-0002:460-475`; `Scenarios.java:325-341` | Loaded ships are hard-coded immediately to `ACTIVE` with "indexes built," reconciliation has no enforced deadline, historical records are scanned forever, and "save-reload" never reconstructs a new model. |
| I2-12 | MAJOR | B, D, F | `ReplicationBuilder.java:53-56,75-94,126-153` | Snapshot buffering is unbounded, completion replays the entire buffer at once, and causal events share a coalescing key that can discard ordered events without resync. |
| I2-13 | MAJOR | F, G | `ADR-0002:624-625,776-792`; `README.md:111-117` | ADR-0002 says two required reviews and their disposition are archived, but all three linked Issue #2 review files are absent. |
| I2-14 | MINOR | F | `ADR-0002:182-188`; `evidence/linux-x86_64-jdk17/boundary-scale.txt:7,13,19` | The ADR reports scan times of `1145/1117/1077 ms`, while the archived evidence contains `1084/1122/1337 ms`. |

## Blockers and majors

**I2-01 — authoritative ingress bypass**

Failure scenario: a Fabric packet callback imports a domain damage or inventory mutator and invokes it using client payload values. Both `adapter-fabric → domain` and the package references are allowed, so the checker remains clean even though the client effectively submitted an outcome.

Recommended fix: split the composition root from the Fabric transport module. Transport should depend only on contracts and a narrow application-owned `CommandIngress`; only a non-network bootstrap module should wire domain implementations. Remove the transport-to-domain edge and add a negative fixture for direct packet-handler mutation.

**I2-02 — lifecycle detection happens too late**

Failure scenario: a VS ship disappears between ticks while an old-epoch result and a helm command are queued. P0 sees the ship as `ACTIVE` and accepts the result; P1 accepts the command; only P2 notices absence and bumps the epoch. The accepted command can then execute after suspension. Split or dimension-change hints have the same stale-validation window.

The race test calls `quiesceShip()`, runs a tick to reach `SUSPENDED`, and only then injects the late result.

Recommended fix: reconcile lifecycle before physics ingestion and authoritative command validation, or introduce a pre-P0 lifecycle gate. Any lifecycle transition must invalidate the captured physics view and accepted commands, and trigger the complete per-ship quiesce sequence immediately.

**I2-03 — budget deferral falsifies causal outcomes**

Failure scenario: the existing budget trace stages six intents for two hits but commits only two. Nevertheless P7 writes four hit/penetration entries and P8 sends four journal references. The aft hull damage and thruster changes commit later without corresponding journal entries. If the ship unloads or splits before then, the deferred intents contain no epoch or precondition and can mutate the wrong lifecycle incarnation.

Recommended fix: admit only interaction plans that fit an atomic commit budget, or preserve an explicit pending transaction. Deferred intents must be bounded and carry ship epoch, input versions, provenance, and cancellation policy. Journal and presentation events must be created from the intents actually committed in that P7.

**I2-04 — unbounded work remains throughout the model**

Failure scenario: sustained incoming hits create more intents each tick than P7 drains; `staged` grows indefinitely while P6 sorts and resolves every queued hit in one tick. A long snapshot grows `buffered` once per observer per tick, and P9 appends one persistence record per active ship every tick without draining or coalescing.

Recommended fix: use declared bounded queues for every worklist, including staged mutations and snapshot catch-up. Give each phase a drain budget and overload response. Persistence should coalesce dirty versions per ship; snapshot overflow should restart or force scoped resync; interaction admission must reject or defer before unbounded resolution.

**I2-05 — no safe cross-thread publication**

Failure scenario: T-Game replaces or removes a `TreeMap` command slot while T-Phys reads it, or T-Phys mutates `resultRings` while T-Game iterates it. Java supplies neither safety nor visibility, allowing stale reads, corruption, or `ConcurrentModificationException`. Separately, `Collections.unmodifiableList(backing)` passes the gate, after which the owner can mutate `backing` while physics reads it.

Recommended fix: specify the linearization and happens-before contract. Use atomic latest-frame references and a proven bounded SPSC/MPSC ring with safe lifetime removal. Require defensive deep copies or exclusively owned immutable DTOs; reject `Collections$Unmodifiable*` wrappers. Add genuine multithreaded stress/JCStress-style tests.

**I2-06 — payload-supplied principal can obtain authority**

Failure scenario: actor 10 is authenticated and owns a lease. Another submitter sends `actorId=10`, `actorKind=ADMIN`, an empty station, `observedStateVersion=Long.MAX_VALUE`, and an extreme throttle. The global authenticated-ID check passes; the empty station avoids the lease check; only `PLAYER` receives the context check; a future version is treated as fresh; P5 writes the supplied value.

`Math.abs(Long.MIN_VALUE)` at line 277 also bypasses the generic numeric bound.

Recommended fix: derive actor ID, kind, session, and membership from the authenticated connection, never the wire envelope. Bind sequences to that session. Use immutable typed arguments with command-specific validation, and require exact applicable state versions; explicit versionless commands should be separate types.

**I2-07 — dependency enforcement is syntactic and bypassable**

Failure scenario: the VS adapter exposes a public method returning a raw VS object; Fabric calls it through `var` or method chaining. Only the adapter source names the VS package, so the checker passes while VS operations occur outside the adapter. Calls such as permitted-type `unsafeSetTransform` also pass because members are not checked. Constructed reflection names, `META-INF/services`, mixin JSON, binary/generated sources, and lowercase Kotlin top-level FQNs are outside the scanner.

Recommended fix: make modules real separately compiled artifacts with narrow exported interfaces, then inspect compiled signatures and bytecode dependencies. Add forbidden-member/API-surface checks, scan generated sources and relevant resources, and treat the regex scanner only as a fast preliminary lint.

**I2-08 — bounded journal does not retain the promised facts**

Failure scenario: with capacity eight, append nine entries alternating regions or causes. Trimming removes the oldest; because its immediate successor has a different key, nothing is aggregated, yet `coalescedEntries` increases. The parent chain becomes unexplainable. Across many ship IDs, `rings` and `nextSequence` have no global bound, and `release()` does not clear `nextSequence`.

Recommended fix: implement the stated global cap and explicitly bounded ship metadata. Define a bounded aggregation hierarchy, such as region → system → ship/time bucket, and acknowledge what information eviction loses. Test alternating unique keys, parent-chain loss, many ships, and release/reuse.

**I2-09 — stale topology can become permanently authoritative**

Failure scenario: region A is scheduled and removed from the dirty set. An unrelated edit to region B increments the single global structure version. A's result is rejected as `INPUT_SUPERSEDED`, then cleared without re-dirtying A. Its old graph can remain authoritative forever; continuous unrelated edits can starve it indefinitely.

The model's "published" result also contains no topology and is never consumed by P4/P5, so the scenario does not prove solver correctness.

Recommended fix: retain the dirty obligation until a matching result is successfully published. Use per-ship/per-region staleness keys, requeue rejected work unless a newer successor exists, and require solvers to reject or conservatively degrade mismatched topology versions.

**I2-10 — command behavior is neither lossless nor exhaustive**

Failure scenario: two `REQUEST_WEAPON_FIRE` commands from the same actor but for different targets share the same coalescing key; the first disappears without acknowledgement. The survivor can be accepted, but `Sim.p5()` ignores it and P7 still records and acknowledges `"applied"`. Two actors sharing one unit of ammunition would also both pass P1 because validation reserves nothing.

Recommended fix: classify command kinds as coalescible state requests versus non-coalescible actions. Supersession needs an explicit acknowledgement. Use an exhaustive resolver producing a committed outcome token or rejection, and maintain deterministic per-tick resource/lease reservations. Replace the lexical outcome-name blacklist with an approved request registry plus handler-coverage tests.

**I2-11 — lifecycle success and recovery are hard-coded**

Failure scenario: a newly observed or reloaded ship transitions `DISCOVERED → ACTIVE` immediately with the literal reason `"indexes built"`, even though no index job ran. Commands and physics can proceed against absent or failed indexes. A ship entering `RECONCILING` can remain there forever because no deadline transition is implemented. Each tick also copies every historical record, including missing/retired records with no expiry.

The save/reload scenario retains the same `Sim` and state objects; it merely adds a dirty marker, so version survival and reconstruction are tautological.

Recommended fix: keep ships `DISCOVERED` until validated index publication, with failure injection and grace expiry. Implement reconciliation deadlines and bounded tombstone cleanup. Reconcile loaded IDs against a dedicated active-ID set. Test restart by serializing permitted state and constructing a new model without derived indexes.

**I2-12 — replication backpressure loses correctness**

Failure scenario: a baseline transfer lasting 10,000 ticks accumulates 10,000 payloads in an `ArrayList`; completion replays all in one call. Separately, two causal-event payloads for the same ship/station use the same stream key, so the second replaces the first before delivery, violating ordered/idempotent causal delivery without requesting resync.

Recommended fix: separate state-delta coalescing from ordered causal-event queues. Bound snapshot catch-up by state key/version, enforce time/size limits, and restart or resync on overflow. Replay incrementally within P8/network budgets.

**I2-13 — required review evidence is missing**

Failure scenario: following any of the three links under ADR-0002's Review section resolves to a nonexistent file, so reviewers cannot determine what was found, whether findings were disposed, or whether the required cross-model gate occurred.

Recommended fix: restore the verbatim reviews and disposition, or change the ADR back to `Proposed` until the reviews are performed and archived. The disposition should map every finding to a change, rejection rationale, or follow-up issue.

## What I checked and found sound

- No repository files were modified; temporary compilation directories under `/tmp` were removed.
- The JDK-only tick harness compiled and exited 0 with exactly **11 scenarios / 121 checks / `RESULT: PASS`** using:

```bash
cd /home/ubuntu/claude-codex-worktrees/voidcraft-prime/cw-ac91cd9eb7df4e4996a4/verification/issue-2-architecture
review_tmp=$(mktemp -d /tmp/vc2rev.XXXXXX)
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 javac -d "$review_tmp" $(find tools/src -name '*.java')
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 java -cp "$review_tmp" dev.voidcraft.verification.issue2.tick.Main
rm -rf "$review_tmp"
```

- Compilation with `-Xlint:all -Werror` succeeded. The compliant fixture reported 0 violations, and the violating fixture matched all 17 expected violations exactly.
- `sha256sum -c evidence/linux-x86_64-jdk17/verification-inputs.sha256` reported every current harness input as `OK`.
- For the cases it recognizes, the checker correctly handles imports, static/wildcard imports, full literal class names, qualified Java class names, comments, and package placement.
- The ADR correctly acknowledges ADR-0001's missing unload/identity APIs rather than treating VS connectivity events as ship lifecycle.
- The explicit phase enum, structural/system mutation guards, epoch/non-finite rejection concepts, merged target-existence response, and textual client-module restriction are useful foundations.

## Claims I could not verify

- The full GitHub Issue #2 body, acceptance criteria, and native dependency state: unauthenticated GitHub access failed with `curl: (6) Could not resolve host: api.github.com`.
- Recent Git history or working-tree status: Git failed with `fatal: error opening .../.git: Permission denied`.
- Real Minecraft/Fabric/VS cadence, unload timing, native physics, save/restart, cross-dimension transfer, split/merge identity behavior, or dedicated-server authority; the harness intentionally contains none of those runtimes.
- The complete archival script was not rerun because it writes and replaces repository evidence, which the read-only review prohibited. Its compilation, fixture checks, tick runner, archived inputs, and archived outputs were inspected independently.
