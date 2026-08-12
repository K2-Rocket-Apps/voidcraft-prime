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
bash scripts/dedicated-server-smoke.sh     # the adapter's classes load on a server
bash scripts/client-smoke.sh               # ... and on a client
```

| File | What it records |
|---|---|
| [`evidence/module-test-report.txt`](evidence/module-test-report.txt) | every suite, tests, failures |
| [`evidence/gate-failure-experiments.txt`](evidence/gate-failure-experiments.txt) | each gate failing on its seeded defect |
| [`evidence/runtime-smoke.txt`](evidence/runtime-smoke.txt) | the dedicated-server and client boots |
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

## What this directory does not contain

**There is no live Valkyrien Skies run here, and that is the issue's main
outstanding item.** ADR-0007's "What is not proven" section lists row by row what
that leaves unestablished. In short: the adapter compiles against the real
remapped engine and its classes load on both a dedicated server and a client, but
nothing has yet read a transform, a kinematic snapshot, or a block from a real
assembled ship through it.

A live run needs what Issue #5 built — a separate pinned, locked, and
checksum-verified Gradle build, a dev-only probe mod, and a scenario driver that
boots a dedicated server and a real Minecraft client under `xvfb`, because
ADR-0001 found no public API to create a ship and ADR-0005 confirmed against a
running server that a ship exists because a player used the assembler. That
harness is roughly 2,600 lines and took its own pull request plus two follow-ups.

**Issue #7 therefore stays open.**
