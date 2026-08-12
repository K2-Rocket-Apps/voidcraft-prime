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

### O6 — Performance baselines, and what they are not

Every ship-world sample carries the server's own tick timings, so a number is
always paired with the state the server was in when it was taken. On the
reference host — an Ubuntu 24.04 KVM guest with four vCPUs, recorded in each
run's `run-environment.txt` — the conservative/`KRUNCH_CLASSIC` run measured:

| Phase | Average tick | p50 | p95 | Max |
|---|---:|---:|---:|---:|
| Idle: server started, no ship, no players | 1.10 ms | 1.19 ms | 1.65 ms | 1.91 ms |
| Ship at rest after its fall, two clients connected | 9.78 ms | 10.11 ms | 23.09 ms | 45.23 ms |
| Ship under an upward force burst, two clients connected | 11.53 ms | 10.15 ms | 19.20 ms | 29.91 ms |

The idle row is a server-only floor and is the one
[ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md) was
missing: about 1 ms of the 50 ms tick, leaving the reserve its budgets assume.

**The two-client rows are not a server cost.** Two Minecraft clients, rendering
in software under Xvfb, share those four vCPUs with the server. They are an
upper bound for this host, not a measurement of what Valkyrien Skies costs to
simulate one 7x7 plate, and nothing should be budgeted from them.

One incidental measurement is worth recording because a later issue will trip
over it: `ShipPhysicsListener.physTick`'s `delta` parameter, documented as
milliseconds, measures `0.017` at the default 60 Hz physics rate. That is
seconds. Issue #11 owns cadence semantics; this is the observation it starts
from.

### O7 — Every backend and both matrices ran

Six cells, each a fresh JVM with its backend selected in
`config/valkyrienskies/vs-core-server.toml` before the first boot. Every one
booted, created the fixture through a player, simulated it, survived a save and
restart, and shut down cleanly. `min y` is where the fixture landed and `max y`
where the force burst carried it; `max upward velocity` is the burst working
against gravity.

| Loader / Fabric API | Backend | Profile | Fall to | Force reached | Max upward velocity | Idle tick (avg / p95) |
|---|---|---|---:|---:|---:|---:|
| 0.17.2 / 0.92.6+1.20.1 | `KRUNCH_CLASSIC` | two clients, every phase | -59.50 | -32.30 | 8.30 | 1.10 ms / 1.65 ms |
| 0.17.2 / 0.92.6+1.20.1 | `KRUNCH_PHYSX` | one client | -59.50 | -34.46 | 7.99 | 1.36 ms / 2.03 ms |
| 0.17.2 / 0.92.6+1.20.1 | `KRUNCH_JOLT` | one client | -59.51 | -38.54 | 7.95 | 1.37 ms / 1.86 ms |
| 0.19.3 / 0.92.11+1.20.1 | `KRUNCH_CLASSIC` | two clients, every phase | -59.50 | -31.65 | 7.94 | 1.14 ms / 1.63 ms |
| 0.19.3 / 0.92.11+1.20.1 | `KRUNCH_PHYSX` | one client | -59.50 | -33.73 | 6.95 | 1.39 ms / 1.63 ms |
| 0.19.3 / 0.92.11+1.20.1 | `KRUNCH_JOLT` | one client | -59.51 | -35.17 | 5.95 | 1.22 ms / 1.63 ms |

The per-backend differences are visible but are **not** a ranking. One 7x7 plate
on a four-vCPU virtual machine, sampled every two seconds, cannot separate a
backend from scheduling noise, and nothing here measures collision quality,
joints, or scale. Issue #11 owns that comparison.

The upgrade candidate is the more consequential row. ADR-0001 rejected Loader
`0.19.3` / Fabric API `0.92.11+1.20.1` for adoption specifically because
dependency resolution selects MixinExtras `0.5.4` while the Valkyrien Skies jar
nests `0.5.0`, and said only a clean client and dedicated-server boot could
settle it. In these runs the candidate initialises
`MixinExtrasServiceImpl(version=0.5.4)` on both the server and both clients and
then completes the entire two-client lifecycle — creation, physics, unload,
reconnect, restart, shipyard edit, shutdown — with no class-loading failure and
no mod-resolution failure.

### O8 — What a broken backend looks like

Four deliberate failures, run against the same pinned stack, and then the same
world booted once more with no defect at all.

| Experiment | What happened |
|---|---|
| `os.arch=x86` — an architecture with no packaged native | The server **never finished starting**. JNA failed first (`wrong ELF class: ELFCLASS32`), and Valkyrien Skies logged `Failed to load Krunch binary!`. |
| `java.io.tmpdir` and `user.home` both read-only | The server **started anyway**. JNA could not extract `libjnidispatch.so`, but the Krunch loader reached a writable fallback and loaded. |
| `physicsBackend = "KRUNCH_NONSENSE"` | The server **started anyway**, on Classic. The only diagnostic is one config warning: `Incorrect key Krunch Konfig.physicsBackend was corrected from KRUNCH_NONSENSE to its default, KRUNCH_CLASSIC`. |
| A corrupted copy of `libKrunchJni64.so` | `System.load` refused it: `UnsatisfiedLinkError: invalid ELF header`. The untouched copy from the pinned jar loaded, which is what makes that a result. |

Two of the four let a server come up. That is the shape of the failure ADR-0001
warned about — "the process opened a port" is not a physics pass — and the third
row is worse than a missing native, because a misspelt backend produces a
running server, a `WARN` nobody reads, and a silently different physics
pipeline.

No process survived any of the experiments, and the world they ran against
booted cleanly afterwards.

## Decision

### D1 — One qualified deployment target, and no others

Qualified for a dedicated server and for development clients:

| | |
|---|---|
| OS / architecture | Linux x86-64, glibc 2.39 (upstream requires `>= 2.17`) |
| JDK | OpenJDK 17.0.19 |
| Minecraft | 1.20.1 |
| Valkyrien Skies / Core | 2.4.11 / 1.1.0+cf208d8b56 |
| Physics backends | `KRUNCH_CLASSIC`, `KRUNCH_PHYSX`, `KRUNCH_JOLT` |

**Windows x86-64, macOS, and Linux AArch64 remain unqualified.** ADR-0001 made
Windows dedicated-server support conditional on Issue #5 qualifying it
explicitly. Issue #5 did not: no run happened on any of them, and a packaged
native is upstream's intent rather than Voidcraft's evidence. Whoever needs one
of those targets runs `scripts/run-issue5-matrix.sh` there and adds the cell.

### D2 — All three backends are supported; none is canonical

Every backend completed every cell on the qualified target, so all three are
supported for development and testing there. **No canonical backend is selected
by this record.** The differences these runs can see are one small plate on a
shared four-vCPU machine, which is not the evidence a default should rest on;
ADR-0001 assigned that to Issue #11 and it stays there. `KRUNCH_CLASSIC` remains
the effective default because it is upstream's, not because it won anything.

A backend is chosen in configuration before a JVM starts. There is no supported
hot switch, and `/vs backend` changes a value rather than a running pipeline.

### D3 — The baseline stays conservative; the candidate becomes an approved fallback

Loader `0.17.2` / Fabric API `0.92.6+1.20.1` remains the baseline. It is what the
Valkyrien Skies 2.4.11 tag was built against, and this evidence gives no reason
to move.

Loader `0.19.3` / Fabric API `0.92.11+1.20.1` is reclassified from
*build-compatible, runtime-undetermined* to **runtime-qualified on the target in
D1**, with the MixinExtras concern ADR-0001 raised specifically retired: 0.5.4
initialises and the full two-client lifecycle completes. Adopting it as the
baseline is still a separate issue under ADR-0001's upgrade policy; what changes
is that the blocker is gone.

### D4 — Rules this evidence puts on Voidcraft

1. **Do not build on a server-side unload.** ADR-0002's `SUSPENDED` state has no
   observed server-side trigger on 2.4.11. Its loaded-set reconciliation stays —
   it costs nothing when the set never shrinks and it is the right shape if a
   later release adds one — but no subsystem may assume a ship stops being
   tracked because nobody is near it.
2. **Client-side disappearance is real and must not read as destruction.**
   Replication has to survive a client losing a ship and getting it back with
   the same id.
3. **Namespace attachments, and never enumerate them expecting only your own.**
   The fixture carried four Valkyrien Skies attachments alongside Voidcraft's.
4. **Assume the connectivity graph does not track shipyard edits.** Mass does;
   the graph did not. Any Voidcraft topology must be derived from Voidcraft's own
   block observations, not from `isConnectedBySolid` or the solid-component
   census, until a release proves otherwise.
5. **Connectivity events are bursty.** Assembling 49 blocks emitted 284 of them
   in about two seconds, and a player teleporting across the world emitted
   nearly 500 more. A subscriber must be dirty-driven and bounded.
6. **Verify the backend that is running, not the one that was requested.** A
   misspelt backend name starts a server on Classic with one config warning.
   Voidcraft's bootstrap must assert the effective backend and refuse to accept
   players when it cannot, which is ADR-0001's no-silent-dummy-physics rule made
   concrete.
7. **The server's working directory must be writable and executable.** With
   `java.io.tmpdir` and `user.home` read-only, the native still loaded from a
   fallback — so a deployment that locks all three down has no path left.
8. **Ship ids were stable across everything tested**, so Voidcraft may key
   per-ship state on them for this release — behind the adapter, so that a
   release which changes it is one adapter's problem.

### D5 — Still open

Force units, cadence, torque correctness, sleep and wake, collision and joint
quality, and any comparison at gameplay scale belong to Issue #11 and are
untouched here. So does the `physTick` `delta` unit discrepancy in O6. The
unqualified platforms in D1 belong to whoever needs them.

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
