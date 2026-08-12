# Issue #6 verification — the Voidcraft Ship API

This directory holds the archived evidence for
[ADR-0006](../../docs/decisions/0006-ship-api-coordinate-lifecycle-and-error-model.md).

**There is no harness here, and that is the point.** Issues #1, #2, #3, and #5
each built a separate Gradle build or a standalone tool, because at the time
there was no module tree to put code in. There is one now, so the Ship API's
tests live in the modules they test and run on every build rather than once, when
somebody remembers.

```bash
JAVA_HOME=/path/to/jdk-17 ./gradlew build
```

That single command compiles the API, runs all 119 of its tests, and runs the
architecture, formatting, and pin gates over it.

## What is committed here

`evidence/` is machine-written run output. `review/` is prose this repository
authors, with each report quoted verbatim inside it. Issue #5 drew the same line
and for the same reason: a formatting rule over a transcript would either
reformat the record or reject the machine that produced it.

| Path | What it is |
|---|---|
| `evidence/gate-failure-experiments.txt` | The full console transcript of `scripts/gate-failure-experiments.sh`, all twelve experiments, ending `EXIT=0` |
| `evidence/module-test-report.txt` | Per-suite test counts and results from `./gradlew clean build` |
| `evidence/environment.txt` | The machine and JDK the above were produced on |
| `review/independent-review-a.md` | Independent review of commit `0c4d60c` — BLOCKERS, 5 blocking, 8 major, 11 minor |
| `review/review-disposition.md` | What happened to every finding, including the two this record declined to change and why |

**The cross-model review ADR-0002 Decision D8 asks for did not happen, and was
not required.** The owner's standing bar is that independent review by a separate
context is sufficient — same model family included — provided it finds real issues
and those are fixed and re-verified by execution. Cross-model review happens on
request. Both reviews here cleared that bar: eleven mutations, six blocking
findings, every fix re-verified.

Review B is a second Claude model in a separate context, so it is recorded as a
second *independent* review rather than relabelled as a cross-model one.

## Where the tests actually are

| Suite | Path |
|---|---|
| `CoordinateGoldenTest` | `modules/voidcraft-model/src/test/java/dev/voidcraft/model/space/` |
| `ShipLifecycleStateTest`, `ShipIdentityTest` | `modules/voidcraft-model/src/test/java/dev/voidcraft/model/ship/` |
| `ShipFaultModelTest` | `modules/voidcraft-model/src/test/java/dev/voidcraft/model/fault/` |
| `PhysicsBridgeValueTest` | `modules/voidcraft-model/src/test/java/dev/voidcraft/model/physics/` |
| `ControlVersionTest` | `modules/voidcraft-model/src/test/java/dev/voidcraft/model/time/` |
| `ConsumerScenarioTest`, `LifecycleSequenceTest`, `ShipApiSurfaceTest`, `ScenarioShipApi` | `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/ship/` |

`ScenarioShipApi` is a deterministic in-test implementation of every port, so the
six consumer scenarios are executed rather than merely compiled. It is **not** the
shipped fake: `voidcraft-adapter-fake` is, and it belongs to Issue #7 together
with the contract tests both adapters must pass.

## The dependency-direction experiments

Three seeded defects were added to
[`scripts/gate-failure-experiments.sh`](../../scripts/gate-failure-experiments.sh),
numbered 6, 7, and 8 of 12. They run against a throwaway copy of the real module
tree, not against a fixture directory:

| # | Seeded defect | Required outcome |
|---|---|---|
| 6 | a domain port whose return type is a Valkyrien Skies type | `checkArchitectureSources` fails citing `VS_OUTSIDE_ADAPTER` |
| 7 | an adapter class returning a raw Valkyrien Skies object | `checkArchitectureSources` fails citing `VS_IN_PUBLIC_SIGNATURE` |
| 8 | an inward module importing an adapter module | `:voidcraft-domain:compileJava` fails before any checker runs |

Experiment 8 is the strongest and is why ADR-0002 made the eight inward modules
ordinary Java subprojects: their dependency rule *is* their compile classpath, so
the boundary holds even if every checker is deleted.

```bash
JAVA_HOME=/path/to/jdk-17 bash scripts/gate-failure-experiments.sh
```

Takes several minutes, works on a disposable copy of the tree, and never leaves
the working directory dirty.
