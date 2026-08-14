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

**What these runs assert about a backend is weaker than that, and O7 says how
much weaker.** The behaviour each cell checks — the ship falls, a force burst
moves it, the work happens off the server thread — is the same behaviour for all
three backends, so it establishes that physics ran, not which pipeline ran it.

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

### O5 — Splitting changes a ship's mass and nothing else

Cutting the fixture in half inside its shipyard claim moves its mass from
122500 kg to 105000 kg and moves it back when the cut is restored. Nothing else
moves. The ship count, the ship id, and the attachment are identical before and
after, which is consistent with ADR-0001's claim that public `SplitEvent` and
`MergeEvent` describe connectivity components rather than ship identity — though
it does not confirm that claim, because the cut emitted no such event to
inspect.

The connectivity graph does not move either, which was not expected. Across all
four phases of both full-profile runs the solid-component census reports one
component of 49 voxels and `isConnectedBySolid` reports `CONNECTED`, before the
cut and after it, and no split or merge event is emitted by the cut at all.
Valkyrien Skies sees the blocks leave — that is what the mass shows — but its
experimental connectivity graph keeps reporting the ship as it was at assembly
time. D4.4 is the consequence.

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
| Idle: server started, no ship, no players | 1.23 ms | 1.22 ms | 1.62 ms | 1.95 ms |
| Ship at rest after its fall, two clients connected | 14.63 ms | 10.29 ms | 21.42 ms | 33.42 ms |
| Ship under an upward force burst, two clients connected | 28.31 ms | 20.99 ms | 39.88 ms | 51.41 ms |

The idle row is a server-only floor and is the one
[ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md) was
missing: about 1 ms of the 50 ms tick, leaving the reserve its budgets assume.
It is stable across the matrix — the six cells measured 1.05 ms to 1.55 ms
average, 1.48 ms to 2.41 ms at p95.

**The two-client rows are not a server cost.** Two Minecraft clients, rendering
in software under Xvfb, share those four vCPUs with the server. They are an
upper bound for this host, not a measurement of what Valkyrien Skies costs to
simulate one 7x7 plate, and nothing should be budgeted from them.

One incidental measurement is worth recording because a later issue will trip
over it: `ShipPhysicsListener.physTick`'s `delta` parameter, documented as
milliseconds, measures `0.017` at the default 60 Hz physics rate. That is
seconds. Issue #11 owned cadence semantics; [ADR-0011](0011-force-torque-cadence-and-backend-policy.md)
confirmed the delta is exactly `1/60` s on every backend.

### O7 — Every backend and both matrices ran

Six cells, each a fresh JVM with its backend selected in
`config/valkyrienskies/vs-core-server.toml` before the first boot. Every one
booted, created the fixture through a player, simulated it, survived a save and
restart, and shut down cleanly. `Fall to` is where the fixture landed and
`Force reached` how high the burst carried it.

| Loader / Fabric API | Backend | Profile | Fall to | Force reached | Idle tick (avg / p95) |
|---|---|---|---:|---:|---:|
| 0.17.2 / 0.92.6+1.20.1 | `KRUNCH_CLASSIC` | two clients, every phase | -59.50 | -31.40 | 1.23 ms / 1.62 ms |
| 0.17.2 / 0.92.6+1.20.1 | `KRUNCH_PHYSX` | one client | -59.50 | -31.40 | 1.55 ms / 1.77 ms |
| 0.17.2 / 0.92.6+1.20.1 | `KRUNCH_JOLT` | one client | -59.51 | -36.92 | 1.05 ms / 1.48 ms |
| 0.19.3 / 0.92.11+1.20.1 | `KRUNCH_CLASSIC` | two clients, every phase | -59.50 | -32.50 | 1.18 ms / 2.16 ms |
| 0.19.3 / 0.92.11+1.20.1 | `KRUNCH_PHYSX` | one client | -59.50 | -31.76 | 1.45 ms / 2.15 ms |
| 0.19.3 / 0.92.11+1.20.1 | `KRUNCH_JOLT` | one client | -59.51 | -34.34 | 1.50 ms / 2.41 ms |

The `Force reached` column comes from game-tick samples taken every two seconds,
which is coarse enough that its spread is mostly sampling artefact. It is **not**
a ranking.

#### How much of "which backend ran" this actually establishes

Not as much as the table implies, and this is the weakest part of the record.

Nothing in the public Valkyrien Skies surface reports the active physics
pipeline. `isUsingDummyPhysics` is on `VsiPipeline` in
`org.valkyrienskies.core.internal`, which ADR-0001 forbids the probe to touch,
and every run's native-loader line is byte-identical — `KrunchPhysicsAPISharedLibraryLoader loading library KrunchJni` —
whichever backend was configured. O8 row 3 shows why that matters: an
unrecognised backend name produces a running server, one config warning, and
Classic.

What the runs do establish, in increasing strength:

1. **The name was accepted.** No run logged
   `Incorrect key Krunch Konfig.physicsBackend was corrected`, which O8 proves is
   what a rejected name looks like.
2. **Physics ran.** The ship falls under gravity and rises under force in every
   cell — so no cell was on dummy physics.
3. **The three configurations do not produce the same dynamics.** The 60 Hz
   physics-thread samples, which are far finer than the game-tick column above,
   separate them — and the separation reproduced exactly across two independent
   runs of the whole matrix, on four different days' worth of scheduling noise:

   | Backend | Peak upward velocity, conservative | …candidate |
   |---|---:|---:|
   | `KRUNCH_CLASSIC` | 9.2000 | 9.2007 |
   | `KRUNCH_PHYSX` | 9.1989 | 9.1989 |
   | `KRUNCH_JOLT` | 8.2159 | 8.2159 |

   Jolt is unmistakably a different integrator. Classic and PhysX differ by
   about 0.002, which is small — but it is the same 0.002 every time, while the
   game-tick column beside it moved by five blocks between runs. A configuration
   that was quietly ignored would land on its neighbour's number, not one
   reproducibly beside it.

That is short of the "actual-backend/non-dummy assertions" ADR-0001 asked Issue
#5 for. It is what the public API allows without reaching into VS internals, and
D2 is scoped to it rather than to the stronger claim.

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
ADR-0001 assigned that comparison to Issue #11. [ADR-0011](0011-force-torque-cadence-and-backend-policy.md)
recorded it and still selected none: Jolt is more damped on the same fixture,
Classic remains the effective default because it is upstream's, not because it
won anything.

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

Collision and joint quality, and any comparison at gameplay scale, remain
unmeasured. Force units, cadence, torque about the centre of mass, changing
centre of mass, and the three-backend semantic comparison are in
[ADR-0011](0011-force-torque-cadence-and-backend-policy.md). Sleep was attempted
there and not observed. The unqualified platforms in D1 belong to whoever needs
them.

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
