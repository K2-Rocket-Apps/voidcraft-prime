# Issue #14 review disposition

One independent reviewer, different brief, different model family from the
implementer. The issue is labelled `review:cross-model`.

| Review | Brief | Agent |
|---|---|---|
| A | Bounded work, dirty/ownership publication, vacuous rebuild tests, multi-ship allocation | GPT-5.6 Sol |

A review that found nothing would not have counted. Every executable finding
was fixed and re-verified by
`./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.power.*'` and
`./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.power.*'`.

## Blockers

| ID | Source | Finding | Disposition |
|---|---|---|---|
| A1 | Sol | Unbudgeted member-copy and tree rebuild on the game thread | **Fixed.** `unfinishedWork` keeps one representative per claimed network. Tree edges are recorded during the budgeted BFS. Commit still writes the finished assignment once. |
| A2 | Sol | Snapshot copied before `maxInput` | **Fixed.** `PowerGraph.size()` is checked first; oversized graphs `DEFER`. |
| A3 | Sol | Dirty views were still solvable | **Fixed.** `PowerPublishedView.dirty`; `solvable` requires ownership and `!dirty`. `apply` marks the view dirty immediately. |
| A4 | Sol | Ownership-invalid P4 adopted worker topology | **Fixed.** Drain keeps the existing assignment and only forces `ownershipValid=false`. Test injects a foreign 8-node snapshot. |
| A5 | Sol | Allocation lookup ignored ship | **Fixed.** Contract methods take `ShipKey`. Two-ship test with network id 1. |
| A6 | Sol | Faulted `inFlight` blocked resubmit | **Fixed.** Every drain path clears `inFlight`. |
| A7 | Sol | Unbounded worker queue | **Fixed.** `ArrayBlockingQueue` of size `workers`; reject on overload. |
| A8 | Sol | Mutation-during-rebuild did not split | **Fixed.** Bridge cut, `pump(2)`, then add-node; pending work asserted. |
| A9 | Sol | Cancel/unload races were vacuous | **Fixed.** Cancel waits for `running()`. Unload races `ThreadPoolJobExecutor`. |
| A10 | Sol | Incomplete performance evidence | **Partial.** Visit percentiles, idle, worst-case split (40 vs 104), persist bytes/element, async elapsed. Heap/JMH allocation and absolute P4/P5 remain blocked on `ref-server` and are recorded as such. |
| A11 | Sol | No isolation provenance | **Fixed.** `PowerIsolationCause` on the published view. |

## Should-fix

| ID | Finding | Disposition |
|---|---|---|
| A-codec | ADR sent the codec to persistence | **Fixed in ADR.** Prototype stays in domain; Issue #15 wires bytes into persistence. |
| A-random | End-only checksum; missing mutation kinds | **Fixed.** Checksum every drain; edge damage, zero capacity, remove-node. |
| A-majority | Equal cliques | **Fixed.** 8 vs 3 remnant test. |

## Re-verification commands

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.power.*' \
  :voidcraft-domain:test --tests 'dev.voidcraft.domain.power.*'
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
```

Issue #14's roadmap box in `VISION.md` is checked with this merge. Issue #12
stays the next milestone. Issue #15 is the first consumer of ADR-0012.
