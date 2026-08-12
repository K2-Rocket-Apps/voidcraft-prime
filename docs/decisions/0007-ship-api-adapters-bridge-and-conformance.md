# ADR-0007: The Ship API's adapters — the physics bridge, one contract suite, and what the live adapter does not yet prove

- **Status:** **Proposed** — both adapters are proved by execution against the same contract suite: the fake on every build, the live Valkyrien Skies adapter inside a running dedicated server with a real assembled ship. See [Verification](#verification) and [What is still not proven](#what-is-still-not-proven).
- **Decision date:** 2026-08-12
- **Owner:** [Issue #7](https://github.com/CrazyMan28/voidcraft-prime/issues/7)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md) ([Issue #2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)), [ADR-0005](0005-vs-runtime-lifecycle-and-backend-support-policy.md) ([Issue #5](https://github.com/CrazyMan28/voidcraft-prime/issues/5)), [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md) ([Issue #6](https://github.com/CrazyMan28/voidcraft-prime/issues/6))
- **Verification harness:** the adapters' own tests, run by `./gradlew build`; the live run under [`verification/issue-7-ship-adapters`](../../verification/issue-7-ship-adapters/README.md), re-judged on every build by `checkAdapterConformanceEvidence`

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

## Decision D6 — The live harness runs the repository's own sources, and the suite gets one attempt

`verification/issue-7-ship-adapters` is a separate pinned and locked Gradle build
that boots a dedicated server, joins one real Minecraft client under `xvfb`, has
that client use the ship assembler — the only supported way to create a ship,
since ADR-0001 found no public API and ADR-0005 confirmed it against a running
server — and then runs `ShipApiConformance` against `VsShipApiBackend` inside the
server.

Three properties of it are deliberate:

- **It compiles the repository's own module sources** rather than a copy of them.
  If the adapter changes, this harness compiles the change or fails. A harness
  built against a snapshot would qualify software the project no longer has.
- **`verifyRootPinsMatch` fails the build if its pins drift from the root
  build's.** A harness that qualified a different Valkyrien Skies would produce
  evidence about software the project does not ship, and would do it silently.
- **The suite gets one attempt.** The driver waits for the physics bridge to turn
  before running it and then runs it once. Retrying until a run passed would make
  the evidence a report about the luckiest attempt.

**The probe runs a miniature tick driver** — P0 reconcile, P1 drain, P10 publish a
zero wrench — because without it the adapter's physics loop never turns,
`kinematicsOf` refuses forever with `PHYSICS_VIEW_UNAVAILABLE`, and the run would
"pass" having exercised nothing. ADR-0006 D4 says every active ship publishes a
frame in P10 of every tick and that a ship with no thrust publishes a zero
wrench; that is what it publishes.

**The evidence is judged by a committed checker, not by the shell that produced
it.** `checkAdapterConformanceEvidence` runs on every build against
`verification/issue-7-ship-adapters/evidence/`, and most of its checks exist to
reject a run that *passed by doing nothing*: no ship discovered, no physics frame
across the bridge, no index batch, a claim-sized extent, or a skip that is not on
a literal three-item allowlist. Each has a test that makes it fail.

## What the live run found

**Three defects, none of which any unit test could have found**, because each is a
disagreement between what the engine means and what the adapter assumed. This is
the entire argument for the harness.

### 1. The locator was asking about the wrong space, and always answered nothing

`ShipLocatorPort.shipManagingChunkAt` takes a **world** point. Valkyrien Skies'
`getShipManagingBlock` takes a **shipyard** one. The fixture's shipyard sits at
x = −28,669,955 while its world position is x = 1997, so the call returned null
for every ship, for every point, always. Two checks failed on the first live run.

The fix resolves a world point the only way it can be resolved: narrow the
candidates to ships whose world volume contains it, then convert into each
candidate's own model space and ask its chunk claim. ADR-0006 D6's semantics are
intact — the answer is still chunk ownership rather than occupancy.

**The fake had this right and the live adapter did not, which is what a shared
suite is for.** Two suites written separately would have agreed with themselves.

### 2. The fake was more permissive than the engine

The fake's locator tested only the chunk claim. A Valkyrien Skies claim is full
height, so it answered "yes" for a point two hundred metres above a ship. The
live adapter never did, because the engine narrows by world volume first.

Issue #7's explicit non-goal is that the fake must not be more permissive than
the live contract, and this was a breach of it in the direction that matters: a
subsystem tested against the fake would have passed and then missed on a real
server. The fake now requires the cell to be inside the ship's block extent too.

### 3. `Ship.getShipAABB()`'s maximum is exclusive

Measured, not assumed. A 7×7×1 stone plate reported min (−28669955, 128,
12290044) and max (−28669948, 129, 12290051) — a span of 8 × 2 × 8 — while the
same run counted 49 solid cells inside it.

An earlier revision treated the maximum as inclusive, reasoning that an over-large
bound is the safe direction to be wrong in for a bound. **It is not.** The phantom
outer row samples as air, which is indistinguishable from a real hole, and the
harness duly picked its "vacant cell" from a row of the ship that does not exist —
which is how the error surfaced at all.

### A note on the fixture

The live fixture is a 7×7 plate with one corner removed, and the fake's is a
16×16 plate with a one-cell hatch. Both holes are load-bearing: ADR-0006 D6's
claim-is-not-occupancy rule needs a cell that is inside a ship's extent and empty,
and a solid rectangle has none. Without the hole the check reports `SKIPPED`,
which the evidence gate rejects — so the fixture cannot quietly stop testing it.

## What independent review found after this record was first written

Five reviewers in separate contexts reviewed this work. Their reports arrived
after the first pull request had already merged, which is a process failure worth
recording as plainly as the findings: the branch was pushed on the basis that no
report had arrived, and "no report yet" was treated as "no findings". It was not.

**Three of them independently found the same defect**, and one executed it:
`PhysicsResultRing` accepted a capacity of **one**. Vyukov's encoding needs
"filled at position p" and "free for position p" to be different sequence values;
at capacity one they are the same, so the ring never reports itself full,
overwrites in place — losing a frame neither delivered nor counted, which is the
one property the class exists to provide — and then leaves `drain()` spinning
forever on the game thread. An unkillable server hang, reachable through a public
constructor, admitted by the guard whose entire job is rejecting bad capacities.

The rest, in the order they matter:

| Finding | What it was |
|---|---|
| `offer()` spun unbounded | While a consumer sat in the three-instruction window between its dequeue compare-and-set and its sequence release, the producer alternated failed-enqueue and empty-poll with no backoff — and drained the entire rest of the ring as drops on the way in. It falsified both "never blocks" and ADR-0002's rule for the physics thread. It is now bounded, and discards the newest frame rather than waiting. |
| `kinematicsOf` refused forever | The adapter published a result only when an actuator frame was pending, so a ship nothing was thrusting was fully simulated and completely unobservable — ADR-0006 D9's "no result ingested this tick" inverted into "nobody has commanded this ship yet". The harness's own tick driver hid it by publishing a zero wrench every tick. |
| `ActorKey` was truncated to an int | A key beyond int range aliased to a different entity, and proximity answered about the wrong subject with no fault, on the verdict that gates stations and leases. It now refuses, and admits only the actor kind it can resolve honestly. |
| The fake was still more permissive in proximity | The locator's claim-versus-extent fix was applied to one port and not the other, so an actor a hundred metres above the deck was "aboard" in the fake and not in the engine. The same non-goal, breached in the place nobody looked. |
| `observedPhysTicks` survived a fence | Making the "never reported on" guard one-shot: after any suspend-and-reload a new incarnation inherited a non-zero count. |
| Two concurrency tests passed by accident | Both rested on unordered races that resolved correctly only while the code under them was interpreted. Warmed, one failed 9/12 and 18/40 in two independent measurements. One of them also did not test its own claim when it passed. |
| Three conformance rows could not fail | A reviewer deleted the bridge's handle guard and watched all 45 rows pass. The fixture never ingested a physics result, so every drain asserted `0 == 0`; and the intersection row's box was centred on the exact point the fake tested containment of. |
| One row was a negative control against a dimension that does not exist | So it could not catch an adapter that ignores the dimension when the dimension is real. |
| A skip's stated reason was false | The absent-actor row claimed a run cannot name an actor who is not aboard. The run has two clients and parks the second eight blocks off the ship. The harness was passing null by choice. |
| The evidence gate could be fooled | A reviewer hand-wrote 54 JSON lines it accepted — no server, no ship — with a report claiming `passed=0, skipped=45` beside 42 `PASSED` rows. Nothing compared the summary to the rows, and nothing compared either to what the scenario built. |
| This record claimed the smoke scripts load the adapter's classes | They do not. Nothing in the shipped mod references `VsShipAdapter`, and classloading is lazy. That was a false evidence claim in an accepted record, and it is the finding that should have blocked the first merge. |

Every one of these is fixed, and each fix has a test or an executed mutation
behind it. The strengthened suite immediately earned its keep: it failed the live
adapter twice on the next run, both times for the right reason.

## What is still not proven

| Claim | Status |
|---|---|
| The adapter across a server save and restart | not run — `ShipKey` is in-memory until Issue #8 persists the mapping, so a restart mints new keys **by design**; testing it before then would pin behaviour Issue #8 is meant to change |
| A wrench of non-zero magnitude moving a ship | not run — the probe publishes a zero wrench, and force units, cadence, off-centre torque, and whether the backend accumulates or replaces per-step force are all Issue #11's to measure. ADR-0006 D7 says so explicitly |
| Behaviour on the PhysX and Jolt backends | not run — the live run uses KRUNCH_CLASSIC, which ADR-0005 qualified as the default. The adapter names no backend, so there is nothing backend-specific in it to vary |
| `REGION_NOT_RESIDENT` from a real unloaded chunk | not run — the fixture's chunks stay loaded for the whole run. The fake reaches the code path, and the live path is one `hasChunk` call |
| The measured baseline against ADR-0003's budgets | measured, **not gated** — no reference server is registered, so a figure from one four-vCPU cloud host is a starting point rather than a threshold |

None of these is a hole in the contract this record approves. Each is either
owned by a named issue or needs a fixture this scenario deliberately does not
build.

### The measured baseline

Recorded on the live run, on one four-vCPU cloud host, 2000 iterations per
operation after a warm-up. Allocation is `ThreadMXBean.getThreadAllocatedBytes`,
which is the only measure available without attaching a profiler to a running
server and is exact enough to tell "a few objects per call" from "an object per
cell".

| Operation | ns/call | bytes/call |
|---|---:|---:|
| `frameOf` | 1,757 | 184 |
| `kinematicsOf` | 13,243 | 440 |
| `sample` | 5,238 | 144 |
| `extentOf` | 3,030 | 144 |
| `sampleRegion` (49 cells) | 18,614 | 6,600 — **135 B and 380 ns per cell** |

The per-cell figure is the one Issue #9's index build will care about, and it is
what an immutable `BlockSample` per cell costs. ADR-0006 D5 chose that shape
deliberately; this is its price, recorded rather than guessed, so that a change
which starts allocating per block on a path that used not to is visible.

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
| Claim the live adapter works because it compiles | ADR-0001 already established what compilation proves, and said so — and the first live run then failed two checks |
| Retry the suite until a live run passed | The evidence would be a report about the luckiest attempt |
| Let the live fixture be a solid rectangle | It has no empty cell inside its own extent, so the claim-is-not-occupancy check could only skip |
| Judge the live run in the shell that produced it | It would have passed once, on one machine, because a script printed PASS |
| Treat `getShipAABB`'s maximum as inclusive "to be safe" | The phantom outer row is indistinguishable from a real hole; measured exclusive instead |

---

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build                                            # 377 unit tests and every gate
bash scripts/gate-failure-experiments.sh                   # 14/14 gates fail on a seeded defect
bash scripts/dedicated-server-smoke.sh                     # the adapter loads on a server
bash scripts/client-smoke.sh                               # ... and on a client
cd verification/issue-7-ship-adapters
bash scripts/run-adapter-conformance.sh                    # the live run
```

| Suite | What it establishes |
|---|---|
| `ActuatorMailboxTest`, `PhysicsResultRingTest`, `ShipPhysicsBridgeTest` | the slot, the bounded ring, and the fence, single-threaded |
| `PhysicsBridgeConcurrencyTest` | conservation, ordering, and the fence under two real threads over 100,000 frames |
| `FakeAdapterConformanceTest` | all 45 contract checks against the fake, **nothing skipped**, the id list pinned |
| `FakeAdapterLifecycleTest` | unload, reload, split, stale-result rejection, the bounded ring's drops, and P0's scale quarantine |
| `ConformanceEvidenceCheckTest` | every finding the live-evidence gate can report, each made to fire |
| `PhysicsResultRingTest` | the capacity guard, including the capacity of one three reviewers found |

**The live run:** 45 checks, **43 passed, 0 failed, 2 skipped** against Valkyrien
Skies 2.4.11 on Minecraft 1.20.1, KRUNCH_CLASSIC, **two clients**, a real
assembled ship. The two skips are the scaled-ship rows, which the fake executes on
every build. Valkyrien Skies has no API to produce a scaled ship on demand, so
ADR-0006 D3's refusal is **not tested against the live adapter at all** — 43/45 does
not imply otherwise.

The same run drained **7,771** physics result frames over 4,725 ticks, so the
bridge was under real load rather than idle. The ship's extent was 49 cells and
the bounded index build found 48 solid ones — the 49th is the corner hatch —
through one batch, and **the gate compares both figures against what the driver
actually built** rather than only against the adapter's other answers. Both
clients independently reported the same ship at the same world position, differing
in the seventh decimal, which is two interpolations rather than one copy.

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
