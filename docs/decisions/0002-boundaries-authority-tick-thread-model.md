# ADR-0002: Module boundaries, server authority, tick phases, thread ownership, command and event flow, and fault provenance

- **Status:** **Accepted (revision 7)** — accepted on the strength of
  [review L](../../verification/issue-2-architecture/evidence/cross-model-review-l.md),
  an independent acceptance review of *this* revision, archived below
- **Decision date:** 2026-08-10
- **Owner:** [Issue #2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)
- **Prerequisite:** [ADR-0001](0001-toolchain-vs-physics-baseline.md) ([Issue #1](https://github.com/CrazyMan28/voidcraft-prime/issues/1))
- **Verification harness:** [`verification/issue-2-architecture`](../../verification/issue-2-architecture/README.md)

> **Revision 7** is the accepted text. Six revisions were rejected before it,
> across nine independent reviews. Review L, an independent acceptance review of
> revision 7 under a narrowed blocker threshold, returned **APPROVED with zero
> qualifying blockers**; a 219-mutation sweep of the preceding revision (review K)
> returned zero qualifying blockers on the same threshold.
>
> **Revision 7** closes the two blockers review J raised against revision 6, both
> reproduced independently before anything was changed. A resync baseline is
> refused for an observer that never subscribed, so the observer admission cap
> cannot be walked around by requesting a snapshot instead. Command admission
> rotates over a **bounded round** — a round opens over the sessions ready at
> that moment and closes only when each has been served or drained — so every
> queued session is admitted within one round. Two weaker rules were tried first
> and each starved somebody: an ordinal index into a set whose membership changes
> between selections, and a forward-only identity cursor that climbs against a
> stream of ever-higher session ids and never wraps back. Both failure shapes are
> now fixtures, and each fails against the rule it replaced.
>
> **Revision 1** was rejected by three reviewers who between them found nine
> convergent blockers: lifecycle reconciliation ran a full tick too late, the
> causal journal deleted facts while reporting them as coalesced, one global
> version invalidated every ship's topology work, budget-deferred mutations
> could revert a completed repair, several work lists were unbounded inside a
> model whose headline claim was that none could be, causal events coalesced
> into state deltas and vanished, a packet handler could reach the domain
> directly, the quiesce protocol had no completion contract, and command
> identity was trusted from the wire envelope.
>
> **Revision 2** fixed all nine and was rejected again, because the remediation
> reintroduced two of the same defect classes in new places — the acknowledgement
> path added to stop commands vanishing was itself an unbounded, client-driven
> allocation channel, and the rule added to stop a poisoned physics watermark was
> disabled at the only moment one frame could poison it — and because the record
> claimed an Accepted status on the strength of reviews of the revision it had
> replaced.
>
> **Revision 3** fixed those twelve and was rejected a third time, by two
> concurrent independent reviews (E and F), for the same reason again: the
> journal's new global cap did not cap, the physics watermark's new self-heal
> restored the starvation it was added to prevent and additionally accepted a
> replayed frame, the interaction admission's new rotation starved totally
> whenever two ship ids collided under its modulus, the newly reachable release
> path crashed the tick pipeline, and the record was marked Accepted citing two
> reports that did not exist.
>
> **Revision 4** fixed review E's five blockers and thirteen further findings.
>
> **Revision 5** answers review F, which converged with E on four blockers and
> reproduced nine further defects revision 4 had not addressed: an
> unauthenticated allocation channel in command submission, a cross-session
> sequence comparison that manufactured replay rejections, coalescing that ran
> before the replay check, a station lease that outlived its session, an
> acknowledgement lost permanently when its bounded queue was full, eleven
> command kinds acknowledged `APPLIED` with no application logic behind them, a
> resync replay that let an older delta overwrite a newer one, a causal entry
> that could vanish before P9 with no resync flag, and a freshness check no
> wire-driven client could ever satisfy. Seven are fixed in place. **Two are
> deleted rather than repaired**, because they could not be made honest inside
> this issue's scope: control-version freshness (stage 8) is deferred to
> Issue #6 together with the client contract it depends on, and the command
> surface now declares only the kinds the model actually applies. Every report
> is archived verbatim and labelled with the revision it reviewed; see
> [Review](#review).
>
> **Revision 6** answers independent revision-5 reviews G and H. They found an
> alternating-replay watermark reset, fixed-id command starvation, an observer
> bound enforced only after allocation, session-insensitive leases, and 38
> invariant-breaking mutations that the scenarios did not catch. Revision 6
> adds discriminatory witnesses, captures version evidence at each mutation,
> preserves deferred work, and keeps P3 commands `APPLIED` after a P8 departure.
> It deletes unreachable P6/P8 command gates, runtime handler and placeholder
> reasons, completion-overflow debt, a redundant epoch watermark key, and a
> no-op budget clamp. Collapsed supersessions are narrowed honestly to diagnostic
> accounting. This revision remains Proposed pending independent review.
>
> The pattern is the most important thing in this record, and it is stated here
> so the next author does not have to rediscover it: **every round of fixes so
> far has introduced new defects of the same class it was fixing, and in every
> round an independent reviewer found them rather than the author.** Three times
> the remediation reintroduced unbounded work; twice it reintroduced physics
> starvation; three times it reintroduced admission starvation. Treat a fix to D1–D3
> as a change that needs review, not as a correction that closes one.

## Context

ADR-0001 pinned the toolchain and inventoried the Valkyrien Skies public API. It
also recorded four constraints that this decision must be built on rather than
around:

1. the audited VS release publishes **no server ship-unload event**;
2. public `SplitEvent` and `MergeEvent` describe **connectivity-graph components,
   not ship identity or lifecycle**;
3. there is **no supported public assembly, disassembly, create, delete, or
   semantic teleport API**, and `unsafeSetTransform` is not a teleport
   transaction;
4. the physics listener runs on a **separate thread** annotated `@PhysTickOnly`,
   and no Minecraft `Level`, block entity, inventory, or mutable Voidcraft graph
   may be retained or used there.

The planning documents describe the intended ports-and-adapters split, server
authority, graph-based simulation, and causal feedback, but they leave thread
ownership and system ordering as candidates. Every later issue — the Ship API,
the adapters, persistence, components, thrusters, power, shields, weapons,
atmosphere — needs one approved answer before it can be scaffolded without
leaking VS or Minecraft thread state into the domain.

This record fixes eight decisions. Where a decision could not be made honestly
from available evidence, it fixes the **containment** instead of guessing the
semantics, and names the issue that owns the missing measurement.

Like ADR-0001, this record labels **facts**, **measurements**, **inferences**,
and **policies**. A passing model is not a passing implementation.

## Scope

Approved here: module and package boundaries, the dependency rule and its
enforcement, server tick phases and ordering guarantees, the game-thread to
physics-thread bridge, ship lifecycle states and error semantics, the shared
authoritative command surface, the causal journal, the subsystem responsibility
matrix, and the decision-record process.

Deliberately **not** approved here, per the issue's non-goals: Fabric module
build files, gameplay systems, networking packet formats, VS adapter code, exact
class names, numeric budgets (Issue #3), the Ship API signature set (Issue #6),
adapters (Issue #7), identity and persistence schemas (Issue #8), and force or
lifecycle semantics that require executable spikes (Issues #5 and #11).

**Module ids, package prefixes, phase names, lifecycle states, rejection
reasons, and journal fields are approved names.** Class names appearing in this
record or in the harness fixtures are illustrative and are not frozen.

---

## Decision D1 — Module boundaries and the dependency rule

### Approved modules

| Module id | Package prefix | Owns | May depend on | External policy |
|---|---|---|---|---|
| `voidcraft-model` | `dev.voidcraft.model` | Identities, coordinate frames, units, versions, epochs, pure value types | *(nothing)* | allowlist |
| `voidcraft-contract` | `dev.voidcraft.contract` | Shared server/client wire shapes, stream ids, protocol version | model | allowlist |
| `voidcraft-domain` | `dev.voidcraft.domain` | Simulation systems, derived graphs, and the Voidcraft ports | model | allowlist |
| `voidcraft-application` | `dev.voidcraft.application` | Tick phase driver, command validation, budgets, causal journal, command ingress | model, contract, domain | allowlist |
| `voidcraft-persistence` | `dev.voidcraft.persistence` | Versioned codecs and migrations over a Voidcraft-owned byte form | model, contract, domain | allowlist |
| `voidcraft-replication` | `dev.voidcraft.replication` | Per-observer projections, interest sets, delta and event authoring | model, contract, domain | allowlist |
| `voidcraft-diagnostics` | `dev.voidcraft.diagnostics` | Bounded metrics, inspection, causal explanation views | model, contract, domain | allowlist |
| `voidcraft-adapter-fake` | `dev.voidcraft.adapter.fake` | Deterministic port implementations for fixtures | model, contract, domain | allowlist |
| `voidcraft-adapter-vs` | `dev.voidcraft.adapter.vs` | Server-side VS adapter | model, contract, domain | open, VS-restricted |
| `voidcraft-adapter-vs-client` | `dev.voidcraft.adapter.vs.client` | Client-side VS adapter: render transforms, client load/unload events | model, contract | open, VS-restricted, server-type-forbidden |
| `voidcraft-adapter-fabric` | `dev.voidcraft.adapter.fabric` | Server transport: packets, tick hook | model, contract, application | open, VS-forbidden |
| `voidcraft-adapter-fabric-client` | `dev.voidcraft.adapter.fabric.client` | Client transport and client entry point | model, contract, client, adapter-vs-client | open, VS-forbidden, server-type-forbidden |
| `voidcraft-client` | `dev.voidcraft.client` | Presentation: HUD, consoles, viewscreen, particles, audio, interpolation | model, contract, adapter-vs-client | open, VS-forbidden, server-type-forbidden |
| `voidcraft-bootstrap` | `dev.voidcraft.bootstrap` | Composition root: wires every module, registers storage | *(all Voidcraft modules)* | open, VS-forbidden, transport-forbidden |

```mermaid
graph TD
    MODEL[voidcraft-model]
    CONTRACT[voidcraft-contract]
    DOMAIN[voidcraft-domain]
    APP[voidcraft-application]
    PERSIST[voidcraft-persistence]
    REPL[voidcraft-replication]
    DIAG[voidcraft-diagnostics]
    FAKE[voidcraft-adapter-fake]
    VS[voidcraft-adapter-vs]
    VSC[voidcraft-adapter-vs-client]
    FAB[voidcraft-adapter-fabric]
    FABC[voidcraft-adapter-fabric-client]
    CLIENT[voidcraft-client]
    BOOT[voidcraft-bootstrap]

    CONTRACT --> MODEL
    DOMAIN --> MODEL
    APP --> DOMAIN
    APP --> CONTRACT
    PERSIST --> DOMAIN
    REPL --> DOMAIN
    DIAG --> DOMAIN
    FAKE --> DOMAIN
    VS --> DOMAIN
    VSC --> CONTRACT
    FAB --> APP
    FABC --> CLIENT
    FABC --> VSC
    CLIENT --> VSC
    CLIENT --> CONTRACT
    BOOT --> APP
    BOOT --> PERSIST
    BOOT --> REPL
    BOOT --> DIAG
    BOOT --> VS
    BOOT --> VSC
    BOOT --> FAB
    BOOT --> FABC
    BOOT --> CLIENT
    BOOT --> FAKE
```

Dependencies point inward. The declared graph is acyclic and the rule engine
rejects a rule set that makes it cyclic.

### Consequences of the split that are decisions, not accidents

- **The transport modules cannot reach the domain.** `voidcraft-adapter-fabric`
  and `voidcraft-adapter-fabric-client` decode client bytes; they may name only
  the shared contract and the application's narrow command ingress. A packet
  handler physically cannot call a domain mutator. This is the structural half
  of "clients request, the server resolves", and it is why the composition root
  is a separate module from the transport rather than the same one.
- **The composition root cannot decode client bytes.** `voidcraft-bootstrap`
  may see every module, so in exchange it is forbidden `net.minecraft.network`.
  Splitting "can reach the domain" from "reads bytes off a socket" is what makes
  the previous rule meaningful.
- **`voidcraft-application`, `-persistence`, and `-replication` name no
  Minecraft type.** The tick hook, the storage attachment, and packet
  registration live in platform modules and call inward through plain
  interfaces. The whole tick pipeline is therefore testable without a game
  runtime, which is what makes the scenario walkthroughs below executable.
- **There are two VS adapter modules, not one.** ADR-0001 recorded client-only
  VS load and unload events and a client-only ship-world overload that must be
  compiled in a client source set. A single VS module would put client-only
  types on the dedicated server's classpath, which is exactly the failure
  `AGENTS.md` calls out.
- **The client may reach the client VS adapter but may not name a VS package,**
  and may not name `net.minecraft.server`. Server-side modules symmetrically may
  not name `net.minecraft.client`.
  *Narrowed since:* the table's `adapter-vs-client` edge of `voidcraft-client` is
  gone, and in `voidcraft-adapter-fabric-client` only `ship/VsClientShipEngine`
  may use it. On the server only one package of `voidcraft-bootstrap` may name
  `voidcraft-adapter-vs`. The `confine` lines in the rules file hold both.
- **`voidcraft-adapter-fake` may not name a VS package.** A test double that
  needs Valkyrien Skies on the classpath is not a test double.

### Forbidden import rules

| Rule | Applies to | Code |
|---|---|---|
| No module may name `org.valkyrienskies` | all except the two VS adapters | `VS_OUTSIDE_ADAPTER` |
| The VS adapters may name only `org.valkyrienskies.core.api` and `org.valkyrienskies.mod.api` | both VS adapters | `VS_UNAPPROVED_SURFACE` |
| No module may name `org.valkyrienskies.core.internal`, `.core.impl`, `.mod.common`, `.mod.api_impl` | all, including the adapters | `VS_IMPLEMENTATION_PACKAGE` |
| **No public or protected signature anywhere may expose a VS type** | all | `VS_IN_PUBLIC_SIGNATURE` |
| Only platform modules may name `net.minecraft`, `net.fabricmc`, `com.mojang` | all | `MINECRAFT_OUTSIDE_PLATFORM`, `FABRIC_OUTSIDE_PLATFORM`, `MOJANG_OUTSIDE_PLATFORM` |
| Client-side modules may not name `net.minecraft.server` | client, fabric-client, vs-client | `SERVER_TYPE_IN_CLIENT` |
| Server-side platform modules may not name `net.minecraft.client` | adapter-vs, adapter-fabric | `CLIENT_TYPE_ON_SERVER` |
| The composition root may not name `net.minecraft.network` | bootstrap | `TRANSPORT_IN_COMPOSITION_ROOT` |
| An allowlist module may not reach an undeclared third-party package | inward modules | `UNDECLARED_EXTERNAL` |
| A module-to-module reference must be a declared edge | all | `DISALLOWED_MODULE_DEPENDENCY` |
| A file's declared package must belong to its module | all | `PACKAGE_OUTSIDE_MODULE` |

The rules live in a machine-readable file, not only in this table:
[`verification/issue-2-architecture/rules/module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt).

> **One recorded exception to the `VS_IMPLEMENTATION_PACKAGE` row** (ADR-0082 Amendment 2 D6, Issue #338): the file
> carries a single `permit-test voidcraft-adapter-vs org.valkyrienskies.core.impl.shadow.Eh`, for the one test that
> builds the pinned drag controller. Issue #390 confirmed this narrow exception and tightened the rule to
> `src/test`; production source and bytecode naming the class fail the architecture gates. Everything else in the
> row stands.

Issue [#324](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/324) adds a
read-only adapter exception for `VSCoreConfig` and its `Server` type. The
pinned VS public API does not expose its two active ship visibility distances.
The preflight reads the loaded values from VS through `VsServerSettings`,
which returns only two numbers. This keeps the result aligned with the
settings the engine actually uses after applying its own config. The adapter
contract test pins both values on VS 2.4.11 and the dedicated server smoke
exercises the read during boot.

`VS_IN_PUBLIC_SIGNATURE` deserves its own note. A package-only rule cannot see
the most likely real leak: the adapter exposes `public ServerShip rawShip()`, a
caller in another module writes `var ship = adapter.rawShip()` and operates on VS
without ever naming a VS package. Forbidding VS types in public and protected
signatures closes that at source level, and the negative fixture proves it.

### Enforcement, and its honest limits

The approved rule engine strips comments, string literals, character literals,
and text blocks before analysis; detects imports, static imports, wildcard
imports, qualified type names, **fully qualified Kotlin lowercase calls** (VS
publishes a Kotlin API, so a leak need not look like a class name), class-name
strings used for reflection, types exposed in public signatures, and references
inside **non-source resources** such as mixin configs, mod metadata, service
declarations, and build scripts.

**Measurement (`evidence/linux-x86_64-jdk17/`, Ubuntu 24.04.4, OpenJDK 17.0.19,
4 vCPU KVM guest):**

- the approved layout fixture — 17 files across all 14 modules — reports
  **0 violations**;
- the negative fixture — 19 source files plus 1 resource — reports **exactly the
  27 hand-authored seeded violations** across 12 modules and seven detection
  origins, with no missing and no unexpected entry, and every declared rule code
  is fired by at least one fixture;
- a synthetic tree of 5,000 files and 160,000 lines scans in **roughly two
  seconds**; the three archived runs are in
  [`boundary-scale.txt`](../../verification/issue-2-architecture/evidence/linux-x86_64-jdk17/boundary-scale.txt)
  and have varied by up to about thirty percent between runs on a shared virtual
  machine, so no single figure is quoted here as if it were stable — read the
  archived file rather than this sentence.

**A source-level rule cannot be the whole enforcement, and this record does not
claim it is.** It cannot see a type inferred through `var`, a class name built by
string concatenation, generated sources, or a Kotlin declaration that is public
without saying so. **Issue #4 must therefore add a bytecode-level dependency
check over the compiled classes as the authoritative gate,** with this source
scan kept as the fast pre-commit lint that gives a useful error message. Adding a
`permit` line must remain a reviewed change to a committed file rather than a
suppression annotation at the call site.

**Open modules are deliberately open to platform APIs.** The control that stops
an unplanned third-party dependency appearing there is ADR-0001's locked and
checksummed dependency graph: a module cannot import what the build does not put
on its classpath.

---

## Decision D2 — Server tick phases

Every phase runs **once per Minecraft server tick, in this order, on the server
thread**. The Voidcraft pipeline runs from a single **`END_SERVER_TICK`** hook,
once per server rather than once per level, registered by
`voidcraft-adapter-fabric`.

| # | Phase | Reads | Writes | Explicitly may not | Over-budget policy |
|---|---|---|---|---|---|
| P0 | `RECONCILE_LIFECYCLE` | VS loaded set, deadlines | lifecycle state, epochs; runs the fence | solve or commit anything | DEFER |
| P1 | `INGEST_PHYSICS_RESULTS` | physics result mailbox | the tick's read-only physics view | mutate domain state | ring capacity bounds it |
| P2 | `APPLY_STRUCTURE_EVENTS` | block and dimension notifications | **structural state**, dirty regions | solve any system | DEFER |
| P3 | `INGEST_COMMANDS` | command queues, settled lifecycle and structure | accepted list, rejections, journal | mutate authoritative state | DEFER, then SHED at the queue |
| P4 | `PUBLISH_TOPOLOGY` | completed jobs, dirty regions | derived indexes, job queue | mutate structure | DEFER; a refused job leaves its region dirty |
| P5 | `SOLVE_POWER` | frozen structure, P1 physics view | **system state**: generation, routing, allocation, heat | mutate structure | DEGRADE |
| P6 | `SOLVE_SYSTEMS` | P5 output, accepted commands | **system state**: propulsion, shields, life support, sensors | mutate structure | DEGRADE |
| P7 | `RESOLVE_INTERACTIONS` | P6 output, frozen structure | **staged plans only** | commit anything | DEFER whole interactions |
| P8 | `COMMIT` | staged plans | structural and system state, lifecycle, invalidation, journal | read a physics result | DEFER |
| P9 | `DERIVE_REPLICATION` | committed state, this tick's journal, dirty set | per-observer payloads, acknowledgements | write state or journal | DEGRADE |
| P10 | `PERSIST_AND_PUBLISH` | committed state | persistence queue, physics mailbox, metrics | mutate domain state | DEFER |

```text
        between ticks                          one server tick                        between ticks
  ┌───────────────────┐  ┌────────────────────────────────────────────────────────┐  ┌──────────────┐
  │ VS physics thread │→ │ P0 → P1 → P2 → P3 → P4 → P5 → P6 → P7 → P8 → P9 → P10  │→ │ physics      │
  │ worker pool       │→ │  ▲         ▲    ▲    ▲              ▲    ▲         ▲    │  │ worker pool  │
  │ network inbound   │→ │ fence   structure commands topology stage commit publish│  └──────────────┘
  └───────────────────┘  │              ◄──── structure frozen ────►                │
                         └────────────────────────────────────────────────────────┘
```

**Why lifecycle is first.** In revision 1 the loaded-set reconciliation ran at
P2, after physics ingestion and command validation. That left a full tick in
which a ship that had already disappeared could still have a physics frame
applied and a command accepted against it. All three reviews found the window
independently. Reconciling first, and fencing immediately, closes it; the
`race-lifecycle-during-tick` scenario asserts that the queued frame and the
queued command are both discarded in the same tick the disappearance is noticed.

P2's `DEFER` policy is literal: an examined structure event for a ship that is
not yet `ACTIVE` is returned to the bounded queue under the same examined-work
budget. It is neither applied against absent indexes nor discarded behind a
`STRUCTURE_EVENT_DEFERRED` trace.

### Ordering guarantees

- **G1** Phases execute in strict ascending order, exactly once per server tick.
  Entering a phase out of sequence is an error, not a warning.
- **G2** **Structure is frozen from P3 through P7.** Blocks, component existence
  and health, and topology change only in P2 and P8.
- **G3** System state changes only in P5, P6, and P8. Phase P7 stages plans and
  commits nothing.
- **G4** Lifecycle moves only in P0 and P8 — the two phases that can fence
  everything depending on it.
- **G5** The physics view captured at P1 is constant for the whole tick.
- **G6** Every phase reads only state written by a strictly earlier phase of the
  same tick or by an earlier tick, except for documented **intra-phase running
  state** in P7 (see below).
- **G7** Within a phase, iteration order is a documented deterministic key.
  For most phases that key is ship runtime id, then component id, then event
  sequence. There are two documented fairness exceptions. P3 rotates a cursor
  over the sorted set of sessions that have queued work after every command
  admission. P7 orders by the ship's index in the sorted active set rotated by a
  per-tick cursor, then by interaction id. Fixed identifier order in either
  phase is starvation rather than determinism. Both rotations are deterministic
  from their cursor and current sorted set; Issue #8 must carry the cursor state
  in the save snapshot so a restart resumes the same order. Hash iteration order
  is prohibited wherever an outcome depends on it.
- **G8** No phase blocks on I/O, network, a lock held by another thread, or an
  asynchronous job. Persistence is enqueued, never performed inline.
- **G9** P9 and P10 are read-only with respect to authoritative state and the
  journal. P10 may trim the journal and release a ship whose write has been
  acknowledged.

**Intra-phase running state.** P7 keeps a tick-local buffer so a second hit in
the same tick sees the shield the first hit already depleted. It is
deterministic by G7 and becomes authoritative only through P8.

### Topology obligations

P4 examines a bounded set of dirty regions. If a ship is inactive or the pending
queue refuses a rebuild, that **exact region** remains dirty. The completion
queue is constructed large enough for every pending and running job; a refused
completion contradicts the capacity arithmetic and fails loudly, so there is no
separate owed-region registry. A result rejected after a superseding edit is
requeued for provenance, although that requeue is deliberately redundant because
the superseding edit already left the region dirty.

### Atomic interaction plans

An interaction resolves into **one plan**: the complete set of mutations it
implies. A plan is admitted in P7 only if it fits the remaining commit budget,
and commits in P8 entirely or not at all. An interaction that does not fit stays
queued and is **re-resolved against fresh state next tick** rather than replayed.

Revision 1 staged individual absolute-valued mutations and deferred half of them.
That let a hit deferred at tick *T* commit at tick *T+2* and silently revert a
repair that completed at *T+1* — with no rejection, no journal entry, and a
journal that still said the repair succeeded. Deferring the *interaction* rather
than its *mutations* removes the failure mode at the root: there is no stale
absolute value to replay.

**Forward-progress guarantee.** The first plan of a tick is admitted even if it
alone exceeds the nominal budget. Without it, an interaction whose minimum plan
is larger than the budget would be deferred every tick forever, which is
starvation dressed as backpressure. Over-budget admissions are recorded and
metered and set an explicit **budget-exhausted** state. Once exhausted, that
state — not the arithmetic sign of a remainder — defers every subsequent plan
in the tick. Admission **rotates over each ship's index in the sorted active
set**. With a fixed order, one ship taking a large hit every tick
deterministically starves every ship behind it and an attacker can choose the
victim. Rotating over the *index* rather than the raw runtime id matters as much:
revision 3 rotated `shipId` modulo `2N+1`, under which any two active ships with
congruent ids shared a rank for every cursor value and the tie-break fell through
to the interaction id — the same stable, attacker-selectable starvation, wearing
the fix's name. Rotating the index is collision-free by construction and gives
every active ship the first slot exactly once every N ticks. The harness asserts
that a ship behind a sustained over-budget neighbour still resolves, using two
ship ids that the modulus rotation would have collided.

**Only committed plans are journalled.** P8 journals an outcome only for a plan
that actually committed, so a presentation event can never describe a mutation
that did not happen.
Commit admission independently requires the ship to be `ACTIVE` and the staged
epoch to match its current lifecycle epoch. Either failure rejects the whole
plan without state mutation. Journal construction then requires the exact
committed plan id; it does not infer success from a P7 resolution record.


### Derived-state latency

| Cause | Applied | Rebuild scheduled | Rebuild visible | System consequence visible |
|---|---|---|---|---|
| Authored block change | P2 of tick *T* | P4 of tick *T* | P4 of tick *T+n*, *n* ≥ 1 by job length | P5/P6 of tick *T* |
| Combat damage or repair | P8 of tick *T* | P4 of tick *T+1* (P4 already ran) | P4 of tick *T+1+n* | P5/P6 of tick *T+1* |

**Accepted consequence:** a component destroyed at P8 of tick *T* still
contributed to the P5/P6 solve of tick *T*. That is correct — the shield was up
and the thruster was firing when the projectile arrived — and it means damage
changes the force envelope from tick *T+1*. The harness asserts the exact
numbers.

**Hook-point consequence:** because the pipeline runs at `END_SERVER_TICK`,
world mutations committed in P8 land after all entity and block-entity ticking,
so their neighbour updates and block-entity removal resolve on tick *T+1*. Issue
#5 must confirm this against a running server.

### One-tick causal expectations

- **C1** Every envelope actually validated in P3, every supersession retained in
  the bounded detail record, and every queued envelope removed by a lifecycle
  fence is **answered in the same tick**: applied or rejected with a named reason.
  A command outside the validation budget stays queued and is not counted as
  answered. **No envelope receives two acknowledgements**: the answer is keyed
  on session, incarnation, and sequence, and a duplicate is refused and counted.
  Surplus supersessions beyond the bounded detail record are collapsed into one
  exact per-session **diagnostic** count, traced and cleared in P3; that count is
  not claimed as an acknowledgement or payload.
  The acknowledgement channel is **sized at construction for the exact worst
  case one tick can owe**:
  `desiredStateCapacity + validationBudget + 2 * (desiredStateCapacity + actionCapacity)`.
  The two terms cover legal fences at P0 and P8, including submissions between
  them; the standard fixture drives all 176 outcomes. An undersized channel is
  refused at construction. Revision 4 recorded the deduplication key before the
  bounded queue accepted the entry, so a refused enqueue could silence an
  outcome permanently; the key is now recorded only after a successful enqueue.
- **C2** A hit resolved in P7 whose plan commits in P8 has its presentation event
  derived in P9 **of the same tick**.
- **C3** Every presentation, audio, and alert event carries the journal entry id
  and the exact aggregate versions immediately before and after that individual
  committed mutation; version pairs are captured at mutation time.
- **C4** A structural mutation committed in P8 marks its dependent regions dirty
  in the same P8.
- **C5** An actuator frame published in P10 reflects state committed in P8 of the
  same tick.
- **C6** Queued work fenced before validation is invalidated and acknowledged
  `LIFECYCLE_INVALIDATED`. No lifecycle phase exists between P3 and P6, so an
  accepted P3 command necessarily runs in P6 before any legal P8 transition and
  remains acknowledged `APPLIED`.

### Command rejection semantics

Validation runs in a fixed stage order. **Stages 1 to 3 execute while a scoped
barrier closes authoritative-state reads,** so an unauthenticated, non-member,
rate-limited, malformed, or replayed submission cannot probe whether a ship,
target, or component exists.

| Stage | Check | Rejection reasons |
|---|---|---|
| 0 | **Transport authentication, the per-session submission limit, and the per-incarnation highest-received sequence watermark — all applied at submit** | `NOT_AUTHENTICATED`, `RATE_LIMITED`, `REPLAY_OR_SEQUENCE` |
| 1 | Session identity, incarnation, **and ship membership** | `NOT_AUTHENTICATED` |
| 2 | Payload shape: sizes, counts, enum and numeric ranges | `MALFORMED` |
| 3 | Sequence and replay window (defence in depth behind stage 0) | `REPLAY_OR_SEQUENCE` |
| 5 | Ship lifecycle | `SHIP_NOT_LOADED`, `LIFECYCLE_BUSY` |
| 6 | Role permission and control lease (scoped to ship and station) | `NO_PERMISSION`, `NO_CONTROL_LEASE` |
| 7 | Station, proximity, or authorised remote context | `WRONG_CONTEXT` |
| 8 | Control-version freshness — **deferred to Issue #6** (see below) | *(reserved)* `STALE_STATE_VERSION` |
| 9 | Target existence **and** sensor entitlement, merged | `TARGET_UNAVAILABLE` |
| 10 | Resource, ammunition, power, heat, cooldown, component state | `INSUFFICIENT_RESOURCE`, `COMPONENT_UNAVAILABLE` |
| — | Bounded supersession detail or lifecycle-fence invalidation | `SUPERSEDED`, `LIFECYCLE_INVALIDATED` |

Handler coverage is a **startup invariant**, checked once against every declared
kind. Missing coverage fails startup; it is not a runtime `NO_HANDLER` outcome.
`SERVER_BUSY` and `INTERNAL_ERROR` are deferred until an issue adds real paths.

**The rate limit is applied at submission, not at validation.** A limit that runs
after the work has already been queued and recorded protects nothing: a review
reproduced two hundred thousand supersession records, journal appends, and
acknowledgement attempts from one authenticated session in a single tick, all of
it allocated before the validation-time limit was ever reached.

**And nothing is allocated under an unauthenticated claim.** The transport
session is authenticated before any allocation keyed by the envelope's claimed
session id — revision 4 allocated the rate counter first, and a reviewer
produced a thousand rate-map entries from a thousand forged session ids against
a declared maximum of sixty-four. Replay is refused at submission too, against a
per-incarnation highest-received watermark, so a delayed lower sequence can
never reach the coalescing queue and erase newer queued work — revision 4
coalesced first and replay-checked later, and a reviewer used the gap to rewind
a throttle with a delayed lower sequence. The watermark advances only when the
envelope is actually queued, so an envelope refused by a full queue may be
legitimately resubmitted under the same sequence.

**Membership is checked at stage 1 and is a session fact.** A non-member is
refused identically whether or not the ship exists, so membership cannot become
a ship-existence oracle.

**Stage 9 is deliberately merged.** "That target does not exist" and "you have
not discovered that target" return the same reason, because two distinguishable
reasons are a sensor oracle.

**Stage 8 is deferred to Issue #6, and this model does not implement it.** The
design constraint stands and binds Issue #6: when version freshness is enforced,
it must be measured against a **control version** that moves only when a command
is applied or structure changes — never when a solver rewrites a derived value —
within a declared staleness window, or every client with a tick of latency
(which is every real client) would be rejected. But the token a client must echo
has to be **replicated to clients and persisted across restarts** before any
wire-driven client can supply it, and both belong to the Issue #6 client
contract, with Issue #8's save schema carrying the token. Revisions 2 through 4
modelled the check against a server-internal value instead: no payload ever
carried it, no snapshot ever kept it, and the scenario passed only because the
test helper read the value out of the server — which proved nothing about a real
client. Issue #6 must land the check together with the replication and
persistence it depends on, proved by a scenario driven **only by wire
payloads**, or record its own decision not to have it.

**Envelopes are drained in per-session sequence order across both queues.**
Draining the action queue first would let an action advance a session's replay
window past a correctly sequenced desired-state command still waiting in the
other queue, and reject ordinary interleaved play as a replay attack. **Sequence
numbers from different sessions are never compared**: revision 4 compared the
two queue heads' raw sequences, so one session's high sequence sitting at a
queue head drained another session's correctly ordered pair backwards and
rejected its first command as a replay. An envelope is eligible only when it is
its own session's lowest pending sequence across both queues. Between sessions,
a deterministic cursor rotates over the sorted, bounded set of sessions that
currently have queued work and advances after every admission. The scan is
bounded by queue occupancy, and a permanently lower session id cannot monopolise
the validation budget.

---

## Decision D3 — Thread ownership and the physics bridge

### Threads

| Thread | Owner | May touch | May never touch |
|---|---|---|---|
| **T-Game** — Minecraft server thread | Minecraft | all authoritative Voidcraft state, `Level`, block entities, inventories | — |
| **T-Phys** — VS physics listener | Valkyrien Skies | the immutable actuator frame for the ship it is ticking; VS `@PhysTickOnly` API | any Minecraft object, any Voidcraft mutable object, any graph, the journal, the network |
| **T-Work** — Voidcraft worker pool | Voidcraft | immutable job inputs and outputs | Minecraft, Valkyrien Skies, authoritative state |
| **T-Net** — Netty I/O | Minecraft | already-serialised payloads | domain state, projections |
| **T-Client** — client render and game threads | Minecraft | presentation state, interpolation | authoritative outcomes |

### The bridge

```mermaid
sequenceDiagram
    participant G as T-Game server thread
    participant CM as Command slot per ship
    participant P as T-Phys VS listener
    participant RM as Result ring per ship

    G->>CM: P10 publishes an ActuatorFrame
    Note over CM: an unread frame is replaced, not queued
    P->>CM: reads the latest frame only
    P->>RM: writes a ResultFrame
    Note over RM: capacity bounded, oldest superseded frame dropped and counted
    G->>RM: P1 drains, applies R1 to R7, keeps the newest survivor
    Note over G: a rejected frame never touches domain state
```

`ActuatorFrame` carries `shipId`, `shipEpoch`, `frameVersion`, `sourceTick`,
`actuatorGeneration`, and the requested force in a named space. `ResultFrame`
echoes the first, third and fifth of those and adds `physTickIndex` plus the
kinematics snapshot. Frame versions must increase monotonically per ship, and
the bridge refuses a frame that breaks it. Outbound forces are validated for
finiteness: the game thread must never hand the backend a value it cannot
integrate.

### Result rejection rules

| Rule | Reason | Why |
|---|---|---|
| R1 | `SERVER_QUIESCING` | a save, shutdown, or unload is in progress |
| R2 | `SHIP_NOT_ACTIVE` | the ship is quiescing, suspended, reconciling, missing, or retired |
| R3 | `EPOCH_MISMATCH` | produced under a superseded ship epoch |
| R4 | `OUT_OF_ORDER` | not newer than the last accepted index for this ship since its last lifecycle fence |
| R5 | `IMPLAUSIBLE_TICK_INDEX` | outside the absolute ceiling, or an absurd forward jump |
| R6 | `ACTUATOR_GENERATION_STALE` | the actuator set changed after the frame was produced |
| R7 | `NON_FINITE_VALUE` | NaN or infinity from the backend |

**R4 stores one watermark per ship and the lifecycle fence clears it on every
departure from `ACTIVE`.** R3 independently rejects a frame from an old epoch,
so storing that same epoch in the watermark key added no behaviour and revision
6 removes it. In revision 1 the watermark was never reset, so a backend that
restarted its tick index after a reload rejected every subsequent frame forever
while the ship remained otherwise active.

**R5 applies to every frame, including the first of an incarnation.** Revision 2
guarded the jump rule on having seen a previous frame, which disabled it at the
only moment a single frame could set the watermark arbitrarily high; a reviewer
reproduced exactly that starvation from one frame carrying 2^62. R5 is therefore
an absolute ceiling as well as a jump bound.

**And the watermark self-heals, but only for the case it exists for.** ADR-0001
leaves VS tick-index semantics unmeasured, so no absolute rule can be certain.
A backend that has *renumbered* produces a run of rejections in which each index
is **strictly greater than the immediately previous rejected index**. A
duplicate, decrease, or alternating sequence restarts the candidate run at its
current index. Only a full strict run is evidence that the watermark is stale,
and the replacement is clamped to `firstIndex - 1`, so nothing older than the
run can be admitted by the reset.

Revision 3 reset on any run, which meant eight re-deliveries of one old frame
wiped a healthy watermark and the ninth copy was then accepted, rewinding
kinematics from 500 to 1 — R4 defeated by repetition alone. It also checked the
plausibility ceiling with a strict inequality, so a frame at exactly the ceiling
passed and one such frame every nine ticks produced zero legitimate kinematics
across ninety ticks. Both are closed, and the scenarios assert the ship keeps
receiving kinematics afterwards rather than merely that a reset happened.

Revision 5 compared against the maximum index seen in the candidate run instead
of the immediately previous rejection, so `1,2,1,2...` still accumulated eight
steps and reset a trusted watermark. Revision 6 exercises that alternating
sequence, the post-sequence stale frame, the clamp, and later recovery.

**Outbound frames are validated too:** a non-finite force or a frame version
that does not increase for that ship is a defect in the game thread, not
something to hand a physics backend, and is refused as a specification violation
rather than counted as backpressure.

### Concurrency primitives a real implementation must use

The harness is **single threaded on purpose**: it proves ordering, staleness and
ownership rules, and it cannot prove the Java memory model. A real
implementation must therefore:

- publish the command slot through an `AtomicReference` (or a `VarHandle` with
  release/acquire semantics), never a plain map read by two threads;
- implement the result ring as a proven bounded single-producer/single-consumer
  structure with per-slot sequence publication, not an `ArrayDeque`;
- make the lifecycle fence a single atomic transition that the physics side
  observes through the same release/acquire edge;
- treat every frame as exclusively owned once published, with no aliasing back
  to a mutable sender-side collection;
- carry a backend generation plus a staleness watchdog so a stalled or restarted
  listener is detectable rather than silent.

**Issue #7 owns concurrency tests for these**, including a JCStress-style
harness. This record fixes the contract; it does not claim to have tested it.

### Immutability gate

A cross-thread payload must be an immutable record whose components are
primitives, boxed primitives, `String`, enums, other approved records, or
collections produced by an **immutable** factory. A mutable collection, an
array, an arbitrary object, and — importantly — a `Collections.unmodifiable*`
**view** are all refused. The last is not pedantry: an unmodifiable view is a
read-only window onto a collection the sender still owns and can mutate while
the physics thread reads it.

### Quiesce protocol for unload, save, and shutdown

1. P0 detects the departure and moves the ship to `QUIESCING`, bumping its epoch.
2. The **lifecycle fence** runs as one operation: the physics command slot is
   cleared, the result ring is discarded, in-flight worker jobs are cancelled
   cooperatively, queued commands for that ship are invalidated and acknowledged,
   and queued structure events are dropped. No lifecycle phase exists between P3
   and P6: an accepted P3 command necessarily runs in P6. A legal P8 departure
   occurs after that application and does not rewrite its acknowledgement from
   `APPLIED` to `LIFECYCLE_INVALIDATED`.
3. P10 enqueues the ship's **final immutable snapshot** for persistence. The
   ship retains ownership of its state while `QUIESCING`; the tick never blocks
   on the write.
4. A later P8 consumes the write acknowledgement: success moves the ship to
   `SUSPENDED` and P10 releases its journal and derived indexes; failure moves it
   to `MISSING` with the reason recorded.
5. A ship that stays dormant past the rehydration window is **retired**, its
   compact domain state and physics structures released, and its tombstone
   pruned after a further window. **A ship still present in the loaded set is
   never retired, however dormant**: revision 3 retired one, released its state,
   and then rediscovered it — handing a solver a ship whose aggregates no longer
   existed and crashing the tick two seconds later. For the same reason
   `MISSING → DISCOVERED` recovery is conditional on there being something to
   rehydrate from; a ship whose structure reappears with no persisted state is
   quarantined rather than resurrected. Release and retirement are reachable code
   with a scenario that runs eighty load-and-unload cycles and two hundred
   sessions — deliberately more than any declared maximum — and asserts every
   bound still holds afterwards.

**Voidcraft never attempts to join T-Phys.** ADR-0001 established that VS owns
that thread and publishes no server unload event, so no ordering with VS teardown
can be relied on. Epoch-based rejection is what makes a late frame harmless.

---

## Decision D4 — Ship lifecycle and error semantics

### States

| State | Meaning | Commands | Jobs | Physics frames |
|---|---|---|---|---|
| `UNTRACKED` | no Voidcraft record | — | — | — |
| `DISCOVERED` | identity minted or rehydrated; **indexes not built yet** | rejected | index build only | none |
| `ACTIVE` | loaded and indexed | accepted | scheduled | published and ingested |
| `QUIESCING` | leaving ACTIVE; holds its final snapshot until the write is acknowledged | rejected | cancelled | rejected |
| `SUSPENDED` | durably persisted inferred unload | `SHIP_NOT_LOADED` | none | rejected |
| `RECONCILING` | a structural identity change is being resolved | `LIFECYCLE_BUSY` | cancelled | rejected |
| `MISSING` | persisted record with no matching structure, or a fatal error | rejected | none | rejected |
| `RETIRED` | tombstoned; pruned after a bounded window | rejected | none | rejected |

```mermaid
stateDiagram-v2
    [*] --> UNTRACKED
    UNTRACKED --> DISCOVERED: appears in the VS loaded set
    DISCOVERED --> ACTIVE: index build published
    DISCOVERED --> MISSING: grace window expired
    DISCOVERED --> QUIESCING: disappeared again
    ACTIVE --> QUIESCING: absent from the loaded set
    ACTIVE --> RECONCILING: identity-change hint
    ACTIVE --> MISSING: fatal-for-ship error
    QUIESCING --> SUSPENDED: persistence acknowledged
    QUIESCING --> MISSING: persistence failed
    SUSPENDED --> DISCOVERED: reappears in the loaded set
    SUSPENDED --> RECONCILING: identity-change hint
    RECONCILING --> ACTIVE: reconciliation complete
    RECONCILING --> MISSING: reconciliation deadline expired
    MISSING --> DISCOVERED: structure located
    ACTIVE --> RETIRED
    SUSPENDED --> RETIRED
    RECONCILING --> RETIRED
    MISSING --> RETIRED
    RETIRED --> [*]
```

**`DISCOVERED` is a real state with a real gate.** A newly loaded or rehydrated
ship becomes `ACTIVE` only when an index build actually publishes. Declaring a
mega-ship indexed the instant it appears would let commands and physics run
against absent derived state.

**Every departure from `ACTIVE` runs the lifecycle fence** described in D3. This
is one operation with registered participants, not a checklist a future
contributor can implement half of.

### Detection under the ADR-0001 constraints

- **Unload.** Because there is no public server unload event, P0 diffs the VS
  loaded-ship id set against a **dedicated active-id index**. Cost is
  proportional to loaded plus active ships, not to blocks and not to the number
  of ships the server has ever seen. (Revision 1 iterated every record including
  tombstones every tick; two reviews caught it.)
- **Split and merge.** ADR-0001 established that public `SplitEvent` and
  `MergeEvent` are connectivity-graph events, not identity lifecycle. Voidcraft
  therefore treats a connectivity event **only as a hint that starts a bounded
  reconciliation**. This ADR fixes the containment: fence, epoch bump,
  `RECONCILING`, `LIFECYCLE_BUSY`, job cancellation, journal record, and an
  **enforced deadline** after which the ship becomes `MISSING` with a
  diagnostic. **Components whose blocks are found in no successor are retained
  as `ORPHANED`, never silently deleted.** The reconciliation policy itself is
  deferred to Issue #8 with the Issue #5 spike as its evidence.
- **Cross-dimension transfer.** The dimension id is part of the identity
  snapshot. A change forces `RECONCILING`, bumps the epoch, re-registers interest
  sets, and returns to `ACTIVE` only after indexes are valid.
- **Tombstones** are pruned on a bounded retention window so a long-running
  server's lifecycle table does not grow with every ship it has ever seen.

### Error classes

| Class | Behaviour | Examples |
|---|---|---|
| `TRANSIENT` | retry on a later tick, bounded attempts, then escalate | job queue full, late physics frame, replication queue full |
| `DEGRADED` | the subsystem is disabled for that ship, the ship stays playable, an alert is raised | repeated topology rebuild failure, index build failure, metrics sink unavailable |
| `FATAL_FOR_SHIP` | the ship is quarantined as `MISSING`, state preserved, no further commands | persistence schema mismatch, persistence write failure, identity collision |

An error kind with no declared class is refused rather than swallowed.

---

## Decision D5 — The authoritative command surface

One envelope, one pipeline, every operator kind:

```text
sessionId + incarnation + sequence + kind + ship + station/role + target + arguments
```

**Identity is never taken from the envelope.** Actor id, actor kind, and ship
membership are resolved from the authenticated session; the envelope carries a
claim, and a claim that does not match a live session incarnation is refused at
submission and again at stage 1. Reconnecting mints a new incarnation,
invalidates everything the previous one had queued, and **revokes the previous
session's station leases** — a lease is control of a live station, not an
account property, and revision 4 left a closed session's lease held against
every live client. Closing a session revokes its leases the same way.

**`observedStateVersion` is deliberately absent from the envelope.** Earlier
revisions carried it and validated it against a value no client could obtain;
the wire field moves to Issue #6 together with stage 8 (see D2).

`actorKind` is one of `PLAYER`, `AUTOMATION`, `NPC`, `ENEMY_AI`, `ADMIN`. **The
only permitted differences between kinds are transport, authentication, and rate
policy.** Validation stages, permissions, leases, resource checks, and outcome
resolution are identical. There is no privileged mutation entry point.

**Commands name requests, never outcomes.** A name-shape guard rejects
outcome-shaped constants (`APPLY_*`, `INFLICT_*`, `SET_HEALTH`, `SET_HULL`,
`DESTROY_*`, `REMOVE_BLOCK`, `BREACH_*`, `REPORT_HIT`, and similar). **That guard
is a lint, not a proof** — the real guarantee is D1: no module that handles a
command can reach an API that sets an outcome. The harness proves the guard
catches a real regression rather than merely existing.

**Coalescing is per kind.** Only an explicitly idempotent desired-state command
(throttle, heading, power priority, shield allocation) may be superseded by a
newer one, and the superseded envelope is acknowledged `SUPERSEDED` in the same
tick. Action commands — fire, lock, door, repair, scan, warp — never coalesce;
a full action queue refuses new work instead. Losing one of two weapon-fire
requests is not the same as losing one of two throttle settings.
The bounded supersession record is the acknowledgement surface. If that record
is full, additional supersessions are retained only as one bounded per-session
**diagnostic count**, traced and cleared in P3; revision 6 deliberately does not
claim that collapsed diagnostic accounting is a client acknowledgement or wire
payload.

**A command kind exists only together with its application logic.** The model
declares exactly the kinds it applies — one idempotent desired-state kind
(`SET_THROTTLE`) and one action kind (`REQUEST_TARGET_LOCK`), which between
them exercise coalescing, the non-coalescing action queue, cross-queue
sequencing, the fence, and the target-entitlement stage — and a command is
acknowledged `APPLIED` only after its handler has actually run against
authoritative state. Revisions 2 through 4 declared twelve kinds, registered
all twelve as "handlers", implemented one, and acknowledged the other eleven
`APPLIED` — a fake success path `AGENTS.md` prohibits outright. The remaining
operator surface — heading, power priority, shield allocation, weapon fire,
doors, repair, scan, warp, and the station-claim interaction — is Issue #6's
Ship API contract, and each kind is added there with its handler and its
scenario, never before. Missing handler coverage for a declared kind still
fails the specification.

**Control leases are scoped to `(ship, station)` and owned by the exact
`(session, incarnation)` that acquired them.** A lease on one ship's helm
grants nothing on another ship, and closing one of two sessions for an actor
does not revoke a lease held by the actor's other live session.

**Client prediction limits.** Clients may predict camera and input feel and
interpolate motion and transient effects. They may not predict damage, power,
atmosphere, shields, ammunition, repair, sensor knowledge, or warp transitions.
A pending command may be shown as pending, never as applied, until it is
acknowledged. Reconciliation must be bounded and visible.

---

## Decision D6 — Causal journal and presentation derivation

### Entry schema

| Field | Purpose |
|---|---|
| `shipId`, `tick`, `sequence` | identity, ordered per ship |
| `parentSequence` | the chain link that makes "why did this fail?" answerable |
| `causeKind`, `causeRef` | command, projectile, hazard, lifecycle event, or a prior entry |
| `system`, `region` | the affected subsystem and the block-space region, compartment, or network id |
| `versionsBefore`, `versionsAfter` | the aggregate versions the change moved |
| `outcome` | small fixed-shape typed payload |
| `consumers` | `PRESENTATION`, `TASK`, `ALERT`, `DIAGNOSTIC`, `TEST` |
| `severity` | `INFO`, `WARNING`, `CRITICAL` |

### Retention

Five bounds, all declared and all evaluated:

1. a **per-ship detail ring** holding recent entries in full;
2. a **per-ship aggregate table** keyed by `(causeKind, system, region)` that
   absorbs every evicted detail entry **regardless of what was next to it in the
   ring**, keeping the fact, a count, a first and last tick, and the worst
   severity;
3. a **global detail cap** across all ships, which evicts from the widest ring
   first;
4. a **global aggregate cap**, because a per-ship table multiplied by ship count
   is not a bound;
5. a **bounded per-tick append list**, so a burst cannot make one tick's journal
   arbitrarily large. It may drop **diagnostic** entries, but when it drops a
   **client-facing** entry — one with a presentation, task, or alert consumer —
   every observer of that ship is flagged for resync in the same tick. Revision
   4 dropped both classes alike, so a hull-breach entry could vanish between P8
   and P9 with every client left believing nothing happened while the server's
   own journal said it did.

When an aggregate table is full the **weakest aggregate — lowest count, then
oldest — folds into a per-ship residual bucket**, so the count and the time span
survive even when the key does not. Revision 2 dropped the new fact instead,
which meant the first keys a ship ever produced held their slots forever and
every later novel event — exactly the one you need explained — was silently lost.
Revision 3 folded, but inserted whether or not a slot had actually been freed, so
neither cap held: at twenty ships it retained 152 aggregates against a declared
128 while reporting facts as dropped that it had in fact kept. **A slot must
therefore be obtained before an insert, and the global cap is enforced by folding
from the widest table anywhere**, mirroring how the detail cap already works. A
fact is lost only if there is nothing left to fold, and that increments a
`droppedFacts` counter the scenarios assert stays at zero — including under a
load with more distinct keys than the table can hold, and across enough ships
that the per-ship tables would otherwise sum past the global cap.

Revision 1 merged an evicted entry only when its immediate neighbour happened to
share a key, so an alternating sequence destroyed root causes outright while
incrementing a counter named "coalesced" — the very counter the scenario
asserted on. All three reviews reproduced it. Aggregation is now independent of
adjacency, and the harness seeds exactly the alternating sequence that used to
lose the reactor scram.

Entries appended during a tick are kept in a per-tick list, so P9 does not scan
every retained ring to find them. A released ship's detail, aggregates, and
sequence counter are all removed together.

### Derivation rule

Presentation events are authored **only** in P9, **only** from committed state
and the current tick's journal entries, and each carries the entry ids and
aggregate versions it derives from.

Serialisation consumes a **per-observer projection**, never a truth object. A
field the observer has not earned cannot reach a payload. Payloads are built for
observers whose ship changed this tick or who have causal events waiting; an
unchanged observer costs a set lookup, not a rebuilt payload.

Observer registration has a live configured cardinality limit, checked **before**
any of the six per-stream queues is allocated. The boundedness sweep derives
both the observer-map maximum and the nested outbound-queue maximum from that
same limit; detecting excess after allocation is not admission control.

**Stream classes carry different delivery policies.** Durable state and topology
summaries coalesce; high-rate presentation may drop oldest; **causal events and
lifecycle snapshots may do neither** — if a causal event cannot be delivered the
observer is flagged for resync rather than left believing nothing happened.
Revision 1 keyed the outbound queue on ship and station alone, so the next
tick's state delta silently replaced a hull-penetration event.

**Resync is bounded, and ordered.** A baseline transfer buffers deltas in a
bounded queue and replays them within a per-tick budget; an overflow abandons
and restarts the baseline rather than growing without limit. The observer stays
in the replaying state until the buffer has fully drained — revision 4 marked it
live on the first replay call, and an older buffered delta then coalesced over a
newer live one, rewinding the client's view. A delta derived during replay joins
the back of the buffer, so delivery order is derivation order.

---

## Decision D7 — Subsystem responsibility matrix

"VS" = Valkyrien Skies owns it. "Server" = Voidcraft server-authoritative.
"Client" = client presentation only. "Contract" = a shared value or wire type.

| Subsystem | VS | Server | Client | Contract |
|---|---|---|---|---|
| Moving block structure and rigid body | Own | observe through adapter | interpolate | ship identity, transform snapshot |
| World/ship/block/physics/render transforms | Provide | wrap, name, validate | apply for rendering | typed coordinate frames |
| Collision and base mass / centre of mass | Provide | verify, expose, augment | — | kinematics snapshot |
| **Player and entity movement, riding, and collision on a moving ship** | **Own** | **define reachability, station occupancy, and NPC pathing on top** | render and predict local motion | ship-local position |
| Force and torque integration | Execute | compute actuator commands | — | actuator frame |
| Ship discovery and load lifecycle | Provide callbacks and state | convert to Voidcraft lifecycle and identity | show loaded state | lifecycle state, epoch |
| Ship unload detection | *(no event published)* | **loaded-set reconciliation in P0** | — | lifecycle state |
| Ship split, merge, identity migration | connectivity hints only | bounded reconciliation, orphan retention | show reconciling state | lifecycle state, epoch |
| Block access on moving ships | Provide mechanism | define safe authoritative access | — | — |
| **Block protection, grief limits, salvage, and rollback policy** | — | **Own, as a gate on every mutation plan** | show refusal reason | protection verdict |
| Component identity, capability, health, persistence | — | Own | render condition | component id, health summary |
| Derived topology (components, power, atmosphere graphs) | — | Own | topology summaries only | aggregate summary |
| Power generation, storage, routing, allocation | — | Own | gauges, consoles | allocation summary |
| Heat, coolant, overload, cascades | — | Own | gauges, alarms | summary |
| Propulsion, thruster availability, control allocation | — | Own | throttle feel, camera prediction | thrust command, kinematics |
| Flight assists and damping | — | Own, through the same allocator | input smoothing | — |
| Shield quadrants, capacity, recharge, emitters | — | Own | impact and collapse effects | quadrant summary |
| Shield overcharge and physical failure | — | Own | sparks, fire, console damage effects | causal event |
| Frequency estimation and modulation | — | Own | tactical readout | per-observer knowledge |
| Weapon firing, ammunition, cooldown, heat | — | Own | muzzle, beam, audio | request + causal event |
| Target locks and guidance quality | — | Own | reticle, lock state | per-observer knowledge |
| Hit resolution, absorption, bypass, penetration | Collision foundation | Own | impact presentation | causal event |
| Block and component damage mutation | — | Own, budgeted and atomic per plan | debris, damage models | causal event |
| Explosions and secondary effects | — | Own | particles, shake, audio | causal event |
| Atmosphere compartments, seals, doors, bulkheads | Not relied on | Own | fog, sound occlusion | compartment summary |
| Pressure, oxygen, flow, life support | — | Own | gauges, breath effects | compartment summary |
| Decompression forces on entities and items | — | Own | motion presentation | causal event |
| Fires, hazards, damage-control tasks | — | Own | fire, smoke, alarms | task, alert |
| Physical repair actions | — | Own | tool feedback | request + causal event |
| Sensor contacts, confidence, decay | — | Own | contact list, map | **per-observer projection only** |
| Scan depth and subsystem discovery | — | Own | readouts | per-observer projection |
| Electronic warfare and spoofing | — | Own | degraded readouts | per-observer projection |
| Station occupancy, permission, control lease | — | Own | station UI | lease state |
| Bridge alerts, orders, operational overview | — | Own | lighting, shake, alarms, consoles | alert |
| Viewscreen and window external views | — | authoritative subject state | rendering | contact and transform summary |
| Space dimension, origin, coordinate scale | interacts | Own | rendering, LOD | celestial ids |
| Celestial registry, stars, planets, stations, routes | — | Own | rendering, map | data-driven ids |
| Orbit and surface transitions | — | Own | transition presentation | transition state |
| Navigation destinations and route calculation | — | Own | helm map | route summary |
| Warp state machine, transit, abort, arrival | — | Own | warp effects | warp state |
| NPC crew roles, tasks, pathfinding | — | Own | animation | task, role |
| Enemy command logic | — | Own, through the same command surface | — | same command envelope |
| Replication, interest, deltas, resync | VS handles its own physics needs | Own | consume | stream classes and versions |
| Persistence, migration, save and restart | — | Own | — | schema version |
| Metrics, diagnostics, causal explanation | — | Own | bounded developer views | diagnostic capability |

---

## Decision D8 — Decision-record process

- Records live in `docs/decisions/NNNN-slug.md` with status `Proposed`,
  `Accepted`, `Rejected`, or `Superseded by ADR-NNNN`.
- A record is **required** when a module boundary, thread ownership, tick phase,
  lifecycle contract, persisted schema, network contract, or pinned dependency
  changes.
- Every record names its owning issue, its verification harness and evidence
  path, its reviewers and their model families, and the options it rejected.
- **Independent review is required before a record is marked Accepted**, and
  cross-model review is required for any record on a `priority:critical`
  `type:architecture` issue and for any change to D1 through D3 of this record.
  A record must not claim a review that has not been archived.
- A record is never edited to change history. A revision that survives review is
  marked as such and states what the previous revision got wrong; a change of
  decision is a new record that supersedes this one.
- `VISION.md` is updated only when merged work changes project status, a
  milestone, a major decision, or a blocker.

---

## Making Issue #3's budgets enforceable

Issue #3 owns the numbers. This record owns the places they attach and the
vocabulary they use.

1. **Every phase has a budget id** (`voidcraft.tick.p0` … `voidcraft.tick.p10`)
   and one declared over-budget policy from `DEFER`, `SHED`, `DEGRADE`.
2. **Every queue has a declared capacity and overflow policy** from `COALESCE`,
   `DROP_OLDEST`, `REJECT_NEW`. An unbounded queue cannot be constructed, and a
   reflective sweep over the model requires every non-queue collection to
   declare a **machine-checkable maximum** which is then **evaluated against the
   live object graph** after each scenario, **including nested totals** for a map
   of collections. Revision 2's sweep accepted a sentence instead of a number,
   and a reviewer found one of those sentences was false and two described code
   that was never called; revision 3's measured only the outer collection, so a
   map of maps held 152 rows against a declared 128 while the sweep reported
   nothing.
3. **Shedding may not lose an obligation.** A refused or rejected topology
   rebuild returns its region to the dirty set; a deferred interaction stays
   queued; a superseded command is acknowledged. Only presentation-class traffic
   may be dropped outright.
4. **Backpressure may not starve, in either direction.** The first plan of a
   tick is admitted even if it exceeds the budget, so a large interaction cannot
   be deferred forever; explicit budget-exhausted state governs every later
   admission; and the admission order rotates, so a ship taking a large
   interaction every tick cannot permanently starve the ships behind it.
   Command validation separately rotates over the bounded set of sessions with
   queued work, so a lower session id cannot monopolise the validation budget.
5. **Every asynchronous job declares** its input region and version, affected
   region, size and wall bounds, cancellation token, and staleness key.
6. **Work scales with changed and active state.** P5 and P6 solve a working set —
   ships that changed, received a command, or have pending interactions — plus a
   bounded cadence refresh. An idle fleet performs no solve at all, and P9 skips
   observers whose ship did not change.
7. **Metrics are mandatory and bounded**: per-phase time; per-queue depth,
   high-water, accepted, coalesced, dropped, rejected; job latency, staleness
   rejections, and returned obligations by reason; physics frame rejections by
   reason; journal retained detail, aggregated facts, and dropped facts;
   replication bytes, skipped-unchanged count, causal refusals, and resync
   restarts.

---

## Verification

### Scenario walkthroughs

Every scenario writes a full phase-by-phase trace under
[`evidence/linux-x86_64-jdk17/traces/`](../../verification/issue-2-architecture/evidence/linux-x86_64-jdk17/traces).

| Scenario | What it establishes |
|---|---|
| `command` | lifecycle reconciled first; validation in P3, effect in P6, journal in P8, acknowledgement in P9, actuator frame in P10, all in one tick; lease refusal; membership refusal indistinguishable for a real and an invented ship |
| `flight` | P1 ingest before any solver; newest frame wins; bounded ring drops superseded frames; frame-version monotonicity enforced by the bridge; a backend that restarts its tick index after a reload does not starve the ship |
| `weapon-hit` | deterministic order; intra-phase running shield state; three atomic plans; parent-linked penetration entry; causal payload derived in P9 from committed entries; topology dirtied in P8 and scheduled in P4 of the next tick; the force envelope changes one tick later, with the exact numbers |
| `topology-change` | a P2 edit is scheduled in P4 of the same tick; **an unrelated ship's edit supersedes nothing**; a same-region edit rejects the in-flight result and returns the obligation; structure never changes outside P2 and P8 |
| `save-restart` | quiescing publishes no frames and rejects arriving ones; the save exports compact state; a **new server object** is reconstructed from it; versions survive; the ship is `DISCOVERED` until a real index build publishes; commands are refused meanwhile; a foreign-epoch frame is rejected |
| `disconnect-reconnect` | bounded deltas; an unentitled field is withheld while provably present in committed state; a causal event survives four ticks of durable deltas; a dead session and a superseded incarnation are refused at submission; closing a session revokes its station lease; the resync buffer is bounded, replays within a budget, and abandons on overflow; an observer stays replaying until its buffer drains, so an older buffered delta can never overwrite a newer one |
| `race-lifecycle-during-tick` | the queued frame and both queued commands from before a disappearance are discarded in the tick that notices it, and **each command is acknowledged `LIFECYCLE_INVALIDATED`**; the fence runs in P0; `QUIESCING` holds ownership until the write is acknowledged, then the journal is released; a failed write quarantines as `MISSING` |
| `race-unload-during-physics` | an absurd index is refused **as the first frame of an incarnation**, with the ship still receiving kinematics afterwards; rejection by `ACTUATOR_GENERATION_STALE`, `NON_FINITE_VALUE`, `SHIP_NOT_ACTIVE`, and `EPOCH_MISMATCH`; a poisoned watermark self-heals rather than starving the ship |
| `race-unload-during-topology-job` | the fence cancels in-flight jobs; results are rejected, not applied; constructor arithmetic makes completion refusal impossible, and the in-flight region set is empty once nothing is pending, running, or completed |
| `race-split-and-dimension-change` | fence on entering `RECONCILING` including the station lease; `LIFECYCLE_BUSY` ahead of any permission check; a cross-dimension transfer recorded with its own epoch bump; stale result rejected; orphaned components retained; a stalled reconciliation hits its deadline and quarantines |
| `journal-retention` | the alternating-key sequence that destroyed facts in revision 1 aggregates every one of them; more distinct keys than the table can hold fold into a residual bucket rather than being dropped; global detail and aggregate caps both hold; `droppedFacts` is zero throughout; the sweep's evaluated maxima equal this simulation's configured caps rather than static constants; a client-facing entry dropped by the per-tick append bound flags the ship's observers for resync while a diagnostic-only overflow flags nothing |
| `idle-cost` | an idle fleet performs no solve and produces no payloads; the bounded cadence refresh still runs eventually |
| `retention-and-release` | twelve load-and-unload cycles retire ships, prune tombstones, release state and journals, and leave every declared collection bound satisfied |
| `abuse-resistance` | a five-thousand-envelope burst from one session is refused at submission, allocates no unbounded record, produces a summary journal entry rather than one per rejection, and leaves every declared bound intact; a thousand forged session ids allocate nothing, with the sweep evaluated at the transient allocation point; interleaved action and desired-state commands from two sessions are not rejected as replays and sequences are never compared across sessions; a delayed lower sequence is refused at submission before coalescing can see it |
| `adversarial-invariants` | the refusals listed below |
| `budget-and-backpressure` | over-budget admission enters explicit exhausted state and rotated order ensures the ship behind is not starved; deferral rather than loss; coalescing with acknowledgement and no duplicate acknowledgement; action-queue refusal; returned topology obligations; per-stream-class bounds |
| `revision-six-regressions` | strict physics reset runs; rotating command-session fairness; session-incarnation leases; admission-time observer caps; exact ack demand; retryable queue refusal; diagnostic supersession overflow; validation shape and read-scope enforcement; causal and durable queue policy; plan admission guards; exact topology obligations and sweep failures |

### Adversarial pass

Each of these is refused by the model, not by a test assertion: an unbounded
queue; unbounded journal retention; a topology completion queue too small to
hold everything in flight; an acknowledgement channel smaller than the tick's
worst-case demand; a mutable collection, an unmodifiable *view*, a raw
array, or a non-record crossing the thread boundary; an unentitled field in an
observer payload; an unclassified lifecycle error; a state read behind the
validation barrier; a skipped phase; a structural mutation in a solver phase; a
lifecycle transition in a solver phase; an actuator frame published before
commit, with a non-monotonic version, or carrying a non-finite force; an
undeclared lifecycle transition; a staged plan read from the replication phase;
a journal append from the replication phase; a command kind with no handler; an
outcome-shaped command name; a collection field with no declared maximum; and
any evaluated maximum exceeded by the live model. Further checks assert that an
ungranted capability is refused from an authenticated station holder; that an
absent and an undiscovered target are indistinguishable; that an accepted
command's `APPLIED` acknowledgement corresponds to a committed effect; and that
the context, resource, and component stages each refuse a real submission
rather than existing only as rows in a table.

### Result

**17 scenarios, 340 checks, `RESULT: PASS`**, exit status 0, on Ubuntu 24.04.4,
Linux 6.8.0-136, x86-64 KVM guest, 4 vCPU, 31 GiB RAM, OpenJDK 17.0.19. The
harness compiles with `-Xlint:all -Werror`, depends on the JDK alone, downloads
nothing, and installs nothing.

### Commands

```bash
cd verification/issue-2-architecture
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
  ./scripts/run-architecture-verification.sh linux-x86_64-jdk17 5000
```

---

## Rejected options

| Option | Reason rejected |
|---|---|
| One "gameplay" module with package-level conventions | Conventions are not enforceable; the rule engine needs declared modules and edges |
| One combined transport and composition module | A packet handler that can reach the domain is one careless line from letting a client submit an outcome |
| One VS adapter module for both sides | Puts client-only VS types on the dedicated server's classpath |
| Allow the client module to read domain systems "for shared code" | The cheapest possible route to hidden client authority |
| Let `voidcraft-application` depend on Minecraft for the tick hook | Would make the entire phase pipeline untestable without a game runtime |
| Persist Minecraft NBT directly from `voidcraft-persistence` | Couples the save schema to a platform type and blocks headless migration tests |
| Treat the source-level import scan as the authoritative gate | It cannot see inferred types, constructed names, or generated code; Issue #4 must add a bytecode check |
| Reuse Issue #1's substring import scan | Fails on comments and misses fully qualified calls; both are ordinary code |
| Suppress boundary violations with an annotation at the call site | Moves the boundary decision from a reviewed file to whoever is in a hurry |
| **Reconcile lifecycle after physics ingest and command validation** (revision 1) | Leaves one whole tick in which a departed ship still accepts frames and commands |
| Commit damage before the solvers so consequences land in the same tick | The shield was up and the thruster was firing when the projectile arrived |
| Single "update" phase with systems calling each other | Ordering becomes emergent and one-tick expectations untestable |
| **Defer individual mutations when the budget is exhausted** (revision 1) | A deferred absolute value silently reverts a newer state, including a completed repair |
| Strict budget with no forward-progress guarantee | An interaction larger than the budget is deferred forever; that is starvation, not backpressure |
| Journal aggregation that merges only adjacent entries (revision 1) | An alternating sequence destroys root causes while reporting them as coalesced |
| Unbounded causal journal as a replay log | Retention becomes a memory leak on the longest-running servers |
| **One global structure version as the topology staleness key** (revision 1) | An edit on any ship invalidates every other ship's rebuild, and at scale nothing ever publishes |
| Drop a dirty region when its rebuild is refused or rejected | Leaves derived topology permanently stale with no diagnostic |
| Share a mutable ship graph with the physics thread behind a lock | Turns a tick budget into a lock-contention problem |
| Accept `Collections.unmodifiable*` as an immutable cross-thread payload | It is a view over a collection the sender still owns and can mutate |
| A per-ship physics watermark that is never reset | A backend that restarts its tick index starves the ship silently and permanently |
| Block the server thread to join the physics thread on unload | VS owns that thread and publishes no unload event |
| Release ship state as soon as persistence is enqueued | A crash between enqueue and write loses authoritative state; `QUIESCING` holds ownership until acknowledgement |
| Treat VS `SplitEvent`/`MergeEvent` as ship identity lifecycle | ADR-0001 established they are connectivity-graph events |
| Delete components with no successor after a split | Silent data loss; orphan retention keeps the failure diagnosable |
| Declare a newly loaded ship ACTIVE immediately | Commands and physics would run against derived state that does not exist yet |
| **Trust actor identity and kind from the wire envelope** (revision 1) | A submitter can claim another actor's id and an elevated kind |
| A single global station lease | A lease on one ship's helm would grant control of another ship's helm |
| Coalesce every command by actor and kind | Silently discards one of two weapon-fire requests |
| Distinguish "no such target" from "not discovered" in rejections | Two reasons are a sensor oracle |
| Give NPC and enemy logic a direct mutation API for performance | Forks the rules; already prohibited by `AGENTS.md` |
| Coalesce causal events with durable state deltas | A hull breach vanishes from the client while the server's journal says it happened |
| Unbounded resync buffering during a baseline transfer | A client that never completes a baseline grows server memory without limit |
| Rebuild every observer's payload from a full copy of the world each tick | Work proportional to total state on an idle server |
| Solve power and systems for every loaded ship every tick | Whole-graph work every tick is the same class of mistake as a per-block scan |
| **Record one supersession, journal entry, and acknowledgement per superseded envelope** (revision 2) | A client superseding its own command is free to do so; letting each one allocate server-side records turns a convenience into an amplifier |
| Apply the rate limit during validation rather than at submission | The work is already allocated by the time the limit runs |
| **Guard the implausible-index rule on having seen a previous frame** (revision 2) | Disables it at the only moment one frame can poison the watermark |
| Trust an absolute physics-index rule alone | ADR-0001 leaves VS index semantics unmeasured; a self-healing reset is what keeps a wrong guess from being permanent |
| **Drop the newest fact when a journal aggregate table is full** (revision 2) | The first keys a ship ever produced would hold their slots forever and every later novel event would be lost |
| **Let the interaction budget go negative after an over-budget admission** (revision 2) | Deterministically starves every ship behind the one that got the forward-progress slot |
| A fixed ship-id admission order | Makes the starvation victim stable and attacker-selectable |
| **Acknowledge a fenced action command as `SUPERSEDED`, or not at all** (revision 2) | It was not superseded, the ship left; and an action queue with no listener drops the envelope silently |
| **Justify a collection bound with a sentence** (revision 2) | A justification that is never evaluated is a comment; three of them turned out to be false |
| **Write release methods and never call them** (revision 2) | State, journals, and lifecycle records grow with every ship the server has ever seen |
| Measure command freshness against an aggregate version | The solvers rewrite it every tick, so no client with latency could ever satisfy it |
| Drain the action queue before the desired-state queue | Advances the replay window past a correctly sequenced command in the other queue |
| **Insert an aggregate whether or not a slot was freed** (revision 3) | Neither the per-ship nor the global cap holds, and the dropped-fact counter reports facts that were kept |
| **Reset the physics watermark after any run of out-of-order frames** (revision 3) | A re-delivered frame wipes a healthy watermark and is then accepted, rewinding kinematics; only an *increasing* run is evidence of renumbering |
| A strict inequality on the plausibility ceiling | One frame at exactly the ceiling per nine ticks starves the ship completely |
| **Rotate admission by ship id modulo a small number** (revision 3) | Congruent ids share a rank forever, which is the fixed-order starvation wearing the fix's name |
| **Retire and release a ship that is still in the loaded set** (revision 3) | It is rediscovered with no state and crashes the next solver phase |
| Recover `MISSING → DISCOVERED` unconditionally | Resurrects a ship with nothing to rehydrate from |
| Clear a session's replay window on reconnect but not on close | A client that restarts its sequence after a clean disconnect is rejected as a replay forever |
| Measure only the outer size of a map of collections | The real total can exceed its declared bound by any factor while the sweep reports nothing |
| **Validate command freshness against a server-internal control version** (revisions 2–4) | The token was never replicated to any client and never persisted, so no wire-driven client could supply it; the scenario passed only because the test helper read it out of the server. Deleted; Issue #6 owns stage 8 together with the client contract it depends on |
| **Declare twelve command kinds, implement one, acknowledge the rest `APPLIED`** (revisions 2–4) | Eleven acknowledgements described effects that never ran — the fake success path `AGENTS.md` prohibits. The enum now carries only kinds with real handlers; the surface is Issue #6's |
| **Allocate the rate counter under the envelope's claimed session id before authentication** (revision 4) | A thousand forged session ids allocated a thousand map entries against a declared maximum of sixty-four, invisible to a sweep that ran after the window was cleared |
| **Compare the two command queues' head sequences across sessions** (revision 4) | One session's high sequence at a queue head drained another session's correctly ordered pair backwards and rejected its first command as a replay |
| **Coalesce a desired-state envelope before the replay check** (revision 4) | A delayed lower sequence superseded a queued higher one and rewound the committed state, acknowledged as if that were normal |
| **Leave a station lease held when its session closes** (revision 4) | A dead connection holds the helm against every live client |
| **Record the acknowledgement dedup key before the bounded queue accepts the entry** (revision 4) | A full queue permanently silenced a command's outcome with no retry path |
| **Mark a resyncing observer live before its buffered deltas finish replaying** (revision 4) | An older buffered delta coalesced over a newer live one, rewinding the client's view |
| **Drop client-facing journal entries from the per-tick list like diagnostics** (revision 4) | A causal fact vanished between P8 and P9 with no resync flag, the server's journal still saying it happened |
| **Bound the sweep with hand-picked constants where the model enforces a configured capacity** (revision 4) | A static envelope looser than the configured cap hides a violated cap; the sweep now measures the model's own capacities where they exist |

---

## Consequences and inherited work

- **Issue #3** sets numeric values for every budget id, queue capacity, journal
  retention, cadence, and job bound named here, and defines the fixtures that
  measure them.
- **Issue #4** creates the module layout, wires the source dependency rule as a
  failing verification task, **and adds the bytecode-level dependency check that
  is the authoritative gate**.
- **Issue #5** must produce the lifecycle spike this record's containment
  depends on: real unload, assembly, disassembly, split, merge, and
  cross-dimension observations; loaded-set reconciliation cost at scale; whether
  `physTickIndex` is per ship or per world and whether it resets; and
  confirmation of the `END_SERVER_TICK` hook consequences.
- **Issue #6** may expose only behaviour a supported adapter can provide, must
  express absence, unload, stale version, split, merge, cross-dimension, and
  thread errors as first-class results, and must define a proximity port so
  command validation stage 7 does not need a Minecraft position. It also
  inherits two deliberate deletions from this record: **stage 8 control-version
  freshness** — the control token must be replicated to clients and persisted
  (with Issue #8's schema) before the check exists, and its scenario must be
  driven only by wire payloads — and the **full operator command-kind surface**
  (heading, power priority, shield allocation, weapon fire, doors, repair,
  scan, warp, station claims), each kind landing together with its handler and
  its scenario under the D5 idempotence discipline.
- **Issue #7** implements the VS and fake adapters against the same contract
  tests, keeps the fake VS-free, and **owns the concurrency tests for the bridge
  primitives named in D3**.
- **Issue #8** owns identity, versioned persistence, the split/merge
  reconciliation policy, the staging and rollback model for a partially failed
  transfer, and must carry the P7 admission cursor in the save snapshot so a
  restart resumes the same rotation phase.
- **Issue #11** measured force units, cadence, off-centre torque, changing centre
  of mass, and sleep/wake (the last as never-slept on the fixture), and confirmed
  the P10-publish/P1-ingest cadence against real VS physics behaviour. See
  [ADR-0011](0011-force-torque-cadence-and-backend-policy.md).
- **Issues #23, #24, #27, #34, #49** inherit the atomic plan contract, the
  topology job contract, the per-observer projection rule, the stream-class
  delivery policies, and the backpressure vocabulary.
- **Accepted risk:** the tick model is validated against a deterministic,
  single-threaded executable specification, not against a running Minecraft
  server. It proves that the ordering, staleness, containment, and boundedness
  rules are internally consistent and enforceable. It does not prove the Java
  memory model, VS physics cadence, real unload timing, save durability, or
  budget headroom at any scale tier. Issues #5, #7, and #11 own those, and this
  record must be revisited by a superseding ADR if any of them contradicts it.

---

## Review

Reviews were commissioned across four rounds from independent Claude and Codex
contexts, satisfying the issue's `review:cross-model` label. **Each report is
labelled with the revision it reviewed**, because revision 2 was marked Accepted
on the strength of reviews of revision 1 and a reviewer correctly refused that.
Revision 6 has not yet been independently reviewed.

| Review | Reviewer | Revision reviewed | Brief | Verdict |
|---|---|---|---|---|
| [A](../../verification/issue-2-architecture/evidence/cross-model-review-a.md) | GPT-5.6-Sol (Codex), max effort | 1 | Adversarial: client authority, unbounded work, cross-thread state, ordering, lifecycle, overclaiming, rule evadability | BLOCKERS (9 blocking, 4 major) |
| [B](../../verification/issue-2-architecture/evidence/cross-model-review-b.md) | GPT-5.6-Terra (Codex), xhigh effort | 1 | Concurrency, quiesce, split/merge containment, replication, scale, evidence honesty | BLOCKERS (3 blocking, 7 major) |
| [C](../../verification/issue-2-architecture/evidence/independent-review-c.md) | Claude Opus 5, separate context | 1 | Acceptance-criteria audit, architectural soundness, evidence honesty, inherited gaps | BLOCKERS (4 blocking, 9 major) |
| [D](../../verification/issue-2-architecture/evidence/independent-review-d.md) | Claude Opus 5, separate context | 2 | Verify the nine convergent fixes; hunt for defects the remediation introduced | BLOCKERS (3 blocking, 9 major) |
| [E](../../verification/issue-2-architecture/evidence/independent-review-e.md) | Claude Opus 5, separate context | 3 | Verify the revision-2 fixes; acceptance-criteria verdict on closing the issue | BLOCKERS (5 blocking, 5 major) |
| [F](../../verification/issue-2-architecture/evidence/cross-model-review-f.md) | GPT-5.6-Sol (Codex), max effort | 3 | Verify review D's findings; hunt for defects revision 3 introduced; ran concurrently with E | BLOCKERS (5 blocking, 9 major) |
| [G](../../verification/issue-2-architecture/evidence/independent-review-g.md) | Claude Opus 5, separate context | 5 | Verify review F's fixes; mutation-test the executable invariants | BLOCKERS (2 blocking, 12 major, 3 minor) |
| [H](../../verification/issue-2-architecture/evidence/cross-model-review-h.md) | GPT-5.6-Terra (Codex), xhigh effort | 5 | Independent revision-5 fix verification and adversarial review | BLOCKERS (3 blocking, 4 major) |
| [J](../../verification/issue-2-architecture/evidence/cross-model-review-j.md) | GPT-5.6-Terra (Codex), max effort | 6 | Verify review H's fixes; adversarially probe every path revision 6 changed; mutation-test | BLOCKERS (2 blocking, 1 minor) |
| [K](../../verification/issue-2-architecture/evidence/independent-review-k.md) | Claude Opus 5, separate context | 6.1 | Exhaustive mutation sweep; classify every survivor as genuine or equivalent | 219 tried / 144 caught / 75 survived / 55 genuine / 20 equivalent — **0 qualifying blockers** |
| [L](../../verification/issue-2-architecture/evidence/cross-model-review-l.md) | GPT-5.6-Terra (Codex), max effort | **7** | Final acceptance review under a narrowed blocker threshold | **APPROVED — 0 qualifying blockers** |

Reviews E and F ran concurrently against revision 3 and converged independently
on four blockers. Revision 4 answered review E; revision 5 answers review F,
whose remaining findings revision 4 had not addressed, and was written by a
different author from revisions 1 through 4.

Reviews G and H independently rejected revision 5; revision 6 answered both.
Review J then rejected revision 6 for two blockers — an admission cursor that
rotated over a position in a changing set, and an observer resync path that
allocated around its own admission cap — and revision 7 closes them. Review L
reviewed revision 7 and returned APPROVED with zero qualifying blockers, which
is what this record is accepted on.

An earlier revision was marked Accepted while citing two reports that did not
exist — a mistake review E caught. Every review named in the table above is a
file on disk under `verification/issue-2-architecture/evidence/`, and every one
of them is hashed in the archived manifest.

The disposition of every finding — changed, rejected with a reason, or handed to
a later issue — is recorded in
[`review-disposition.md`](../../verification/issue-2-architecture/evidence/review-disposition.md).

**Change control from here.** D8 requires cross-model review for any change to
D1 through D3. On the evidence of five rejected revisions, that rule earns its keep: each
remediation round introduced new defects of the same class it was fixing, and in
every case an independent reviewer found them rather than the author.

---

## Primary sources

- [ADR-0001: toolchain, dependency, public API, and native baseline](0001-toolchain-vs-physics-baseline.md)
- [Architecture Plan](../ARCHITECTURE_PLAN.md)
- [Multiplayer and Networking Plan](../NETWORKING_PLAN.md)
- [Performance Targets and Measurement Plan](../PERFORMANCE_TARGETS.md)
- [Agent working agreement](../../AGENTS.md)
- [VS coordinate spaces](https://docs.valkyrienskies.org/coordinate-spaces.html)
- [VS physics listener guidance](https://docs.valkyrienskies.org/how-to-use-a-physics-tick-attachment.html)
- [What is new in VS 2.4](https://docs.valkyrienskies.org/what-s-new-in-vs-2-4.html)
