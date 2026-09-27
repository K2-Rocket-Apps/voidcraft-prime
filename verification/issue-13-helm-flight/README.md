# Issue #13 — server-authoritative Helm, assists, and replication

> **Amended by [ADR-0062](../../docs/decisions/0062-ship-handedness-port-is-plus-x.md).** Where this
> record names a side, face or flank, it uses the earlier convention that called `+X` starboard.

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
| `:voidcraft-model:test --tests "dev.voidcraft.model.helm.*"` | intent/token/gains validation, stick/e-stop/assist demand including pitch and heading-hold roll rejection, interpolation of a distinct sample pair, orientation/velocity snap, serialized 128-byte compact kinematics vs the ADR-0003 `high-rate-presentation` patrol queue |
| `:voidcraft-domain:test --tests "dev.voidcraft.domain.helm.*"` | origin, token, transfer-clears-intent, same-tick coalesce, disconnect, unload-before-use and reload, unknown ship, allocator-failed after a prior success, journaling on transitions only, P1 R1–R6 in production phase order (generation advances at the event), and literal 4096 / `1L<<40` pins |
| `:voidcraft-application:test --tests "dev.voidcraft.application.helm.*"` | P1 records a sample only when a frame was accepted; summaries add across ships; bind uses the P1-accepted view; a lifecycle fence clears the ingest watermark |
| `:voidcraft-replication:test --tests "dev.voidcraft.replication.helm.*"` | two observers share pose; projecting does not clear dirty flags; unauthorized observers receive a fully omitted authority projection |
| `:voidcraft-diagnostics:test --tests "dev.voidcraft.diagnostics.helm.*"` | inspector names holder, e-stop, and residual without recomputing allocation |
| `:voidcraft-adapter-fake:test --tests "dev.voidcraft.adapter.fake.HelmFlightIntegrationTest"` | stick → Issue #12 allocator → observed velocity; destroying the starboard flank yaws positive about +Y; two observers interpolate the same midpoint of two different samples; power starvation is a named status |

These are unit, domain, and fake-adapter proofs. They are not a live two-client
dedicated-server flight, not a packet capture, and not Issue #49's queue.

## Documented absence

No live Valkyrien Skies dedicated-server two-client motion run happened in this
change. The Issue #11 harness
([`verification/issue-11-force-backends`](../issue-11-force-backends/README.md))
remains the tool. This issue does not relabel that absence as a pass. R7
(`NON_FINITE_VALUE`) is applied by construction of Ship API spatial types;
adapters refuse NaN before a `ShipKinematics` exists, so a live metered R7
count from VS is also a documented absence.

Client packet ingress, holder-only token issuance on the wire, and per-observer
bounded streams are Issues #18 and #49. Production Helm journal wiring matches
Issue #12: bootstrap constructs Helm with an empty journal. Idle-fleet skip of
the allocator is inherited from Issue #12's solve-all-active shape.

## Review

Independent review records and their disposition live in
[`review/`](review/review-disposition.md).
