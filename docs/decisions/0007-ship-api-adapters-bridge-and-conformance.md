# ADR-0007: The Ship API's adapters — the physics bridge, one contract suite, and what the live adapter does not yet prove

- **Status:** **Proposed** — the fake adapter is proved by execution on every build; the live adapter is proved by compilation against the real engine and is **not yet proved by a running server**. See [What is not proven](#what-is-not-proven).
- **Decision date:** 2026-08-12
- **Owner:** [Issue #7](https://github.com/CrazyMan28/voidcraft-prime/issues/7)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md) ([Issue #2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)), [ADR-0005](0005-vs-runtime-lifecycle-and-backend-support-policy.md) ([Issue #5](https://github.com/CrazyMan28/voidcraft-prime/issues/5)), [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md) ([Issue #6](https://github.com/CrazyMan28/voidcraft-prime/issues/6))
- **Verification harness:** the adapters' own tests, run by `./gradlew build`

## Context

ADR-0006 approved the Ship API's seven ports and said explicitly that the
adapters, the concurrency primitives behind the bridge, and the contract tests
both adapters must pass belong to this issue. ADR-0002 Decision D3 had already
fixed the bridge's contract and said, just as explicitly, that its own harness
was "single threaded on purpose" and "cannot prove the Java memory model" — and
assigned the concurrency tests here.

This record covers what was built, the five decisions in it that are not the
obvious ones, and — at the same length — what it has **not** established.

## Decision D1 — The lifecycle fence is an object swap, not a sequence of clears

ADR-0002 requires the fence to be "a single atomic transition that the physics
side observes through the same release/acquire edge". The mailbox and the result
ring are therefore not fields of `ShipPhysicsBridge`; they are components of an
immutable `Incarnation` held in one `AtomicReference`.

```text
Incarnation = (ShipHandle, ActuatorMailbox, PhysicsResultRing, fenceGeneration)
fence(next)  = current.set(new Incarnation(next, new mailbox, new ring, ++gen))
```

One write replaces both sides. There is no window in which the command slot has
been cleared and the ring has not, and no lock is needed to make the two agree.

**The same shape settles the hardest problem in the quiesce protocol without any
coordination at all.** ADR-0002 states that Voidcraft never attempts to join the
physics thread: Valkyrien Skies owns it and publishes no server unload event, so
no ordering with its teardown can be relied on. A listener that captured an
incarnation before the fence keeps writing into that incarnation's ring
afterwards — and nothing drains it, because the game thread drains whichever
incarnation is current. The frames fall on the floor of an object that will be
collected. Epoch-based rejection becomes ownership rather than a comparison
somebody has to remember to write.

### The result ring is Vyukov's, and the reason is the drop rule

ADR-0002 asks for two things that pull against each other: "a proven bounded
single-producer/single-consumer structure with per-slot sequence publication",
and a ring that drops the **oldest** superseded frame and counts it. A textbook
single-producer ring cannot drop its own oldest element, because the head belongs
to the consumer and stealing it races with a consumer reading exactly there.

Dmitry Vyukov's bounded queue resolves it: every slot carries its own sequence
counter and both ends advance by compare-and-set, so when the producer finds the
ring full it performs a **real dequeue** — competing with the consumer's through
the same compare-and-set on the same position — and counts it as a drop.
Whichever thread wins the position owns that frame exclusively. A frame is
therefore delivered exactly once or dropped exactly once, never both and never
neither, which is asserted by conservation over a hundred thousand frames under
real contention.

**A drain is bounded by capacity.** Draining until empty would let a physics
thread running at three times the tick rate hold the game thread in phase P1
indefinitely. One drain takes at most one ring's worth, which is also all a tick
can have needed: ADR-0002 has P1 keep the newest survivor, and anything beyond a
ring's worth was superseded before the tick began.

### Outbound finiteness is not checked, deliberately

ADR-0002 D3 requires outbound forces to be validated for finiteness. ADR-0006 D2
met that requirement **structurally**: `ModelVector` refuses a non-finite
component in its constructor, so a `Wrench` carrying NaN cannot be built and an
`ActuatorFrame` carrying one cannot exist. A second check in the mailbox could
never fire.

This repository's standard is that a rule with no reachable failure is dead code
wearing a rule's clothes — ADR-0006's own reviews deleted three fault codes on
exactly that ground. So the mailbox has no check, and a test pins the guarantee
where it actually lives.

## Decision D2 — One contract suite, run against both backends, with skips reported

`ShipApiConformance` is 45 checks over the seven ports: discovery, stale and
future handles, transforms, kinematics, block access, location, force commands,
proximity, lifecycle, and the scale refusal. It takes a `ShipApiBackend` and
returns a `ConformanceReport`.

**It returns a report rather than throwing**, because one of its two callers is a
Fabric mod on a server thread that must finish its tick whatever the suite found.
The unit-test caller turns each row back into a JUnit result, so a failure
against the fake still reads like an ordinary test failure.

**The backend interface hands over ports and coordinates, never outcomes.**
Nothing in it lets a backend declare what an answer should be. A backend that
points at the wrong cell fails; a backend that could publish its own expected
results would be grading its own homework, which is the failure mode a shared
suite exists to prevent.

**A capability a backend cannot supply is reported as `SKIPPED` with its reason,
never passed quietly.** Valkyrien Skies cannot be asked for a ship at a scale
other than one on demand, and a headless run has no player at a station. The fake
is deliberately built so that **nothing skips** — it carries a scaled ship, an
actor aboard, an actor elsewhere, and a fixture ship past its first epoch — so
every row is executed by at least one backend on every build. Without that, the
rows the live backend legitimately cannot run would be enforced by nobody, which
is how a rule becomes dead code one issue after it was written.

**The suite never mutates ship structure.** Everything in it is a read, a
refusal, or a physics publish, which the bridge is designed to absorb. A
conformance run against a live server must not be able to damage the world it is
measuring; `commit` is covered by the fake's own tests instead.

## Decision D3 — The fake models a chunk claim that is larger than its blocks

ADR-0006 D6 warns that Valkyrien Skies' managing-block and managing-chunk lookups
answer "which ship owns this shipyard chunk", not "there is a block of that ship
here", and that a consumer treating a non-empty answer as a hit will register
hits on empty air inside a ship's bounding volume.

**A fake whose claim was exactly its blocks could not express that.** Every
locator answer would coincide with an occupied cell, the mandated follow-up
(`frameOf` then `sample`) would always agree, and a subsystem carrying that bug
would pass every test until it met a real server. So `FakeShipWorld` rounds its
claim out to whole chunks in x and z and to the world's height in y, exactly as
the engine does, and the gap between the claim and the blocks is where the
`locator.a-claim-is-not-occupancy` check lives.

Two further properties follow the same principle — that the fake must never be
**more permissive** than the live contract, which is Issue #7's explicit non-goal:

- it holds **many ships**, because a locator that can only answer with one ship
  cannot demonstrate that it answers with the right one;
- every refusal the live adapter can produce is reachable, which is why
  `suspend`, `markRegionNotResident` and `withholdPhysicsView` exist rather than
  the fake simply always succeeding.

## Decision D4 — Five mapping choices in the live adapter

### The physics side is a `PhysTickEvent` lambda, not a `ShipPhysicsListener` attachment

ADR-0006's inventory approves both routes. The adapter takes the event, and the
reason is a rule collision worth recording:

An attachment requires a class that **implements** a Valkyrien Skies interface,
and an override of an engine SPI method must be `public` and must name the
engine's parameter types. `module-rules.txt` says
`signature-forbid * org.valkyrienskies VS_IN_PUBLIC_SIGNATURE`, the source scan
resolves every capitalised identifier on a line beginning with `public` through
the file's imports, and the grammar has **no `signature-permit`**. There is
therefore no way to write an attachment without first editing an accepted
ADR-0002 artifact.

The event route needs no engine type in any declaration, because a lambda's
parameter types are inferred, and it reaches every ship in one callback through
`PhysLevel.getShipById`, which is bounded work rather than per-ship dispatch. So
this issue takes no exception, because it needs none. **The rule gap is real and
is reported rather than worked around** — see [Inherited work](#inherited-work).

### Conversions refuse; they do not throw

ADR-0006 D2 makes a non-finite component impossible to construct. That is the
right place for the rule, but it means a NaN arriving from a physics backend
would surface as an `IllegalArgumentException` thrown from inside a Valkyrien
Skies callback on the physics thread, where ADR-0002 says Voidcraft may not be.
`VsConversions` therefore converts defensively and returns
`ADAPTER_CONTRACT_BROKEN`, which ADR-0006 D9 defines as "the adapter returned a
value its contract forbids".

This is also what makes that code reachable. ADR-0006's review deleted three
fault codes no operation could produce; a fourth surviving only because no
adapter existed yet would have been the same defect one issue later.

### A non-uniform scale is refused with the same code as a non-unit one

`ShipFrame` carries a single scale factor, so there is no honest way to record
`(1, 2, 1)` at all. Both refuse with `UNSUPPORTED_SHIP_SCALE`, because the
consequence is the same one ADR-0006 D3 describes: wrong hit mapping and wrong
thrust, invisible until a shield absorbs a shot that should have penetrated.

**The refusal is reported during phase P0**, which is ADR-0006 D3's explicit
obligation on this issue: the quarantine must land before the tick reaches any
phase that queries the locator, because `shipManagingChunkAt` has no fault
channel and would answer for a ship nothing else will serve.

### The wrench is applied at the centre of mass the game thread last observed

Not at `PhysShip.centerOfMass`. The live value is more current and less correct:
it is `@Experimental`, ADR-0006 reserves it for Issue #11's measurement, and it
would silently disagree with the centre of mass the game thread composed the
wrench about. ADR-0006 D7 specifies the observed value and names the lag as a
residual error; using the engine's would replace a named error with an unnamed
one.

### The physics tick index is the adapter's own count, and that is a real limit

ADR-0006 D4 calls `physTickIndex` "the backend's own counter". **Valkyrien Skies
publishes no such counter** — `PhysTickEvent` carries a delta and nothing else —
so the adapter counts the callbacks it was given.

That serves ADR-0002's rules R4 and R5 for reordering and replay *within the
adapter's own view*. It **cannot** detect a backend that renumbered its own
stream, which is one of the two failures R5 exists for, because there is no
backend number to compare against. This is a limitation of the mapping rather
than of the rules, and it is stated here rather than left for a solver to
discover.

## Decision D5 — Boundary enforcement covers both directions

Two seeded-defect experiments were added to
[`scripts/gate-failure-experiments.sh`](../../scripts/gate-failure-experiments.sh),
against the real module tree:

| Experiment | Seeded defect | Required outcome |
|---|---|---|
| 9 | `voidcraft-adapter-fake` importing a Valkyrien Skies type | `checkArchitectureSources` fails with `VS_OUTSIDE_ADAPTER` |
| 10 | `voidcraft-adapter-vs` naming a Valkyrien Skies implementation package | `checkArchitectureSources` fails with `VS_IMPLEMENTATION_PACKAGE` |

They are different rules, not one rule twice: the first is an inward module
naming the engine at all, the second is an approved adapter reaching past the
public surface. Experiment 9 matters most for the fake — its whole value is that
a subsystem tested against it cannot have been tested against Valkyrien Skies by
accident.

## What is not proven

**The live adapter has not been run against a Minecraft server.** It compiles
against remapped Minecraft 1.20.1 and Valkyrien Skies 2.4.11, which checks every
signature it uses and is not nothing — ADR-0001 established exactly that much for
the dependency graph and was explicit that it proved nothing about a running
game. The same caveat applies here, and this record does not claim more.

Concretely, the following are **specified and implemented but unexecuted**:

| Claim | Status |
|---|---|
| `ShipApiConformance` passes against `VsShipApiBackend` | not run |
| Ship discovery, transforms, and kinematics from a real assembled ship | not run |
| Block sampling against real shipyard chunks, including `REGION_NOT_RESIDENT` | not run |
| A wrench reaching the backend and moving a ship | not run |
| The `PhysTickEvent` subscription firing on a dedicated server | not run |
| Two-client observation of an adapter-driven ship | not run |
| Allocation and latency baselines for snapshots and query batches | not measured |

**Why it is not here.** A live run needs what Issue #5 built: a separate pinned,
locked, and checksum-verified Gradle build, a dev-only probe mod, and a scenario
driver that boots a dedicated server and a real Minecraft client under `xvfb`,
because ADR-0001 found no public API to create a ship and ADR-0005 confirmed
against a running server that a ship exists because a player used the assembler.
That harness is roughly 2,600 lines and took its own pull request plus two
follow-ups. Attempting it inside this change would have produced a half-built
harness beside a half-reviewed adapter.

**Two things make the gap smaller than it looks, and neither closes it.** The
contract the live adapter must satisfy is executable and is executed on every
build against the fake, so the suite itself is known to work and known to be
strict. And `scripts/dedicated-server-smoke.sh` and `scripts/client-smoke.sh`
establish that the adapter's classes load on both paths without breaking either
boot. Neither establishes that the adapter returns correct values from a real
ship.

**Issue #7 must therefore stay open.** Its acceptance criteria include "Live
adapter passes discovery, transforms, kinematics, block access, lifecycle, and
force-command contract tests", and that criterion is not met.

## Rejected options

| Option | Reason rejected |
|---|---|
| A separate contract suite for each adapter | The interesting cases are the refusals, and nobody writes the same refusal twice; the two would drift apart exactly where it matters |
| Let the backend declare its expected outcomes | A backend that grades its own homework is not a contract test |
| Skip a check silently when a backend cannot run it | The rows the live backend cannot run would then be enforced by nobody |
| A fake whose chunk claim equals its blocks | ADR-0006 D6's claim-is-not-occupancy bug would pass every test until it met a real server |
| An `ArrayDeque` behind the result ring | ADR-0002 D3 names it and refuses it; it cannot give per-slot publication |
| A single-producer ring | It cannot drop its own oldest element without racing the consumer at the head |
| Drain the result ring until empty | A physics thread at 3× the tick rate would hold phase P1 indefinitely |
| Re-check finiteness in the mailbox | ADR-0006 D2 made it structurally impossible; the check could never fire |
| Clear the mailbox and the ring as two operations | A window in which one is fenced and the other is not is what the atomic swap removes |
| Use `PhysShip.centerOfMass` for the wrench's application point | `@Experimental`, reserved to Issue #11, and it would disagree with the value the wrench was composed about |
| Edit `module-rules.txt` so an attachment could be written | The adapter does not need it; a rule change belongs to the issue that needs it, with its own experiments |
| Claim the live adapter works because it compiles | ADR-0001 already established what compilation proves, and said so |

## Inherited work

- **A `signature-permit` rule, or an equivalent.** ADR-0002's grammar can forbid a
  type in a public signature and cannot ever allow one. That makes it impossible
  for any Voidcraft module to implement a Valkyrien Skies SPI whose methods name
  engine types — the module whose job is to implement that SPI is the one the rule
  blocks. This adapter routes around it honestly, by using an approved API that
  needs no such declaration, but the next adapter may not be able to. The two
  gates also disagree here: the authoritative bytecode gate records a member as
  exposed only when `isExposed(classAccess) && isExposed(access)`, so it already
  ignores members of a package-private type, while the source lint does not.
  **Needs its own issue**, with seeded-defect experiments pinning both directions.
- **The live conformance harness**, as described above. Needs its own issue.
- **Phase P2 structure events for world-authored edits.** ADR-0006 D5 has
  `ShipStructureListener` deliver in P2 for a world-authored edit and in P8 for a
  Voidcraft commit. The live adapter implements P8; P2 needs a Minecraft
  block-update hook this issue does not add.
- **Issue #8** owns persisting the `ShipKey`-to-engine-id mapping. Until it does,
  the mapping is in-memory and is rebuilt at start-up, so a `ShipKey` is not yet
  stable across a server restart — which is the property ADR-0006 D1 says it must
  eventually have.
- **Issue #11** owns confirming that the engine computes a force's torque
  contribution about the centre of mass rather than the body origin, the cadence
  of the held wrench, and whether the backend accumulates or replaces per-step
  force. ADR-0006 D7 records all three as assumptions.
- **ADR-0006 D2's body-axes obligation is not yet due.** It requires the adapter
  contract tests to verify that Valkyrien Skies' body axes equal its model axes
  *before any BODY-space mapping is added*. No BODY-space mapping exists: the
  wrench path uses `applyModelForce` and `applyModelTorque` only, and `BodyOffset`
  appears in no port signature and in no adapter call. The precondition holds, so
  the assumption still has nothing resting on it.

## Primary sources

- [ADR-0001: toolchain, dependency, public API, and native baseline](0001-toolchain-vs-physics-baseline.md)
- [ADR-0002: boundaries, authority, tick phases, thread ownership](0002-boundaries-authority-tick-thread-model.md)
- [ADR-0005: Valkyrien Skies runtime lifecycle and backend policy](0005-vs-runtime-lifecycle-and-backend-support-policy.md)
- [ADR-0006: the Voidcraft Ship API](0006-ship-api-coordinate-lifecycle-and-error-model.md)
- [Agent working agreement](../../AGENTS.md)
