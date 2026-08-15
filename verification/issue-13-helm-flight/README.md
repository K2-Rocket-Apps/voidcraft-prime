# Issue #13 — server-authoritative Helm, assists, and replication

This issue's evidence is executable on every build rather than archived from a
live run, the same shape Issues #12, #14, and #20 used. The decision record is
[ADR-0015](../../docs/decisions/0015-server-authoritative-helm-assists-and-replication.md).

## What runs on every build

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build
```

which includes, for this issue specifically:

| Suite | Proves |
|---|---|
| `:voidcraft-model:test --tests "dev.voidcraft.model.helm.*"` | intent/token/gains validation, stick/e-stop/assist demand, two-client interpolation and reconciliation, compact 128-byte kinematics vs the ADR-0003 `high-rate-presentation` patrol queue |
| `:voidcraft-domain:test --tests "dev.voidcraft.domain.helm.*"` | origin, token, sequence, rate, disconnect, unload, unknown ship, allocator-failed, journaling on transitions only, P1 R1–R6 and watermark self-heal |
| `:voidcraft-application:test --tests "dev.voidcraft.application.helm.*"` | P1 records a sample only when a frame was accepted; a lifecycle fence clears the ingest watermark |
| `:voidcraft-replication:test --tests "dev.voidcraft.replication.helm.*"` | two observers share pose; unauthorized observers receive omitted authority |
| `:voidcraft-diagnostics:test --tests "dev.voidcraft.diagnostics.helm.*"` | inspector names holder, e-stop, and residual without recomputing allocation |
| `:voidcraft-adapter-fake:test --tests "dev.voidcraft.adapter.fake.HelmFlightIntegrationTest"` | stick → Issue #12 allocator → observed velocity; destroying one flank yaws; power starvation is a named status |

## Documented absence

No live Valkyrien Skies dedicated-server two-client motion run happened in this
change. The Issue #11 harness
([`verification/issue-11-force-backends`](../issue-11-force-backends/README.md))
remains the tool. This issue does not relabel that absence as a pass.

## Review

Independent review records and their disposition live in
[`review/`](review/review-disposition.md).
