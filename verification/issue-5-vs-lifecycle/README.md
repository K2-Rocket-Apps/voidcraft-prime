# Issue #5 — Valkyrien Skies runtime lifecycle harness

Executable evidence that the selected Valkyrien Skies baseline works on a real
dedicated server with real clients, across the lifecycle surfaces Voidcraft
depends on: ship discovery, transforms, kinematics, a physics-thread force
probe, load and unload, client disconnect and reconnect, server save and
restart, and connectivity split and merge — on every approved physics backend
and both Loader/Fabric-API matrices.

[ADR-0001](../../docs/decisions/0001-toolchain-vs-physics-baseline.md) proved
that the dependency graph resolves and the public API compiles. It was explicit
that this proves nothing about a running game, and it deferred every runtime and
backend claim to this issue. [ADR-0005](../../docs/decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md)
records what these runs found and the support policy taken from it.

## Why this is a separate Gradle build

It has to resolve two different Loader/Fabric-API matrices. The root build is
pinned, locked, and checksum-verified to exactly one of them, and running the
upgrade candidate inside it would mean rewriting the state the root gates exist
to protect. This build has its own wrapper, its own strict lockfiles, and its
own `gradle/verification-metadata.xml`, exactly as
[`verification/issue-1-dependency-matrix`](../issue-1-dependency-matrix/README.md)
does.

## Layout

| Path | What it is |
|---|---|
| `build.gradle` | one Loom project per matrix, plus the probe's run configurations |
| `conservative/`, `candidate/` | the two matrices, each with its own strict `gradle.lockfile` |
| `src/probe/java` | the server/common half of the lifecycle probe |
| `src/probe/clientJava` | the client half |
| `src/probe/resources/fabric.mod.json` | the dev-only mod metadata (`voidcraft-issue5-smoke`) |
| `scripts/run-vs-lifecycle-smoke.sh` | the scenario driver |
| `scripts/run-issue5-matrix.sh` | runs every cell and collects the evidence |
| `scripts/run-native-failure-experiments.sh` | the negative native/backend cases |
| `scripts/evidence_query.py` | small read-only queries the driver needs mid-run |
| `evidence/` | committed run output, re-judged by the root build |
| `review/` | the independent and cross-model reviews, verbatim, and the disposition of every finding |

## The probe is not a Voidcraft feature

`voidcraft-issue5-smoke` is a development-only Fabric mod. It is never packaged
into the Voidcraft jar, never published, and never on the shipped mod's
classpath. It registers no blocks, items, or gameplay behaviour. Its `/vcsmoke`
command is the harness's control channel and exists so the scenario can be driven
from a server console instead of a human's hands.

That separation is required rather than tidy: `AGENTS.md` puts capability probes
in test/integration scope and forbids them becoming a backdoor gameplay API, and
`build.gradle`'s `verifyNoInternalApiImports` keeps the probe on the same public
Valkyrien Skies surface the Voidcraft adapter is allowed to use.

## Running it

Requires JDK 17 (ADR-0001), `xvfb-run` — the clients are real Minecraft clients —
and `python3`. Nothing is installed by any script here.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64

# One cell.
scripts/run-vs-lifecycle-smoke.sh --matrix conservative --backend KRUNCH_CLASSIC --profile full

# Every cell in the approved matrix, plus the negative native cases.
scripts/run-issue5-matrix.sh
```

`--profile full` runs two clients and every phase. `--profile backend` runs one
client and the phases a physics backend has to survive; it is what the six
backend cells use, because a backend cannot be qualified by a boot alone but does
not need the two-client reconnect phases repeated six times.

Runs write to `build/evidence/<label>/` and are copied into `evidence/<label>/`
by `run-issue5-matrix.sh`.

## What the evidence is judged by

The scenario driver produces evidence. It does not decide whether the evidence
passes. That is
[`dev.voidcraft.buildtools.smoke.LifecycleEvidenceCheck`](../../build-tools/src/main/java/dev/voidcraft/buildtools/smoke/LifecycleEvidenceCheck.java),
which the root build runs over the committed `evidence/` directory on every
build:

```bash
cd ../.. && ./gradlew checkLifecycleEvidence
```

Every check it makes has a test that makes it fail, in
`build-tools/src/test/java/dev/voidcraft/buildtools/smoke/`. A run whose evidence
is edited, truncated, or replaced with something that does not actually show the
ship surviving a restart fails the root build.

## What a run does not prove

- It says nothing about a GPU driver. The clients render under Xvfb with
  software rasterisation, so "the client rendered" means the pipeline ran, not
  that a real driver did.
- It says nothing about gameplay scale. The fixture is a 7x7 plate. Mega-ship
  performance belongs to Issue #11 and its fixtures.
- Force numbers here are a capability probe, not units. ADR-0001 assigns force
  semantics, cadence, torque correctness, and comparable performance to Issue
  #11.
- One host, one OS, one architecture. Every claim in ADR-0005 is scoped to the
  hardware recorded in each run's `run-environment.txt`.
