# Issue #14 — Incremental power-network topology

Evidence for [Issue #14](https://github.com/CrazyMan28/voidcraft-prime/issues/14).
The decision record is
[ADR-0012](../../docs/decisions/0012-incremental-power-network-topology.md).

## What runs, and when

The prototypes, oracle, async/staleness tests, and instrument-mode benchmarks
run on **every** `./gradlew :voidcraft-domain:test`. There is no live Minecraft
or Valkyrien Skies matrix; this issue is a graph/thread-ownership decision.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests dev.voidcraft.model.power.*
./gradlew :voidcraft-domain:test --tests dev.voidcraft.domain.power.*
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
```

Absolute ADR-0003 tick budgets are **not** asserted. The host is
`harness-host-a` (4 vCPU KVM). Only `ref-server` may claim a phase budget.

## Algorithms

| Name | Class | Production? |
|---|---|---|
| Spanning forest with rebuild fallback | `SpanningForestEngine` | yes, Issue #15 |
| Affected-network rebuild | `AffectedNetworkEngine` | viable alternative |
| Full reconstruction | `FullRebuildOracle` | tests only |

Incremental partitions must equal the oracle fingerprint after randomized
add/remove/toggle/damage sequences, long loops, bridges, checkerboard toggles,
burst damage, and a mutation that arrives during a bounded rebuild.

## Committed instrument run (2026-08-14)

Host: Linux 4 vCPU KVM, 31 GiB, Ubuntu 24.04, Gradle toolchain JDK 17.

| Workload | Result |
|---|---|
| Localized bridge cut + untouched chain | forest 32 visits, affected 32, oracle 96 |
| Localized cut, 31 repeats, nearest-rank | visits p50=p95=p99=24; ns p50 1.97 ms, p95 4.18 ms, p99 20.3 ms |
| Worst-case split of a 40-node damaged network | forest 40 visits, oracle 104 |
| Idle 1,500-node ring, 10,000 pumps | 0 visits, 0.99 ms |
| Persist 150-node ring | 8,898 bytes (29.7 B/element) |
| Persist 1,500-node ring | 88,548 bytes (29.5 B/element) |

See `evidence/harness-host-a.json`. Independent review and disposition live in
`review/`.
