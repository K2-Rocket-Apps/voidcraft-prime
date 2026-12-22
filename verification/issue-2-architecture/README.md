# Issue #2 architecture verification

This harness is executable evidence for
[`CrazyMan28/voidcraft-prime#2`](https://github.com/CrazyMan28/voidcraft-prime/issues/2).
It accompanies [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
and exists so the decisions in that record can be run rather than only read.

**It is not gameplay code and it is not the mod bootstrap.** Nothing here is
compiled against Minecraft, Fabric, or Valkyrien Skies; nothing here is intended
to survive into the mod. Issue #4 owns the real build, Issue #6 owns the real
Ship API, and Issue #7 owns the real adapters. Class names in this tree are
illustrative. The approved names are the module ids, the phase names, the
lifecycle states, and the rejection reasons.

This is **revision 7**, the accepted text. Six revisions were rejected before it,
each remediation round reintroducing a defect class it meant to close. Reviews G
and H independently rejected revision 5 for an alternating-replay physics reset,
fixed-id command starvation, observer allocation before cardinality admission,
session-insensitive leases, and inadequate scenario discrimination. Review G
mutation-tested 91 model invariants; 38 broken variants still reported PASS.

Revision 6 adds targeted witnesses for those paths, exact per-mutation version
evidence, fair session admission, admission-time observer limits, and honest
defer semantics. It deletes unreachable command gates and topology debt, runtime
placeholder reasons, redundant watermark state, and a no-op budget clamp.
Collapsed supersessions are diagnostic accounting, not claimed acknowledgements.

Revision 7 closes the two blockers review J raised against revision 6, both
reproduced independently before being changed. A resync baseline is now refused
for an observer that never subscribed, so the admission cap on `subscribe` cannot
be walked around by asking for a snapshot instead. And command admission rotates
over a **bounded round** rather than a cursor: a round opens over the sessions
ready at that moment and closes only when each has been served or has drained, so
every queued session is admitted within one round. Two weaker rules were tried
first and each starved somebody — an ordinal index into a set whose membership
changes between selections, and a forward-only identity cursor that climbs
against a stream of ever-higher session ids and never wraps back. Both failure
shapes are now fixtures.

All reports and per-finding dispositions are archived under `evidence/`, each
labelled with the revision it reviewed. Most rules below exist because a reviewer
reproduced a concrete failure against an earlier revision.

## What it proves

| Issue #2 requirement | Where |
|---|---|
| Dependency-rule prototype for forbidden VS imports | `tools/.../boundary`, `rules/module-rules.txt`, `fixtures/` |
| Build-tool feasibility check | synthetic scale measurement in `scripts/run-architecture-verification.sh` |
| Command, flight, weapon-hit, topology-change, save/restart, disconnect walkthroughs | `tools/.../tick/Scenarios.java` |
| Race analysis for lifecycle changes, unload, and split during physics and topology jobs | four `race-*` scenarios |
| Adversarial review for hidden client authority, unbounded queues, and mutable cross-thread state | `adversarial-invariants` scenario |
| Budget, queue, coalescing, and backpressure attachment points | `budget-and-backpressure` and `idle-cost` scenarios |
| Causal journal retention budget | `journal-retention` scenario |

## Part 1 — the module dependency rule

`BoundaryRuleCheck` reads the approved boundary from `rules/module-rules.txt`
and reports every violation in a source tree. It detects:

- imports, static imports, and wildcard imports;
- fully qualified type names written without an import;
- **fully qualified Kotlin lowercase calls** — Valkyrien Skies publishes a
  Kotlin API, so a leak need not look like a class name;
- class-name strings, because reflection is still a boundary crossing;
- **types exposed in a public or protected signature**, resolved through the
  file's own imports, which is how a raw adapter return type leaks VS to a
  module that never names a VS package;
- references inside **non-source resources** — every file a module ships as a
  resource except pictures, sounds and meshes, and mod metadata, mixin configs,
  service declarations, and build scripts wherever they are. A resource's own
  path counts too, because a service is named by its file;
- module-to-module edges against a declared, acyclic graph;
- a package only one place inside a module may name (`confine`), which is how the
  composition root keeps the ship engine's adapter behind one binding. A place is
  exact: one package, one class or one resource, never what lies below it;
- a name that is not a package (`forbid-text`), such as the ship engine's registry
  namespace, in any letter case;
- undeclared third-party packages in inward modules;
- files filed under a package their module does not own.

Comments, string literals, character literals, and text blocks are removed
before analysis, so prose that names a forbidden package is not a violation.

`fixtures/compliant` is the approved 14-module layout and must report zero
violations. `fixtures/violating` carries **32 deliberately seeded violations**
across 20 source files, five resources, 12 modules, and seven detection origins,
listed by hand in `fixtures/violating/expected-violations.txt`; every declared
rule code is fired by at least one fixture. The run fails if the detected set
differs in either direction, so the fixture tree proves detection instead of
letting the checker define its own result. `BoundaryFixtureTest` in `build-tools`
runs both trees on every build.

### What this rule cannot do

A source-level scan cannot see a type inferred through `var`, a class name built
by string concatenation, generated sources, or a Kotlin declaration that is
public without saying so. **ADR-0002 therefore requires Issue #4 to add a
bytecode-level dependency check as the authoritative gate**, keeping this scan as
the fast lint that gives a useful error message. The ADR says this in the
decision text rather than leaving the reader to infer it.

That gate reads every string the compiler wrote, so it sees constants joined with
`+`, text blocks and mixin targets. A name put together at run time stays
invisible to both gates, and so does a Valkyrien Skies chat command, whose text
carries neither a package nor the engine's registry namespace.

### Build-tool feasibility

The checker is a plain JDK 17 program with file inputs, one report output, and
an exit code — the shape a Gradle `VerificationTask` needs, with `@InputFiles`
on the source sets and rules file, `@OutputFile` on the report, and no
third-party dependency added to the pinned Issue #1 graph. The script measures
the scan on a synthetic tree far larger than the gameplay mod is expected to
reach, so the cost of running it on every build is a measurement rather than an
assumption. The archived numbers vary by roughly ten percent between runs; read
`boundary-scale.txt` rather than trusting a single quoted figure.

## Part 2 — the executable tick specification

`tick/Sim.java` is the ADR-0002 server tick written as code. The model contains
executable guards for named rules, while each scenario proves only the paths it
exercises. `RESULT: PASS` means the listed checks passed; it is not proof that an
unexercised guard or future mutation cannot violate another invariant.

- `TickEngine` refuses a phase entered out of order;
- `AuthoritativeState` refuses a structural mutation outside P2 and P8, a system
  mutation outside P5, P6 and P8, and a staged-plan read after P8, and keeps
  topology versions **per region** so unrelated work cannot supersede a rebuild;
- `LifecycleRegistry` refuses an undeclared transition, gates `ACTIVE` on a real
  index build, enforces a reconciliation deadline, prunes tombstones, and runs a
  single **lifecycle fence** on every departure from `ACTIVE`;
- `BoundedQueue` refuses a non-positive capacity and reports every entry it
  supersedes, drops, or refuses so its owner can apply the declared policy;
- `BoundedSweep` requires every non-queue collection field to declare a
  **machine-checkable maximum** and evaluates it against the live object graph
  after each scenario — revision 2's version accepted a sentence instead, and
  three of those sentences turned out to be false. Where the model enforces a
  configured capacity of its own (the journal's global caps, topology worker
  concurrency, or observer admission cap) the sweep derives its outer and nested
  maxima from that capacity. A positive control creates 65 loaded ships and
  asserts the exact evaluated-maximum finding. The abuse scenario also evaluates
  the sweep at the transient allocation point — revision 4 ran only after the
  phase that cleared a forged-session map with a thousand entries;
- `Immutability` refuses a cross-thread payload that is not an immutable record,
  including a `Collections.unmodifiable*` **view** over a collection the sender
  still owns;
- `PhysicsBridge` refuses a result frame by quiesce, lifecycle, epoch, order,
  implausible index, actuator generation, or non-finite value, and refuses an
  outbound frame that is non-finite or not version-monotonic. Its reset run
  compares each rejection with the immediately previous index and clamps to just
  below the run's first index;
- `CausalJournal` refuses an append from the replication and persistence phases,
  bounds retention per ship and globally, aggregates every evicted fact
  independently of adjacency, and flags a ship's observers for resync when the
  per-tick append bound drops a client-facing entry — diagnostics may drop,
  causal facts may not vanish silently;
- `ReplicationBuilder` refuses a payload field the observer has not earned, keeps
  one bounded queue per stream class, will not coalesce or drop a causal
  event, and holds a resyncing observer in the replaying state until its buffer
  drains so an older buffered delta can never overwrite a newer live one. It
  refuses a new observer at the configured cardinality limit before allocating
  any of that observer's six stream queues;
- `CommandPipeline` derives identity from the session rather than the envelope,
  authenticates the transport session **before any allocation keyed by its
  claim**, refuses a replayed sequence at submission before coalescing can see
  it, drains both queues in per-session sequence order without comparing
  sequences across sessions, and rotates admission across sessions with queued
  work. It checks membership behind the read barrier, coalesces only idempotent
  desired-state commands, scopes leases to exact session incarnations, and
  declares only command kinds whose application
  logic is real — an `APPLIED` acknowledgement always describes a committed
  effect;
- `Sim` refuses an acknowledgement channel smaller than the worst case one tick
  can owe across both legal fence phases. A fixture drives all 176 outcomes, and
  the deduplication key is recorded only after the bounded queue accepts one.

**Seventeen scenarios / 340 checks** run against that model. Each writes a full phase-by-phase
trace to `evidence/<label>/traces/<scenario>.trace.txt`.

### What this model cannot do

It is **single threaded on purpose**. It proves ordering, staleness, ownership
and boundedness; it cannot prove the Java memory model, VS physics cadence, real
unload timing, save durability, or budget headroom at any scale tier. ADR-0002
D3 specifies the concurrency primitives a real bridge must use and assigns the
concurrency tests to Issue #7.

The per-observer projection gate is a **backstop**: on the production path the
payload's fields are built from the entitlement set, so the gate only fires
against a projector that reads a truth object instead. It is worth keeping for
exactly that future mistake, but it does not by itself prove a real serialiser
is safe.

## Reproduce

On a Linux x86-64 host with JDK 17 installed:

```bash
cd verification/issue-2-architecture
JAVA_HOME=/path/to/jdk-17 ./scripts/run-architecture-verification.sh
```

The script compiles with `-Xlint:all -Werror`, runs both boundary fixtures, runs
the scale measurement, runs every scenario, hashes its own inputs, and archives
the result under `evidence/<label>/`. It creates one `mktemp` directory, removes
only that directory, downloads nothing, and installs nothing.

## Archived evidence

[`evidence/linux-x86_64-jdk17`](evidence/linux-x86_64-jdk17) contains the
environment fixture, the compile log, both boundary reports, the scale
measurement, the scenario report, one trace per scenario, and SHA-256 values for
every harness input.

Every independent review and the per-finding disposition are archived beside it,
each labelled with the revision it reviewed:

- [Review A — GPT-5.6-Sol (Codex), revision 1](evidence/cross-model-review-a.md)
- [Review B — GPT-5.6-Terra (Codex), revision 1](evidence/cross-model-review-b.md)
- [Review C — Claude Opus 5, revision 1](evidence/independent-review-c.md)
- [Review D — Claude Opus 5, revision 2](evidence/independent-review-d.md)
- [Review E — Claude Opus 5, revision 3](evidence/independent-review-e.md)
- [Review F — GPT-5.6-Sol (Codex), revision 3, concurrent with E](evidence/cross-model-review-f.md)
- [Review G — Claude Opus 5, revision 5](evidence/independent-review-g.md)
- [Review H — GPT-5.6-Terra (Codex), revision 5](evidence/cross-model-review-h.md)
- [Review J - GPT-5.6-Terra (Codex), revision 6](evidence/cross-model-review-j.md)
- [Review K - Claude Opus 5, revision 6.1, 219-mutation sweep](evidence/independent-review-k.md)
- [Review L - GPT-5.6-Terra (Codex), revision 7, acceptance review](evidence/cross-model-review-l.md)
- [Finding disposition](evidence/review-disposition.md)

See [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
for the decisions themselves, the rejected options, and the follow-up work each
later issue inherits.
