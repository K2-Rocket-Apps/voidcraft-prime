# Issue #7 — Ship API adapters, the physics bridge, and one contract suite

Evidence for [ADR-0007](../../docs/decisions/0007-ship-api-adapters-bridge-and-conformance.md).

## What runs, and when

Everything below runs on **every build**, because this issue's tests live in the
modules they test rather than in a separate harness. That is the same choice
Issue #6 made and for the same reason: a suite in `verification/` runs once,
and a suite in a module runs on every commit.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build                        # compilation, 377 unit tests, and every gate
bash scripts/gate-failure-experiments.sh   # all 14 gates still fail on a seeded defect
bash scripts/dedicated-server-smoke.sh     # the mod jar boots a server; see the note below
bash scripts/client-smoke.sh               # ... and a client
```

| File | What it records |
|---|---|
| [`evidence/module-test-report.txt`](evidence/module-test-report.txt) | every suite, tests, failures |
| [`evidence/gate-failure-experiments.txt`](evidence/gate-failure-experiments.txt) | each gate failing on its seeded defect |
| [`evidence/runtime-smoke.txt`](evidence/runtime-smoke.txt) | the dedicated-server and client boots |

**What the two smoke scripts do and do not establish.** They boot the shipped mod
jar, which contains `voidcraft-adapter-vs`, and show that neither boot breaks.
They do **not** load the adapter's classes: nothing in the shipped mod references
`VsShipAdapter`, and Java classloading is lazy, so those classes are never
initialised on either path. An earlier revision of this README and of ADR-0007
claimed otherwise; a reviewer caught it. The adapter is loaded and exercised by
the live run below, and by nothing else.
| [`evidence/environment.txt`](evidence/environment.txt) | the machine and JDK that produced the above |

## The contract suite is the point

`ShipApiConformance` is 45 checks over the seven ports. It takes a backend and
returns a report, so the **same** suite can run as an ordinary unit test and
inside a running server. The fake executes every row on every build with
**nothing skipped** — deliberately, because the rows a live backend legitimately
cannot run (a ship at a scale other than one; an actor at a station in a headless
run) would otherwise be enforced by nobody.

`FakeAdapterConformanceTest` pins the 45 check ids as a literal list. A deleted
check is otherwise invisible: the run still passes, with one fewer row.

## Mutation evidence

A test that has never been observed failing is an assumption. Each of these was
applied to the real implementation, the suite was re-run, and the implementation
was restored:

| Mutation | Result |
|---|---|
| Delete `ActuatorMailbox`'s non-advancing frame-version refusal | **2 tests fail** |
| Stop counting frames the result ring discarded | **4 tests fail** |
| Make the lifecycle fence reuse the incarnation's mailbox and ring | **the contended fence test fails** |
| Make `drainResults` ignore which incarnation the handle names | **1 test fails** |

The conformance suite also caught a defect in its own first draft: the
point-versus-vector identity subtracted `worldAnchor` alone and was out by
`|R * modelAnchor|`, which is 13.86 m on the fixture.

## The live run

This directory is also a Gradle build. It boots a dedicated server with the
**real** adapter, joins two real Minecraft clients under `xvfb`, has the first
use the ship assembler — the only supported way to create a ship, since ADR-0001
found no public API and ADR-0005 confirmed it against a running server — and then
runs the same 45-check suite against the live adapter inside the server.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
bash scripts/run-adapter-conformance.sh          # about ten minutes
./gradlew verifyRootPinsMatch                    # its pins are the root build's
```

It compiles the repository's own module sources rather than a copy, so a change
to the adapter is compiled here or the harness fails. `verifyRootPinsMatch` fails
the build if its pins drift from the root's, because a harness that qualified a
different Valkyrien Skies would produce evidence about software the project does
not ship.

**Result:** 45 checks, **43 passed, 0 failed, 2 skipped**. The two skips are the
scaled-ship rows: Valkyrien Skies has no API to produce a scaled ship on demand,
so ADR-0006 D3's refusal is not tested against the live adapter at all, and the
fake executes both on every build. See
[`evidence/live-vs-conformance/`](evidence/live-vs-conformance/).

### What the live run found that no unit test could

Three defects, each a disagreement between what the engine means and what the
adapter assumed. ADR-0007's "What the live run found" section has the detail, and
its "What independent review found" section has the eleven more that five
independent reviewers caught afterwards.

1. **The locator was asking about the wrong space.** The port takes a world
   point; Valkyrien Skies' `getShipManagingBlock` takes a shipyard one. This
   fixture's shipyard is at x = −28,669,955 and its world position is x = 1997, so
   the call returned null for every ship, always. Two checks failed.
2. **The fake was more permissive than the engine.** Its locator tested only the
   chunk claim, which is full height, so it answered "yes" two hundred metres
   above a ship. That is a breach of this issue's own non-goal, in the direction
   that matters.
3. **`Ship.getShipAABB()`'s maximum is exclusive.** A 7×7×1 plate reported an
   8×2×8 span. Treating it as inclusive produced a phantom outer row that samples
   as air and is indistinguishable from a real hole.

### The fixture has a hole on purpose

The live plate has one corner removed and the fake's has a one-cell hatch.
ADR-0006 D6's claim-is-not-occupancy rule needs a cell that is inside a ship's
extent and empty; a solid rectangle has none, so the check could only ever skip —
and the evidence gate rejects an unexpected skip, so it cannot quietly stop
testing.

### The evidence is judged, not trusted

`./gradlew checkAdapterConformanceEvidence` re-judges what is committed here on
every build. Most of its findings exist to reject a run that **passed by doing
nothing**: no ship discovered, no physics frame across the bridge, no index batch,
a claim-sized extent, a missing baseline, only one client, or a skip that is not
on a literal three-item allowlist. Each has a test that makes it fire.
