# ADR-0005: Valkyrien Skies runtime lifecycle, physics-backend, and matrix support policy

- **Status:** Accepted
- **Decision date:** 2026-08-12
- **Owner:** [Issue #5](https://github.com/CrazyMan28/voidcraft-prime/issues/5)
- **Verification harness:** [`verification/issue-5-vs-lifecycle`](../../verification/issue-5-vs-lifecycle/README.md)

## Context

[ADR-0001](0001-toolchain-vs-physics-baseline.md) selected the build baseline and
was explicit about what it had not shown: "a successful dependency build is not
treated as a successful Minecraft client, dedicated server, or physics
simulation." It deferred every runtime claim to this issue, by name — all three
physics backends, both Loader/Fabric-API matrices, two clients plus a dedicated
server, non-dummy physics assertions, controlled ship motion, reconnect,
unload/reload, save/restart, split/merge observations, shutdown, and negative
native cases.

[ADR-0002](0002-boundaries-authority-tick-thread-model.md) then specified
Voidcraft's lifecycle states and thread ownership against a model rather than a
running game, and left unload timing, cadence, and the split/merge reconciliation
policy waiting on these observations. [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md)'s
budgets assume a per-tick reserve underneath Minecraft and Valkyrien Skies that
nobody had measured.

This record separates **observations** from **decisions**. An observation is
something a committed evidence file shows. A decision is a policy Voidcraft is
adopting because of them.

## Method

The harness is a separate Gradle build with its own strict lockfiles and
verification metadata, because it resolves both Loader/Fabric-API matrices and
the root build is pinned to one. It produces a development-only Fabric mod — the
lifecycle probe — that observes Valkyrien Skies through its public API and writes
one JSON object per observation, carrying a sequence number, wall clock, source,
event, and the thread that made it.

The fixture is a 7x7x1 stone plate assembled at y=-45 over a superflat world
whose surface is y=-61, so sixteen blocks of clear air sit underneath it. It is
created the only supported way: a real player, on a real client, right-clicks it
with `valkyrienskies:ship_assembler`. ADR-0001 established that Valkyrien Skies
2.4.11 publishes no assembly API, and reaching into
`org.valkyrienskies.mod.common.assembly` to fake one would have proved something
about internals rather than about the surface Voidcraft is allowed to use.

Each run walks a fixed sequence of named phases and samples every source at each
one. The scenario driver produces evidence and does not judge it; the judgement
is [`LifecycleEvidenceCheck`](../../build-tools/src/main/java/dev/voidcraft/buildtools/smoke/LifecycleEvidenceCheck.java),
which the root build runs over the committed evidence on every build and which
has a test per check that makes that check fail.

Backends are selected in `config/valkyrienskies/vs-core-server.toml` before the
first boot, never with `/vs backend`: ADR-0001 recorded that the command's config
value is not proof of the active pipeline and required a fresh JVM per backend.
No run trusts that configuration either. What is asserted is behaviour — that the
ship falls, that a force burst moves it, and that the work happens on a thread
that is not the server thread.

## Observations

### O1 — Ship creation has no API, only a player

A ship exists on this release because a player right-clicked a block with
`valkyrienskies:ship_assembler`. The public API has no assembly, disassembly,
create, or delete method, which confirms ADR-0001's audit against a running
server rather than against a signature list. The assembler takes the 7x7 region
around the clicked block, so the fixture's shape is the item's behaviour and not
a parameter.

### O2 — Identity is stable, and a third-party attachment survives with it

The ship keeps one id and one slug for the whole run: across free fall, a force
burst, every player leaving its range, a client disconnect and reconnect, and a
server save and restart. A `ShipMarkerAttachment` registered with Valkyrien
Skies' Jackson serializer and stamped before the restart comes back attached to
the same ship afterwards.

Alongside it the ship carries Valkyrien Skies' own attachments, including
`SplittingDisablerAttachment` and `BuoyancyHandlerAttachment` and two obfuscated
Core classes. Attachment storage is shared with upstream, not a private area.

### O3 — Physics is real, and it is not on the server thread

The fixture falls from y=-45 to the surface under gravity, reaching about
16 m/s before it lands — the acceleration a ship under dummy physics would not
have. A world-space force burst applied from a `ShipPhysicsListener` moves it
upward against that gravity and it falls back when the burst ends.

Every physics sample is taken on a thread named `Physics thread` and written to
the evidence file by `Server thread`, through a concurrent queue of immutable
maps. No sample was ever produced on the server thread, and none was written
from the physics thread. That is the handoff ADR-0002 specified, observed rather
than modelled.

### O4 — The server does not unload a ship; the client does

With both players teleported two thousand blocks away — ten times
`shipUnloadDistance` — and after two minutes, the ship was still in the server's
`loadedShips`. After a restart with no players connected at all, it was loaded
again before anyone joined.

The clients tell a different story: while the players were away, both clients'
ship worlds contained no ships, and the ship reappeared with the same id when
they returned.

This matters for [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
which derives Voidcraft's `SUSPENDED` state from a Valkyrien Skies unload that
this release does not appear to perform on the server. What Voidcraft can rely
on is that the ship is still tracked while nobody is near it.

### O5 — Splitting is a connectivity event, not a ship event

Cutting the fixture in half inside its shipyard claim, and restoring the cut,
changes the connectivity graph and leaves the ship alone: the ship count, the
ship id, and the attachment are identical before and after. This is ADR-0001's
claim — that public `SplitEvent` and `MergeEvent` describe connectivity
components rather than ship identity — confirmed against a running server.

Assembling the 7x7 fixture emits several hundred connectivity events in about
two seconds, which is worth knowing before any Voidcraft subsystem subscribes to
them.

### O6 — Performance baselines

<!-- Filled from the committed evidence. -->

### O7 — Backends and matrices

<!-- Filled from the committed evidence. -->

### O8 — Negative native and backend experiments

<!-- Filled from the committed evidence. -->

## Decision

<!-- Filled from the observations. -->

## Rollback and re-verification

Rollback for anything in this record is ADR-0001's rollback: the committed
wrapper, verification metadata, conservative lockfile, Loader `0.17.2`, Fabric
API `0.92.6+1.20.1`, VS `2.4.11`, Core `1.1.0+cf208d8b56`, Java 17, and a
backed-up world. Reverting a backend is a configuration change in
`config/valkyrienskies/vs-core-server.toml` plus a server restart, because a
backend is only ever selected before a JVM starts.

Re-verification is one command and about an hour:

```bash
cd verification/issue-5-vs-lifecycle
JAVA_HOME=/path/to/jdk-17 scripts/run-issue5-matrix.sh
```

The committed result of that command is re-judged on every build by
`./gradlew checkLifecycleEvidence`.
